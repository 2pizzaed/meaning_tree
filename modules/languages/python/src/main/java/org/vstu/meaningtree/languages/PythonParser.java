package org.vstu.meaningtree.languages;

import org.jetbrains.annotations.Nullable;
import org.treesitter.TSNode;
import org.treesitter.TreeSitterPython;
import org.vstu.meaningtree.MeaningTree;
import org.vstu.meaningtree.exceptions.UnsupportedParsingException;
import org.vstu.meaningtree.iterators.utils.NodeInfo;
import org.vstu.meaningtree.languages.utils.PythonSpecificFeatures;
import org.vstu.meaningtree.nodes.*;
import org.vstu.meaningtree.nodes.declarations.*;
import org.vstu.meaningtree.nodes.declarations.components.DeclarationArgument;
import org.vstu.meaningtree.nodes.declarations.components.PropertyAccessor;
import org.vstu.meaningtree.nodes.declarations.components.VariableDeclarator;
import org.vstu.meaningtree.nodes.definitions.*;
import org.vstu.meaningtree.nodes.definitions.components.DefinitionArgument;
import org.vstu.meaningtree.nodes.enums.AugmentedAssignmentOperator;
import org.vstu.meaningtree.nodes.enums.AccessorKind;
import org.vstu.meaningtree.nodes.enums.CommentStyle;
import org.vstu.meaningtree.nodes.enums.DeclarationModifier;
import org.vstu.meaningtree.nodes.expressions.*;
import org.vstu.meaningtree.nodes.expressions.bitwise.*;
import org.vstu.meaningtree.nodes.expressions.calls.ConstructorCall;
import org.vstu.meaningtree.nodes.expressions.calls.FunctionCall;
import org.vstu.meaningtree.nodes.expressions.calls.MethodCall;
import org.vstu.meaningtree.nodes.expressions.newexpr.ObjectNewExpression;
import org.vstu.meaningtree.nodes.expressions.comparison.*;
import org.vstu.meaningtree.nodes.expressions.comprehensions.Comprehension;
import org.vstu.meaningtree.nodes.expressions.comprehensions.ContainerBasedComprehension;
import org.vstu.meaningtree.nodes.expressions.comprehensions.RangeBasedComprehension;
import org.vstu.meaningtree.nodes.expressions.identifiers.ScopedIdentifier;
import org.vstu.meaningtree.nodes.expressions.identifiers.SelfReference;
import org.vstu.meaningtree.nodes.expressions.identifiers.SimpleIdentifier;
import org.vstu.meaningtree.nodes.expressions.identifiers.SuperClassReference;
import org.vstu.meaningtree.nodes.expressions.literals.*;
import org.vstu.meaningtree.nodes.expressions.logical.NotOp;
import org.vstu.meaningtree.nodes.expressions.logical.ShortCircuitAndOp;
import org.vstu.meaningtree.nodes.expressions.logical.ShortCircuitOrOp;
import org.vstu.meaningtree.nodes.expressions.math.*;
import org.vstu.meaningtree.nodes.expressions.other.*;
import org.vstu.meaningtree.nodes.expressions.unary.UnaryMinusOp;
import org.vstu.meaningtree.nodes.expressions.unary.UnaryPlusOp;
import org.vstu.meaningtree.nodes.io.PrintValues;
import org.vstu.meaningtree.nodes.modules.*;
import org.vstu.meaningtree.nodes.statements.*;
import org.vstu.meaningtree.nodes.statements.assignments.AssignmentStatement;
import org.vstu.meaningtree.nodes.statements.assignments.ChainedAssignmentStatement;
import org.vstu.meaningtree.nodes.statements.assignments.ListUnpackingAssignmentStatement;
import org.vstu.meaningtree.nodes.statements.assignments.MultipleAssignmentStatement;
import org.vstu.meaningtree.nodes.statements.conditions.IfStatement;
import org.vstu.meaningtree.nodes.statements.conditions.SwitchStatement;
import org.vstu.meaningtree.nodes.statements.conditions.components.BasicCaseBlock;
import org.vstu.meaningtree.nodes.statements.conditions.components.CaseBlock;
import org.vstu.meaningtree.nodes.statements.conditions.components.ConditionBranch;
import org.vstu.meaningtree.nodes.statements.conditions.components.DefaultCaseBlock;
import org.vstu.meaningtree.nodes.statements.exceptions.ExceptionCatchStatement;
import org.vstu.meaningtree.nodes.statements.exceptions.RaiseExceptionStatement;
import org.vstu.meaningtree.nodes.statements.exceptions.components.CatchClause;
import org.vstu.meaningtree.nodes.statements.loops.*;
import org.vstu.meaningtree.nodes.statements.loops.control.BreakStatement;
import org.vstu.meaningtree.nodes.statements.loops.control.ContinueStatement;
import org.vstu.meaningtree.nodes.types.*;
import org.vstu.meaningtree.nodes.types.builtin.BooleanType;
import org.vstu.meaningtree.nodes.types.builtin.FloatType;
import org.vstu.meaningtree.nodes.types.builtin.IntType;
import org.vstu.meaningtree.nodes.types.builtin.StringType;
import org.vstu.meaningtree.nodes.types.containers.*;
import org.vstu.meaningtree.nodes.types.user.Class;
import org.vstu.meaningtree.nodes.types.user.Structure;
import org.vstu.meaningtree.utils.analysis.imports.ImportResolver;
import org.vstu.meaningtree.utils.analysis.imports.PythonImportResolver;
import org.vstu.meaningtree.utils.analysis.imports.PythonLibraryImportRegistry;
import org.vstu.meaningtree.utils.analysis.types.PythonTypeConversionSemantics;
import org.vstu.meaningtree.utils.analysis.types.SimpleTypeInferrer;
import org.vstu.meaningtree.utils.modules.ImportPathConverter;
import org.vstu.meaningtree.utils.analysis.types.PythonOverloadSemantics;
import org.vstu.meaningtree.utils.hooks.HookOrder;
import org.vstu.meaningtree.utils.hooks.HookPhase;
import org.vstu.meaningtree.utils.scopes.AssignmentBinding;
import org.vstu.meaningtree.utils.scopes.ScopePolicy;
import org.vstu.meaningtree.utils.scopes.ScopeLookupMode;

import java.lang.reflect.InvocationTargetException;
import java.util.*;
import java.util.stream.Stream;

import static org.vstu.meaningtree.utils.TreeSitterUtils.getNamedChildWithoutExtras;
import static org.vstu.meaningtree.utils.TreeSitterUtils.getNamedChildCountWithoutExtras;

public class PythonParser extends LanguageParser {
    public PythonParser(LanguageTranslator translator) {
        super(translator, new TreeSitterPython());
        configureTsNodeHandlers();
        registerPreParseScan(root ->
                constructibleClasses = PythonClassScanner.constructibleClasses(root, getCode()));
        hooks.intercept(HookPhase.AFTER_TREE_PARSE, HookOrder.EARLY, (tree, value, context) -> {
            PythonMatchBreakLabeler.label(value);
            return value;
        });
    }

    /**
     * Классы фрагмента, вызов которых по простому имени создаёт объект: имя → объявлен ли класс
     * через {@code @dataclass}. Заполняется до разбора ({@link PythonClassScanner}), поэтому не
     * зависит от порядка объявлений; состояние одного разбора.
     */
    private Map<String, Boolean> constructibleClasses = Map.of();

    /**
     * Аннотации присваиваний атрибуту ({@code self.x: int = x}). Дерево их не хранит: узел
     * присваивания без типа. Поле с аннотированным типом объявляет {@link #fromRegularClass},
     * когда объект слева уже распознан как {@code self}. Ключи сравниваются по identity:
     * присваивания с одинаковым текстом — разные места. Состояние одного разбора.
     */
    private final Map<AssignmentStatement, Type> attributeAnnotations = new IdentityHashMap<>();

    @Override
    public void resetParserState() {
        super.resetParserState();
        constructibleClasses = Map.of();
        attributeAnnotations.clear();
    }

    private static final LanguageBehavior BEHAVIOR = LanguageBehavior.defaults()
            .withScopePolicy(ScopePolicy.definitionScoped())
            .withAssignmentBinding(AssignmentBinding.LOCAL)
            .withOverloadSemantics(new PythonOverloadSemantics())
            .withTypeConversionSemantics(new PythonTypeConversionSemantics())
            .withLoopVariableRebound(true);

    /**
     * Python отходит от умолчаний в пяти правилах. Четыре — об одном: чем видимость имён и
     * разрешение вызовов в Python отличаются от C-семейства. Пятое — про цикл: переменная
     * {@code for i in range(n)} привязывается заново на каждой итерации, поэтому
     * {@code i += 1} в теле число итераций не меняет.
     * <p>
     * <b>Границы областей.</b> В Python область видимости открывает только определение: имя,
     * присвоенное внутри {@code if}, {@code for}, {@code while} или {@code try}, остаётся
     * локальным именем функции или модуля и доступно после блока. Разбор следует тому же
     * правилу — тела операторов собираются {@code fromCompoundTSNode(node, false)}.
     * <p>
     * <b>Связывание при присваивании.</b> В Python присваивание объявляет локальное имя:
     * {@code x = 2} внутри функции создаёт переменную функции, а модульную {@code x} затеняет,
     * а не меняет. Писать во внешнее имя можно только объявив его {@code global} или
     * {@code nonlocal} — тогда цель присваивания задаёт привязка в
     * {@link org.vstu.meaningtree.utils.scopes.ScopeTableElement}.
     * <p>
     * <b>Перегрузки.</b> В Python перегрузок нет: второй {@code def} того же имени связывает
     * имя заново, и первое определение становится недостижимым. Поэтому одноимённые
     * определения — затенение, а не группа перегрузок. {@code typing.overload} остаётся вне
     * поддержки: это аннотация для статической проверки, во время исполнения она
     * диспетчеризацию не создаёт.
     * <p>
     * <b>Преобразования типов.</b> Уточняются {@link PythonTypeConversionSemantics}.
     */
    @Override
    protected LanguageBehavior languageBehavior() {
        return BEHAVIOR;
    }

