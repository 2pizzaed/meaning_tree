package org.vstu.meaningtree.languages;

import org.treesitter.TSLanguage;
import org.treesitter.TSNode;
import org.treesitter.TSParser;
import org.treesitter.TSTree;
import org.vstu.meaningtree.MeaningTree;
import org.vstu.meaningtree.exceptions.UnsupportedParsingException;
import org.vstu.meaningtree.iterators.utils.NodeInfo;
import org.vstu.meaningtree.languages.configs.ConfigParameters;
import org.vstu.meaningtree.nodes.Node;
import org.vstu.meaningtree.nodes.statements.Loop;
import org.vstu.meaningtree.nodes.statements.conditions.IfStatement;
import org.vstu.meaningtree.nodes.statements.conditions.components.ConditionBranch;
import org.vstu.meaningtree.utils.Label;
import org.vstu.meaningtree.utils.TreeSitterUtils;
import org.vstu.meaningtree.utils.analysis.AnalysisPipeline;
import org.vstu.meaningtree.utils.analysis.imports.ImportResolver;
import org.vstu.meaningtree.utils.analysis.types.conversion.TypeConversionReport;
import org.vstu.meaningtree.utils.hooks.HookHandle;
import org.vstu.meaningtree.utils.hooks.HookOrder;
import org.vstu.meaningtree.utils.hooks.HookPhase;
import org.vstu.meaningtree.utils.scopes.ScopeTable;

import java.util.*;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.UnaryOperator;

abstract public class LanguageParser extends TranslatorComponent {

    private String _code = "";
    protected Map<int[], Object> _byteValueTags = new HashMap<>();

    protected TSParser _tsParser;
    protected TSLanguage _tsLanguage;
    private TSTree _tsTreeCache = null;

    /**
     * Обработчик узла tree-sitter вместе с типом узла, который он строит.
     * <p>
     * Тип объявляется в точке регистрации, а не выводится из сигнатуры метода: только так он
     * проверяется компилятором.
     */
    protected record HandlerEntry(Class<? extends Node> produces, Function<TSNode, Node> handler) {
        public HandlerEntry {
            Objects.requireNonNull(produces, "produces must not be null");
            Objects.requireNonNull(handler, "handler must not be null");
        }
    }

    private final Map<String, HandlerEntry> tsNodeHandlers = new LinkedHashMap<>();
    private TypeConversionReport typeConversionReport;
    private final CommentAttacher comments = new CommentAttacher(this);

    public LanguageParser(LanguageTranslator translator, TSLanguage language) {
        super(translator);
        _tsLanguage = language;
        _tsParser = new TSParser();
        _tsParser.setLanguage(language);
        registerCommentAttachment();
        registerCompoundBodyEnforcement();
        registerAnalysisPasses();
    }

    /**
     * Делает тела циклов и ветки {@code if} составными, если включён
     * {@link ConfigParameters#forceCompoundBodies}. Идёт с {@link HookOrder#EARLY}, после
     * расстановки комментариев, чтобы проходы анализа видели дерево уже в итоговой форме.
     */
    private void registerCompoundBodyEnforcement() {
        if (!translator.getConfigParameter(ConfigParameters.forceCompoundBodies).asBoolean()) {
            return;
        }
        hooks.intercept(HookPhase.AFTER_TREE_PARSE, HookOrder.EARLY, (tree, value, context) -> {
            enforceCompoundBodies(value);
            return value;
        });
    }

    private static void enforceCompoundBodies(MeaningTree tree) {
        // Сначала собрать, потом менять: обход не переживает подмену детей на ходу
        List<Node> targets = new ArrayList<>();
        for (NodeInfo info : tree) {
            if (info.node() instanceof Loop || info.node() instanceof IfStatement) {
                targets.add(info.node());
            }
        }
        for (Node node : targets) {
            if (node instanceof Loop loop) {
                loop.makeCompoundBody();
                loop.makeCompoundElseBody();
            } else if (node instanceof IfStatement ifStatement) {
                ifStatement.getBranches().forEach(ConditionBranch::makeCompoundBody);
                ifStatement.makeCompoundElseBranch();
            }
        }
    }