    private void configureTsNodeHandlers() {
        registerTSNodeHandler("ERROR", Node.class, node -> parseTSNode(node.getChild(0)));
        registerTSNodeHandler("module", Node.class, this::createEntryPoint);
        registerTSNodeHandler("block", CompoundStatement.class, node -> fromCompoundTSNode(node, false));
        registerTSNodeHandler("if_statement", IfStatement.class, this::fromIfStatementTSNode);
        registerTSNodeHandler(List.of("expression_statement", "expression_list", "tuple_pattern"), Node.class, this::fromExpressionSequencesTSNode);
        registerTSNodeHandler("parenthesized_expression", ParenthesizedExpression.class, this::fromParenthesizedExpressionTSNode);
        registerTSNodeHandler("binary_operator", BinaryExpression.class, this::fromBinaryExpressionTSNode);
        registerTSNodeHandler("unary_operator", UnaryExpression.class, this::fromUnaryExpressionTSNode);
        registerTSNodeHandler("not_operator", NotOp.class, this::fromNotOperatorTSNode);
        registerTSNodeHandler(List.of("pass_statement", "ellipsis"), EmptyStatement.class, this::fromPassStatementOrEllipsis);
        registerTSNodeHandler("integer", IntegerLiteral.class, this::fromIntegerLiteralTSNode);
        registerTSNodeHandler("float", FloatLiteral.class, this::fromFloatLiteralTSNode);
        registerTSNodeHandler("identifier", Identifier.class, this::fromIdentifier);
        registerTSNodeHandler("keyword_argument", DefinitionArgument.class, this::fromDefinitionArgument);
        registerTSNodeHandler("delete_statement", DeleteStatement.class, node -> new DeleteStatement((Expression) parseTSNode(getNamedChildWithoutExtras(node, 0))));
        registerTSNodeHandler("comparison_operator", Expression.class, this::fromComparisonTSNode);
        registerTSNodeHandler(List.of("list", "set", "tuple"), PlainCollectionLiteral.class, node -> fromList(node, node.getType()));
        registerTSNodeHandler("dictionary", DictionaryLiteral.class, this::fromDictionary);
        registerTSNodeHandler("string", Node.class, this::fromString);
        registerTSNodeHandler("interpolation", Node.class, node -> parseTSNode(getNamedChildWithoutExtras(node, 0)));
        registerTSNodeHandler("slice", Range.class, this::fromSlice);
        registerTSNodeHandler("for_statement", ForLoop.class, this::fromForLoop);
        // Node, а не ClassDefinition: класс, унаследованный от enum.Enum, разбирается в EnumDeclaration
        registerTSNodeHandler("class_definition", Node.class, this::fromClass);
        registerTSNodeHandler("comment", Comment.class, this::fromComment);
        registerTSNodeHandler("boolean_operator", BinaryExpression.class, this::fromBooleanOperatorTSNode);
        registerTSNodeHandler("none", NullLiteral.class, node -> new NullLiteral());
        registerTSNodeHandler("type", Type.class, this::determineType);
        registerTSNodeHandler("list_splat", DefinitionArgument.class, node -> DefinitionArgument.listUnpacking((Expression) parseTSNode(getNamedChildWithoutExtras(node, 0))));
        registerTSNodeHandler("dictionary_splat", DefinitionArgument.class, node -> DefinitionArgument.dictUnpacking((Expression) parseTSNode(getNamedChildWithoutExtras(node, 0))));
        registerTSNodeHandler("true", BoolLiteral.class, node -> new BoolLiteral(true));
        registerTSNodeHandler("false", BoolLiteral.class, node -> new BoolLiteral(false));
        registerTSNodeHandler("call", Expression.class, this::fromFunctionCall);
        registerTSNodeHandler("break_statement", BreakStatement.class, node -> new BreakStatement());
        registerTSNodeHandler("continue_statement", ContinueStatement.class, node -> new ContinueStatement());
        registerTSNodeHandler("subscript", IndexExpression.class, this::fromIndexTSNode);
        registerTSNodeHandler("dotted_name", Identifier.class, this::fromDottedNameTSNode);
        registerTSNodeHandler("aliased_import", Alias.class, node -> new Alias((Identifier) parseTSNode(node.getChildByFieldName("name")), (SimpleIdentifier) parseTSNode(node.getChildByFieldName("alias"))));
        registerTSNodeHandler(List.of("import_statement", "import_from_statement"), Import.class, this::fromImportNodes);
        registerTSNodeHandler("attribute", MemberAccess.class, this::fromAttributeTSNode);
        registerTSNodeHandler("return_statement", ReturnStatement.class, this::fromReturnTSNode);
        registerTSNodeHandler("conditional_expression", TernaryOperator.class, this::fromTernaryOperatorTSNode);
        registerTSNodeHandler("named_expression", AssignmentExpression.class, this::fromAssignmentExpressionTSNode);
        registerTSNodeHandler(List.of("assignment", "augmented_assignment"), Node.class, this::fromAssignmentStatementTSNode);
        registerTSNodeHandler("function_definition", FunctionDefinition.class, this::fromFunctionTSNode);
        registerTSNodeHandler("yield", YieldStatement.class, this::fromYieldTSNode);
        registerTSNodeHandler("decorated_definition", Definition.class, this::detectAnnotated);
        registerTSNodeHandler("while_statement", Loop.class, this::fromWhileLoop);
        registerTSNodeHandler("assert_statement", FunctionCall.class, this::fromAssertTSNode);
        registerTSNodeHandler(List.of("set_comprehension", "dictionary_comprehension", "list_comprehension", "generator_expression"), Comprehension.class, this::fromComprehension);
        registerTSNodeHandler("match_statement", SwitchStatement.class, this::fromMatchStatement);
        registerTSNodeHandler("pattern_list", ExpressionSequence.class, this::fromPatternList);
        registerTSNodeHandler("try_statement", ExceptionCatchStatement.class, this::fromTryStatementTSNode);
        registerTSNodeHandler("with_statement", ResourceContextStatement.class, this::fromWithStatementTSNode);
        registerTSNodeHandler("raise_statement", RaiseExceptionStatement.class, this::fromRaiseStatementTSNode);
        registerTSNodeHandler(List.of("global_statement", "nonlocal_statement"), ScopeDeclarationStatement.class, this::fromScopeDeclarationTSNode);
    }

    @Override
    public synchronized MeaningTree getMeaningTree(String code) {
        setCode(code);
        TSNode rootNode = getRootNode();
        List<String> errors = lookupErrors(rootNode);
        if (!errors.isEmpty() && !getConfigParameter("skipErrors").asBoolean()) {
            throw new UnsupportedParsingException(String.format("Given code has syntax errors: %s", errors));
        }
        return new MeaningTree(parseRoot(rootNode));
    }

    private Node fromPatternList(TSNode node) {
        List<Expression> expressions = new ArrayList<>();
        for (int i = 0; i < getNamedChildCountWithoutExtras(node); i++) {
            expressions.add((Expression) parseTSNode(getNamedChildWithoutExtras(node, i)));
        }
        return new ExpressionSequence(expressions);
    }

    @Override
    public MeaningTree getMeaningTree(TSNode node, String code) {
        setCode(code);
        return new MeaningTree(parseRoot(node));
    }

    private Node fromAssertTSNode(TSNode node) {
        return new FunctionCall(new SimpleIdentifier("assert"), (Expression)
                parseTSNode(getNamedChildWithoutExtras(node, 0)));
    }

    private EmptyStatement fromPassStatementOrEllipsis(TSNode node) {
        return new EmptyStatement();
    }

    private Node fromComprehension(TSNode node) {
        TSNode body = node.getChildByFieldName("body");
        Comprehension.ComprehensionItem item;
        if (body.getType().equals("pair")) {
            item = new KeyValuePair(
                    (Expression) parseTSNode(body.getChildByFieldName("key")),
                    (Expression) parseTSNode(body.getChildByFieldName("value")));
        } else {
            if (node.getType().equals("set_comprehension")) {
                item = new Comprehension.SetItem((Expression) parseTSNode(body));
            } else {
                item = new Comprehension.ListItem((Expression) parseTSNode(body));
            }
        }
        body = body.getNextNamedSibling();
        Expression condition = null;
        TSNode for_clause = null;

        while (!body.isNull()) {
            if (body.getType().equals("if_clause")) {
                condition = (Expression) parseTSNode(getNamedChildWithoutExtras(body, 0));
            } else if (body.getType().equals("for_in_clause")) {
                for_clause = body;
            }
            body = body.getNextNamedSibling();
        }

        SimpleIdentifier leftOfForEach = (SimpleIdentifier) parseTSNode(for_clause.getChildByFieldName("left"));
        Expression rightOfForEach = (Expression) parseTSNode(for_clause.getChildByFieldName("right"));
        if (rightOfForEach instanceof FunctionCall call) {
            Range range = rangeFromFunction(call);
            if (range != null) {
                return new RangeBasedComprehension(
                        item,
                        leftOfForEach,
                        range,
                        condition
                );
            }
        }
        return new ContainerBasedComprehension(item, new VariableDeclaration(new UnknownType(), leftOfForEach), rightOfForEach, condition);
    }

    private Node fromMatchStatement(TSNode node) {
        Expression target = (Expression) parseTSNode(node.getChildByFieldName("subject"));
        node = node.getChildByFieldName("body");
        List<CaseBlock> branches = new ArrayList<>();
        DefaultCaseBlock defaultBranch = null;
        for (int i = 0; i < getNamedChildCountWithoutExtras(node); i++) {
            TSNode alternative = getNamedChildWithoutExtras(node, i);
            TSNode pattern = getNamedChildWithoutExtras(alternative, 0);
            if (getNamedChildCountWithoutExtras(pattern) == 0) {
                defaultBranch = new DefaultCaseBlock(
                        (Statement) parseTSNode(alternative.getChildByFieldName("consequence"))
                );
                continue;
            }
            SimpleIdentifier alias = null;
            TSNode asPattern = getNamedChildWithoutExtras(pattern, 0);
            if (asPattern.getType().equals("as_pattern")) {
                pattern = getNamedChildWithoutExtras(asPattern, 0);
                alias = (SimpleIdentifier) parseTSNode(getNamedChildWithoutExtras(asPattern, 1));
            }
            List<Expression> values = fromCasePatternValues(pattern);
            CompoundStatement compoundStatement = (CompoundStatement) parseTSNode(alternative.getChildByFieldName("consequence"));
            if (alias != null) {
                // При нескольких вариантах имя получает совпавшее значение, то есть сам субъект match
                Expression aliasValue = values.size() == 1 ? values.getFirst() : target;
                Type variableType = ctx.inferType(aliasValue);
                compoundStatement.insert(0, new VariableDeclaration(variableType, alias, (Expression) aliasValue.freshClone()));
            }
            branches.add(new BasicCaseBlock(values, compoundStatement));
        }
        return new SwitchStatement(target, branches, defaultBranch);
    }

    /**
     * Значения образца {@code case}: одно или варианты {@code union_pattern} ({@code case 2 | 3:}).
     * Отрицательное число в образце — не {@code unary_operator}: минус лежит отдельным безымянным
     * ребёнком перед числом, поэтому дети перебираются вместе с безымянными.
     */
    private List<Expression> fromCasePatternValues(TSNode casePattern) {
        TSNode container = getNamedChildWithoutExtras(casePattern, 0);
        if (!container.getType().equals("union_pattern")) {
            container = casePattern;
        }
        List<Expression> values = new ArrayList<>();
        boolean negative = false;
        for (int i = 0; i < container.getChildCount(); i++) {
            TSNode child = container.getChild(i);
            if (child.isExtra()) {
                continue;
            }
            if (!child.isNamed()) {
                negative = child.getType().equals("-");
                continue;
            }
            Expression value = (Expression) parseTSNode(child);
            values.add(negative ? new UnaryMinusOp(value) : value);
            negative = false;
        }
        return values;
    }

    private Node detectAnnotated(TSNode node) {
        TSNode definition = node.getChildByFieldName("definition");
        if (definition.getType().equals("class_definition")) {
            return fromClass(definition, fromDecorators(node));
        } else {
            return fromFunctionTSNode(node);
        }
    }

    private List<Annotation> fromDecorators(TSNode decoratedDefinition) {
        List<Annotation> annotations = new ArrayList<>();
        for (int i = 0; i < getNamedChildCountWithoutExtras(decoratedDefinition); i++) {
            TSNode child = getNamedChildWithoutExtras(decoratedDefinition, i);
            if (child.getType().equals("decorator")) {
                annotations.add(fromDecorator(child));
            }
        }
        return annotations;
    }

    private static boolean isDataclassAnnotation(Annotation annotation) {
        if (!annotation.hasName()) {
            return false;
        }
        String name = annotation.getName().internalRepresentation();
        return name.equals("dataclass") || name.equals("dataclasses.dataclass");
    }

    private DefinitionArgument fromDefinitionArgument(TSNode node) {
        SimpleIdentifier ident = (SimpleIdentifier) parseTSNode(node.getChildByFieldName("name"));
        Expression expr = (Expression) parseTSNode(node.getChildByFieldName("value"));
        return new DefinitionArgument(ident, expr);
    }

    private Node fromImportNodes(TSNode node) {
        if (node.getType().equals("import_statement")) {
            List<Identifier> scopes = new ArrayList<>();

            TSNode currentChild = node.getChildByFieldName("name");
            while (currentChild != null && !currentChild.isNull()) {
                scopes.add((Identifier) parseTSNode(currentChild));
                currentChild = currentChild.getNextNamedSibling();
            }
            if (scopes.size() == 1) {
                return tagIfLibraryImport(new ImportModule(scopes.getFirst()), scopes);
            } else {
                return tagIfLibraryImport(new ImportModules(scopes), scopes);
            }
        } else if (node.getType().equals("import_from_statement")) {
            Identifier scope = (Identifier) parseTSNode(node.getChildByFieldName("module_name"));
            if (getNamedChildWithoutExtras(node, 1).getType().equals("wildcard_import")) {
                return tagIfLibraryImport(new ImportAllFromModule(scope), List.of(scope));
            }
            List<Identifier> members = new ArrayList<>();
            TSNode currentChild = node.getChildByFieldName("name");
            while (currentChild != null && !currentChild.isNull()) {
                members.add((Identifier) parseTSNode(currentChild));
                currentChild = currentChild.getNextNamedSibling();
            }
            return tagIfLibraryImport(new ImportMembersFromModule(scope, members), List.of(scope));
        } else {
            return parseTSNode(node);
        }
    }

    /**
     * Отмечает библиотечный импорт сразу при разборе, а не только после
     * {@link ImportResolver#resolve}: тот требует контекст проекта
     * ({@code LanguageTranslator.withSourceContext}), которого при переводе одиночного файла
     * обычно нет, — а без него другой язык не отличит {@code os}/{@code java.util.ArrayList} от
     * локального файла проекта и печатает вместо заголовка/импорта мусорный путь.
     * Принадлежность стандартной библиотеке видна по одному имени пакета, без обращения к
     * файловой системе, поэтому её можно проставить сразу; полноценный резолвинг проекта, если
     * он всё же запустится, эту метку просто перезапишет.
     */
    private <T extends Import> T tagIfLibraryImport(T importNode, List<Identifier> scopes) {
        if (scopes.isEmpty()) {
            return importNode;
        }
        long libraryCount = scopes.stream()
                .filter(scope -> PythonLibraryImportRegistry.isLibraryModule(ImportPathConverter.dottedName(scope)))
                .count();
        if (libraryCount == scopes.size()) {
            importNode.setResolverMetadata(ImportResolverMetadata.library());
        } else if (libraryCount > 0 && importNode instanceof ImportModules) {
            // import math, local_module: одна строка, два независимых импорта с разной судьбой.
            // Метка на весь узел здесь была бы неверна для одной из половин.
            importNode.setResolverMetadata(ImportResolverMetadata.mixed());
        }
        return importNode;
    }

    private Range rangeFromFunction(FunctionCall call) {
        if (call.hasFunctionName()
                && PythonSpecificFeatures.getFunctionName(call).equals(new SimpleIdentifier("range"))
                && !call.getArguments().isEmpty()
                && call.getArguments().size() <= 3) {
            Expression start = null, stop, step = null;
            List<Expression> exprs = call.getArguments();
            switch (exprs.size()) {
                case 1 -> {
                    start = new IntegerLiteral("0", false, false);
                    stop = exprs.get(0);
                }
                case 2 -> {
                    start = exprs.get(0);
                    stop = exprs.get(1);
                }
                default -> {
                    start = exprs.get(0);
                    stop = exprs.get(1);
                    step = exprs.get(2);
                }
            }
            Range.Direction rangeType = Range.Direction.UP;
            if (step instanceof IntegerLiteral intLit) {
                rangeType = intLit.getLongValue() < 0 ? Range.Direction.DOWN : Range.Direction.UP;
            } else if (step != null) {
                rangeType = Range.Direction.UNKNOWN;
            }
            return new Range(start, stop, step, false, true, rangeType);
        }
        return null;
    }

    private Node fromFunctionCall(TSNode node) {
        TSNode tsNode = node.getChildByFieldName("function");
        Expression name = (Expression) parseTSNode(tsNode);

        List<Expression> exprs = new ArrayList<>();
        TSNode arguments = node.getChildByFieldName("arguments");
        if (arguments.getType().equals("generator_expression")) {
            exprs.add((Expression) parseTSNode(arguments));
        } else {
            for (int i = 0; i < getNamedChildCountWithoutExtras(arguments); i++) {
                String tsNodeChildType = getNamedChildWithoutExtras(arguments, i).getType();
                if (tsNodeChildType.equals("(") || tsNodeChildType.equals(")") || tsNodeChildType.equals(",")) {
                    continue;
                }
                Expression expr = (Expression) parseTSNode(getNamedChildWithoutExtras(arguments, i));
                exprs.add(expr);
            }
        }

        // super() без аргументов — ссылка на предка, тот же узел, что Java super: иначе
        // super().f() и super.f() — разные деревья, и перевод между языками их портит.
        // Форма super(B, self) остаётся вызовом.
        if (getCodePiece(tsNode).equals("super") && exprs.isEmpty()) {
            return new SuperClassReference();
        }

        if (getCodePiece(tsNode).equals("print")) {
            return new PrintValues.PrintValuesBuilder()
                    .endWithNewline()
                    .separateBySpace()
                    .setValues(exprs)
                    .build();
        }

        if (getCodePiece(tsNode).equals("isinstance") && exprs.size() == 2) {
            Type type = determineType(getNamedChildWithoutExtras(arguments, 1));
            return new InstanceOfOp(exprs.getFirst(), type);
        } else if (getCodePiece(tsNode).equals("matmul") && exprs.size() == 2) {
            return new MatMulOp(exprs.getFirst(), exprs.get(1));
        }

        // Проверка, что вызов - приведение типа
        Optional<Type> assumedType = Optional.ofNullable(determineType(tsNode));
        if (assumedType.isEmpty() && name instanceof Identifier i) assumedType = ctx.lookupRegisteredType(i);

        // object(x) — не приведение: object() аргументов не принимает
        if (assumedType.isPresent() && !(assumedType.get() instanceof UnknownType
                || assumedType.get() instanceof UserType
                || assumedType.get() instanceof ObjectType) && exprs.size() == 1) {
            return new CastTypeExpression(assumedType.get(), exprs.getFirst());
        }

        // Вызов класса — создание объекта. Вызов в декораторе остаётся вызовом: из него строится аннотация
        if (name instanceof SimpleIdentifier className && !node.getParent().getType().equals("decorator")) {
            Boolean dataclass = constructibleClasses.get(className.getName());
            if (dataclass != null) {
                return new ObjectNewExpression(dataclass ? new Structure(className) : new Class(className), exprs);
            }
        }

        if (name instanceof ScopedIdentifier scoped && scoped.getScopeResolution().size() > 1) {
            List<SimpleIdentifier> object = scoped.getScopeResolution()
                    .subList(0, scoped.getScopeResolution().size() - 1);
            return new MethodCall(object.size() == 1 ? object.getFirst() : new ScopedIdentifier(object)
                    , scoped.getScopeResolution().getLast(), exprs);
        }
        if (name instanceof MemberAccess memberAccess) {
            if (memberAccess.getExpression() instanceof SuperClassReference
                    && memberAccess.getMember().equalsIdentifier("__init__")) {
                return new ConstructorCall(new UnknownType(), true, exprs);
            }
            return new MethodCall(memberAccess.getExpression(), memberAccess.getMember(), exprs);
        }
        return new FunctionCall(name, exprs);
    }

    private Annotation fromDecorator(TSNode node) {
        TSNode child = getNamedChildWithoutExtras(node, 0);
        if (child.getType().equals("call")) {
            Node unknownCall = fromFunctionCall(child);
            if (unknownCall instanceof FunctionCall call) {
                return new Annotation(PythonSpecificFeatures.getFunctionName(call), call.getArguments().toArray(new Expression[0]));
            } else {
                throw new RuntimeException("Decorator call conflicting with operation node");
            }
        } else {
            Node ident = parseTSNode(getNamedChildWithoutExtras(node, 0));
            if (ident instanceof MemberAccess memAccess) {
                ident = memAccess.toScopedIdentifier();
            }
            return new Annotation((Identifier) ident);
        }
    }

    private Node fromFunctionTSNode(TSNode node) {
        List<Annotation> anno = new ArrayList<>();
        boolean isStatic = false;
        if (node.getType().equals("decorated_definition")) {
            TSNode decorator = getNamedChildWithoutExtras(node, 0);
            anno.add(fromDecorator(decorator));
            while (decorator.getNextNamedSibling().getType().equals("decorator")) {
                decorator = decorator.getNextNamedSibling();
                anno.add(fromDecorator(decorator));
            }
            node = node.getChildByFieldName("definition");
        }
        for (Annotation an : anno) {
            if (an.getName().equalsIdentifier("staticmethod")) {
                isStatic = true;
            }
        }
        anno = anno.stream().filter(an -> !an.getName().equalsIdentifier("staticmethod")).toList();
        SimpleIdentifier name = new SimpleIdentifier(getCodePiece(node.getChildByFieldName("name")));
        List<DeclarationArgument> arguments = new ArrayList<>();
        for (int i = 0; i < getNamedChildCountWithoutExtras(node.getChildByFieldName("parameters")); i++) {
            arguments.add(fromDeclarationArgument(getNamedChildWithoutExtras(node.getChildByFieldName("parameters"), i)));
        }
        Type returnType = determineType(node.getChildByFieldName("return_type"));

        CompoundStatement body = fromCompoundTSNode(node.getChildByFieldName("body"), true);

        assert body != null;
        boolean isGenerator = YieldStatement.isYieldedBy(body);
        if (isGenerator) {
            returnType = generatorElementType(returnType);
        }
        var decl = new FunctionDeclaration(name, returnType, anno, arguments.toArray(new DeclarationArgument[0]));
        if (isStatic) decl.addModifiers(DeclarationModifier.STATIC);
        return isGenerator ? new GeneratorDefinition(decl, body) : new FunctionDefinition(decl, body);
    }

    /**
     * Разбор {@code yield}, {@code yield e} и {@code yield from e}.
     * <p>
     * {@code yield} в позиции выражения ({@code x = yield v}) отвергается: за ним стоит
     * двусторонний протокол {@code send}, которого в модели нет, и молчаливая потеря значения
     * дала бы неверный перевод.
     */
    private Node fromYieldTSNode(TSNode node) {
        if (!node.getParent().getType().equals("expression_statement")) {
            throw new UnsupportedParsingException(
                    "yield in expression position is not supported: it belongs to the two-way "
                            + "generator protocol (send/throw), which has no representation in the model");
        }
        boolean delegated = false;
        for (int i = 0; i < node.getChildCount(); i++) {
            if (node.getChild(i).getType().equals("from")) {
                delegated = true;
                break;
            }
        }
        Expression value = getNamedChildCountWithoutExtras(node) > 0
                ? (Expression) parseTSNode(getNamedChildWithoutExtras(node, 0))
                : null;
        return new YieldStatement(value, delegated);
    }

    /**
     * Тип элемента, выдаваемого генератором, из аннотации возвращаемого типа:
     * {@code Iterator[T]}, {@code Iterable[T]} и {@code Generator[T, ...]} дают {@code T}.
     * Узел генератора хранит тип элемента, а не тип самого генератора.
     */
    private static Type generatorElementType(Type declared) {
        if (declared instanceof GenericUserType generic
                && GENERATOR_RETURN_TYPE_NAMES.contains(generic.getName().getName())
                && generic.getTypeParameters().length > 0) {
            return (Type) generic.getTypeParameters()[0].freshClone();
        }
        return declared;
    }

    private static final Set<String> GENERATOR_RETURN_TYPE_NAMES =
            Set.of("Iterator", "Iterable", "Generator");

    private DeclarationArgument fromDeclarationArgument(TSNode namedChild) {
        Type type = new UnknownType();
        Expression initial = null;
        boolean isListUnpacking = false;
        boolean isDictUnpacking = false;
        if (namedChild.getType().equals("typed_parameter")) {
            type = determineType(namedChild.getChildByFieldName("type"));
            namedChild = getNamedChildWithoutExtras(namedChild, 0);
        } else if (namedChild.getType().equals("typed_default_parameter")) {
            type = determineType(namedChild.getChildByFieldName("type"));
            initial = (Expression) parseTSNode(namedChild.getChildByFieldName("value"));
            namedChild = getNamedChildWithoutExtras(namedChild, 0);
        }

        if (namedChild.getType().equals("default_parameter")) {
            initial = (Expression) parseTSNode(namedChild.getChildByFieldName("value"));
            namedChild = getNamedChildWithoutExtras(namedChild, 0);
        } else if (namedChild.getType().equals("list_splat_pattern")) {
            isListUnpacking = true;
            namedChild = getNamedChildWithoutExtras(namedChild, 0);
        } else if (namedChild.getType().equals("dictionary_splat_pattern")) {
            isDictUnpacking = true;
            namedChild = getNamedChildWithoutExtras(namedChild, 0);
        }

        SimpleIdentifier identifier = (SimpleIdentifier) parseTSNode(namedChild);
        if (isDictUnpacking) {
            return DeclarationArgument.dictUnpacking(type, identifier);
        } else if (isListUnpacking) {
            return DeclarationArgument.listUnpacking(type, identifier);
        }
        return new DeclarationArgument(type, identifier, initial);
    }