    /**
     * Комментарии расставляются по дереву общим для всех языков {@link CommentAttacher}: парсер
     * языка только строит {@link org.vstu.meaningtree.nodes.Comment} там, где тот законный
     * элемент тела. Узел перехватывается с {@link HookOrder#LATE}, чтобы владельцем стал узел уже
     * после языковых доработок, а дерево — с {@link HookOrder#EARLY}, чтобы проходы анализа
     * видели комментарии на своих местах.
     */
    private void registerCommentAttachment() {
        hooks.intercept(HookPhase.AFTER_NODE_PARSE, Node.class, HookOrder.LATE,
                (node, value, context) -> context.source(TSNode.class)
                        .map(source -> comments.afterParse(source, value))
                        .orElse(value));
        hooks.intercept(HookPhase.AFTER_TREE_PARSE, HookOrder.EARLY, (tree, value, context) -> {
            comments.finish(value);
            return value;
        });
    }

    /**
     * Регистрирует конвейер анализа, выполняемый после построения дерева.
     * <p>
     * Конвейер зарегистрирован одним хуком, а не набором хуков с разными {@link HookOrder}:
     * приоритет означал бы, что порядок — это политика, которую можно переназначить, а
     * здесь он жёсткая зависимость по данным (см. {@link #runAnalysisPipeline}). Проходы
     * образуют одну неделимую единицу работы и включаются-выключаются целиком.
     * <p>
     * При {@link ConfigParameters#skipOptimizations} хук не регистрируется вовсе, поэтому
     * фаза остаётся пустой и {@code run} выходит из неё без единой аллокации.
     */
    private void registerAnalysisPasses() {
        if (translator.isSkipOptimizations()) {
            return;
        }
        hooks.intercept(HookPhase.AFTER_TREE_PARSE, (tree, value, context) -> {
            runAnalysisPipeline(value, context.scope());
            return value;
        });
    }

    /**
     * Строит {@link AnalysisPipeline} этого языка и запускает его на построенном дереве.
     * Языковые правила и резолвинг импортов конвейер сам берёт у {@code translator}
     * (см. {@link LanguageTranslator#getLanguageBehavior()} и
     * {@link LanguageTranslator#getImportResolver()}); здесь только вызов и снятие результата.
     */
    private void runAnalysisPipeline(MeaningTree tree, ScopeTable scope) {
        typeConversionReport = new AnalysisPipeline(tree, scope, translator)
                .run()
                .getTypeConversionReport()
                .orElse(null);
    }

    /**
     * Резолвер импортов этого языка. Правила поиска файла у языков разные (source root в Java,
     * пакеты в Python, каталог текущего файла в C++), поэтому общего резолвера нет.
     *
     * @return {@code null}, если язык резолвинг импортов не поддерживает
     */
    protected ImportResolver getImportResolver() {
        return null;
    }

    /**
     * Правила языка, которыми параметризуются разбор и анализ. Обоснование каждого умолчания —
     * в {@link LanguageBehavior#defaults()}; язык заменяет только то, в чём от умолчания
     * отходит.
     * <p>
     * Здесь парсер — источник истины: именно он знает свой язык, а
     * {@link TranslatorComponent#languageBehavior()} у остальных компонентов лишь пересылает
     * вопрос транслятору.
     * <p>
     * Метод вызывается во время {@code super()} этого класса (см.
     * {@link TranslatorComponent#languageBehavior()}), поэтому переопределение не имеет права
     * читать поля своего экземпляра. Держите ответ в {@code private static final} поле.
     */
    @Override
    protected LanguageBehavior languageBehavior() {
        return LanguageBehavior.defaults();
    }

    public Optional<TypeConversionReport> getTypeConversionReport() {
        return Optional.ofNullable(typeConversionReport);
    }

    public String getCode() {
        return _code;
    }

    public void resetParserState() {
        _code = "";
        _byteValueTags.clear();
        _tsTreeCache = null;
        typeConversionReport = null;
        comments.reset();
        rollbackContext();
    }

    public void setCode(String code) {
        resetParserState();
        _code = code;
    }