    private Node fromClass(TSNode node) {
        return fromClass(node, List.of());
    }

    private Node fromClass(TSNode node, List<Annotation> decorators) {
        if (isEnumClass(node)) {
            return fromEnumClass(node, decorators);
        }
        return fromRegularClass(node, decorators);
    }

    /**
     * Наследование от {@code enum.Enum} — это не обычный базовый класс, а объявление
     * перечисления, поэтому такой класс разбирается в {@link EnumDeclaration}.
     */
    private boolean isEnumClass(TSNode node) {
        return PythonClassScanner.isEnumClass(node, getCode());
    }

    /**
     * Тело перечисления читается прямо из дерева tree-sitter, а не через
     * {@code fromCompoundTSNode}: константы — это не поля класса и не переменные, регистрировать
     * их в области видимости как переменные не нужно.
     */
    private EnumDeclaration fromEnumClass(TSNode node, List<Annotation> decorators) {
        SimpleIdentifier enumName = (SimpleIdentifier) parseTSNode(node.getChildByFieldName("name"));
        TSNode body = node.getChildByFieldName("body");

        List<EnumConstantDeclaration> constants = new ArrayList<>();
        for (int i = 0; i < getNamedChildCountWithoutExtras(body); i++) {
            TSNode child = getNamedChildWithoutExtras(body, i);
            if (child.getType().equals("pass_statement")) {
                continue;
            }
            constants.add((EnumConstantDeclaration) parseTSNode(child,
                    EnumConstantDeclaration.class, this::fromEnumConstant));
        }

        EnumDeclaration declaration = new EnumDeclaration(List.of(), enumName, constants, true);
        declaration.setAnnotations(decorators);
        return declaration;
    }

    private EnumConstantDeclaration fromEnumConstant(TSNode node) {
        TSNode assignment = node.getType().equals("expression_statement") && getNamedChildCountWithoutExtras(node) == 1
                ? getNamedChildWithoutExtras(node, 0)
                : node;
        if (!assignment.getType().equals("assignment")) {
            throw new UnsupportedParsingException("Python enum member is not supported: " + node.getType());
        }
        TSNode left = assignment.getChildByFieldName("left");
        if (!left.getType().equals("identifier")) {
            throw new UnsupportedParsingException("Unsupported Python enum constant: " + getCodePiece(left));
        }
        TSNode value = assignment.getChildByFieldName("right");
        return new EnumConstantDeclaration(
                (Identifier) parseTSNode(left),
                isAutoValue(value) ? null : (Expression) parseTSNode(value));
    }

    /**
     * {@code auto()} назначает значение автоматически, то есть явного значения у константы нет.
     */
    private boolean isAutoValue(TSNode value) {
        if (value.isNull() || !value.getType().equals("call")) {
            return false;
        }
        if (getNamedChildCountWithoutExtras(value.getChildByFieldName("arguments")) != 0) {
            return false;
        }
        String function = getCodePiece(value.getChildByFieldName("function"));
        return function.equals("auto") || function.equals("enum.auto");
    }

    /**
     * Строит имя объявляемого класса с учётом вложенности: если {@code declNode} лежит внутри тела
     * другого {@code class_definition}, возвращает {@link ScopedIdentifier} со всей цепочкой внешних
     * имён (снаружи внутрь) плюс собственное имя; иначе — {@code bareName} без изменений. Цепочка
     * вычисляется на месте, по дереву tree-sitter ({@code declNode.getParent()}), а не хранится в
     * отдельном состоянии парсера.
     * <p>
     * Подъём останавливается на теле функции ({@code function_definition}, {@code lambda}): класс,
     * объявленный внутри функции или метода, — не член внешнего класса, и квалифицировать его
     * именем этого класса нельзя.
     */
    private Identifier qualifiedClassName(TSNode declNode, Identifier bareName) {
        List<SimpleIdentifier> chain = new ArrayList<>();
        TSNode ancestor = declNode.getParent();
        while (!ancestor.isNull()) {
            String type = ancestor.getType();
            if (type.equals("function_definition") || type.equals("lambda")) {
                break;
            }
            if (ancestor.getType().equals("class_definition")) {
                chain.addFirst((SimpleIdentifier) parseTSNode(ancestor.getChildByFieldName("name")));
            }
            ancestor = ancestor.getParent();
        }
        if (chain.isEmpty()) {
            return (Identifier) bareName.freshClone();
        }
        chain.add((SimpleIdentifier) bareName.freshClone());
        return new ScopedIdentifier(chain);
    }

    /**
     * Резолвит ссылку на суперкласс: если это простое имя уже объявленного и видимого класса
     * (в т.ч. в объемлющем классе), переиспользует его собственный {@link UserType} — иначе прежнее
     * поведение (голый {@code Class(SimpleIdentifier)}). Точечные ссылки (`zoo.Animal`) не
     * являются {@code SimpleIdentifier} и сюда не попадают — это отдельный, уже существующий
     * случай, не входящий в эту правку.
     */
    private Type resolveSuperclassType(TSNode superclassNode) {
        Node parsed = parseTSNode(superclassNode);
        if (parsed instanceof SimpleIdentifier name) {
            var declaration = ctx.getScopeTable()
                    .findDeclaration(name, ClassDeclaration.class, ScopeLookupMode.VISIBLE);
            if (declaration.isPresent()) {
                return (UserType) ((ClassDeclaration) declaration.get()).getTypeNode().freshClone();
            }
            return new Class(name);
        }
        return new Class((SimpleIdentifier) parsed);
    }

    private ClassDefinition fromRegularClass(TSNode node, List<Annotation> decorators) {
        boolean isDataclass = decorators.stream().anyMatch(PythonParser::isDataclassAnnotation);
        TSNode superclasses = node.getChildByFieldName("superclasses");
        Type[] supertypes = new Type[0];
        if (!superclasses.isNull()) {
            supertypes = new Type[getNamedChildCountWithoutExtras(superclasses)];
            for (int i = 0; i < supertypes.length; i++) {
                supertypes[i] = resolveSuperclassType(getNamedChildWithoutExtras(superclasses, i));
            }
        }

        SimpleIdentifier className = (SimpleIdentifier) parseTSNode(node.getChildByFieldName("name"));
        Identifier qualifiedName = qualifiedClassName(node, className);
        ClassDeclaration classDecl = isDataclass
                ? StructureDeclaration.withTypeNode(new ArrayList<>(), className, List.of(), new Structure(qualifiedName), supertypes)
                : ClassDeclaration.withTypeNode(new ArrayList<>(), className, List.of(), new Class(qualifiedName), supertypes);
        UserType type = (UserType) classDecl.getTypeNode().freshClone();

        CompoundStatement body = fromCompoundTSNode(node.getChildByFieldName("body"), true);

        Node[] bodyNodes = body.getNodes();
        Map<SimpleIdentifier, Type> annotatedFields = new LinkedHashMap<>();
        for (int i = 0; i < body.getLength(); i++) {
            Node bodyNode = bodyNodes[i];
            if (bodyNode instanceof VariableDeclaration var) {
                ctx.substituteNode(body, i, var.makeField(List.of(DeclarationModifier.PUBLIC)));
            } else if (bodyNode instanceof FunctionDefinition func) {
                if (func instanceof GeneratorDefinition) {
                    // Генератор-метод не выражается: MethodDefinition наследует тот же
                    // FunctionDefinition, что и GeneratorDefinition, и совместить оба смысла
                    // одним классом при одиночном наследовании нельзя
                    throw new UnsupportedParsingException(
                            "Generator methods are not supported: only module-level generator functions are");
                }
                boolean isStatic = false;
                List<Annotation> anno = new ArrayList<>(func.getDeclaration().getAnnotations());
                for (Annotation annotation : anno) {
                    isStatic = annotation.hasName() && (annotation.getName().toString().equals("staticmethod") || annotation.getName().toString().equals("classmethod"));
                    if (isStatic) {
                        if (!annotation.getName().equalsIdentifier("classmethod")) anno.remove(annotation);
                        func.getDeclaration().setAnnotations(anno);
                        break;
                    }
                }
                List<DeclarationModifier> modifiers = new ArrayList<>(func.getDeclaration().getModifiers());
                if (isStatic && !modifiers.contains(DeclarationModifier.STATIC)) {
                    modifiers.add(DeclarationModifier.STATIC);
                }
                DeclarationModifier visibility = DeclarationModifier.PUBLIC;
                modifiers.add(visibility);
                // Методы Python виртуальны: вызов всегда ищется по классу объекта
                if (!modifiers.contains(DeclarationModifier.STATIC) && !func.getName().toString().equals("__init__")
                        && !func.getName().toString().equals("__del__")) {
                    modifiers.add(DeclarationModifier.VIRTUAL);
                }
                MethodDefinition method = func.makeMethod(type, modifiers);
                MethodDeclaration decl = ((MethodDeclaration) method.getDeclaration());
                if (method.getName().toString().equals("__del__") && decl.getArguments().size() == 1) {
                    method = new ObjectDestructorDefinition(decl.getOwner(), decl.getName(), decl.getAnnotations(), decl.getModifiers(), method.getBody());
                } else if (method.getName().toString().equals("__init__")) {
                    method = new ObjectConstructorDefinition(decl.getOwner(), decl.getName(), decl.getAnnotations(), decl.getModifiers(), decl.getArguments(), method.getBody());
                }
                extractPropertyAccessor(method.getDeclaration());
                if (method instanceof ObjectConstructorDefinition constructor && !classDecl.getParents().isEmpty()) {
                    Node[] constructorBody = constructor.getBody().getNodes();
                    for (int j = 0; j < constructorBody.length; j++) {
                        if (constructorBody[j] instanceof ExpressionStatement statement
                                && statement.getExpression() instanceof ConstructorCall call
                                && call.isBaseClassCall()) {
                            constructor.getBody().substitute(j, new ExpressionStatement(new ConstructorCall(
                                    (Type) classDecl.getParents().getFirst().freshClone(), true, call.getArguments()
                            )));
                        }
                    }
                }
                method = PythonSpecialNodeTransformations.detectInstanceReferences(method);
                collectAnnotatedAttributes(method, annotatedFields);
                ctx.substituteNode(body, i, method);
            } else {
                ctx.substituteNode(body, i, bodyNode);
            }
        }
        declareAnnotatedFields(body, classDecl, annotatedFields);

        return isDataclass
                ? new StructureDefinition(classDecl, body)
                : new ClassDefinition(classDecl, body);
    }

    /** Аннотированные присваивания {@code self.x: T = ...} метода экземпляра: имя поля → T, первая аннотация. */
    private void collectAnnotatedAttributes(MethodDefinition method, Map<SimpleIdentifier, Type> fields) {
        if (method.getDeclaration().getModifiers().contains(DeclarationModifier.STATIC)) {
            return;
        }
        // Обход дерева идёт не в порядке исходника: порядок полей и «первая аннотация» — по id
        List<NodeInfo> annotated = new ArrayList<>();
        for (NodeInfo info : method.getBody()) {
            if (info.node() instanceof AssignmentStatement assignment
                    && attributeAnnotations.containsKey(assignment)) {
                annotated.add(info);
            }
        }
        annotated.sort(Comparator.comparingLong(NodeInfo::id));
        for (NodeInfo info : annotated) {
            AssignmentStatement assignment = (AssignmentStatement) info.node();
            if (assignment.getLValue() instanceof MemberAccess access
                    && access.getExpression() instanceof SelfReference) {
                fields.putIfAbsent(access.getMember(), attributeAnnotations.get(assignment));
            }
        }
    }

    /**
     * Объявляет поля из аннотаций {@code self.x: T} в методах. Поле, объявленное в теле класса,
     * главнее: его тип не заменяется. Поля без аннотации добавляет позже {@code SymbolResolver},
     * а найдя объявленное здесь, только уточняет его неизвестный тип.
     */
    private void declareAnnotatedFields(CompoundStatement body, ClassDeclaration owner,
                                        Map<SimpleIdentifier, Type> fields) {
        int insertion = 0;
        for (Node node : body.getNodes()) {
            if (node instanceof FieldDeclaration field) {
                for (VariableDeclarator declarator : field.getDeclarators()) {
                    fields.remove(declarator.getIdentifier());
                }
            }
        }
        Node[] nodes = body.getNodes();
        while (insertion < nodes.length && nodes[insertion] instanceof FieldDeclaration) {
            insertion++;
        }
        for (Map.Entry<SimpleIdentifier, Type> entry : fields.entrySet()) {
            FieldDeclaration field = new FieldDeclaration(
                    (Type) entry.getValue().freshClone(),
                    List.of(DeclarationModifier.PUBLIC),
                    new VariableDeclarator((SimpleIdentifier) entry.getKey().freshClone())
            );
            field.setParentDeclaration(owner);
            body.insert(insertion++, field);
            body.getScope().ifPresent(scope -> scope.registerVariable(field));
        }
    }

    private void extractPropertyAccessor(MethodDeclaration declaration) {
        List<Annotation> annotations = new ArrayList<>();
        PropertyAccessor accessor = null;
        for (Annotation annotation : declaration.getAnnotations()) {
            AccessorKind kind = null;
            SimpleIdentifier propertyName = null;
            boolean propertyDefinition = false;
            if (annotation.hasName() && annotation.getArguments().length == 0) {
                if (annotation.getName() instanceof SimpleIdentifier name
                        && name.equalsIdentifier("property")) {
                    kind = AccessorKind.GETTER;
                    propertyName = declaration.getName();
                    propertyDefinition = true;
                } else if (annotation.getName() instanceof ScopedIdentifier name
                        && name.getScopeResolution().size() == 2) {
                    kind = switch (name.getScopeResolution().getLast().getName()) {
                        case "getter" -> AccessorKind.GETTER;
                        case "setter" -> AccessorKind.SETTER;
                        case "deleter" -> AccessorKind.DELETER;
                        default -> null;
                    };
                    propertyName = name.getScopeResolution().getFirst();
                }
            }
            if (kind == null) {
                annotations.add(annotation);
            } else {
                if (accessor != null) {
                    throw new UnsupportedParsingException(
                            "Multiple property accessor decorators on one method are not supported");
                }
                accessor = new PropertyAccessor(kind, (SimpleIdentifier) propertyName.freshClone(),
                        propertyDefinition, annotations.size());
            }
        }
        declaration.setAnnotations(annotations);
        declaration.setPropertyAccessor(accessor);
    }

    private Statement fromForLoop(TSNode node) {
        Expression left = (Expression) parseTSNode(node.getChildByFieldName("left"));
        VariableDeclaration decl = null;
        if (left instanceof ExpressionSequence expressionSequence) {
            List<VariableDeclarator> decls = new ArrayList<>();
            for (Expression expression : expressionSequence.getExpressions()) {
                if (expression instanceof SimpleIdentifier identifier) {
                    decls.add(new VariableDeclarator(identifier));
                } else {
                    throw new UnsupportedParsingException("Unsupported Python expression in for-each loop: " + expression);
                }
            }
            decl = new VariableDeclaration(new UnknownType(), decls);
        } else if (left instanceof SimpleIdentifier identifier) {
            decl = new VariableDeclaration(new UnknownType(), identifier);
        } else {
            throw new UnsupportedParsingException("Unsupported identifier in for-each loop: " + left);
        }
        Node right = parseTSNode(node.getChildByFieldName("right"));
        Statement body = (Statement) parseTSNode(node.getChildByFieldName("body"));
        Statement elseBranch = fromLoopElseClause(node);
        Loop loop;
        if (right instanceof FunctionCall call) {
            Range range = rangeFromFunction(call);
            if (range != null && left instanceof SimpleIdentifier simpleLeft) {
                loop = new RangeForLoop(range, simpleLeft, body);
            } else {
                loop = new ForEachLoop(decl, (Expression) right, body);
            }
        } else {
            loop = new ForEachLoop(decl, (Expression) right, body);
        }
        loop.setElseBranch(elseBranch);
        return loop;
    }

    private Loop fromWhileLoop(TSNode node) {
        Expression condition = (Expression) parseTSNode(node.getChildByFieldName("condition"));
        Statement body = (Statement)  parseTSNode(node.getChildByFieldName("body"));
        Statement elseBranch = fromLoopElseClause(node);
        Loop loop;
        if (
                condition instanceof IntegerLiteral integer && integer.getLongValue() != 0
                || condition instanceof BoolLiteral bool && bool.getValue()
                || condition instanceof StringLiteral str && !str.getUnescapedValue().isEmpty()
        ) {
            loop = new InfiniteLoop(body, getLoopType(node));
        } else {
            loop = new WhileLoop(condition, body);
        }
        loop.setElseBranch(elseBranch);
        return loop;
    }

    @Nullable
    private Statement fromLoopElseClause(TSNode node) {
        TSNode altNode = node.getChildByFieldName("alternative");
        if (altNode.isNull() || !altNode.getType().equals("else_clause")) {
            return null;
        }
        return (Statement) parseTSNode(altNode.getChildByFieldName("body"));
    }

    private LoopType getLoopType(TSNode node) {
        return switch (node.getType()) {
            case "enhanced_for_statement", "for_statement" -> LoopType.FOR;
            case "while_statement" -> LoopType.WHILE;
            case "do_statement" -> LoopType.DO_WHILE;
            default -> throw new UnsupportedParsingException(String.format("Can't parse %s this code:\n%s", node.getType(), getCodePiece(node)));
        };
    }

    private IndexExpression fromIndexTSNode(TSNode node) {
        Expression base = (Expression) parseTSNode(node.getChildByFieldName("value"));
        TSNode subscriptNode = node.getChildByFieldName("subscript");
        ArrayList<Expression> subscripts = new ArrayList<>();
        subscripts.add((Expression) parseTSNode(subscriptNode));
        while (!subscriptNode.getNextNamedSibling().isNull()) {
            subscriptNode = subscriptNode.getNextNamedSibling();
            subscripts.add((Expression) parseTSNode(subscriptNode));
        }
        if (subscripts.size() > 1) {
            return new IndexExpression(base, new ExpressionSequence(subscripts));
        } else {
            return new IndexExpression(base, subscripts.getFirst());
        }
    }

    private MemberAccess fromAttributeTSNode(TSNode node) {
        Expression expr = (Expression) parseTSNode(node.getChildByFieldName("object"));
        SimpleIdentifier member = (SimpleIdentifier) parseTSNode(node.getChildByFieldName("attribute"));
        return new MemberAccess(expr, member);
    }

    private DictionaryLiteral fromDictionary(TSNode node) {
        LinkedHashMap<Expression, Expression> dict = new LinkedHashMap<>();
        for (int i = 0; i < getNamedChildCountWithoutExtras(node); i++) {
            Expression key = (Expression) parseTSNode(getNamedChildWithoutExtras(node, i).getChildByFieldName("key"));
            Expression value = (Expression) parseTSNode(getNamedChildWithoutExtras(node, i).getChildByFieldName("value"));
            dict.put(key, value);
        }
        return new DictionaryLiteral(dict);
    }

    private TernaryOperator fromTernaryOperatorTSNode(TSNode node) {
        Expression thenExpr = (Expression) parseTSNode(getNamedChildWithoutExtras(node, 0));
        Expression ifCond = (Expression) parseTSNode(getNamedChildWithoutExtras(node, 1));
        Expression elseExpr = (Expression) parseTSNode(getNamedChildWithoutExtras(node, 2));
        return new TernaryOperator(ifCond, thenExpr, elseExpr);
    }

    private Identifier fromDottedNameTSNode(TSNode node) {
        List<SimpleIdentifier> members = new ArrayList<>();
        for (int i = 0; i < getNamedChildCountWithoutExtras(node); i++) {
            members.add((SimpleIdentifier) parseTSNode(getNamedChildWithoutExtras(node, i)));
        }
        if (members.size() == 1) {
            return members.getFirst();
        }
        return new ScopedIdentifier(members.toArray(new SimpleIdentifier[0]));
    }

    private Range fromSlice(TSNode node) {
        Expression start = null;
        Expression stop = null;
        Expression step = null;

        int stage = 0;
        for (int i = 0; i < node.getChildCount(); i++) {
            if (node.getChild(i).getType().equals(":")) {
                stage += 1;
            } else {
                switch (stage) {
                    case 0:
                        start = (Expression) parseTSNode(node.getChild(i));
                        break;
                    case 1:
                        stop = (Expression) parseTSNode(node.getChild(i));
                        break;
                    case 2:
                        step = (Expression) parseTSNode(node.getChild(i));
                        break;
                }
            }
        }
        return new Range(start, stop, step, false, true, Range.Direction.UNKNOWN);
    }

    private ReturnStatement fromReturnTSNode(TSNode node) {
        if (getNamedChildCountWithoutExtras(node) > 0) {
            return new ReturnStatement((Expression) parseTSNode(getNamedChildWithoutExtras(node, 0)));
        }
        return new ReturnStatement(null);
    }

    private Node createEntryPoint(TSNode node) {
        // detect if __name__ == __main__ construction
        CompoundStatement compound = fromCompoundTSNode(node, false);

        Node entryPointNode = null;
        IfStatement entryPointIf = null;
        for (Node programNode : compound.getNodes()) {
            if (programNode instanceof IfStatement ifStmt) {
                ConditionBranch mainBranch = ifStmt.getBranches().get(0);
                if (mainBranch.getCondition() instanceof EqOp eqOp) {
                    if (eqOp.getLeft() instanceof SimpleIdentifier leftIdentifier
                            && leftIdentifier.getName().equals("__name__")
                            && eqOp.getRight() instanceof StringLiteral rightLiteral
                            && rightLiteral.getUnescapedValue().equals("__main__")) {
                        entryPointNode = mainBranch.getBody();
                        entryPointIf = ifStmt;
                    }
                }
            }
        }
        List<Node> nodes = new ArrayList<>(List.of(compound.getNodes()));
        nodes.remove(entryPointIf); // entry point only as separate node!

        boolean expressionMode = isExpressionMode();

        if (
                (nodes.size() > 1 && expressionMode)
                || (!nodes.isEmpty() && !(nodes.getFirst() instanceof ExpressionStatement) &&
                        !(nodes.getFirst() instanceof  AssignmentStatement) &&
                        !(nodes.getFirst() instanceof Expression) && expressionMode)
        ) {
            throw new UnsupportedParsingException("Cannot parse the code as expression in expression mode");
        }
        if (expressionMode && !nodes.isEmpty()) {
            if (nodes.getFirst() instanceof ExpressionStatement exprStmt) {
                return exprStmt.getExpression();
            }
            return nodes.getFirst();
        }

        FunctionDefinition entryPointFunction = findEntryPointFunction(nodes, entryPointNode);
        if (entryPointFunction != null) {
            entryPointNode = entryPointFunction;
        }

        return new ProgramEntryPoint(nodes, entryPointNode);
    }

    @Nullable
    private FunctionDefinition findEntryPointFunction(List<Node> nodes, @Nullable Node entryPointNode) {
        Node possibleCall;
        if (entryPointNode instanceof CompoundStatement compoundStatement) {
            if (compoundStatement.getLength() != 1) {
                return null;
            }
            possibleCall = compoundStatement.getNodes()[0];
        } else {
            possibleCall = entryPointNode;
        }

        FunctionCall functionCall;
        if (possibleCall instanceof ExpressionStatement expressionStatement
                && expressionStatement.getExpression() instanceof FunctionCall call) {
            functionCall = call;
        } else if (possibleCall instanceof FunctionCall call) {
            functionCall = call;
        } else {
            return null;
        }
        if (!functionCall.getArguments().isEmpty()
                || !(functionCall.getFunction() instanceof SimpleIdentifier identifier)) {
            return null;
        }

        for (Node node : nodes) {
            if (node instanceof FunctionDefinition functionDefinition
                    && functionDefinition.getName().toString().equals(identifier.getName())
                    && functionDefinition.getDeclaration().getArguments().isEmpty()) {
                return functionDefinition;
            }
        }

        return null;
    }