    public TSTree getTSTree() {
        if (_tsTreeCache == null) {
            _tsTreeCache = _tsParser.parseString(null, _code);
        }
        return _tsTreeCache;
    }

    public TSNode getRootNode() {
        return getTSTree().getRootNode();
    }

    public abstract MeaningTree getMeaningTree(String code);

    public abstract MeaningTree getMeaningTree(TSNode node, String code);

    protected synchronized MeaningTree getMeaningTree(String code, Map<int[], Object> values) {
        _byteValueTags = values;
        return getMeaningTree(code);
    }

    protected void matchParserNodes(TSNode originNode, Node createdNode) {
        int start = originNode.getStartByte();
        int end = originNode.getEndByte();
        List<int[]> toDelete = new ArrayList<>();
        for (int[] indexes : _byteValueTags.keySet()) {
            if (indexes[0] >= start && indexes[1] <= end) {
                createdNode.setAssignedValueTag(_byteValueTags.get(indexes));
                toDelete.add(indexes);
            }
        }
        for (int[] indexes : toDelete) {
            _byteValueTags.remove(indexes);
        }
        if (getConfigParameter("bytePositionAnnotations").asBoolean()) {
            createdNode.setLabel(new Label(Label.BYTEPOS_ANNOTATED, new int[] {
                    start,
                    end - start}));
        }
    }

    protected List<String> lookupErrors(TSNode node) {
        ArrayList<String> result = new ArrayList<>();
        _lookupErrors(node, result);
        return result;
    }

    public String getCodePiece(TSNode node) {
        return TreeSitterUtils.getCodePiece(_code, node);
    }

    /**
     * Сохранять ли комментарий, который не разобрал ни один обработчик языка (внутри заголовка,
     * выражения), — см. {@link CommentAttacher}. Язык отказывается от комментариев там, где их
     * место не переносится в дерево.
     */
    protected boolean keepsUnparsedComment(TSNode comment) {
        return true;
    }

    private void _lookupErrors(TSNode node, List<String> list) {
        if (node.isNull()) {
            return;
        }
        if (node.isError()) {
            list.add(getCodePiece(node));
            return;
        }
        for (int i = 0; i < node.getChildCount(); i++) {
            _lookupErrors(node.getChild(i), list);
        }
    }

    /**
     * Разбирает корень фрагмента: сначала фаза {@link HookPhase#BEFORE_TREE_PARSE}, затем сам
     * разбор. Все точки входа языка ({@code getMeaningTree}) разбирают корень только через этот
     * метод, иначе на части входов предварительные обходы не выполнятся.
     */
    protected final Node parseRoot(TSNode root) {
        if (root.isNull()) {
            return null;
        }
        return parseTSNode(hooks.run(HookPhase.BEFORE_TREE_PARSE, root, root));
    }

    /**
     * Единственная точка диспетчеризации разбора — через неё проходит каждый узел tree-sitter.
     * Поэтому именно здесь ведётся стек кадров ({@link TranslatorContext#callFrames()}):
     * {@code try/finally} гарантирует, что контекст не протечёт при исключении.
     * <p>
     * Тип узла известен <b>до</b> вызова handler'а — он объявлен при регистрации; сам
     * построенный узел появляется в кадре перед снятием, поэтому его видят хуки
     * {@link HookPhase#AFTER_NODE_PARSE}, но не дети (на спуске узла ещё не существует).
     */
    protected final Node parseTSNode(TSNode node) {
        if (node.isNull()) {
            return null;
        }
        HandlerEntry entry = tsNodeHandlers.get(node.getType());
        if (entry == null) {
            throw new UnsupportedParsingException(String.format("Can't parse %s", node.getType()));
        }
        return parseTSNode(node, entry.produces(), entry.handler());
    }