    private Identifier fromIdentifier(TSNode node) {
        return new SimpleIdentifier(getCodePiece(node));
    }

    private Node fromString(TSNode node) {
        // У пустой строки узла содержимого нет: за string_start сразу идёт string_end, и его
        // кавычка оказалась бы значением ("" разбиралось как строка из одной кавычки)
        TSNode contentNode = node.getChild(1);
        String content = contentNode.getType().equals("string_content") ? getCodePiece(contentNode) : "";
        if (getCodePiece(node.getChild(0)).equals("\"\"\"")
                && node.getParent().getType().equals("expression_statement")
                && getNamedChildCountWithoutExtras(node.getParent()) == 1) {
            CommentStyle style = isDocstring(node.getParent()) ? CommentStyle.DOCUMENTATION : CommentStyle.BLOCK;
            return Comment.fromUnescaped(content, style);
        }
        StringLiteral.Type type = StringLiteral.Type.NONE;

        if (Stream.of("fr", "r", "rf")
                .anyMatch((String prefix) -> getCodePiece(node.getChild(0)).startsWith(prefix))) {
            type = StringLiteral.Type.RAW;
        }

        if (Stream.of("fr", "f", "rf")
                .anyMatch((String prefix) -> getCodePiece(node.getChild(0)).startsWith(prefix))) {
            TSNode part = getNamedChildWithoutExtras(node, 1);
            List<Expression> interpolation = new ArrayList<>();

            while (!part.getType().equals("string_end")) {
                if (part.getType().equals("string_content")) {
                    interpolation.add(StringLiteral.fromEscaped(getCodePiece(part), type));
                } else {
                    interpolation.add((Expression) parseTSNode(part));
                }
                part = part.getNextNamedSibling();
            }
            return new InterpolatedStringLiteral(type, interpolation);
        }

        if (type == StringLiteral.Type.RAW) {
            return StringLiteral.fromUnescaped(content, type);
        } else {
            return StringLiteral.fromEscaped(content, type);
        }
    }

    private Comment fromComment(TSNode node) {
        return Comment.fromUnescaped(getCodePiece(node).substring(1), CommentStyle.LINE);
    }

    /**
     * Строка-оператор — docstring, если она первый оператор тела функции или класса.
     * Строку в начале модуля документацией не считаем: аналога в C/C++/Java у неё нет, а
     * фрагмент кода из одной такой строки — просто блочный комментарий.
     */
    private boolean isDocstring(TSNode expressionStatement) {
        TSNode body = expressionStatement.getParent();
        if (body.isNull() || !body.getType().equals("block")) {
            return false;
        }
        String owner = body.getParent().getType();
        if (!owner.equals("function_definition") && !owner.equals("class_definition")) {
            return false;
        }
        return getNamedChildWithoutExtras(body, 0).equals(expressionStatement);
    }

    /** {@code Optional[T]} и {@code T | None}: тот же тип с признаком явного {@code None}. */
    private static Type nullable(Type type) {
        type.setNullable(true);
        return type;
    }

    private Type determineType(TSNode typeNode) {
        if (typeNode.isNull()) {
            return new UnknownType();
        }

        if (getNamedChildCountWithoutExtras(typeNode) == 1 &&
                getNamedChildWithoutExtras(typeNode, 0).getType().equals("string")) {
            var string = this.getCodePiece(getNamedChildWithoutExtras(typeNode, 0));
            string = "x: %s".formatted(string.substring(1, string.length() - 1));
            var node = (ProgramEntryPoint) new PythonTranslator().getMeaningTree(
                    string
            ).getRootNode();
            Type t = ((VariableDeclaration) node.getBody().getFirst()).getType();
            t.setForwardReference(true);
            return t;
        }

        if (getNamedChildCountWithoutExtras(typeNode) == 1 &&
                getNamedChildWithoutExtras(typeNode, 0).getType().equals("union_type")) {
            typeNode = getNamedChildWithoutExtras(typeNode, 0);
            List<TSNode> components = new ArrayList<>();
            components.add(getNamedChildWithoutExtras(getNamedChildWithoutExtras(typeNode, 1), 0));
            var descentNode = getNamedChildWithoutExtras(getNamedChildWithoutExtras(typeNode, 0), 0);
            while (descentNode.getType().equals("union_type")) {
                components.add(getNamedChildWithoutExtras(getNamedChildWithoutExtras(descentNode, 1), 0));
                descentNode = getNamedChildWithoutExtras(getNamedChildWithoutExtras(descentNode, 0), 0);
            }
            components.add(descentNode);
            components = components.reversed();
            boolean hasOptional = components.stream().anyMatch((t) -> t.getType().equals("none"));
            List<Type> types = components.stream().filter(t -> !t.getType().equals("none")).map(this::determineType).toList();
            if (hasOptional && types.size() == 1) {
                return nullable(types.getFirst());
            } else if (hasOptional && types.size() > 1) {
                return nullable(new TypeAlternatives(types));
            } else if (types.size() == 1) {
                return types.getFirst(); // never be possible here
            } else {
                return new TypeAlternatives(types);
            }
        }

        if (getNamedChildCountWithoutExtras(typeNode) == 1 &&
                getNamedChildWithoutExtras(typeNode, 0).getType().equals("binary_operator")
                && getNamedChildWithoutExtras(typeNode, 0).getChildByFieldName("operator").getType().equals("|")) {
            typeNode = getNamedChildWithoutExtras(typeNode, 0);
            List<TSNode> components = new ArrayList<>();
            components.add(typeNode.getChildByFieldName("right"));
            var descentNode = typeNode.getChildByFieldName("left");
            while (descentNode.getType().equals("binary_operator")) {
                components.add(descentNode.getChildByFieldName("right"));
                descentNode = descentNode.getChildByFieldName("left");
            }
            components.add(descentNode);
            components = components.reversed();
            boolean hasOptional = components.stream().anyMatch((t) -> t.getType().equals("none"));
            List<Type> types = components.stream().filter(t -> !t.getType().equals("none")).map(this::determineType).toList();
            if (hasOptional && types.size() == 1) {
                return nullable(types.getFirst());
            } else if (hasOptional && types.size() > 1) {
                return nullable(new TypeAlternatives(types));
            } else if (types.size() == 1) {
                return types.getFirst(); // never be possible here
            } else {
                return new TypeAlternatives(types);
            }
        }
        if (
                (getNamedChildCountWithoutExtras(typeNode) > 0 && getNamedChildWithoutExtras(typeNode, 0).getType().equals("generic_type"))
                || typeNode.getType().equals("generic_type")
        ) {
            TSNode genericTypeNode;
            if (typeNode.getType().equals("generic_type")) {
                genericTypeNode = typeNode;
            } else {
                genericTypeNode = getNamedChildWithoutExtras(typeNode, 0);
            }
            List<Type> genericTypes = new ArrayList<>();
            String typeName = getCodePiece(getNamedChildWithoutExtras(genericTypeNode, 0));
            if (typeName.equals("Literal")) {
                var literals = new ArrayList<Literal>();
                for (int i = 0; i < getNamedChildCountWithoutExtras(getNamedChildWithoutExtras(genericTypeNode, 1)); i++) {
                    literals.add((Literal) parseTSNode(getNamedChildWithoutExtras(getNamedChildWithoutExtras(getNamedChildWithoutExtras(genericTypeNode, 1), i), 0)));
                }
                var types = literals.stream().map(LiteralType::new).toList();
                if (types.size() == 1) {
                    return types.getFirst();
                } else {
                    return new TypeAlternatives(types);
                }
            }
            for (int i = 0; i < getNamedChildCountWithoutExtras(getNamedChildWithoutExtras(genericTypeNode, 1)); i++) {
                genericTypes.add(determineType(getNamedChildWithoutExtras(getNamedChildWithoutExtras(genericTypeNode, 1), i)));
            }
            switch (typeName) {
                case "Optional":
                    return nullable(genericTypes.getFirst());
                case "Union":
                    return new TypeAlternatives(genericTypes);
                case "list", "List":
                    return new ListType(genericTypes.getFirst());
                case "tuple", "Tuple":
                    return new TupleType(genericTypes);
                case "dict", "Mapping":
                    return new OrderedDictionaryType(genericTypes.getFirst(), genericTypes.get(1));
                default:
                    return new GenericUserType(new SimpleIdentifier(typeName), genericTypes.toArray(new Type[0]));
            }
        }
        switch (getCodePiece(typeNode)) {
            case "str":
                // str в Python неизменяем: значение переприсвоить нельзя, переменную — можно
                return new StringType(16, false, true, null);
            case "int":
                return new IntType();
            case "bool":
                return new BooleanType();
            case "float":
                return new FloatType();
            case "object":
                return new ObjectType();
            case "list", "List":
                return new ListType(new UnknownType());
            case "tuple", "Tuple":
                return new UnmodifiableListType(new UnknownType());
            case "dict", "Mapping":
                return new OrderedDictionaryType(new UnknownType(), new UnknownType());
            case "set":
                return new SetType(new UnknownType());
            default:
                TSNode dotted = dottedTypeName(typeNode);
                if (dotted != null) {
                    return new Class(scopedTypeName(dotted));
                }
                return new Class(new SimpleIdentifier(getCodePiece(typeNode)));
        }
    }

    /**
     * Возвращает узел {@code attribute}, если аннотация — точечное имя из одних идентификаторов
     * ({@code Outer.Inner}), иначе {@code null}. Само имя типа может лежать как в обёртке
     * {@code type}, так и напрямую; выражение вида {@code f().attr} именем типа не считается.
     */
    @Nullable
    private TSNode dottedTypeName(TSNode typeNode) {
        TSNode candidate = typeNode;
        if (candidate.getType().equals("type") && getNamedChildCountWithoutExtras(candidate) > 0) {
            candidate = getNamedChildWithoutExtras(candidate, 0);
        }
        return candidate.getType().equals("attribute") && isDottedName(candidate) ? candidate : null;
    }

    private boolean isDottedName(TSNode node) {
        if (node.getType().equals("identifier")) {
            return true;
        }
        return node.getType().equals("attribute")
                && node.getChildByFieldName("attribute").getType().equals("identifier")
                && isDottedName(node.getChildByFieldName("object"));
    }

    /**
     * Разбирает точечное имя типа в цепочку {@link ScopedIdentifier}. Без этого {@code Outer.Inner}
     * становился одним {@link SimpleIdentifier} с точкой внутри имени, и квалификация не доезжала
     * до целевого языка — в C++ её нужно печатать через {@code ::}.
     */
    private ScopedIdentifier scopedTypeName(TSNode node) {
        List<SimpleIdentifier> chain = new ArrayList<>();
        collectDottedName(node, chain);
        return new ScopedIdentifier(chain);
    }

    private void collectDottedName(TSNode node, List<SimpleIdentifier> chain) {
        if (node.getType().equals("attribute")) {
            collectDottedName(node.getChildByFieldName("object"), chain);
            chain.add(new SimpleIdentifier(getCodePiece(node.getChildByFieldName("attribute"))));
        } else {
            chain.add(new SimpleIdentifier(getCodePiece(node)));
        }
    }

    private Node fromAssignmentExpressionTSNode(TSNode node) {
        Expression left = (Expression) parseTSNode(node.getChildByFieldName("name"));
        Expression right = (Expression) parseTSNode(node.getChildByFieldName("value"));

        if (left instanceof SimpleIdentifier variableName && right != null) {
            var scopeTable = ctx.getScopeTable();
            var leftType = scopeTable.getAssignmentTargetType(variableName);
            var rightType = ctx.inferType(right); // already uses scopeTable by default

            if (leftType == null || leftType instanceof UnknownType) {
                scopeTable.changeVariableType(variableName, rightType);
            }
            else {
                scopeTable.changeVariableType(
                        variableName,
                        SimpleTypeInferrer.chooseGeneralType(leftType, rightType)
                );
            }
        }

        return new AssignmentExpression(left, right);
    }

    private Node fromAssignmentStatementTSNode(TSNode node) {
        // У голой аннотации (x: int) правой части нет: поле right — пустой узел
        if (node.getType().equals("assignment")
                && !node.getChildByFieldName("right").isNull()
                && node.getChildByFieldName("right").getType().equals("assignment")) {
            return fromChainedAssignmentStatementTSNode(node);
        }

        TSNode operator = node.getChildByFieldName("left").getNextSibling();
        AugmentedAssignmentOperator augOp;
        switch (getCodePiece(operator)) {
            case "+=":
                augOp = AugmentedAssignmentOperator.ADD;
                break;
            case "-=":
                augOp = AugmentedAssignmentOperator.SUB;
                break;
            case "*=":
                augOp = AugmentedAssignmentOperator.MUL;
                break;
            case "/=":
                augOp = AugmentedAssignmentOperator.DIV;
                break;
            case "//=":
                augOp = AugmentedAssignmentOperator.FLOOR_DIV;
                break;
            case "|=":
                augOp = AugmentedAssignmentOperator.BITWISE_OR;
                break;
            case "&=":
                augOp = AugmentedAssignmentOperator.BITWISE_AND;
                break;
            case ">>=":
                augOp = AugmentedAssignmentOperator.BITWISE_SHIFT_RIGHT;
                break;
            case "<<=":
                augOp = AugmentedAssignmentOperator.BITWISE_SHIFT_LEFT;
                break;
            case "%=":
                augOp = AugmentedAssignmentOperator.MOD;
                break;
            case "**=":
                augOp = AugmentedAssignmentOperator.POW;
                break;
            case "^=":
                augOp = AugmentedAssignmentOperator.BITWISE_XOR;
                break;
            default:
                augOp = AugmentedAssignmentOperator.NONE;
        }

        // Обработка распаковки a, b = ...
        if (node.getChildByFieldName("left").getType().equals("pattern_list")) {
            List<Identifier> idents = new ArrayList<>();
            TSNode left = node.getChildByFieldName("left");
            for (int i = 0; i < getNamedChildCountWithoutExtras(left); i++) {
                idents.add(fromIdentifier(getNamedChildWithoutExtras(left, i)));
            }

            List<Expression> exprs = new ArrayList<>();
            TSNode rightNode = node.getChildByFieldName("right");
            if (rightNode.getType().equals("expression_list")) {
                for (int i = 0; i < getNamedChildCountWithoutExtras(rightNode); i++) {
                    exprs.add((Expression) parseTSNode(getNamedChildWithoutExtras(rightNode, i)));
                }
            } else {
                exprs.add((Expression) parseTSNode(rightNode));
            }
            if (idents.size() != exprs.size() && exprs.size() != 1) {
                throw new UnsupportedParsingException("Invalid using of unpacking construction");
            }

            boolean allNew = augOp == AugmentedAssignmentOperator.NONE
                    && idents.stream().allMatch(id -> declaresNewVariable((SimpleIdentifier) id));

            if (allNew) {
                // Вычисляем общий тип по всем выражениям
                var evaluatedTypes = exprs.stream().map(expr -> ctx.inferType(expr)).toList();
                Type declaredType = node.getChildByFieldName("type") == null || node.getChildByFieldName("type").isNull() ? null :
                        (Type) parseTSNode(node.getChildByFieldName("type"));
                if (declaredType == null) {
                    declaredType = SimpleTypeInferrer.chooseGeneralType(evaluatedTypes);
                }

                if (exprs.size() == 1) {
                    return new ListUnpackingVariableDeclaration(declaredType, exprs.get(0), idents);
                }

                // Регистрируем все переменные и создаём декларатор-ы
                List<VariableDeclarator> decls = new ArrayList<>();
                for (int i = 0; i < idents.size(); i++) {
                    Identifier id = idents.get(i);
                    Expression init = exprs.get(i);
                    ctx.getScopeTable().changeVariableType((SimpleIdentifier) id, declaredType);
                    decls.add(new VariableDeclarator((SimpleIdentifier) id, init));
                }
                return new VariableDeclaration(declaredType, decls);
            }

            // Иначе — обычный multiple assignment
            List<AssignmentStatement> stmts = new ArrayList<>();
            if (exprs.size() == 1) {
                return new ListUnpackingAssignmentStatement(exprs.get(0), idents);
            }
            for (int i = 0; i < idents.size(); i++) {
                stmts.add(new AssignmentStatement(idents.get(i), exprs.get(i), augOp));
            }
            return new MultipleAssignmentStatement(stmts);
        }

        // Обычное присваивание
        Expression leftExpr = (Expression) parseTSNode(node.getChildByFieldName("left"));
        Node rightRaw = parseTSNode(node.getChildByFieldName("right"));
        Expression rightExpr = (rightRaw instanceof AssignmentStatement r)
                ? r.toExpression()
                : (Expression) rightRaw;

        if (leftExpr instanceof SimpleIdentifier variableName
                && rightExpr != null
                && augOp == AugmentedAssignmentOperator.NONE) {
            var scopeTable = ctx.getScopeTable();
            Type leftType = scopeTable.getAssignmentTargetType(variableName);
            boolean rebound = scopeTable.isRebound(variableName);
            Type declaredType = node.getChildByFieldName("type") == null || node.getChildByFieldName("type").isNull() ? new UnknownType() :
                    (Type) parseTSNode(node.getChildByFieldName("type"));
            if (getConfigParameter("ensureFixedListSize").asBoolean()
                    && rightExpr instanceof ArrayLiteral
                    && declaredType instanceof ListType listType) {
                declaredType = fixedSizeArrayType(listType);
            }
            Type rightType = ctx.inferType(rightExpr); // already uses scopeTable by default

            if (declaredType != null && !(declaredType instanceof UnknownType)) {
                scopeTable.changeVariableType(variableName, declaredType);
                if (!rebound) {
                    return new VariableDeclaration(declaredType, variableName, rightExpr);
                }
            } else if (leftType == null && !rebound) {
                scopeTable.changeVariableType(variableName, rightType);
                return new VariableDeclaration(rightType, variableName, rightExpr);
            } else {
                // У привязанного имени типа может ещё не быть: снаружи ему пока не присваивали
                scopeTable.changeVariableType(
                        variableName,
                        leftType == null
                                ? rightType
                                : SimpleTypeInferrer.chooseGeneralType(List.of(leftType, rightType, declaredType))
                );
            }
        } else if (leftExpr instanceof SimpleIdentifier variableName
                && rightExpr == null
                && augOp == AugmentedAssignmentOperator.NONE) {
            var scopeTable = ctx.getScopeTable();
            Type declaredType = node.getChildByFieldName("type") == null || node.getChildByFieldName("type").isNull() ? new UnknownType() :
                    (Type) parseTSNode(node.getChildByFieldName("type"));
            scopeTable.changeVariableType(variableName, declaredType);
            // Значения в исходнике нет: подставленный None был бы неотличим от явного x: int = None
            return new VariableDeclaration(declaredType, variableName);
        }

        AssignmentStatement assignment = new AssignmentStatement(leftExpr, rightExpr, augOp);
        TSNode annotation = node.getChildByFieldName("type");
        if (leftExpr instanceof MemberAccess && annotation != null && !annotation.isNull()
                && augOp == AugmentedAssignmentOperator.NONE
                && parseTSNode(annotation) instanceof Type annotatedType
                && !(annotatedType instanceof UnknownType)) {
            // self.x: int = ... — аннотация объявляет поле; само присваивание типа не хранит,
            // поле с этим типом добавит fromRegularClass, когда станет известно, что слева self
            attributeAnnotations.put(assignment, annotatedType);
        }
        return assignment;
    }

    private ChainedAssignmentStatement fromChainedAssignmentStatementTSNode(TSNode node) {
        List<Expression> targets = new ArrayList<>();
        TSNode current = node;
        while (current.getType().equals("assignment")) {
            targets.add((Expression) parseTSNode(current.getChildByFieldName("left")));
            current = current.getChildByFieldName("right");
        }

        Expression value = (Expression) parseTSNode(current);
        Type valueType = ctx.inferType(value);
        List<VariableDeclaration> declarations = new ArrayList<>();
        for (Expression target : targets) {
            if (target instanceof SimpleIdentifier identifier
                    && declaresNewVariable(identifier)) {
                ctx.getScopeTable().changeVariableType(identifier, valueType);
                declarations.add(new VariableDeclaration(
                        (Type) valueType.freshClone(),
                        (SimpleIdentifier) identifier.freshClone()
                ));
            }
        }

        return new ChainedAssignmentStatement(targets, value, declarations);
    }

    private Node fromList(TSNode node, String type) {
        List<Expression> exprs = new ArrayList<>();
        for (int i = 0; i < getNamedChildCountWithoutExtras(node); i++) {
            Expression expr = (Expression) parseTSNode(getNamedChildWithoutExtras(node, i));
            exprs.add(expr);
        }
        return switch (type) {
            case "list" -> getConfigParameter("ensureFixedListSize").asBoolean()
                    ? new ArrayLiteral(exprs)
                    : new ListLiteral(exprs.toArray(new Expression[0]));
            case "tuple" -> new UnmodifiableListLiteral(exprs.toArray(new Expression[0]));
            case "set" -> new SetLiteral(exprs.toArray(new Expression[0]));
            default -> null;
        };
    }

    /**
     * Maps a Python {@code list[T]} annotation to a fixed-size array type.
     * Nested list annotations become dimensions of one array type, so
     * {@code list[list[int]]} is represented as {@code int[][]}.
     */
    private ArrayType fixedSizeArrayType(ListType listType) {
        Type itemType = listType;
        int dimensions = 0;
        while (itemType instanceof ListType nestedList) {
            dimensions++;
            itemType = nestedList.getItemType();
        }
        return new ArrayType((Type) itemType.freshClone(), dimensions);
    }

    private Node fromTryStatementTSNode(TSNode node) {
        Statement body = (Statement) parseTSNode(node.getChildByFieldName("body"));

        List<CatchClause> catchClauses = new ArrayList<>();
        Statement elseBranch = null;
        Statement finallyBranch = null;
        for (int i = 0; i < getNamedChildCountWithoutExtras(node); i++) {
            TSNode child = getNamedChildWithoutExtras(node, i);
            switch (child.getType()) {
                case "except_clause" -> catchClauses.add(fromExceptClauseTSNode(child));
                case "else_clause" -> elseBranch = (Statement) parseTSNode(child.getChildByFieldName("body"));
                // у finally_clause блок лежит без имени поля, в отличие от else_clause
                case "finally_clause" -> finallyBranch = (Statement) parseTSNode(findNamedChild(child, "block"));
                case "except_group_clause" -> throw new UnsupportedParsingException(
                        "Exception groups (except*) are not supported");
                default -> { }
            }
        }

        return new ExceptionCatchStatement(body, catchClauses, elseBranch, finallyBranch);
    }

    /**
     * {@code global x, y} и {@code nonlocal a}: узел — только запись объявления, а само
     * перенаправление имени вносит {@code ScopeTable.register}, когда узел попадает в тело.
     * Оно не делается здесь, потому что тот же оператор встречается и в дереве, пришедшем не
     * из разбора, и разойтись эти два пути не должны.
     */
    private Node fromScopeDeclarationTSNode(TSNode node) {
        ScopeDeclarationStatement.Kind kind = node.getType().equals("global_statement")
                ? ScopeDeclarationStatement.Kind.GLOBAL
                : ScopeDeclarationStatement.Kind.NONLOCAL;

        List<SimpleIdentifier> names = new ArrayList<>();
        for (int i = 0; i < getNamedChildCountWithoutExtras(node); i++) {
            names.add(fromIdentifier(getNamedChildWithoutExtras(node, i)).getSimpleIdentifierOrThrow());
        }
        return new ScopeDeclarationStatement(kind, names);
    }

    /**
     * Вводит ли присваивание этому имени новую переменную.
     * <p>
     * Имя, объявленное {@code global} или {@code nonlocal}, не вводит её никогда: объявление
     * говорит, что переменная уже есть снаружи, — даже когда там ей ещё не присваивали и типа
     * у неё пока нет. Иначе вывод на язык с явными объявлениями объявил бы локальную и
     * присваивание перестало бы доходить до внешнего имени.
     */
    private boolean declaresNewVariable(SimpleIdentifier name) {
        var scopeTable = ctx.getScopeTable();
        return !scopeTable.isRebound(name) && scopeTable.getAssignmentTargetType(name) == null;
    }