    /**
     * Разбирает узел обработчиком, выбранным с учётом контекста языка, сохраняя общий
     * жизненный цикл разбора: кадр исходника, хуки и сопоставление байтовых диапазонов.
     */
    protected final Node parseTSNode(TSNode node, Class<? extends Node> produces,
                                     Function<TSNode, Node> handler) {
        if (node.isNull()) {
            return null;
        }
        ctx.enterSource(node, produces);
        try {
            Node parsed = handler.apply(node);
            if (parsed == null) {
                // Сохраняем прежнее поведение: handler, вернувший null, означает «не разобрал»
                throw new UnsupportedParsingException(String.format("Can't parse %s", node.getType()));
            }
            Node createdNode = hooks.run(HookPhase.AFTER_NODE_PARSE, parsed, parsed, node);
            ctx.completeFrame(createdNode);
            matchParserNodes(node, createdNode);
            return createdNode;
        } finally {
            ctx.leaveFrame();
        }
    }

    /**
     * @param produces тип узла, который строит handler. Объявляется обязательно: на нём
     *                 построен контекст разбора (см. {@link HandlerEntry}).
     */
    protected final void registerTSNodeHandler(String tsNodeType, Class<? extends Node> produces,
                                               Function<TSNode, Node> handler) {
        Objects.requireNonNull(tsNodeType, "tsNodeType must not be null");
        tsNodeHandlers.put(tsNodeType, new HandlerEntry(produces, handler));
    }

    protected final void registerTSNodeHandler(Collection<String> tsNodeTypes, Class<? extends Node> produces,
                                               Function<TSNode, Node> handler) {
        Objects.requireNonNull(tsNodeTypes, "tsNodeTypes must not be null");
        for (String tsNodeType : tsNodeTypes) {
            registerTSNodeHandler(tsNodeType, produces, handler);
        }
    }

    protected final Optional<HandlerEntry> resolveTsNodeHandler(String tsNodeType) {
        return Optional.ofNullable(tsNodeHandlers.get(tsNodeType));
    }

    public final boolean supportsTSNodeType(String tsNodeType) {
        return tsNodeHandlers.containsKey(tsNodeType);
    }

    public final Set<String> getRegisteredTSNodeTypes() {
        return Set.copyOf(tsNodeHandlers.keySet());
    }

    /**
     * Сахар над {@link HookPhase#AFTER_NODE_PARSE} для языковых хуков: доработка узла
     * заданного типа сразу после его построения.
     */
    public final <T extends Node> HookHandle registerPostParsePreparation(Class<T> nodeType, UnaryOperator<T> preparation) {
        Objects.requireNonNull(preparation, "preparation must not be null");
        return hooks.intercept(HookPhase.AFTER_NODE_PARSE, nodeType,
                (node, value, context) -> Objects.requireNonNull(
                        preparation.apply(node),
                        "Post-parse preparation returned null for node type " + nodeType.getName()
                ));
    }

    /**
     * Сахар над {@link HookPhase#AFTER_NODE_PARSE} для наблюдателей: узнать о построенном
     * узле вместе с исходным узлом tree-sitter, ничего не меняя.
     */
    public final <T extends Node> HookHandle registerOnNodeParsedHook(Class<T> nodeType,
                                                                      BiConsumer<TSNode, T> hookAction) {
        Objects.requireNonNull(hookAction, "hookAction must not be null");
        return hooks.observe(HookPhase.AFTER_NODE_PARSE, nodeType,
                (node, value, context) -> context.source(TSNode.class)
                        .ifPresent(tsNode -> hookAction.accept(tsNode, node)));
    }

    /**
     * Сахар над {@link HookPhase#BEFORE_TREE_PARSE} для предварительного обхода: просмотреть
     * дерево tree-sitter всего фрагмента до разбора. Результат обход сохраняет сам, обычно в
     * поле парсера, которое сбрасывается в {@link #resetParserState()}.
     */
    public final HookHandle registerPreParseScan(Consumer<TSNode> scan) {
        Objects.requireNonNull(scan, "scan must not be null");
        return hooks.observe(HookPhase.BEFORE_TREE_PARSE, (root, value, context) -> scan.accept(root));
    }

    /**
     * Постобработка построенного дерева. Проходы анализа зарегистрированы на
     * {@link HookPhase#AFTER_TREE_PARSE}; внешний потребитель может добавить свои туда же.
     */
    public void postProcessTree(MeaningTree meaningTree) {
        hooks.run(HookPhase.AFTER_TREE_PARSE, meaningTree, meaningTree);
    }
}