    private Node fromWithStatementTSNode(TSNode node) {
        // async нет ни отдельным типом узла, ни полем — только безымянным первым токеном
        if (node.getChildCount() > 0 && getCodePiece(node.getChild(0)).equals("async")) {
            throw new UnsupportedParsingException("Asynchronous with statement is not supported");
        }

        // Ресурсы разбираются до тела: связанные ими имена тело уже видит
        List<Node> resources = fromWithClauseTSNode(findNamedChild(node, "with_clause"));
        Statement body = (Statement) parseTSNode(node.getChildByFieldName("body"));

        return new ResourceContextStatement(resources, body);
    }

    /**
     * Ресурсы {@code with}. Элемент с {@code as} — это объявление переменной, тип которой
     * известен только из выражения; без {@code as} — само выражение.
     */
    private List<Node> fromWithClauseTSNode(TSNode clause) {
        List<Node> resources = new ArrayList<>();
        for (int i = 0; i < getNamedChildCountWithoutExtras(clause); i++) {
            TSNode value = getNamedChildWithoutExtras(clause, i).getChildByFieldName("value");
            if (!value.getType().equals("as_pattern")) {
                resources.add(parseTSNode(value));
                continue;
            }

            TSNode target = getNamedChildWithoutExtras(value.getChildByFieldName("alias"), 0);
            if (!target.getType().equals("identifier")) {
                // Распаковка `with a() as (x, y)`: у узла есть имя ресурса, но не набор имён,
                // и молчаливая потеря цели дала бы неверный перевод
                throw new UnsupportedParsingException(
                        "Unpacking in a with target is not supported: " + getCodePiece(target));
            }

            VariableDeclaration declaration = new VariableDeclaration(
                    new UnknownType(),
                    (SimpleIdentifier) parseTSNode(target),
                    (Expression) parseTSNode(getNamedChildWithoutExtras(value, 0))
            );
            // Обычный путь наполнения области (BodyConstructor) видит только узлы тела,
            // а ресурс лежит в заголовке конструкции — регистрируем его отдельно
            ctx.getScopeTable().registerVariable(declaration);
            resources.add(declaration);
        }
        return resources;
    }

    private CatchClause fromExceptClauseTSNode(TSNode node) {
        List<Type> exceptionTypes = new ArrayList<>();
        SimpleIdentifier name = null;

        TSNode value = node.getChildByFieldName("value");
        if (!value.isNull()) {
            TSNode typesNode = value;
            if (value.getType().equals("as_pattern")) {
                // `except E as e` — типы лежат первым ребёнком, имя в поле alias,
                // внутри которого настоящий идентификатор
                typesNode = getNamedChildWithoutExtras(value, 0);
                name = (SimpleIdentifier) parseTSNode(getNamedChildWithoutExtras(value.getChildByFieldName("alias"), 0));
            }

            if (typesNode.getType().equals("tuple")) {
                for (int i = 0; i < getNamedChildCountWithoutExtras(typesNode); i++) {
                    exceptionTypes.add(determineType(getNamedChildWithoutExtras(typesNode, i)));
                }
            } else {
                exceptionTypes.add(determineType(typesNode));
            }
        }

        if (name != null) {
            // Тип переменной исключения нужен уже при разборе тела ветви, а узла-объявления
            // у неё нет, поэтому обычный путь через BodyConstructor не подходит
            ctx.getScopeTable().registerCatchVariable(name, exceptionTypes);
        }

        Statement body = (Statement) parseTSNode(findNamedChild(node, "block"));
        return new CatchClause(exceptionTypes, name, body);
    }

    private Node fromRaiseStatementTSNode(TSNode node) {
        if (!node.getChildByFieldName("cause").isNull()) {
            throw new UnsupportedParsingException("Raising with an explicit cause (raise ... from ...) is not supported");
        }
        if (getNamedChildCountWithoutExtras(node) == 0) {
            return new RaiseExceptionStatement();
        }
        return new RaiseExceptionStatement((Expression) parseTSNode(getNamedChildWithoutExtras(node, 0)));
    }

    private static TSNode findNamedChild(TSNode node, String type) {
        for (int i = 0; i < getNamedChildCountWithoutExtras(node); i++) {
            if (getNamedChildWithoutExtras(node, i).getType().equals(type)) {
                return getNamedChildWithoutExtras(node, i);
            }
        }
        throw new UnsupportedParsingException("Node " + node.getType() + " has no child of type " + type);
    }

    private CompoundStatement fromCompoundTSNode(TSNode node, boolean newScope) {
        var nodes = ctx.createNodeBody(newScope);
        for (int i = 0; i < node.getChildCount(); i++) {
            nodes.add(parseTSNode(node.getChild(i)));
        }
        return nodes.build();
    }

    private IfStatement fromIfStatementTSNode(TSNode node) {
        List<ConditionBranch> branches = new ArrayList<>();
        branches.add(createConditionBranchTSNode(node));
        Statement elseBranch = null;
        TSNode altNode = node.getChildByFieldName("alternative");
        while (!altNode.isNull() &&
                (altNode.getType().equals("elif_clause") || altNode.getType().equals("else_clause"))) {
            if (altNode.getType().equals("elif_clause")) {
                branches.add(createConditionBranchTSNode(altNode));
            } else {
                elseBranch = (Statement) parseTSNode(altNode.getChildByFieldName("body"));
            }
            altNode = altNode.getNextNamedSibling();
        }
        return new IfStatement(branches, elseBranch);
    }

    private ConditionBranch createConditionBranchTSNode(TSNode node) {
        Expression condition = (Expression) parseTSNode(node.getChildByFieldName("condition"));
        CompoundStatement consequence = (CompoundStatement) parseTSNode(node.getChildByFieldName("consequence"));
        return new ConditionBranch(condition, consequence);
    }

    private UnaryExpression fromUnaryExpressionTSNode(TSNode node) {
        Expression argument = (Expression) parseTSNode(node.getChildByFieldName("argument"));
        TSNode operation = node.getChildByFieldName("operator");
        return switch (getCodePiece(operation)) {
            case "~" -> new InversionOp(argument);
            case "-" -> new UnaryMinusOp(argument);
            case "+" -> new UnaryPlusOp(argument);
            case null, default -> throw new UnsupportedOperationException();
        };
    }

    private NotOp fromNotOperatorTSNode(TSNode node) {
        Expression argument = (Expression) parseTSNode(node.getChildByFieldName("argument"));
        if (argument instanceof InstanceOfOp op) {
            argument = new ParenthesizedExpression(op);
        }
        return new NotOp(argument);
    }


    private Node fromExpressionSequencesTSNode(TSNode node) {
        if (getNamedChildCountWithoutExtras(node) == 1 && node.getType().equals("expression_statement")) {
            Node n = parseTSNode(node.getChild(0));
            if (n instanceof Statement || n instanceof Declaration || n instanceof Comment) {
                return n;
            }
            return new ExpressionStatement((Expression) n);
        } else {
            Expression[] exprs = new Expression[getNamedChildCountWithoutExtras(node)];
            for (int i = 0; i < exprs.length; i++) {
                Node n = parseTSNode(getNamedChildWithoutExtras(node, i));
                if (n instanceof Expression expr) {
                    exprs[i] = expr;
                } else {
                    throw new UnsupportedParsingException("Invalid type in expression statement, not expression");
                }
            }
            return new ExpressionSequence(exprs);
        }
    }

    private ParenthesizedExpression fromParenthesizedExpressionTSNode(TSNode node) {
        return new ParenthesizedExpression((Expression) parseTSNode(node.getChild(1)));
    }

    private IntegerLiteral fromIntegerLiteralTSNode(TSNode node) {
        String value = getCodePiece(node);
        return new IntegerLiteral(value, false, false);
    }

    private FloatLiteral fromFloatLiteralTSNode(TSNode node) {
        String value = getCodePiece(node);
        return new FloatLiteral(value, true);
    }

    private Node fromComparisonTSNode(TSNode node) {
        java.lang.Class<? extends BinaryComparison> operator = null;
        ArrayDeque<TSNode> operands = new ArrayDeque<>();

        List<BinaryComparison> comparisons = new ArrayList<>();

        boolean notFlag = false;
        for (int i = 0; i < node.getChildCount(); i++) {
            TSNode children = node.getChild(i);

            switch (children.getType()) {
                case "<":
                    operator = LtOp.class;
                    break;
                case ">":
                    operator = GtOp.class;
                    break;
                case "<=":
                    operator = LeOp.class;
                    break;
                case ">=":
                    operator = GeOp.class;
                    break;
                case "==":
                    operator = EqOp.class;
                    break;
                case "!=":
                    operator = NotEqOp.class;
                    break;
                case "not in":
                    operator = ContainsOp.class;
                    notFlag = true;
                    break;
                case "is not":
                    operator = ReferenceEqOp.class;
                    notFlag = true;
                    break;
                case "is":
                    operator = ReferenceEqOp.class;
                    break;
                case "in":
                    operator = ContainsOp.class;
                    break;
                default:
                    operands.add(children);
            }
            if (operands.size() == 2) {
                Expression firstOp = (Expression) parseTSNode(operands.removeFirst());
                TSNode secondNode = operands.removeFirst();
                Expression secondOp = (Expression) parseTSNode(secondNode);
                if (operator == ContainsOp.class) {
                    comparisons.add(new ContainsOp(firstOp, secondOp, notFlag));
                    notFlag = false;
                } else if (operator == ReferenceEqOp.class) {
                    comparisons.add(new ReferenceEqOp(firstOp, secondOp, notFlag));
                    notFlag = false;
                } else {
                    try {
                        BinaryComparison object = operator.getDeclaredConstructor(Expression.class, Expression.class).newInstance(firstOp, secondOp);
                        comparisons.add(object);
                    } catch (InstantiationException | InvocationTargetException | IllegalAccessException |
                             NoSuchMethodException e) {
                        e.printStackTrace();
                        throw new UnsupportedParsingException(e.getMessage());
                    }
                }
                operands.add(secondNode);
            }
        }
        if (comparisons.size() == 1) {
            return comparisons.getFirst();
        }
        return new CompoundComparison(comparisons.toArray(new BinaryComparison[0]));
    }

    private BinaryExpression fromBooleanOperatorTSNode(TSNode node) {
        Expression left = (Expression) parseTSNode(node.getChildByFieldName("left"));
        Expression right = (Expression) parseTSNode(node.getChildByFieldName("right"));
        TSNode operator = node.getChildByFieldName("operator");

        if (getCodePiece(operator).equals("and")) {
            return new ShortCircuitAndOp(left, right);
        } else if (getCodePiece(operator).equals("or")) {
            return new ShortCircuitOrOp(left, right);
        }
        return null;
    }

    private BinaryExpression fromBinaryExpressionTSNode(TSNode node) {
        Expression left = (Expression) parseTSNode(node.getChildByFieldName("left"));
        Expression right = (Expression) parseTSNode(node.getChildByFieldName("right"));
        TSNode operator = node.getChildByFieldName("operator");

        return switch (getCodePiece(operator)) {
            case "+" -> new AddOp(left, right);
            case "-" -> new SubOp(left, right);
            case "*" -> new MulOp(left, right);
            case "@" -> new MatMulOp(left, right);
            case "**" -> new PowOp(left, right);
            case "/" -> new DivOp(left, right);
            case "//" -> new FloorDivOp(left, right);
            case "%" -> new ModOp(left, right);
            case "<<" -> new LeftShiftOp(left, right);
            case ">>" -> new RightShiftOp(left, right);
            case "&" -> new BitwiseAndOp(left, right);
            case "|" -> new BitwiseOrOp(left, right);
            case "^" -> new XorOp(left, right);
            default -> throw new UnsupportedOperationException(String.format("Can't parse operator %s", getCodePiece(operator)));
        };
    }

    private final PythonImportResolver importResolver = new PythonImportResolver();

    @Override
    protected ImportResolver getImportResolver() {
        return importResolver;
    }
}
