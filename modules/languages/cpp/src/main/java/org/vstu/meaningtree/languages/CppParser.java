package org.vstu.meaningtree.languages;

import org.apache.commons.lang3.StringUtils;
import org.apache.commons.text.StringEscapeUtils;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.treesitter.TSNode;
import org.treesitter.TreeSitterCpp;
import org.vstu.meaningtree.MeaningTree;
import org.vstu.meaningtree.exceptions.UnsupportedParsingException;
import org.vstu.meaningtree.nodes.*;
import org.vstu.meaningtree.nodes.declarations.*;
import org.vstu.meaningtree.nodes.declarations.components.DeclarationArgument;
import org.vstu.meaningtree.nodes.declarations.components.InheritanceSpecifier;
import org.vstu.meaningtree.nodes.declarations.components.VariableDeclarator;
import org.vstu.meaningtree.nodes.definitions.*;
import org.vstu.meaningtree.nodes.enums.AugmentedAssignmentOperator;
import org.vstu.meaningtree.nodes.enums.CommentStyle;
import org.vstu.meaningtree.nodes.enums.DeclarationModifier;
import org.vstu.meaningtree.nodes.expressions.*;
import org.vstu.meaningtree.nodes.expressions.bitwise.*;
import org.vstu.meaningtree.nodes.expressions.calls.ConstructorCall;
import org.vstu.meaningtree.nodes.expressions.calls.FunctionCall;
import org.vstu.meaningtree.nodes.expressions.calls.MethodCall;
import org.vstu.meaningtree.nodes.expressions.comparison.*;
import org.vstu.meaningtree.nodes.expressions.identifiers.*;
import org.vstu.meaningtree.nodes.expressions.literals.*;
import org.vstu.meaningtree.nodes.expressions.logical.NotOp;
import org.vstu.meaningtree.nodes.expressions.logical.ShortCircuitAndOp;
import org.vstu.meaningtree.nodes.expressions.logical.ShortCircuitOrOp;
import org.vstu.meaningtree.nodes.expressions.math.*;
import org.vstu.meaningtree.nodes.expressions.newexpr.ArrayNewExpression;
import org.vstu.meaningtree.nodes.expressions.newexpr.NewExpression;
import org.vstu.meaningtree.nodes.expressions.newexpr.ObjectNewExpression;
import org.vstu.meaningtree.nodes.expressions.newexpr.PlacementNewExpression;
import org.vstu.meaningtree.nodes.expressions.other.*;
import org.vstu.meaningtree.nodes.expressions.pointers.PointerMemberAccess;
import org.vstu.meaningtree.nodes.expressions.pointers.PointerMethodCall;
import org.vstu.meaningtree.nodes.expressions.pointers.PointerPackOp;
import org.vstu.meaningtree.nodes.expressions.pointers.PointerToMemberAccess;
import org.vstu.meaningtree.nodes.expressions.pointers.PointerUnpackOp;
import org.vstu.meaningtree.nodes.expressions.unary.*;
import org.vstu.meaningtree.nodes.interfaces.HasVariableDeclaration;
import org.vstu.meaningtree.nodes.io.*;
import org.vstu.meaningtree.nodes.memory.MemoryAllocationCall;
import org.vstu.meaningtree.nodes.memory.MemoryFreeCall;
import org.vstu.meaningtree.nodes.modules.ImportResolverMetadata;
import org.vstu.meaningtree.nodes.modules.Include;
import org.vstu.meaningtree.nodes.statements.CompoundStatement;
import org.vstu.meaningtree.nodes.statements.ExpressionStatement;
import org.vstu.meaningtree.nodes.statements.Loop;
import org.vstu.meaningtree.nodes.statements.ReturnStatement;
import org.vstu.meaningtree.nodes.statements.assignments.AssignmentStatement;
import org.vstu.meaningtree.nodes.statements.assignments.MultipleAssignmentStatement;
import org.vstu.meaningtree.nodes.statements.conditions.IfStatement;
import org.vstu.meaningtree.nodes.statements.conditions.SwitchStatement;
import org.vstu.meaningtree.nodes.statements.conditions.components.BasicCaseBlock;
import org.vstu.meaningtree.nodes.statements.conditions.components.CaseBlock;
import org.vstu.meaningtree.nodes.statements.conditions.components.DefaultCaseBlock;
import org.vstu.meaningtree.nodes.statements.conditions.components.FallthroughCaseBlock;
import org.vstu.meaningtree.nodes.statements.exceptions.ExceptionCatchStatement;
import org.vstu.meaningtree.nodes.statements.exceptions.RaiseExceptionStatement;
import org.vstu.meaningtree.nodes.statements.exceptions.components.CatchClause;
import org.vstu.meaningtree.nodes.statements.loops.*;
import org.vstu.meaningtree.nodes.statements.loops.control.BreakStatement;
import org.vstu.meaningtree.nodes.statements.loops.control.ContinueStatement;
import org.vstu.meaningtree.nodes.statements.loops.control.GotoStatement;
import org.vstu.meaningtree.nodes.statements.loops.control.JumpStatement;
import org.vstu.meaningtree.nodes.types.GenericUserType;
import org.vstu.meaningtree.nodes.types.NoReturn;
import org.vstu.meaningtree.nodes.types.UnknownType;
import org.vstu.meaningtree.nodes.types.UserType;
import org.vstu.meaningtree.nodes.types.builtin.*;
import org.vstu.meaningtree.nodes.types.containers.*;
import org.vstu.meaningtree.nodes.types.containers.components.Shape;
import org.vstu.meaningtree.nodes.types.user.Class;
import org.vstu.meaningtree.nodes.types.user.GenericClass;
import org.vstu.meaningtree.nodes.types.user.Structure;
import org.vstu.meaningtree.utils.Label;
import org.vstu.meaningtree.utils.analysis.imports.CppImportResolver;
import org.vstu.meaningtree.utils.analysis.imports.ImportResolver;
import org.vstu.meaningtree.utils.analysis.library.CppStandardLibrary;
import org.vstu.meaningtree.utils.analysis.types.CStringTypeInferrer;
import org.vstu.meaningtree.utils.analysis.types.CppOverloadSemantics;
import org.vstu.meaningtree.utils.analysis.types.CppTypeConversionSemantics;
import org.vstu.meaningtree.utils.hooks.HookOrder;
import org.vstu.meaningtree.utils.hooks.HookPhase;
import org.vstu.meaningtree.utils.scopes.AllocationResult;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Set;

import static org.vstu.meaningtree.utils.TreeSitterUtils.getNamedChildWithoutExtras;
import static org.vstu.meaningtree.utils.TreeSitterUtils.getNamedChildCountWithoutExtras;

public class CppParser extends LanguageParser {
    public CppParser(LanguageTranslator translator) {
        super(translator, new TreeSitterCpp());
        configureTsNodeHandlers();
        registerPreParseScan(root -> usesDefaultNamespace = lookupDefaultNamespace(root));
        registerCStringInference();
    }

    /**
     * Вешает распознавание Си-строк на построенное дерево.
     * <p>
     * {@link HookOrder#EARLY} — потому что остальной конвейер анализа зарегистрирован на
     * {@code NORMAL} и обязан видеть уже исправленные типы: иначе отчёт о преобразованиях
     * посчитался бы по {@code char *}, а дерево к концу разбора оказалось бы со
     * {@link org.vstu.meaningtree.nodes.types.builtin.StringType}, и отчёт описывал бы программу,
     * которой нет.
     * <p>
     * Регистрация здесь, а не в {@code AnalysisPipeline}: это правило конкретного языка —
     * {@code char *} есть только в Си и C++, — а конвейер языконезависим.
     */
    private void registerCStringInference() {
        hooks.intercept(HookPhase.AFTER_TREE_PARSE, HookOrder.EARLY, (tree, value, context) -> {
            if (getConfigParameter("preferCharArrayAsString").asBoolean()) {
                new CStringTypeInferrer(value, context.scope(), languageBehavior()).infer();
            }
            return value;
        });
    }

    /** Типы узлов tree-sitter, которыми в теле класса записывается вложенное объявление типа. */
    private static final List<String> NESTED_TYPE_SPECIFIERS =
            List.of("class_specifier", "struct_specifier", "enum_specifier", "union_specifier");

    private static final LanguageBehavior BEHAVIOR = LanguageBehavior.defaults()
            .withOverloadSemantics(new CppOverloadSemantics())
            .withTypeConversionSemantics(new CppTypeConversionSemantics())
            .withStandardLibrary(new CppStandardLibrary())
            .withInlineBlockComments(true)
            .withAllocationResult(AllocationResult.POINTER);

    /**
     * От умолчаний язык отходит в правилах преобразования примитивных типов, в описании
     * стандартной библиотеки, в том, что блочный комментарий может стоять посреди строки, в
     * том, что {@code new T()} даёт указатель, и в том, что член потомка скрывает одноимённые
     * члены предков ({@code using A::f;}, который это снимает, разбор не поддерживает).
     */
    @Override
    protected LanguageBehavior languageBehavior() {
        return BEHAVIOR;
    }

    private void configureTsNodeHandlers() {
        registerTSNodeHandler(List.of("ERROR", "parameter_pack_expansion"), Node.class, node -> parseTSNode(getNamedChildWithoutExtras(node, 0)));
        registerTSNodeHandler("translation_unit", ProgramEntryPoint.class, this::fromTranslationUnit);
        registerTSNodeHandler("class_specifier", ClassDefinition.class, this::fromClassSpecifier);
        registerTSNodeHandler("struct_specifier", StructureDefinition.class, this::fromStructSpecifier);
        registerTSNodeHandler("enum_specifier", EnumDeclaration.class, this::fromEnumSpecifier);
        registerTSNodeHandler("enumerator", EnumConstantDeclaration.class, this::fromEnumConstant);
        registerTSNodeHandler("function_definition", FunctionDefinition.class, this::fromFunction);
        registerTSNodeHandler("expression_statement", Node.class, this::fromExpressionStatement);
        registerTSNodeHandler("binary_expression", Expression.class, this::fromBinaryExpression);
        registerTSNodeHandler("unary_expression", UnaryExpression.class, this::fromUnaryExpression);
        registerTSNodeHandler("parenthesized_expression", ParenthesizedExpression.class, this::fromParenthesizedExpression);
        registerTSNodeHandler("update_expression", UnaryExpression.class, this::fromUpdateExpression);
        registerTSNodeHandler("call_expression", Expression.class, this::fromCallExpression);
        registerTSNodeHandler("conditional_expression", TernaryOperator.class, this::fromConditionalExpression);
        registerTSNodeHandler("comma_expression", ExpressionSequence.class, this::fromCommaExpression);
        registerTSNodeHandler("subscript_expression", IndexExpression.class, this::fromSubscriptExpression);
        registerTSNodeHandler("assignment_expression", Expression.class, this::fromAssignmentExpression);
        registerTSNodeHandler("compound_literal_expression", Node.class, node -> parseTSNode(node.getChildByFieldName("value")));
        registerTSNodeHandler("declaration", Declaration.class, this::fromDeclaration);
        registerTSNodeHandler(List.of("identifier", "qualified_identifier", "field_expression", "namespace_identifier", "type_identifier", "field_identifier"), Expression.class, this::fromIdentifier);
        registerTSNodeHandler("number_literal", NumericLiteral.class, this::fromNumberLiteral);
        registerTSNodeHandler("char_literal", CharacterLiteral.class, this::fromCharLiteral);
        registerTSNodeHandler("string_literal", StringLiteral.class, this::fromStringLiteral);
        registerTSNodeHandler("user_defined_literal", Literal.class, this::fromUserDefinedLiteral);
        registerTSNodeHandler("null", NullLiteral.class, node -> new NullLiteral());
        registerTSNodeHandler("true", BoolLiteral.class, node -> new BoolLiteral(true));
        registerTSNodeHandler("concatenated_string", StringLiteral.class, this::fromConcatenatedString);
        registerTSNodeHandler("false", BoolLiteral.class, node -> new BoolLiteral(false));
        registerTSNodeHandler("system_lib_string", StringLiteral.class, node -> StringLiteral.fromEscaped(this.getCodePiece(node), StringLiteral.Type.NONE));
        registerTSNodeHandler("initializer_list", ArrayLiteral.class, this::fromInitializerList);
        registerTSNodeHandler(List.of("primitive_type", "template_function", "template_type", "placeholder_type_specifier", "sized_type_specifier", "type_descriptor"), Type.class, this::fromType);
        registerTSNodeHandler("sizeof_expression", SizeofExpression.class, this::fromSizeOf);
        registerTSNodeHandler("compound_statement", CompoundStatement.class, this::fromBlock);
        registerTSNodeHandler("new_expression", NewExpression.class, this::fromNewExpression);
        registerTSNodeHandler("delete_expression", DeleteExpression.class, this::fromDeleteExpression);
        registerTSNodeHandler("cast_expression", Expression.class, this::fromCastExpression);
        registerTSNodeHandler("pointer_expression", Expression.class, this::fromPointerExpression);
        registerTSNodeHandler("this", SelfReference.class, node -> new SelfReference("this"));
        registerTSNodeHandler("offsetof_expression", FunctionCall.class, this::fromOffsetOf);
        registerTSNodeHandler("preproc_defined", FunctionCall.class, node -> new FunctionCall(new SimpleIdentifier("defined"), (Expression) parseTSNode(getNamedChildWithoutExtras(node, 0))));
        registerTSNodeHandler("preproc_include", Include.class, this::fromPreprocInclude);
        registerTSNodeHandler("comment", Comment.class, this::fromComment);
        registerTSNodeHandler("if_statement", IfStatement.class, this::fromIfStatement);
        registerTSNodeHandler("for_statement", Loop.class, this::fromForStatement);
        registerTSNodeHandler("while_statement", Loop.class, this::fromWhile);
        registerTSNodeHandler("do_statement", Loop.class, this::fromDoWhile);
        registerTSNodeHandler("break_statement", BreakStatement.class, this::fromBreakStatement);
        registerTSNodeHandler("continue_statement", ContinueStatement.class, this::fromContinueStatement);
        registerTSNodeHandler("switch_statement", SwitchStatement.class, this::fromSwitchStatement);
        registerTSNodeHandler("return_statement", ReturnStatement.class, this::fromReturn);
        registerTSNodeHandler("for_range_loop", ForEachLoop.class, this::fromForRangeLoop);
        registerTSNodeHandler("labeled_statement", Node.class, this::fromLabeledStmtNode);
        registerTSNodeHandler("goto_statement", GotoStatement.class, (tsNode) ->
                new GotoStatement(new JumpLabel(getCodePiece(tsNode.getChildByFieldName("label")))));
        registerTSNodeHandler("try_statement", ExceptionCatchStatement.class, this::fromTryStatement);
        registerTSNodeHandler("throw_statement", RaiseExceptionStatement.class, this::fromThrowStatement);
    }

    @Override
    public void resetParserState() {
        super.resetParserState();
        ctx.set("binaryRecursive", -1);
        usesDefaultNamespace = false;
    }

    /**
     * Встретился ли в разбираемом тексте {@code using namespace std;}. Узла для директивы в
     * семантическом дереве нет — она не описывает смысл программы, а лишь говорит, как читать
     * неквалифицированные имена, — поэтому знание о ней живёт признаком разбора.
     * <p>
     * Состояние одного разбора, а не настройка: сбрасывается вместе с остальным состоянием
     * парсера и никак не связано с тем, в каком написании программу собираются печатать.
     */
    private boolean usesDefaultNamespace = false;

    /** Прямые предки разбираемых классов, от внешнего к вложенному: по ним {@code A::f()} узнаётся как вызов предка. */
    private final java.util.Deque<List<Type>> enclosingClassParents = new java.util.ArrayDeque<>();

    /**
     * Ищет {@code using namespace std;} по всему дереву до разбора, а не по ходу него: директива
     * внутри функции стоит выше своих типов, но при разборе поддерева ({@code getMeaningTree(TSNode,
     * String)}) в дерево вообще может не попасть. Предварительный обход снимает зависимость от
     * порядка целиком. Запускается в фазе {@link HookPhase#BEFORE_TREE_PARSE} на каждом входе
     * разбора.
     */
    private boolean lookupDefaultNamespace(TSNode node) {
        if (node.getType().equals("using_declaration")) {
            return isDefaultNamespaceDirective(node);
        }
        for (int i = 0; i < getNamedChildCountWithoutExtras(node); i++) {
            if (lookupDefaultNamespace(getNamedChildWithoutExtras(node, i))) {
                return true;
            }
        }
        return false;
    }

    /** {@code using namespace std;} — единственная поддерживаемая форма using-объявления. */
    private boolean isDefaultNamespaceDirective(TSNode usingDeclaration) {
        return hasNamespaceKeyword(usingDeclaration)
                && getNamedChildCountWithoutExtras(usingDeclaration) == 1
                && getCodePiece(getNamedChildWithoutExtras(usingDeclaration, 0)).equals("std");
    }

    /** Отличает {@code using namespace X;} от {@code using X::y;}: ключевое слово безымянное. */
    private boolean hasNamespaceKeyword(TSNode usingDeclaration) {
        for (int i = 0; i < usingDeclaration.getChildCount(); i++) {
            if (usingDeclaration.getChild(i).getType().equals("namespace")) {
                return true;
            }
        }
        return false;
    }

    /**
     * Узел, которому в дереве не место: {@code using namespace std;} уже учтён признаком
     * {@link #usesDefaultNamespace}, а печатать его обратно — дело генератора, а не дерева.
     * Любая другая форма using не поддерживается и разбор останавливает.
     */
    private boolean isSkippedDirective(TSNode node) {
        if (!node.getType().equals("using_declaration")) {
            return false;
        }
        if (!isDefaultNamespaceDirective(node)) {
            throw new UnsupportedParsingException(
                    "Only `using namespace std;` is supported, got: " + getCodePiece(node));
        }
        return true;
    }

    /** Условные директивы: {@code #if} и {@code #ifdef}/{@code #ifndef} вместе с ветками. */
    private static final Set<String> CONDITIONAL_DIRECTIVES = Set.of("preproc_if", "preproc_ifdef");

    /** Поля условной директивы, которые не входят в код её первой ветки. */
    private static final Set<String> CONDITIONAL_DIRECTIVE_HEADER_FIELDS = Set.of("condition", "name", "alternative");

    /** Директива препроцессора, у которой нет разбора. {@code #include} к ним не относится. */
    private static boolean isUnknownDirective(TSNode node) {
        return node.getType().startsWith("preproc_") && !node.getType().equals("preproc_include");
    }

    /**
     * Дети тела, которые идут в разбор. При {@code skipUnknownPreprocDirectives} директивы без
     * разбора убираются, а условная заменяется кодом своей первой ветки: ветки
     * {@code #elif}/{@code #else} отбрасываются, условие не проверяется. Так защита от
     * повторного включения ({@code #ifndef A_H ... #endif}) не уносит с собой весь файл.
     * Без настройки дети остаются как есть, и разбор останавливается на первой же директиве.
     */
    private List<TSNode> expandDirectives(List<TSNode> children) {
        if (!getConfigParameter("skipUnknownPreprocDirectives").asBoolean()) {
            return children;
        }
        List<TSNode> expanded = new ArrayList<>();
        for (TSNode child : children) {
            if (!isUnknownDirective(child)) {
                expanded.add(child);
            } else if (CONDITIONAL_DIRECTIVES.contains(child.getType())) {
                expanded.addAll(expandDirectives(firstBranch(child)));
            }
        }
        return expanded;
    }

    /** Код первой ветки условной директивы — именованные дети без условия и альтернатив. */
    private static List<TSNode> firstBranch(TSNode directive) {
        List<TSNode> branch = new ArrayList<>();
        for (int i = 0; i < directive.getNamedChildCount(); i++) {
            String field = directive.getFieldNameForNamedChild(i);
            if (field == null || !CONDITIONAL_DIRECTIVE_HEADER_FIELDS.contains(field)) {
                branch.add(directive.getNamedChild(i));
            }
        }
        return branch;
    }

    /** Именованные дети тела с раскрытыми директивами (см. {@link #expandDirectives}). */
    private List<TSNode> namedMembers(TSNode body, int from) {
        List<TSNode> children = new ArrayList<>();
        for (int i = from; i < body.getNamedChildCount(); i++) {
            children.add(body.getNamedChild(i));
        }
        return expandDirectives(children);
    }

    @NotNull
    public synchronized MeaningTree getMeaningTree(String code) {
        setCode(code);

        TSNode rootNode = getRootNode();
        List<String> errors = lookupErrors(rootNode);
        if (!errors.isEmpty() && !getConfigParameter("skipErrors").asBoolean()) {
            throw new UnsupportedParsingException(String.format("Given code has syntax errors: %s", errors));
        }

        Node node = parseRoot(rootNode);
        if (node instanceof AssignmentExpression expr) {
            node = expr.toStatement();
        }

        // Оборачиваем функцию main в узел ProgramEntryPoint
        if (node instanceof FunctionDefinition functionDefinition
                && functionDefinition.getName().toString().equals("main")) {
            if (getConfigParameter("translationUnitMode").equalsValue("simple")) {
                node = new ProgramEntryPoint(List.of(functionDefinition.getBody().getNodes()), node);
            } else {
                node = new ProgramEntryPoint(List.of(node), node);
            }
        }

        return new MeaningTree(node);
    }

    @Override
    public MeaningTree getMeaningTree(TSNode node, String code) {
        setCode(code);
        return new MeaningTree(parseRoot(node));
    }

    @Override
    public TSNode getRootNode() {
        TSNode result = super.getRootNode();

        if (isExpressionMode()) {
            // В режиме выражений в код перед парсингом подставляется заглушка в виде точки входа
            TSNode func = result.getNamedChild(0);
            if (!func.getType().equals("function_definition") || !getCodePiece(func.getChildByFieldName("declarator")
                    .getChildByFieldName("declarator")).equals("main")) {
                throw new UnsupportedParsingException("Syntax parsing of entry point has failed");
            }
            TSNode body = func.getChildByFieldName("body");

            if (body.getNamedChildCount() > 1 && !body.getNamedChild(0).isError()) {
                throw new UnsupportedParsingException("Many expressions in given code (you're using expression mode)");
            }

            if (body.getNamedChildCount() < 1) {
                throw new UnsupportedParsingException("Main expression was not found in expression mode");
            }

            result = body.getNamedChild(0);

            if (result.getType().equals("expression_statement")) {
                result = result.getNamedChild(0);
            }
        }
        return result;
    }


    private Node fromPreprocInclude(@NotNull TSNode node) {
        TSNode path = node.getChildByFieldName("path");
        if (path.getType().equals("system_lib_string")) {
            // system_lib_string включает сами угловые скобки в текст узла, в отличие от
            // string_literal: если их не снять, при обратном выводе получится #include <<cmath>>
            String rawPath = getCodePiece(path);
            String fileName = rawPath.length() >= 2 && rawPath.startsWith("<") && rawPath.endsWith(">")
                    ? rawPath.substring(1, rawPath.length() - 1)
                    : rawPath;
            // Библиотечность угловой формы видна по самому синтаксису, без обращения к
            // файловой системе, — как и для java/python (см. JavaParser/PythonParser), метка
            // ставится сразу при разборе, а не только при резолве с контекстом проекта, чтобы
            // другой язык мог опознать и почистить этот импорт даже без withSourceContext.
            Include include = new Include(
                    StringLiteral.fromUnescaped(fileName, StringLiteral.Type.NONE),
                    Include.IncludeType.POINTY_BRACKETS_FORM
            );
            include.setResolverMetadata(ImportResolverMetadata.library());
            return include;
        }
        return new Include((StringLiteral) parseTSNode(path), Include.IncludeType.QUOTED_FORM);
    }

    private ForEachLoop fromForRangeLoop(TSNode node) {
        Type type = (Type) parseTSNode(node.getChildByFieldName("type"));
        SimpleIdentifier iterVarId = (SimpleIdentifier) parseTSNode(node.getChildByFieldName("declarator"));
        Expression iterable = (Expression) parseTSNode(node.getChildByFieldName("right"));
        Statement body = (Statement) parseTSNode(node.getChildByFieldName("body"));
        VariableDeclaration varDecl = new VariableDeclaration(type, iterVarId);
        return new ForEachLoop(varDecl, iterable, body);
    }

    private ReturnStatement fromReturn(TSNode node) {
        if (node.getChildCount() == 0)
            return new ReturnStatement();
        return new ReturnStatement((Expression) parseTSNode(getNamedChildWithoutExtras(node, 0)));
    }

    private Node fromLabeledStmtNode(TSNode node) {
        Node inner = parseTSNode(getNamedChildWithoutExtras(node, 1));
        if (inner instanceof Statement stmt) {
            stmt.setJumpLabel(new JumpLabel(getCodePiece(getNamedChildWithoutExtras(node, 0))));
        }
        return inner;
    }

    private FunctionDefinition fromFunction(TSNode node) {
        // TODO: по-хорошему надо отдельную функцию для определения всех модификаторов
        var modifiers = freeFunctionModifiers(node);

        Type returnType = fromType(node.getChildByFieldName("type"));
        if (hasConstQualifier(node)) {
            returnType.setConst(true);
        }

        // Возвращаемый тип-указатель или тип-ссылка обёртывает объявитель функции: int* f(), int& f()
        DeclaratorWithType unwrapped = unwrapIndirections(node.getChildByFieldName("declarator"), returnType);
        returnType = unwrapped.type();
        TSNode functionDeclarator = unwrapped.declarator();

        Identifier identifier = (Identifier) fromIdentifier(
                functionDeclarator.getChildByFieldName("declarator")
        );
        List<DeclarationArgument> parameters = fromFunctionParameters(
                functionDeclarator.getChildByFieldName("parameters")
        );

        var declaration = new FunctionDeclaration(
                identifier,
                returnType,
                List.of(),
                parameters
        );
        declaration.setModifiers(modifiers);

        CompoundStatement body = fromBlock(node.getChildByFieldName("body"));

        return new FunctionDefinition(declaration, body);
    }

    /**
     * Модификаторы свободной функции — общие у определения и у прототипа: объявление и
     * определение одной функции обязаны давать одинаковые модификаторы, иначе таблица
     * областей видимости увидит их как разные сущности.
     */
    private List<DeclarationModifier> freeFunctionModifiers(TSNode node) {
        var modifiers = new ArrayList<DeclarationModifier>();
        if (node.getChild(0).getType().equals("storage_class_specifier")
                && getCodePiece(node.getChild(0)).equals("static")) {
            // Статик обозначает приватность функции (по отношению к файлу, где она определена)
            modifiers.add(DeclarationModifier.PRIVATE);
            modifiers.add(DeclarationModifier.STATIC);
        }
        else {
            modifiers.add(DeclarationModifier.PUBLIC);
        }
        return modifiers;
    }

    private ClassDefinition fromClassSpecifier(TSNode node) {
        return fromClassLikeSpecifier(node, false);
    }

    private StructureDefinition fromStructSpecifier(TSNode node) {
        return (StructureDefinition) fromClassLikeSpecifier(node, true);
    }

    /**
     * Разбирает {@code enum Name { A, B = 2 }} и {@code enum class Name { ... }}. Базовый тип
     * ({@code enum Name : int}) и анонимные перечисления не поддерживаются.
     */
    private EnumDeclaration fromEnumSpecifier(TSNode node) {
        TSNode name = node.getChildByFieldName("name");
        if (name.isNull()) {
            throw new UnsupportedParsingException("Anonymous C++ enum is not supported");
        }
        TSNode body = node.getChildByFieldName("body");
        if (body.isNull()) {
            throw new UnsupportedParsingException("C++ enum without body is not supported");
        }
        if (!node.getChildByFieldName("base").isNull()) {
            throw new UnsupportedParsingException("C++ enum with explicit base type is not supported");
        }

        List<EnumConstantDeclaration> constants = new ArrayList<>();
        for (TSNode enumerator : namedMembers(body, 0)) {
            if (!enumerator.getType().equals("enumerator")) {
                continue;
            }
            constants.add((EnumConstantDeclaration) parseTSNode(enumerator));
        }

        EnumDeclaration declaration = new EnumDeclaration(
                List.of(),
                (Identifier) fromIdentifier(name),
                constants,
                isScopedEnum(node)
        );
        // Единица трансляции собирается без BodyConstructor, поэтому объявление регистрируется
        // здесь: иначе Color::RED ниже по коду не с чем будет сопоставить
        ctx.getScopeTable().registerDeclaration(
                declaration.getName().getSimpleIdentifierOrThrow(), declaration);
        return declaration;
    }

    private EnumConstantDeclaration fromEnumConstant(TSNode node) {
        TSNode value = node.getChildByFieldName("value");
        return new EnumConstantDeclaration(
                (Identifier) parseTSNode(node.getChildByFieldName("name")),
                value.isNull() ? null : (Expression) parseTSNode(value));
    }

    /**
     * {@code enum class} и {@code enum struct} квалифицируют константы именем перечисления,
     * обычный {@code enum} выносит их в окружающую область видимости.
     */
    private boolean isScopedEnum(TSNode node) {
        for (int i = 0; i < node.getChildCount(); i++) {
            String childType = node.getChild(i).getType();
            if (childType.equals("class") || childType.equals("struct")) {
                return true;
            }
        }
        return false;
    }

    /**
     * Разбирает class_specifier или struct_specifier. Отличаются они только видимостью членов
     * по умолчанию (private у класса, public у структуры) и типом создаваемых узлов.
     */
    private ClassDefinition fromClassLikeSpecifier(TSNode node, boolean isStructure) {
        SimpleIdentifier className = (SimpleIdentifier) fromIdentifier(node.getChildByFieldName("name"));
        TSNode baseClassClause = node.getChildByFieldName("base_class_clause");
        if (baseClassClause.isNull()) {
            for (int i = 0; i < getNamedChildCountWithoutExtras(node); i++) {
                TSNode child = getNamedChildWithoutExtras(node, i);
                if (child.getType().equals("base_class_clause")) {
                    baseClassClause = child;
                    break;
                }
            }
        }
        List<InheritanceSpecifier> parents = fromBaseClasses(baseClassClause);
        Identifier qualifiedName = qualifiedClassName(node, className);
        // class A final : public B — от класса нельзя наследоваться
        List<DeclarationModifier> classModifiers = hasVirtualSpecifier(node, "final")
                ? List.of(DeclarationModifier.FINAL)
                : List.of();
        ClassDeclaration declaration = isStructure
                ? StructureDeclaration.withTypeNode(classModifiers, className, List.of(),
                        new Structure(qualifiedName), parents)
                : ClassDeclaration.withTypeNode(classModifiers, className, List.of(),
                        new Class(qualifiedName), parents);

        TSNode body = node.getChildByFieldName("body");
        List<Node> members = new ArrayList<>();
        DeclarationModifier visibility = isStructure ? DeclarationModifier.PUBLIC : DeclarationModifier.PRIVATE;
        enclosingClassParents.push(declaration.getParents());
        try {
            for (TSNode child : namedMembers(body, 0)) {
                switch (child.getType()) {
                    case "access_specifier" -> visibility = fromAccessSpecifier(child);
                    case "comment" -> {
                        // У комментария нет модификаторов: секцию, в которой он написан, хранит метка,
                        // иначе вывод не отличит комментарий после "public:" от комментария перед ней
                        Node comment = parseTSNode(child);
                        comment.setLabel(new Label(Label.ACCESS_SECTION, visibility.name()).setStealth());
                        members.add(comment);
                    }
                    case "field_declaration" -> {
                        TSNode nestedType = child.getChildByFieldName("type");
                        TSNode functionDeclarator = findDeclarator(child.getChildByFieldName("declarator"), "function_declarator");
                        if (!nestedType.isNull() && NESTED_TYPE_SPECIFIERS.contains(nestedType.getType())) {
                            members.add(fromNestedTypeMember(child, nestedType, visibility));
                        } else if (!functionDeclarator.isNull()) {
                            members.add(fromClassMethodDeclaration(child, functionDeclarator, declaration, visibility));
                        } else {
                            DeclarationModifier fieldVisibility = visibility;
                            members.add(parseTSNode(child, FieldDeclaration.class,
                                    field -> fromClassField(field, fieldVisibility)));
                        }
                    }
                    case "function_definition" -> members.add(fromClassMethod(child, declaration, visibility));
                    default -> throw new UnsupportedParsingException("Can't parse class member " + child.getType());
                }
            }
        } finally {
            enclosingClassParents.pop();
        }

        if (!isStructure && isSemanticInterface(declaration, members)) {
            InterfaceDeclaration interfaceDeclaration = new InterfaceDeclaration(
                    declaration.getModifiers(), declaration.getName(), List.of(), parents);
            interfaceDeclaration.remap(declaration);
            for (Node member : members) {
                MethodDeclaration method = member instanceof MethodDeclaration declarationMember
                        ? declarationMember
                        : ((MethodDefinition) member).getDeclaration();
                method.setOwner((UserType) interfaceDeclaration.getTypeNode().freshClone());
            }
            return new InterfaceDefinition(interfaceDeclaration, new CompoundStatement(members));
        }

        if (!isStructure && members.stream().anyMatch(member -> member instanceof MethodDeclaration method
                && method.getModifiers().contains(DeclarationModifier.ABSTRACT))) {
            declaration.addModifiers(DeclarationModifier.ABSTRACT);
        }

        CompoundStatement classBody = new CompoundStatement(members);
        return isStructure
                ? new StructureDefinition(declaration, classBody)
                : new ClassDefinition(declaration, classBody);
    }

    /**
     * Разбирает вложенное объявление типа в теле класса. В дереве tree-sitter это
     * {@code field_declaration}, у которого поле {@code type} — {@code *_specifier} с собственным
     * телом, а {@code declarator} отсутствует:
     * <pre>
     * field_declaration [class Inner { ... };]
     *   .type:
     *   class_specifier [class Inner { ... }]
     * </pre>
     * Без этой ветки такой член уходил в разбор обычного поля и ронял парсер на пустом
     * деклараторе.
     */
    private Node fromNestedTypeMember(TSNode fieldDeclaration, TSNode specifier, DeclarationModifier visibility) {
        if (specifier.getType().equals("union_specifier")) {
            throw new UnsupportedParsingException("Nested C++ union is not supported");
        }
        if (!fieldDeclaration.getChildByFieldName("declarator").isNull()) {
            // struct P { ... } p; — объявление типа и переменной одним предложением
            throw new UnsupportedParsingException(
                    "Nested C++ type definition combined with a variable declaration is not supported");
        }
        if (specifier.getChildByFieldName("body").isNull()) {
            throw new UnsupportedParsingException("Forward declaration of a nested C++ type is not supported");
        }

        Node member = parseTSNode(specifier);
        if (visibility != DeclarationModifier.PRIVATE) {
            Declaration memberDeclaration = member instanceof Definition definition
                    ? definition.getDeclaration()
                    : (Declaration) member;
            memberDeclaration.addModifiers(visibility);
        }
        return member;
    }

    /**
     * Имя объявляемого класса/структуры с учётом вложенности: если {@code declNode} лежит внутри
     * тела другого {@code class_specifier}/{@code struct_specifier}, возвращает
     * {@link QualifiedIdentifier} со всей цепочкой внешних имён плюс собственное имя, иначе —
     * {@code bareName}. В C++ квалификация имени типа пишется через {@code ::}, поэтому цепочка
     * собирается как {@code QualifiedIdentifier}, а не {@code ScopedIdentifier} (последний в этом
     * парсере означает доступ к членам, {@code a.b.c}).
     * <p>
     * Подъём останавливается на теле функции ({@code compound_statement}): тип, объявленный внутри
     * функции, — не член внешнего класса.
     */
    private Identifier qualifiedClassName(TSNode declNode, SimpleIdentifier bareName) {
        List<SimpleIdentifier> chain = new ArrayList<>();
        TSNode ancestor = declNode.getParent();
        while (!ancestor.isNull()) {
            String type = ancestor.getType();
            if (type.equals("compound_statement")) {
                break;
            }
            if (type.equals("class_specifier") || type.equals("struct_specifier")) {
                chain.addFirst((SimpleIdentifier) fromIdentifier(ancestor.getChildByFieldName("name")));
            }
            ancestor = ancestor.getParent();
        }
        if (chain.isEmpty()) {
            return (Identifier) bareName.freshClone();
        }

        Identifier qualified = chain.getFirst();
        for (SimpleIdentifier segment : chain.subList(1, chain.size())) {
            qualified = new QualifiedIdentifier(qualified, segment);
        }
        return new QualifiedIdentifier(qualified, (SimpleIdentifier) bareName.freshClone());
    }

    private List<InheritanceSpecifier> fromBaseClasses(TSNode node) {
        if (node.isNull()) {
            return List.of();
        }

        List<InheritanceSpecifier> parents = new ArrayList<>();
        boolean virtual = false;
        for (int i = 0; i < node.getChildCount(); i++) {
            TSNode child = node.getChild(i);
            if (child.getType().equals("virtual")) {
                virtual = true;
            } else if (child.isNamed() && !child.isExtra() && !child.getType().equals("access_specifier")) {
                parents.add(new InheritanceSpecifier(fromType(child), virtual));
                virtual = false;
            }
        }
        return parents;
    }

    private DeclarationModifier fromAccessSpecifier(TSNode node) {
        return switch (getCodePiece(node)) {
            case "public" -> DeclarationModifier.PUBLIC;
            case "protected" -> DeclarationModifier.PROTECTED;
            case "private" -> DeclarationModifier.PRIVATE;
            default -> throw new UnsupportedParsingException("Unknown C++ access specifier " + getCodePiece(node));
        };
    }

    private FieldDeclaration fromClassField(TSNode node, DeclarationModifier visibility) {
        List<DeclarationModifier> modifiers = new ArrayList<>();
        if (visibility != DeclarationModifier.PRIVATE) {
            modifiers.add(visibility);
        }
        if (hasStorageSpecifier(node, "static")) {
            modifiers.add(DeclarationModifier.STATIC);
        }

        Type type = fromType(node.getChildByFieldName("type"));
        // const стоит рядом с типом отдельным узлом: без этого const-поле читалось изменяемым
        applyConstQualifier(node, type);
        TSNode declarator = node.getChildByFieldName("declarator");
        SimpleIdentifier name = (SimpleIdentifier) fromIdentifier(declarator);
        TSNode defaultValue = node.getChildByFieldName("default_value");
        Expression value = defaultValue.isNull() ? null : (Expression) parseTSNode(defaultValue);
        return new FieldDeclaration(type, name, value, modifiers);
    }

    private Node fromClassMethod(TSNode node, ClassDeclaration owner, DeclarationModifier visibility) {
        TSNode type = node.getChildByFieldName("type");
        TSNode declarator = node.getChildByFieldName("declarator");
        TSNode name = declarator.getChildByFieldName("declarator");
        List<DeclarationModifier> modifiers = new ArrayList<>();
        if (visibility != DeclarationModifier.PRIVATE) {
            modifiers.add(visibility);
        }
        if (hasStorageSpecifier(node, "static")) {
            modifiers.add(DeclarationModifier.STATIC);
        }
        if (hasSpecifier(node, "virtual")) {
            modifiers.add(DeclarationModifier.VIRTUAL);
        }
        if (hasVirtualSpecifier(declarator, "override")) {
            modifiers.add(DeclarationModifier.OVERRIDE);
        }
        if (hasVirtualSpecifier(declarator, "final")) {
            modifiers.add(DeclarationModifier.FINAL);
        }

        CompoundStatement body = fromBlock(node.getChildByFieldName("body"));
        if (type.isNull()) {
            if (name.getType().equals("destructor_name")) {
                SimpleIdentifier destructorName = (SimpleIdentifier) fromIdentifier(getNamedChildWithoutExtras(name, 0));
                return new ObjectDestructorDefinition((UserType) owner.getTypeNode().freshClone(), destructorName, List.of(), modifiers, body);
            }

            SimpleIdentifier constructorName = (SimpleIdentifier) fromIdentifier(name);
            List<DeclarationArgument> parameters = fromFunctionParameters(declarator.getChildByFieldName("parameters"));
            TSNode initializers = null;
            for (int i = 0; i < getNamedChildCountWithoutExtras(node); i++) {
                TSNode child = getNamedChildWithoutExtras(node, i);
                if (child.getType().equals("field_initializer_list")) {
                    initializers = child;
                    break;
                }
            }
            for (int i = initializers == null ? -1 : getNamedChildCountWithoutExtras(initializers) - 1; i >= 0; i--) {
                TSNode initializer = getNamedChildWithoutExtras(initializers, i);
                SimpleIdentifier initializerName = (SimpleIdentifier) fromIdentifier(getNamedChildWithoutExtras(initializer, 0));
                TSNode argumentsNode = getNamedChildWithoutExtras(initializer, 1);
                List<Expression> arguments = new ArrayList<>();
                for (int j = 0; j < getNamedChildCountWithoutExtras(argumentsNode); j++) {
                    arguments.add((Expression) parseTSNode(getNamedChildWithoutExtras(argumentsNode, j)));
                }
                boolean isBaseClassCall = !initializerName.equalsIdentifier(owner.getName().toString());
                body.insert(0, new ExpressionStatement(new ConstructorCall(
                        new Class(initializerName), isBaseClassCall, arguments
                )));
            }
            return new ObjectConstructorDefinition((UserType) owner.getTypeNode().freshClone(), constructorName, List.of(), modifiers, parameters, body);
        }

        if (hasConstQualifier(findDeclarator(declarator, "function_declarator"))) {
            modifiers.add(DeclarationModifier.CONST_METHOD);
        }
        return fromFunction(node).makeMethod(owner.getTypeNode(), modifiers);
    }

    private MethodDeclaration fromClassMethodDeclaration(TSNode node,
                                                         TSNode functionDeclarator,
                                                         ClassDeclaration owner,
                                                         DeclarationModifier visibility) {
        List<DeclarationModifier> modifiers = new ArrayList<>();
        if (visibility != DeclarationModifier.PRIVATE) {
            modifiers.add(visibility);
        }
        if (hasSpecifier(node, "virtual")) {
            modifiers.add(DeclarationModifier.VIRTUAL);
        }
        if (hasConstQualifier(functionDeclarator)) {
            modifiers.add(DeclarationModifier.CONST_METHOD);
        }
        if (hasVirtualSpecifier(functionDeclarator, "override")) {
            modifiers.add(DeclarationModifier.OVERRIDE);
        }
        if (hasVirtualSpecifier(functionDeclarator, "final")) {
            modifiers.add(DeclarationModifier.FINAL);
        }
        if (hasStorageSpecifier(node, "static")) {
            modifiers.add(DeclarationModifier.STATIC);
        }
        TSNode defaultValue = node.getChildByFieldName("default_value");
        if (!defaultValue.isNull() && getCodePiece(defaultValue).equals("0")) {
            modifiers.add(DeclarationModifier.ABSTRACT);
            if (!modifiers.contains(DeclarationModifier.VIRTUAL)) {
                modifiers.add(DeclarationModifier.VIRTUAL);
            }
        }

        Type returnType = fromType(node.getChildByFieldName("type"));
        DeclaratorWithType unwrapped = unwrapIndirections(
                node.getChildByFieldName("declarator"), returnType);
        returnType = unwrapped.type();
        functionDeclarator = unwrapped.declarator();
        TSNode nameNode = functionDeclarator.getChildByFieldName("declarator");
        SimpleIdentifier name = (SimpleIdentifier) fromIdentifier(nameNode);
        List<DeclarationArgument> parameters = fromFunctionParameters(
                functionDeclarator.getChildByFieldName("parameters"));
        return new MethodDeclaration(
                (UserType) owner.getTypeNode().freshClone(), name, returnType,
                List.of(), modifiers, parameters);
    }

    private TSNode findDeclarator(TSNode node, String type) {
        TSNode current = node;
        while (!current.isNull()) {
            if (current.getType().equals(type)) {
                return current;
            }
            TSNode inner = current.getChildByFieldName("declarator");
            if (inner.isNull() || inner.equals(current)) {
                break;
            }
            current = inner;
        }
        return new TSNode();
    }

    /**
     * {@code A::f}, где {@code A} — единственный прямой предок класса, внутри которого идёт разбор.
     * При нескольких предках {@code super} неоднозначен, и вызов остаётся квалифицированным.
     */
    private boolean isBaseClassQualified(Expression functionName) {
        if (!(functionName instanceof QualifiedIdentifier qualified)
                || !(qualified.getScope() instanceof SimpleIdentifier scope)
                || enclosingClassParents.isEmpty()) {
            return false;
        }
        List<Type> parents = enclosingClassParents.peek();
        return parents.size() == 1
                && parents.getFirst() instanceof UserType parent
                && parent.getName().toString().equals(scope.getName());
    }

    private boolean isSemanticInterface(ClassDeclaration classDeclaration, List<Node> members) {
        // От final-класса нельзя наследоваться, final-метод нельзя переопределить: интерфейсом
        // такой класс не будет
        if (classDeclaration.getModifiers().contains(DeclarationModifier.FINAL)) {
            return false;
        }
        if (members.isEmpty() || members.stream().anyMatch(member ->
                !(member instanceof MethodDeclaration) && !(member instanceof MethodDefinition))) {
            return false;
        }
        if (members.stream().map(member -> member instanceof MethodDeclaration declaration
                        ? declaration
                        : ((MethodDefinition) member).getDeclaration())
                .anyMatch(method -> !method.getModifiers().contains(DeclarationModifier.PUBLIC)
                        || method.getModifiers().contains(DeclarationModifier.STATIC)
                        || method.getModifiers().contains(DeclarationModifier.FINAL)
                        || !isInterfaceMember(method))) {
            return false;
        }
        return true;
    }

    /**
     * Интерфейсом класс становится, только если у него нельзя создать объект: все методы чисто
     * виртуальные ({@code = 0}). Виртуальный метод с телом делает класс обычным — в Java он стал
     * бы {@code default}-методом интерфейса, а {@code new A()} перестал бы компилироваться.
     * Виртуальный деструктор с телом интерфейсу не мешает: это обычная оговорка C++-интерфейса.
     */
    private static boolean isInterfaceMember(MethodDeclaration method) {
        if (method instanceof ObjectDestructorDeclaration) {
            return method.getModifiers().contains(DeclarationModifier.VIRTUAL)
                    || method.getModifiers().contains(DeclarationModifier.ABSTRACT);
        }
        return method.getModifiers().contains(DeclarationModifier.ABSTRACT);
    }

    private boolean hasConstQualifier(TSNode node) {
        for (int i = 0; i < node.getChildCount(); i++) {
            TSNode child = node.getChild(i);
            if (child.getType().equals("type_qualifier") && getCodePiece(child).equals("const")) {
                return true;
            }
        }
        return false;
    }

    /**
     * {@code override} или {@code final} после списка параметров. Стоит в деклараторе функции,
     * который может быть обёрнут деклараторами указателя или ссылки на возвращаемое значение.
     */
    private boolean hasVirtualSpecifier(TSNode declarator, String value) {
        if (declarator == null || declarator.isNull()) {
            return false;
        }
        for (int i = 0; i < declarator.getNamedChildCount(); i++) {
            TSNode child = declarator.getNamedChild(i);
            if (child.getType().equals("virtual_specifier") && getCodePiece(child).equals(value)) {
                return true;
            }
            if (child.getType().endsWith("declarator") && hasVirtualSpecifier(child, value)) {
                return true;
            }
        }
        return false;
    }

    private boolean hasStorageSpecifier(TSNode node, String value) {
        for (int i = 0; i < node.getChildCount(); i++) {
            TSNode child = node.getChild(i);
            if (child.getType().equals("storage_class_specifier") && getCodePiece(child).equals(value)) {
                return true;
            }
        }
        return false;
    }

    private boolean hasSpecifier(TSNode node, String value) {
        for (int i = 0; i < node.getChildCount(); i++) {
            if (getCodePiece(node.getChild(i)).equals(value)) {
                return true;
            }
        }
        return false;
    }

    private List<DeclarationArgument> fromFunctionParameters(TSNode node) {
        List<DeclarationArgument> parameters = new ArrayList<>();

        for (int i = 0; i < node.getChildCount(); i++) {
            TSNode child = node.getChild(i);
            if (child.getType().equals("...")) {
                var decl = DeclarationArgument.listUnpacking(new UnknownType(), new SimpleIdentifier("arguments"));
                parameters.add(decl); // bad support
            }
            if (!List.of("parameter_declaration", "variadic_parameter_declaration", "optional_parameter_declaration").contains(child.getType())) {
                continue;
            }
            // int main(void) — это Си-запись пустого списка параметров, а не параметр типа void
            if (isExplicitlyEmptyParameterList(node, child)) {
                continue;
            }
            DeclarationArgument parameter = fromFormalParameter(child);
            parameters.add(parameter);
        }
        return parameters;
    }

    /**
     * Единственное {@code void} без имени — Си-запись «параметров нет»: {@code int main(void)}
     * объявляет функцию без параметров, а не с одним параметром типа {@code void}. Так пишет и
     * сам вьюер в C-режиме, поэтому без этой ветки собственный вывод не разбирался обратно.
     */
    private boolean isExplicitlyEmptyParameterList(TSNode parameterList, TSNode parameter) {
        return getNamedChildCountWithoutExtras(parameterList) == 1
                && parameter.getType().equals("parameter_declaration")
                && parameter.getChildByFieldName("declarator").isNull()
                && getCodePiece(parameter).strip().equals("void");
    }

    private DeclarationArgument fromFormalParameter(TSNode node) {
        Type type = fromType(node.getChildByFieldName("type"));
        TSNode declaratorNode = node.getChildByFieldName("declarator");
        if (declaratorNode.isNull() || isAbstractDeclarator(declaratorNode)) {
            // Параметр без имени: в прототипе (double f(double);) имя необязательно, обращаться
            // к параметру там негде. Выдумывать имя нельзя — в выводе появилось бы то, чего в
            // исходнике не было; языки, где такой параметр невыразим, откажутся его печатать
            applyConstQualifier(node, type);
            return DeclarationArgument.unnamed(abstractDeclaratorType(declaratorNode, type));
        }

        applyConstQualifier(node, type);

        var declaration = fromDeclarator(node.getChildByFieldName("declarator"), type);
        SimpleIdentifier name = declaration.getFirstDeclarator().getIdentifier();
        type = declaration.getType();

        var defValueNode = node.getChildByFieldName("default_value");
        Expression defaultValue = defValueNode != null && !defValueNode.isNull() ?
                (Expression) parseTSNode(defValueNode) : null;

        // Не поддерживается распаковка списков (как в Python)
        return new DeclarationArgument(type,  name, defaultValue);
    }

    /**
     * Объявитель без имени: {@code const char *} в {@code int f(const char *);}. Тем же узлом
     * грамматика описывает и указатель, и ссылку, и массив — с приставкой {@code abstract_},
     * потому что объявлять там нечего.
     */
    private boolean isAbstractDeclarator(@NotNull TSNode declarator) {
        return declarator.getType().startsWith("abstract_");
    }

    /**
     * Тип безымянного параметра: обёртки указателей и ссылок применяются к базовому типу так же,
     * как у именованного ({@link #unwrapIndirections}), только объявителя под ними нет.
     * Массивы и указатели на функцию сюда не проходят: у первых нужен размер, у вторых —
     * сигнатура, и молча выдать их за что-то другое нельзя.
     */
    private Type abstractDeclaratorType(@NotNull TSNode declarator, @NotNull Type baseType) {
        Type type = baseType;
        TSNode current = declarator;
        while (!current.isNull() && isAbstractDeclarator(current)) {
            type = switch (current.getType()) {
                case "abstract_pointer_declarator" -> new PointerType(type);
                case "abstract_reference_declarator" -> new ReferenceType(type);
                default -> throw new UnsupportedParsingException(
                        "Unnamed parameter of this form is not supported: " + getCodePiece(declarator));
            };
            current = current.getChildByFieldName("declarator");
        }
        return type;
    }

    /** {@code const} у параметра стоит рядом с типом отдельным узлом, а не внутри него. */
    private void applyConstQualifier(TSNode node, Type type) {
        for (int i = 0; i < node.getChildCount(); i++) {
            TSNode child = node.getChild(i);
            if (child.getType().equals("type_qualifier") && getCodePiece(child).equals("const")) {
                type.setConst(true);
            }
        }
    }

    private CompoundStatement fromBlock(TSNode node) {
        var statements = ctx.createNodeBody(true);
        List<TSNode> children = new ArrayList<>();
        for (int i = 1; i < node.getChildCount() - 1; i++) {
            children.add(node.getChild(i));
        }
        for (TSNode child : expandDirectives(children)) {
            // Объявление типа внутри блока (enum, class, struct) завершается точкой с запятой,
            // которая лежит в дереве отдельным узлом рядом с ним, а не внутри него
            if (child.getType().equals(";") || isSkippedDirective(child)) {
                continue;
            }
            statements.add(parseTSNode(child));
        }
        return statements.build();
    }

    private CaseBlock fromSwitchGroup(TSNode switchGroup, List<TSNode> statementNodes) {
        Expression matchValue =
                (Expression) parseTSNode(getNamedChildWithoutExtras(switchGroup, 0));

        var statements = new ArrayList<Node>();

        for (TSNode statement : statementNodes) {
            statements.add(parseTSNode(statement));
        }

        CaseBlock caseBlock;
        if (endsWithoutFallthrough(statements)) {
            removeTrailingBreak(statements);
            caseBlock = new BasicCaseBlock(matchValue, new CompoundStatement(statements));
        }
        else {
            caseBlock = new FallthroughCaseBlock(matchValue, new CompoundStatement(statements));
        }

        return caseBlock;
    }

    /**
     * Ветка не проваливается в следующую, если кончается безусловным переходом: break, continue,
     * goto, return или throw.
     */
    private static boolean endsWithoutFallthrough(List<Node> statements) {
        return !statements.isEmpty() && (statements.getLast() instanceof JumpStatement
                || statements.getLast() instanceof ReturnStatement
                || statements.getLast() instanceof RaiseExceptionStatement);
    }

    /** Завершающий break ветки выражается типом ветки, а не узлом в её теле. */
    private static void removeTrailingBreak(List<Node> statements) {
        if (!statements.isEmpty() && statements.getLast() instanceof BreakStatement) {
            statements.removeLast();
        }
    }

    private Node fromSwitchStatement(TSNode switchNode) {
        Expression matchValue =
                (Expression) parseTSNode(getNamedChildWithoutExtras(switchNode.getChildByFieldName("condition"), 0));

        DefaultCaseBlock defaultCaseBlock = null;
        List<CaseBlock> cases = new ArrayList<>();

        TSNode switchBlock = switchNode.getChildByFieldName("body");
        // Комментарии самого тела switch расставляет CommentAttacher, а комментарии из
        // раскрытой директивы остаются при операторах своей ветки
        List<TSNode> members = namedMembers(switchBlock, 0).stream()
                .filter(member -> !member.isExtra() || !member.getParent().equals(switchBlock))
                .toList();
        for (int i = 0; i < members.size(); i++) {
            TSNode switchGroup = members.get(i);
            if (switchGroup.isExtra()) {
                // Комментарий из директивы перед первой веткой: ветки для него ещё нет
                continue;
            }
            boolean isDefault = getCodePiece(switchGroup.getChild(0)).equals("default");

            List<TSNode> statementNodes = new ArrayList<>(namedMembers(switchGroup, isDefault ? 0 : 1));
            // Директива внутри ветки обрывает case_statement в дереве tree-sitter: операторы
            // после неё лежат в теле switch рядом с веткой, и их надо вернуть в неё
            while (i + 1 < members.size() && !members.get(i + 1).getType().equals("case_statement")) {
                statementNodes.add(members.get(++i));
            }

            if (isDefault) {
                var statements = new ArrayList<Node>();

                for (TSNode statement : statementNodes) {
                    statements.add(parseTSNode(statement));
                }

                removeTrailingBreak(statements);
                defaultCaseBlock = new DefaultCaseBlock(new CompoundStatement(statements));
            }
            else {
                CaseBlock caseBlock = fromSwitchGroup(switchGroup, statementNodes);
                cases.add(caseBlock);
            }
        }

        return new SwitchStatement(matchValue, cases, defaultCaseBlock);
    }

    private Node fromContinueStatement(TSNode continueNode) {
        return new ContinueStatement();
    }

    private Node fromTryStatement(TSNode node) {
        Statement body = (Statement) parseTSNode(node.getChildByFieldName("body"));

        List<CatchClause> catchClauses = new ArrayList<>();
        for (int i = 0; i < getNamedChildCountWithoutExtras(node); i++) {
            TSNode child = getNamedChildWithoutExtras(node, i);
            if (child.getType().equals("catch_clause")) {
                catchClauses.add(fromCatchClause(child));
            }
        }

        return new ExceptionCatchStatement(body, catchClauses);
    }

    private CatchClause fromCatchClause(TSNode node) {
        List<Type> exceptionTypes = new ArrayList<>();
        SimpleIdentifier name = null;

        // У `catch (...)` в списке параметров нет объявления — только многоточие
        TSNode declaration = findNamedChild(node.getChildByFieldName("parameters"), "parameter_declaration");
        if (declaration != null) {
            // const и ссылка описывают способ передачи, а не сам тип исключения,
            // поэтому в модель попадает тип без них, а C++ дописывает их обратно при выводе
            exceptionTypes.add(fromType(declaration.getChildByFieldName("type")));

            TSNode declarator = declaration.getChildByFieldName("declarator");
            if (!declarator.isNull()) {
                name = (SimpleIdentifier) fromIdentifier(unwrapCatchDeclarator(declarator));
            }
        }

        if (name != null) {
            // Тип переменной исключения нужен уже при разборе тела ветви, а узла-объявления
            // у неё нет, поэтому обычный путь через BodyConstructor не подходит
            ctx.getScopeTable().registerCatchVariable(name, exceptionTypes);
        }

        Statement body = (Statement) parseTSNode(node.getChildByFieldName("body"));
        return new CatchClause(exceptionTypes, name, body);
    }

    private static TSNode unwrapCatchDeclarator(TSNode declarator) {
        while (declarator.getType().equals("reference_declarator") || declarator.getType().equals("pointer_declarator")) {
            declarator = getNamedChildWithoutExtras(declarator, 0);
        }
        return declarator;
    }

    @Nullable
    private static TSNode findNamedChild(TSNode node, String type) {
        for (int i = 0; i < getNamedChildCountWithoutExtras(node); i++) {
            if (getNamedChildWithoutExtras(node, i).getType().equals(type)) {
                return getNamedChildWithoutExtras(node, i);
            }
        }
        return null;
    }

    private Node fromThrowStatement(TSNode node) {
        if (getNamedChildCountWithoutExtras(node) == 0) {
            return new RaiseExceptionStatement();
        }
        return new RaiseExceptionStatement((Expression) parseTSNode(getNamedChildWithoutExtras(node, 0)));
    }

    private Node fromBreakStatement(TSNode breakNode) {
        return new BreakStatement();
    }

    private Loop fromWhile(TSNode node) {
        TSNode tsCond = node.getChildByFieldName("condition").getChild(1);
        Expression mtCond = (Expression) parseTSNode(tsCond);

        TSNode tsBody = node.getChildByFieldName("body");
        Statement mtBody = (Statement) parseTSNode(tsBody);

        if (mtCond instanceof BoolLiteral boolLiteral && boolLiteral.getValue()) {
            return new InfiniteLoop(mtBody, getLoopType(node));
        }

        return new WhileLoop(mtCond, mtBody);
    }

    private Loop fromDoWhile(TSNode node) {
        Statement body = (Statement) parseTSNode(node.getChildByFieldName("body"));
        Expression condition = (Expression) parseTSNode(node.getChildByFieldName("condition"));
        if (condition instanceof ParenthesizedExpression parenthesizedExpression) {
            condition = parenthesizedExpression.getExpression();
        }
        // Как и while (true): тип цикла сохраняет исходную запись
        if (condition instanceof BoolLiteral boolLiteral && boolLiteral.getValue()) {
            return new InfiniteLoop(body, getLoopType(node));
        }
        return new DoWhileLoop(condition, body);
    }

    private LoopType getLoopType(TSNode node) {
        return switch (node.getType()) {
            case "enhanced_for_statement", "for_statement" -> LoopType.FOR;
            case "while_statement" -> LoopType.WHILE;
            case "do_statement" -> LoopType.DO_WHILE;
            default -> throw new UnsupportedParsingException(String.format("Can't parse %s this code:\n%s", node.getType(), getCodePiece(node)));
        };
    }

    private Loop fromForStatement(TSNode node) {
        Node init = null;
        Expression condition = null;
        Expression update = null;

        if (!node.getChildByFieldName("initializer").isNull()) {
            List<TSNode> assignments = getChildrenByFieldName(node, "initializer");

            if (assignments.size() == 1) {
                init = parseTSNode(assignments.getFirst());
            }
            else if (assignments.size() > 1) {
                List<AssignmentStatement> assignmentStatements =
                        assignments.stream().map(
                                tsNode ->
                                        assignmentExpressionToStatement((AssignmentExpression) parseTSNode(tsNode))
                        ).toList();
                init = new MultipleAssignmentStatement(assignmentStatements);
            }
            else {
                throw new IllegalStateException("This should never occur");
            }
        }

        if (!node.getChildByFieldName("condition").isNull()) {
            condition = (Expression) parseTSNode(node.getChildByFieldName("condition"));
        }

        if (!node.getChildByFieldName("update").isNull()) {
            List<TSNode> updates = getChildrenByFieldName(node, "update");

            if (updates.size() == 1) {
                update = (Expression) parseTSNode(updates.getFirst());
            }
            else if (updates.size() > 1) {
                List<Expression> updateExpressions =
                        updates.stream().map(tsNode -> (Expression) parseTSNode(tsNode)).toList();
                update = new ExpressionSequence(updateExpressions);
            }
            else {
                throw new IllegalStateException("This should never occur");
            }
        }

        Statement body = (Statement) parseTSNode(node.getChildByFieldName("body"));

        if (init == null && condition == null && update == null) {
            return new InfiniteLoop(body, getLoopType(node));
        }

        RangeForLoop rangeFor = tryMakeRangeForLoop(init, condition, update, body);
        if (rangeFor != null) {
            return rangeFor;
        }

        return new GeneralForLoop(init, condition, update, body);
    }

    private AssignmentStatement assignmentExpressionToStatement(AssignmentExpression expression) {
        return new AssignmentStatement(expression.getLValue(), expression.getRValue());
    }

    @Nullable
    private RangeForLoop tryMakeRangeForLoop(Node init,
                                             Expression condition,
                                             Expression update,
                                             Statement body) {
        SimpleIdentifier loopVariable = null;
        Expression start = null;
        Expression stop = null;
        Expression step = null;
        boolean isExcludingEnd = false;

        if (init instanceof AssignmentExpression assignmentExpression
                && assignmentExpression.getLValue() instanceof SimpleIdentifier loopVariable_) {
            loopVariable = loopVariable_;
            start = assignmentExpression.getRValue();
        }
        // TODO: этот ужас нужно когда-нибудь переписать нормально
        else if (init instanceof VariableDeclaration variableDeclaration) {
            List<VariableDeclarator> declarators = List.of(variableDeclaration.getDeclarators());

            if (declarators.size() == 1) {
                VariableDeclarator declarator = declarators.getFirst();
                loopVariable = declarator.getIdentifier();

                Expression wrappedExpression = declarator.getRValue();
                if (wrappedExpression != null) {
                    if (wrappedExpression instanceof IntegerLiteral start_) {
                        start = start_;
                    }
                }
            }
        }

        if (condition instanceof BinaryComparison binaryComparison
                && (binaryComparison.getLeft().equals(loopVariable) || binaryComparison.getRight().equals(loopVariable))) {

            boolean isLoopVarLeft = binaryComparison.getLeft().equals(loopVariable);
            if (isLoopVarLeft) {
                stop = binaryComparison.getRight();
            } else {
                stop = binaryComparison.getLeft();
            }

            if (binaryComparison instanceof LtOp || binaryComparison instanceof GtOp) {
                isExcludingEnd = true;
            }
            else if (binaryComparison instanceof LeOp || binaryComparison instanceof GeOp) {
                isExcludingEnd = false;
            }
            else {
                // Т.к. binaryComparison может быть не только операцией больше/меньше, а еще
                // равно/не равно, то во втором случае нельзя организовать диапазон
                stop = null;
            }
        }

        step = switch (update) {
            case PostfixDecrementOp postfixDecrementOp -> new IntegerLiteral("-1");
            case PostfixIncrementOp postfixIncrementOp -> new IntegerLiteral("1");
            case PrefixDecrementOp prefixDecrementOp -> new IntegerLiteral("-1");
            case PrefixIncrementOp prefixIncrementOp -> new IntegerLiteral("1");
            case AssignmentExpression assignment -> {
                if (assignment.getAugmentedOperator() == AugmentedAssignmentOperator.ADD) {
                    yield assignment.getRValue();
                } else if (assignment.getAugmentedOperator() == AugmentedAssignmentOperator.SUB) {
                    yield new UnaryMinusOp(assignment.getRValue());
                } else {
                    yield null;
                }
            }
            default -> null;
        };

        if (start != null && stop != null && step != null && loopVariable != null) {
            Range range = new Range(start, stop, step, false, isExcludingEnd, Range.Direction.UNKNOWN);
            return new RangeForLoop(range, loopVariable, body);
        }

        return null;
    }

    private List<TSNode> getChildrenByFieldName(TSNode node, String fieldName) {
        List<TSNode> nodes = new ArrayList<>();

        for (int i = 0; i < node.getChildCount(); i++) {
            String currentNodeFieldName = node.getFieldNameForChild(i);
            if (currentNodeFieldName != null && currentNodeFieldName.equals(fieldName)) {
                nodes.add(node.getChild(i));
            }
        }

        return nodes;
    }

    private Node fromIfStatement(TSNode node) {
        // Берем ребенка под индексом 1, чтобы избежать захвата скобок, а значит
        // неправильного парсинга (получаем выражение в скобках в качестве условия, а не просто выражение)
        Expression condition = (Expression) parseTSNode(node.getChildByFieldName("condition").getChild(1));
        Node consequence = parseTSNode(node.getChildByFieldName("consequence"));
        Statement consequenceStmt;
        if (consequence instanceof HasVariableDeclaration) {
            consequenceStmt = ctx.createNodeBody().add(consequence).build();
        } else {
            consequenceStmt = (Statement) consequence;
        }

        TSNode alternativeNode = node.getChildByFieldName("alternative");
        if (alternativeNode.isNull()) {
            return new IfStatement(condition, consequenceStmt);
        }

        Statement alternative = (Statement) parseTSNode(alternativeNode.getChild(1));
        return new IfStatement(condition, consequenceStmt, alternative);
    }

    private Node fromConcatenatedString(TSNode node) {
        List<StringLiteral> literals = new ArrayList<>();
        for (int i = 0; i < getNamedChildCountWithoutExtras(node); i++) {
            literals.add(fromStringLiteral(getNamedChildWithoutExtras(node, i)));
        }
        StringBuilder val = new StringBuilder();
        for (StringLiteral s : literals) {
            val.append(s.getUnescapedValue());
        }
        return StringLiteral.fromUnescaped(val.toString(), StringLiteral.Type.NONE);
    }

    /**
     * Комментарий внутри директивы препроцессора ({@code #include <x> // c}) не переносится:
     * директивы в дереве не хранят исходной строки, и комментарию там нет места. Исключение —
     * код первой ветки условной директивы, который {@link #expandDirectives} переносит в дерево:
     * сквозь такую директиву поиск идёт дальше, как если бы её не было.
     */
    @Override
    protected boolean keepsUnparsedComment(TSNode comment) {
        boolean expandsBranches = getConfigParameter("skipUnknownPreprocDirectives").asBoolean();
        for (TSNode current = comment; !current.getParent().isNull(); current = current.getParent()) {
            TSNode parent = current.getParent();
            if (expandsBranches && isFirstBranchMember(parent, current)) {
                continue;
            }
            if (parent.getType().startsWith("preproc_")) {
                return false;
            }
        }
        return true;
    }

    private static boolean isFirstBranchMember(TSNode directive, TSNode child) {
        if (!CONDITIONAL_DIRECTIVES.contains(directive.getType())) {
            return false;
        }
        for (TSNode member : firstBranch(directive)) {
            if (member.equals(child)) {
                return true;
            }
        }
        return false;
    }

    private Comment fromComment(TSNode node) {
        String comment = getCodePiece(node);
        if (comment.startsWith("//")) {
            return Comment.fromUnescaped(comment.substring(2), CommentStyle.LINE);
        }
        // "/**/" — пустой блочный комментарий, а не документация
        if (comment.startsWith("/**") && comment.length() > 4) {
            return Comment.fromUnescaped(comment.substring(3, comment.length() - 2), CommentStyle.DOCUMENTATION);
        }
        return Comment.fromUnescaped(comment.substring(2, comment.length() - 2), CommentStyle.BLOCK);
    }

    private Node fromOffsetOf(TSNode node) {
        return new FunctionCall(new SimpleIdentifier("offsetof"), (Expression) parseTSNode(node.getChildByFieldName("type").getChildByFieldName("type")),
                (Expression) parseTSNode(node.getChildByFieldName("member")));
    }

    private Node fromCharLiteral(TSNode node) {
        return new CharacterLiteral(decodeCharacter(getCodePiece(getNamedChildWithoutExtras(node, 0))));
    }

    /**
     * Кодовая точка символьного литерала.
     * <p>
     * Брать первый символ текста нельзя: у экранированной последовательности первый символ —
     * обратная косая черта, поэтому {@code '\0'} читался как сам разделитель (92), а не как
     * ноль, и завершающий ноль в массиве символов было не отличить от обычной косой черты.
     * <p>
     * Экранирования Си, которых нет в Java ({@code \a}, {@code \v}, {@code \e},
     * {@code \?}), разбираются здесь, остальные — общим декодировщиком.
     */
    private static int decodeCharacter(String literal) {
        if (literal.length() < 2 || literal.charAt(0) != '\\') {
            return literal.isEmpty() ? 0 : literal.codePointAt(0);
        }
        return switch (literal.charAt(1)) {
            case 'a' -> 0x07;
            case 'v' -> 0x0B;
            case 'e' -> 0x1B;
            case '?' -> '?';
            default -> {
                String decoded = StringEscapeUtils.unescapeJava(literal);
                yield decoded.isEmpty() ? 0 : decoded.codePointAt(0);
            }
        };
    }

    private Node fromInitializerList(TSNode node) {
        List<Expression> expressions = new ArrayList<>();
        for (int i = 0; i < getNamedChildCountWithoutExtras(node); i++) {
            expressions.add((Expression) parseTSNode(getNamedChildWithoutExtras(node, i)));
        }
        return new ArrayLiteral(expressions);
    }

    private Node fromPointerExpression(TSNode node) {
        String op = getCodePiece(node);
        Expression argument = (Expression) parseTSNode(node.getChildByFieldName("argument"));
        if (op.startsWith("&")) {
            if (argument instanceof AddOp binOp) {
                Expression leftmost = binOp.getLeft();
                List<Expression> args = new ArrayList<>();
                args.add(binOp.getRight());
                while (leftmost instanceof AddOp leftmostOp) {
                    leftmost = leftmostOp.getLeft();
                    args.add(leftmostOp.getRight());
                }
                return new IndexExpression(leftmost, BinaryExpression.
                        fromManyOperands(args.reversed().toArray(new Expression[0]), 0, AddOp.class), true);
            }
            return new PointerPackOp(argument);
        } else if (op.startsWith("*")) {
            return new PointerUnpackOp(argument);
        } else {
            throw new UnsupportedParsingException("Unknown pointer expression: ".concat(op));
        }
    }

    private Node fromCastExpression(TSNode node) {
        Type type = fromType(node.getChildByFieldName("type"));
        Expression value = (Expression) parseTSNode(node.getChildByFieldName("value"));
        if (value instanceof ParenthesizedExpression p && p.getExpression() instanceof DivOp div && type instanceof IntType) {
            return new FloorDivOp(div.getLeft(), div.getRight());
        }
        return new CastTypeExpression(type, value);
    }

    private Node fromDeleteExpression(TSNode node) {
        String line = getCodePiece(node);
        return new DeleteExpression((Expression) parseTSNode(getNamedChildWithoutExtras(node, 0)), line.contains("[") && line.contains("]"));
    }

    private Node fromNewExpression(TSNode node) {
        Type type = fromType(node.getChildByFieldName("type"));

        TSNode placement = node.getChildByFieldName("placement");
        TSNode declarator = node.getChildByFieldName("declarator");
        TSNode arguments = node.getChildByFieldName("arguments");

        List<Expression> args = new ArrayList<>();
        TSNode childSource;
        if (!placement.isNull()) {
            childSource = placement;
        } else if (!arguments.isNull()) {
            childSource = arguments;
        } else if (!declarator.isNull()) {
            List<Expression> initList = new ArrayList<>();
            if (!arguments.isNull()) {
                for (int i = 0; i < getNamedChildCountWithoutExtras(arguments); i++) {
                    initList.add((Expression) parseTSNode(getNamedChildWithoutExtras(arguments, i)));
                }
            }
            List<Expression> dimensions = new ArrayList<>();
            dimensions.add((Expression) parseTSNode(getNamedChildWithoutExtras(declarator, 0)));
            while (!getNamedChildWithoutExtras(declarator, 1).isNull()
                    && getNamedChildWithoutExtras(declarator, 1).getType().equals("new_declarator")) {
                declarator = getNamedChildWithoutExtras(declarator, 1);
                dimensions.add((Expression) parseTSNode(getNamedChildWithoutExtras(declarator, 0)));
            }
            ArrayInitializer initializer = !initList.isEmpty() ? new ArrayInitializer(initList) : null;
            return new ArrayNewExpression(type, new Shape(dimensions.size(), dimensions.toArray(new Expression[0])), initializer);
        } else {
            throw new UnsupportedParsingException("No arguments for new expression");
        }
        for (int i = 0; i < getNamedChildCountWithoutExtras(childSource); i++) {
            args.add((Expression) parseTSNode(getNamedChildWithoutExtras(childSource, i)));
        }
        if (childSource == placement) {
            return new PlacementNewExpression(type, args);
        } else {
            return new ObjectNewExpression(type, args);
        }
    }

    private Node fromSizeOf(TSNode node) {
        TSNode inner = node.getChildByFieldName("value");
        if (inner.isNull()) {
            inner = node.getChildByFieldName("type");
        }
        return new SizeofExpression((Expression) parseTSNode(inner));
    }

    private Type fromTypeByString(String type) {
        return switch (type) {
            case "int" -> new IntType();
            case "int8_t" -> new IntType(8);
            case "uint8_t" -> new IntType(8, true);
            case "size_t", "uint64_t" -> new IntType(64, true);
            case "int16_t" -> new IntType(16);
            case "int32_t", "time32_t" -> new IntType(32);
            case "int64_t", "time64_t" -> new IntType(64);
            case "uint16_t" -> new IntType(16, true);
            case "uint32_t" -> new IntType(32, true);
            case "double" -> new FloatType(64);
            case "float" -> new FloatType(32);
            case "char" -> new CharacterType(8);
            case "wchar_t", "char16_t" -> new CharacterType(16);
            case "bool" -> new BooleanType();
            case "void" -> new NoReturn();
            case "string" -> new StringType(8);
            case "wstring", "u16string" -> new StringType(16);
            case "u32string" -> new StringType(32);
            // TODO: add support for symbol table
            default -> new Class(new SimpleIdentifier(type));
        };
    }

    /**
     * Тип из std по неквалифицированному имени, либо {@code null}, если имя не из известных:
     * {@code vector<int>} под {@code using namespace std} и {@code std::vector<int>} — один и
     * тот же тип, различие только в написании, и решать это различие должно одно место.
     */
    @Nullable
    private Type stdCollectionType(String name, List<Type> generic) {
        Type type1 = !generic.isEmpty() ? generic.getFirst() : new UnknownType();
        Type type2 = generic.size() > 1 ? generic.get(1) : new UnknownType();
        return switch (name) {
            // std::map упорядочен по ключу, std::unordered_map — нет: раньше оба вида
            // сводились к одному узлу, из-за чего порядок терялся при переводе
            case "map" -> new OrderedDictionaryType(type1, type2);
            case "unordered_map" -> new UnorderedDictionaryType(type1, type2);
            case "list", "vector", "array" -> new ListType(type1);
            case "set" -> new SetType(type1);
            case "string", "wstring" -> new StringType(8);
            case "u16string" -> new StringType(16);
            case "u32string" -> new StringType(32);
            default -> null;
        };
    }

    private String reprQualifiedIdentifier(QualifiedIdentifier ident) {
        if (ident.getScope() instanceof QualifiedIdentifier leftQualified) {
            return String.format("%s::%s", reprQualifiedIdentifier(leftQualified), ident.getMember().toString());
        } else if (ident.getScope() instanceof ScopedIdentifier scoped) {
            return String.format("%s::%s", String.join(".",
                    scoped.getScopeResolution().stream().map(Expression::toString).toList()), ident.getMember().toString());
        }
        return String.format("%s::%s", ident.getScope().toString(), ident.getMember().toString());
    }

    private Type fromType(TSNode node) {
        String type = getCodePiece(node);
        if (node.getType().equals("type_identifier") || node.getType().equals("primitive_type")) {
            return fromTypeByString(type);
        }
        else if (node.getType().equals("struct_specifier")) {
            // C-style ссылка на структуру по имени: struct Point p;
            return new Structure((Identifier) fromIdentifier(node.getChildByFieldName("name")));
        }
        else if (node.getType().equals("sized_type_specifier")) {
            return parseSizedTypeSpecifier(node);
        }
        else if (node.getType().equals("type_descriptor")) {
            Type inner;
            if (node.getChildByFieldName("type").getType().equals("sized_type_specifier")) {
                inner = parseSizedTypeSpecifier(node.getChildByFieldName("type"));
            } else {
                inner = fromType(node.getChildByFieldName("type"));
            }
            if (!node.getChildByFieldName("declarator").isNull()
                    && node.getChildByFieldName("declarator").getType().equals("abstract_pointer_declarator")) {
                if (inner instanceof NoReturn) {
                    return new PointerType(new UnknownType());
                }
                return new PointerType(inner);
            } else if (!node.getChildByFieldName("declarator").isNull()
                    && node.getChildByFieldName("declarator").getType().equals("abstract_reference_declarator")) {
                return new ReferenceType(inner);
            }
            return inner;
        } else if (node.getType().equals("template_function")) {
            // TODO: add support for symbol table
            Identifier ident = (Identifier) fromIdentifier(node.getChildByFieldName("name"));
            List<Type> subTypes = new ArrayList<>();
            TSNode arguments = node.getChildByFieldName("arguments");
            for (int i = 0; i < getNamedChildCountWithoutExtras(arguments); i++) {
                subTypes.add(fromType(getNamedChildWithoutExtras(arguments, i)));
            }
            return new GenericClass(ident, subTypes.toArray(new Type[0]));
        } else if (node.getType().equals("qualified_identifier")) {
            QualifiedIdentifier q;
            List<Type> generic = new ArrayList<>();
            if (node.getChildByFieldName("name").getType().equals("template_type")) {
                TSNode template = node.getChildByFieldName("name");
                SimpleIdentifier s = new SimpleIdentifier(getCodePiece(template.getChildByFieldName("name")));
                TSNode arguments = template.getChildByFieldName("arguments");
                for (int i = 0; i < getNamedChildCountWithoutExtras(arguments); i++) {
                    generic.add(fromType(getNamedChildWithoutExtras(arguments, i)));
                }
                q = new QualifiedIdentifier((Identifier) fromIdentifier(node.getChildByFieldName("scope")), s);
            } else {
                q = (QualifiedIdentifier) fromIdentifier(node);
            }
            String repr = reprQualifiedIdentifier(q);
            if (repr.startsWith("std::")) {
                Type stdType = stdCollectionType(repr.substring("std::".length()), generic);
                if (stdType != null) {
                    return stdType;
                }
            }
            // TODO: add support for symbol table
            if (generic.isEmpty()) {
                return new Class(q);
            }
            return new GenericClass(q, generic.toArray(new Type[0]));

        } else if (node.getType().equals("template_type")) {
            // Голый vector<int> — тот же тип, что std::vector<int>, но только там, где
            // пространство имён открыто директивой: без неё это пользовательский шаблон,
            // случайно названный так же, и подменять его std-коллекцией нельзя
            SimpleIdentifier name = new SimpleIdentifier(getCodePiece(node.getChildByFieldName("name")));
            List<Type> generic = new ArrayList<>();
            TSNode arguments = node.getChildByFieldName("arguments");
            for (int i = 0; i < getNamedChildCountWithoutExtras(arguments); i++) {
                generic.add(fromType(getNamedChildWithoutExtras(arguments, i)));
            }
            if (usesDefaultNamespace) {
                Type stdType = stdCollectionType(name.getName(), generic);
                if (stdType != null) {
                    return stdType;
                }
            }
            return new GenericClass(name, generic.toArray(new Type[0]));
        } else {
            return new UnknownType();
        }
    }

    private Type parseSizedTypeSpecifier(TSNode node) {
        String type = getCodePiece(node);
        String subType = node.getChildByFieldName("type").isNull() ? "int" : getCodePiece(node.getChildByFieldName("type"));

        if (type.matches(".*(long|int|short|unsigned|signed).*")) {
            boolean isUnsigned = false;
            int size = 32;
            if (type.contains("unsigned")) {
                isUnsigned = true;
            }
            if (type.contains("long")) {
                size *= (int) Math.pow(2, StringUtils.countMatches(type, "long"));
            } else if (type.contains("short")) {
                size = 16;
            }
            if (size > 64) {
                size = 64;
            }
            if (subType.equals("int") || subType.equals("short") || subType.equals("long")) {
                return new IntType(size, isUnsigned);
            } else if (subType.equals("char")) {
                return new CharacterType();
            } else {
                return new FloatType(size);
            }
        } else {
            throw new UnsupportedOperationException(String.format("Can't parse sized type %s this code:\n%s", node.getType(), getCodePiece(node)));
        }
    }

    private StringLiteral fromStringLiteral(TSNode node) {
        String strLiteral = getCodePiece(node);
        boolean isWide = strLiteral.toLowerCase().startsWith("l");
        strLiteral = strLiteral.substring(1, strLiteral.length() - 1);
        StringLiteral literal = StringLiteral.fromEscaped(strLiteral, StringLiteral.Type.NONE);
        if (isWide) {
            literal.setTypeCharSize(32);
        }
        return literal;
    }

    @NotNull
    private Literal fromUserDefinedLiteral(@NotNull TSNode node) {
        if (node.getChildByFieldName("number_literal").isNull()) {
            throw new UnsupportedParsingException("Only number literals are supported");
        }
        String value = getCodePiece(node.getChildByFieldName("number_literal"));
        String literalSuffix = getCodePiece(node.getChildByFieldName("literal_suffix"));

        if (literalSuffix.equals("f") || literalSuffix.equals("F")) {
            return new FloatLiteral(value, false);
        }

        throw new IllegalArgumentException(
                "Can't parse user defined literal with \"%s\" value and \"%s\" literal suffix".formatted(
                        value,
                        literalSuffix
                )
        );
    }

    @NotNull
    private ExpressionSequence fromSubscriptArgumentList(@NotNull TSNode node) {
        var arguments = new ArrayList<Expression>();
        for (int i = 0; i < getNamedChildCountWithoutExtras(node); i++) {
            TSNode tsArgument = getNamedChildWithoutExtras(node, i);
            Expression argument = (Expression) parseTSNode(tsArgument);
            arguments.add(argument);
        }
        return new ExpressionSequence(arguments);
    }

    @NotNull
    private IndexExpression fromSubscriptExpression(@NotNull TSNode node) {
        Expression argument = (Expression) parseTSNode(node.getChildByFieldName("argument"));
        ExpressionSequence indices = fromSubscriptArgumentList(node.getChildByFieldName("indices"));
        return new IndexExpression(argument, indices);
    }

    @NotNull
    private ExpressionSequence fromCommaExpression(@NotNull TSNode node) {
        var expressions = new ArrayList<Expression>();

        TSNode tsLeft = node.getChildByFieldName("left");
        expressions.add((Expression) parseTSNode(tsLeft));

        TSNode tsRight = node.getChildByFieldName("right");
        while (tsRight.getType().equals("comma_expression")) {
            tsLeft = tsRight.getChildByFieldName("left");
            expressions.add((Expression) parseTSNode(tsLeft));

            tsRight = tsRight.getChildByFieldName("right");
        }
        expressions.add((Expression) parseTSNode(tsRight));

        return new CommaExpression(expressions);
    }

    @NotNull
    private TernaryOperator fromConditionalExpression(@NotNull TSNode node) {
        Expression condition = (Expression) parseTSNode(node.getChildByFieldName("condition"));
        Expression consequence = (Expression) parseTSNode(node.getChildByFieldName("consequence"));
        Expression alternative = (Expression) parseTSNode(node.getChildByFieldName("alternative"));
        return new TernaryOperator(condition, consequence, alternative);
    }

    public Expression sanitizeFromStd(Expression expr) {
        if (expr instanceof QualifiedIdentifier qual && qual.getScope().equalsIdentifier("std")) {
            return qual.getMember();
        }
        return expr;
    }

    @NotNull
    private Node fromCallExpression(@NotNull TSNode node) {
        TSNode tsArguments = node.getChildByFieldName("arguments");
        List<Expression> arguments = new ArrayList<>();
        for (int i = 0; i < getNamedChildCountWithoutExtras(tsArguments); i++) {
            TSNode tsArgument = getNamedChildWithoutExtras(tsArguments, i);
            Expression argument = (Expression) parseTSNode(tsArgument);
            arguments.add(argument);
        }

        TSNode functionNode = node.getChildByFieldName("function");
        if (functionNode.getType().equals("field_expression")) {
            TSNode field = functionNode.getChildByFieldName("field");
            if (field.getType().equals("qualified_identifier") && fromIdentifier(field) instanceof QualifiedIdentifier qualified) {
                Expression object = (Expression) parseTSNode(functionNode.getChildByFieldName("argument"));
                if (functionNode.getChildByFieldName("operator").getType().equals("->")) {
                    return new PointerMethodCall(object, qualified.getScope(), qualified.getMember(), arguments);
                }
                return new MethodCall(object, qualified.getScope(), qualified.getMember(), arguments);
            }
        }
        Expression functionName = (Expression) parseTSNode(functionNode);
        Expression clearFunctionName = sanitizeFromStd(functionName);

        if (functionName instanceof ParenthesizedExpression p
                && p.getExpression() instanceof SimpleIdentifier ident
                && arguments.size() == 1) {
            return new CastTypeExpression(new Class(ident), arguments.getFirst());
        }

        if (clearFunctionName.toString().equals("pow") && arguments.size() == 2) {
            return new PowOp(arguments.getFirst(), arguments.getLast());
        }

        if (isBaseClassQualified(functionName)) {
            // A::f() в методе класса с единственным прямым предком A — вызов метода предка без
            // диспетчеризации, то же, что Java super.f() и Python super().f()
            return new MethodCall(new SuperClassReference(), ((QualifiedIdentifier) functionName).getMember(), arguments);
        }

        if (functionName instanceof ScopedIdentifier scoped && scoped.getScopeResolution().size() > 1) {
            List<SimpleIdentifier> object = scoped.getScopeResolution()
                    .subList(0, scoped.getScopeResolution().size() - 1);
            return new MethodCall(object.size() == 1 ? object.getFirst() : new ScopedIdentifier(object)
                    , scoped.getScopeResolution().getLast(), arguments);
        }
        if (functionName instanceof PointerMemberAccess pointerAccess) {
            return new PointerMethodCall(pointerAccess.getExpression(), pointerAccess.getMember(), arguments);
        }
        if (functionName instanceof MemberAccess memAccess) {
            return new MethodCall(memAccess.getExpression(), memAccess.getMember(), arguments);
        }

        if (clearFunctionName.toString().equals("printf")) {
            return new FormatPrint(arguments.getFirst(), arguments.subList(1, arguments.size()).toArray(new Expression[0]));
        }

        if (functionName.toString().equals("scanf") || clearFunctionName.toString().equals("scanf_s")) {
            return new FormatInput(arguments.getFirst(), arguments.subList(1, arguments.size()).toArray(new Expression[0]));
        }

        if ((clearFunctionName.toString().equals("puts") || clearFunctionName.toString().equals("puts_s")) && arguments.size() == 1) {
            return new PrintValues(arguments,
                    StringLiteral.fromUnescaped("", StringLiteral.Type.NONE),
                    StringLiteral.fromUnescaped("", StringLiteral.Type.NONE));
        }

        if (clearFunctionName.toString().equals("gets") || clearFunctionName.toString().equals("gets_s")) {
            return new PointerInputCommand(arguments.getFirst(), arguments.subList(1, arguments.size()));
        }

        String allocationFunction = clearFunctionName.toString();
        if ((allocationFunction.equals("malloc") || allocationFunction.equals("_malloc"))
                && arguments.size() == 1) {
            AllocationShape shape = allocationShape(arguments.getFirst());
            if (shape != null) {
                return new MemoryAllocationCall(shape.type(), shape.count(), false);
            }
        }

        if ((allocationFunction.equals("calloc") || allocationFunction.equals("_calloc"))
                && arguments.size() == 2) {
            Type type = sizeofType(arguments.getFirst());
            Expression count = arguments.getLast();
            if (type == null) {
                type = sizeofType(arguments.getLast());
                count = arguments.getFirst();
            }
            if (type != null) {
                return new MemoryAllocationCall(type, count, true);
            }
        }

        if (clearFunctionName.toString().equals("free") && arguments.size() == 1) {
            return new MemoryFreeCall(arguments.getFirst());
        }

        if (arguments.isEmpty() && functionName instanceof SimpleIdentifier name) {
            var scope = ctx.getScopeTable();
            if (scope.getVariableType(name) == null
                    && scope.findDeclaration(name, FunctionDeclaration.class).isEmpty()
                    && scope.findDeclaration(name, ClassDeclaration.class).orElse(null) instanceof ClassDeclaration cls) {
                return fromStackAllocation(tsArguments, cls.getTypeNode());
            }
        }
        return new FunctionCall(functionName, arguments);
    }

    private record AllocationShape(Type type, Expression count) {}

    private AllocationShape allocationShape(Expression expression) {
        Type directType = sizeofType(expression);
        if (directType != null) {
            return new AllocationShape(directType, new IntegerLiteral(1).remap(expression));
        }
        if (!(expression instanceof MulOp multiplication)) {
            return null;
        }
        Type leftType = sizeofType(multiplication.getLeft());
        if (leftType != null) {
            return new AllocationShape(leftType, multiplication.getRight());
        }
        Type rightType = sizeofType(multiplication.getRight());
        if (rightType != null) {
            return new AllocationShape(rightType, multiplication.getLeft());
        }
        return null;
    }

    private Type sizeofType(Expression expression) {
        if (expression instanceof SizeofExpression sizeOf && sizeOf.getExpression() instanceof Type type) {
            return type;
        }
        return null;
    }

    @NotNull
    private ParenthesizedExpression fromParenthesizedExpression(@NotNull TSNode node) {
        Expression expr = (Expression) parseTSNode(node.getChild(1));
        return new ParenthesizedExpression(expr);
    }

    @NotNull
    private UnaryExpression fromUnaryExpression(@NotNull TSNode node) {
        Expression argument = (Expression) parseTSNode(node.getChildByFieldName("argument"));
        return switch (getCodePiece(node.getChild(0))) {
            case "!", "not" -> new NotOp(argument);
            case "~" -> new InversionOp(argument);
            case "-" -> new UnaryMinusOp(argument);
            case "+" -> new UnaryPlusOp(argument);
            default -> throw new UnsupportedOperationException();
        };
    }

    @NotNull
    private UnaryExpression fromUpdateExpression(@NotNull TSNode node) {
        String code = getCodePiece(node);

        if (code.endsWith("++")) {
            return new PostfixIncrementOp((Expression) parseTSNode(node.getChild(0)));
        }
        else if (code.startsWith("++")) {
            return new PrefixIncrementOp((Expression) parseTSNode(node.getChild(1)));
        }
        else if (code.endsWith("--")) {
            return new PostfixDecrementOp((Expression) parseTSNode(node.getChild(0)));
        }
        else if (code.startsWith("--")) {
            return new PrefixDecrementOp((Expression) parseTSNode(node.getChild(1)));
        }

        throw new IllegalArgumentException();
    }

    @NotNull
    private Node fromBinaryExpression(@NotNull TSNode node) {
        if (ctx.check("binaryRecursive", -1)) {
            ctx.set("binaryRecursive", node.getEndByte());
        }
        Expression left = (Expression) parseTSNode(node.getChildByFieldName("left"));
        Expression right = (Expression) parseTSNode(node.getChildByFieldName("right"));
        TSNode operator = node.getChildByFieldName("operator");
        if (ctx.check("binaryRecursive", node.getEndByte())) {
            ctx.set("binaryRecursive", -1);
        }

        return switch (getCodePiece(operator)) {
            case "+" -> new AddOp(left, right);
            case "-" -> new SubOp(left, right);
            case "*" -> new MulOp(left, right);
            case "/" -> new DivOp(left, right);
            case "%" -> new ModOp(left, right);
            case "<" -> new LtOp(left, right);
            case ">" -> new GtOp(left, right);
            case "==" -> {
                EqOp eq = new EqOp(left, right);
                if (eq.getLeft() instanceof FunctionCall call
                        && call.getArguments().size() == 1
                        && call.getFunction() instanceof GenericUserType type
                        && type.getTypeParameters().length == 1
                        && type.getName().toString().equals("dynamic_cast")
                        && right instanceof NullLiteral
                ) {
                    yield new NotOp(new ParenthesizedExpression(new InstanceOfOp(call.getArguments().getFirst(), type.getTypeParameters()[0])));
                }

                if (eq.getLeft() instanceof PointerPackOp leftPtr && eq.getRight() instanceof PointerPackOp rightPtr ) {
                    yield new ReferenceEqOp(leftPtr.getArgument(), rightPtr.getArgument(), false);
                }
                // TODO: add type checking

                yield eq;
            }
            case "!=" -> {
                NotEqOp neq = new NotEqOp(left, right);
                if (neq.getLeft() instanceof FunctionCall call
                        && call.getArguments().size() == 1
                        && call.getFunction() instanceof GenericUserType type
                        && type.getTypeParameters().length == 1
                        && type.getName().toString().equals("dynamic_cast")
                        && right instanceof NullLiteral
                ) {
                    yield new InstanceOfOp(call.getArguments().getFirst(), type.getTypeParameters()[0]);
                }
                if (neq.getLeft() instanceof PointerPackOp leftPtr && neq.getRight() instanceof PointerPackOp rightPtr) {
                    yield new ReferenceEqOp(leftPtr.getArgument(), rightPtr.getArgument(), false);
                }
                yield neq;
            }
            case ">=" -> new GeOp(left, right);
            case "<=" -> new LeOp(left, right);
            case "&&", "and" -> new ShortCircuitAndOp(left, right);
            case "||", "or" -> new ShortCircuitOrOp(left, right);
            case "&" -> new BitwiseAndOp(left, right);
            case "|" -> new BitwiseOrOp(left, right);
            case "^" -> new XorOp(left, right);
            case "<<" -> {
                LeftShiftOp lshift = new LeftShiftOp(left, right);
                if (ctx.check("binaryRecursive", -1)) {
                    Expression fName = lshift.getLeftmost();
                    List<Expression> exprs = lshift.getRecursivePlainOperands();
                    boolean isEndl = sanitizeFromStd(exprs.getLast()).equalsIdentifier("endl");
                    if (sanitizeFromStd(fName).equalsIdentifier("cout")) {
                        yield new PrintValues(exprs.subList(1, exprs.size() - (isEndl ? 1 : 0)),
                                StringLiteral.fromUnescaped("", StringLiteral.Type.NONE),
                                StringLiteral.fromUnescaped(isEndl ? "\n" : "", StringLiteral.Type.NONE)
                        );
                    } else if (sanitizeFromStd(fName).equalsIdentifier("cin")) {
                        yield new InputCommand(exprs.subList(1, exprs.size()));
                    }
                }
                yield lshift;
            }
            case ">>" -> {
                var rshift = new RightShiftOp(left, right);
                if (ctx.check("binaryRecursive", -1)) {
                    Expression fName = rshift.getLeftmost();
                    List<Expression> exprs = rshift.getRecursivePlainOperands();
                    if (sanitizeFromStd(fName).equalsIdentifier("cin")) {
                        yield new InputCommand(exprs.subList(1, exprs.size()));
                    }
                }
                yield rshift;
            }
            case "<=>" -> new ThreeWayComparisonOp(left, right);
            default -> throw new UnsupportedOperationException(String.format("Can't parse operator %s", getCodePiece(operator)));
        };
    }

    @NotNull
    private Declaration fromDeclaration(@NotNull TSNode node) {
        TSNode typeNode = node.getChildByFieldName("type");
        Type mainType = fromType(typeNode);

        int i = 0;

        while (!"type".equals(node.getFieldNameForChild(i))) {
            TSNode currentNode = getNamedChildWithoutExtras(node, i);
            if (currentNode.getType().equals("type_qualifier") && getCodePiece(currentNode).equals("const")) {
                mainType.setConst(true);
            }
            i++;
        }

        var declarators = new ArrayList<VariableDeclaration>();
        var prototypes = new ArrayList<TSNode>();
        for (i += 1; i < getNamedChildCountWithoutExtras(node); i++) {
            TSNode tsDeclarator = getNamedChildWithoutExtras(node, i);
            if (isFunctionPrototypeDeclarator(tsDeclarator)) {
                prototypes.add(tsDeclarator);
                continue;
            }
            var decl = fromDeclarator(tsDeclarator, mainType);
            if (decl != null) {
                declarators.add(decl);
            }
        }
        if (!prototypes.isEmpty()) {
            // Одно объявление на несколько прототипов (int f(int), g(void);) или прототип
            // вперемешку с переменными (int a, f(int);) — законный, но редкий Си: узла под
            // несколько объявлений сразу нет, и выдавать одно из них за всё объявление нельзя
            if (prototypes.size() > 1 || !declarators.isEmpty()) {
                throw new UnsupportedParsingException(
                        "Declaration combines a function prototype with other declarators: "
                                + getCodePiece(node));
            }
            return fromFunctionPrototype(node, prototypes.getFirst(), mainType);
        }

        SeparatedVariableDeclaration sepDecl = new SeparatedVariableDeclaration(declarators);
        if (sepDecl.canBeReduced()) {
            return sepDecl.reduce();
        }
        return sepDecl;
    }

    /**
     * Прототип ли это функции: {@code int f(int);} — объявление без тела.
     * <p>
     * Отличается от переменной-указателя на функцию ({@code int (*f)(int);}) тем, что имя стоит
     * прямо в {@code function_declarator}: у указателя там {@code parenthesized_declarator}, и
     * объявляется именно переменная, а не функция. Обёртки указателей и ссылок снимаются, потому
     * что возвращаемый тип оборачивает объявитель: {@code int *g(int);} — тоже прототип.
     */
    private boolean isFunctionPrototypeDeclarator(@NotNull TSNode declarator) {
        TSNode current = declarator;
        while (!current.isNull()) {
            if (current.getType().equals("function_declarator")) {
                TSNode name = current.getChildByFieldName("declarator");
                return !name.isNull() && !name.getType().equals("parenthesized_declarator");
            }
            if (!current.getType().equals("pointer_declarator")
                    && !current.getType().equals("reference_declarator")) {
                return false;
            }
            current = current.getChildByFieldName("declarator");
        }
        return false;
    }

    /**
     * Прототип свободной функции. Собирается тем же путём, что и заголовок определения
     * ({@link #fromFunction}): тот же {@code function_declarator}, только вместо тела точка с
     * запятой. Одинаковость важна не сама по себе — по совпадению имени и сигнатуры таблица
     * областей видимости узнаёт в прототипе и определении одну и ту же функцию.
     */
    private FunctionDeclaration fromFunctionPrototype(@NotNull TSNode node,
                                                      @NotNull TSNode declarator,
                                                      @NotNull Type returnType) {
        if (hasConstQualifier(node)) {
            returnType.setConst(true);
        }
        DeclaratorWithType unwrapped = unwrapIndirections(declarator, returnType);
        TSNode functionDeclarator = unwrapped.declarator();

        Identifier name = (Identifier) fromIdentifier(functionDeclarator.getChildByFieldName("declarator"));
        List<DeclarationArgument> parameters = fromFunctionParameters(
                functionDeclarator.getChildByFieldName("parameters"));

        var declaration = new FunctionDeclaration(name, unwrapped.type(), List.of(), parameters);
        declaration.setModifiers(freeFunctionModifiers(node));
        return declaration;
    }

    /**
     * Объявитель без обёрток указателей и ссылок вместе с типом, накопленным из этих обёрток.
     */
    private record DeclaratorWithType(TSNode declarator, Type type) {}

    /**
     * Снимает обёртки указателей и ссылок с объявителя (int* p, int& r, int *&f()).
     * Внешняя обёртка применяется к базовому типу первой, поэтому int *&f() даёт ссылку на указатель.
     */
    private DeclaratorWithType unwrapIndirections(@NotNull TSNode declarator, Type baseType) {
        Type type = baseType;
        TSNode current = declarator;

        while (!current.isNull()) {
            if (current.getType().equals("pointer_declarator")) {
                type = new PointerType(type instanceof NoReturn ? new UnknownType() : type);
            } else if (current.getType().equals("reference_declarator")) {
                type = new ReferenceType(type);
            } else {
                break;
            }
            // const в самой обёртке относится к ней, а не к цели: int * const p
            if (hasConstQualifier(current)) {
                type.setConst(true);
            }
            current = innerDeclarator(current);
        }

        return new DeclaratorWithType(current, type);
    }

    private TSNode innerDeclarator(@NotNull TSNode declarator) {
        TSNode inner = declarator.getChildByFieldName("declarator");
        if (!inner.isNull() || getNamedChildCountWithoutExtras(declarator) == 0) {
            return inner;
        }
        // У reference_declarator вложенный объявитель не помечен полем
        return getNamedChildWithoutExtras(declarator, getNamedChildCountWithoutExtras(declarator) - 1);
    }

    /**
     * Явная инициализация объекта на стеке: Box a(1). Конструктор вызывается прямо в объявлении,
     * поэтому у объявителя вместо значения стоит список аргументов.
     */
    private ObjectNewExpression fromStackAllocation(@NotNull TSNode argumentList, Type type) {
        List<Expression> arguments = new ArrayList<>();
        for (int i = 0; i < getNamedChildCountWithoutExtras(argumentList); i++) {
            arguments.add((Expression) parseTSNode(getNamedChildWithoutExtras(argumentList, i)));
        }
        var expression = new ObjectNewExpression((Type) type.freshClone(), arguments);
        expression.setStackAllocated(true);
        return expression;
    }

    //has size effects
    private VariableDeclaration fromDeclarator(@NotNull TSNode tsDeclarator, Type mainType) {
        if (tsDeclarator.getType().equals("type_qualifier") && getCodePiece(tsDeclarator).equals("const")) {
            mainType.setConst(true);
        } else if (tsDeclarator.getType().equals("array_declarator")) {
            List<Expression> dimensions = new ArrayList<>();
            TSNode arrayDimension = tsDeclarator;
            while (!arrayDimension.isNull() && arrayDimension.getType().equals("array_declarator")) {
                if (!arrayDimension.getChildByFieldName("size").isNull()) {
                    dimensions.add((Expression) parseTSNode(arrayDimension.getChildByFieldName("size")));
                } else {
                    dimensions.add(null);
                }
                arrayDimension = arrayDimension.getChildByFieldName("declarator");
            }
            Collections.reverse(dimensions);
            mainType = new ArrayType(mainType, dimensions.size(), dimensions);
            return new VariableDeclaration(mainType, new VariableDeclarator((SimpleIdentifier) parseTSNode(arrayDimension)));
        } else if (tsDeclarator.getType().equals("init_declarator")) {
            TSNode tsVariableName = tsDeclarator.getChildByFieldName("declarator");
            Type type = mainType;

            if (tsVariableName.getType().equals("pointer_declarator")
                    || tsVariableName.getType().equals("reference_declarator")) {
                DeclaratorWithType unwrapped = unwrapIndirections(tsVariableName, mainType);
                type = unwrapped.type();
                tsVariableName = unwrapped.declarator();
            } else if (tsVariableName.getType().equals("array_declarator")) {
                List<Expression> dimensions = new ArrayList<>();
                TSNode arrayDimension = tsVariableName;
                while (!arrayDimension.isNull() && arrayDimension.getType().equals("array_declarator")) {
                    if (!arrayDimension.getChildByFieldName("size").isNull()) {
                        dimensions.add((Expression) parseTSNode(arrayDimension.getChildByFieldName("size")));
                    } else {
                        dimensions.add(null);
                    }
                    arrayDimension = arrayDimension.getChildByFieldName("declarator");
                }
                Collections.reverse(dimensions);
                type = new ArrayType(mainType, dimensions.size(), dimensions);
                tsVariableName = arrayDimension;
            }
            TSNode tsValue = tsDeclarator.getChildByFieldName("value");

            SimpleIdentifier variableName = (SimpleIdentifier) parseTSNode(tsVariableName);
            boolean emptyObjectList = type instanceof UserType && tsValue.getType().equals("initializer_list")
                    && getNamedChildCountWithoutExtras(tsValue) == 0;
            Expression value = tsValue.getType().equals("argument_list") || emptyObjectList
                    ? fromStackAllocation(tsValue, type)
                    : (Expression) parseTSNode(tsValue);
            if (value instanceof PlainCollectionLiteral col) {
                if (mainType instanceof PlainCollectionType arrayType) {
                    col.setTypeHint((Type) arrayType.getItemType().freshClone());
                } else {
                    col.setTypeHint((Type) mainType.freshClone());
                }
            }

            VariableDeclarator declarator = new VariableDeclarator(variableName, value);
            return new VariableDeclaration(type, declarator);
        } else if (tsDeclarator.getType().equals("pointer_declarator")
                || tsDeclarator.getType().equals("reference_declarator")) {
            DeclaratorWithType unwrapped = unwrapIndirections(tsDeclarator, mainType);
            // Объявитель под указателями и ссылками может быть составным: int* a[5]
            return fromDeclarator(unwrapped.declarator(), unwrapped.type());
        } else {
            return new VariableDeclaration(mainType,
                    new VariableDeclarator((SimpleIdentifier) fromIdentifier(tsDeclarator)));
        }
        return null;
    }

    /**
     * Квалифицированное имя вида {@code Color::RED}, где {@code Color} — видимое перечисление,
     * а {@code RED} — его константа.
     */
    private boolean isEnumConstantAccess(QualifiedIdentifier qualified) {
        if (!(qualified.getScope() instanceof SimpleIdentifier owner)) {
            return false;
        }
        return ctx.getScopeTable()
                .findDeclaration(owner, EnumDeclaration.class)
                .map(declaration -> ((EnumDeclaration) declaration).hasConstant(qualified.getMember()))
                .orElse(false);
    }

    private QualifiedIdentifier rightToLeftQualified(Identifier left, Identifier right) {
        if (right instanceof QualifiedIdentifier rightQualified) {
            SimpleIdentifier ident = (SimpleIdentifier) rightQualified.getScope();
            QualifiedIdentifier newLeft = new QualifiedIdentifier(left, ident);
            return rightToLeftQualified(newLeft, rightQualified.getMember());
        }
        return new QualifiedIdentifier(left, (SimpleIdentifier) right);
    }

    @NotNull
    private Node fromIdentifier(@NotNull TSNode node) {
        if (node.getType().equals("identifier") || node.getType().equals("field_identifier") || node.getType().equals("namespace_identifier") || node.getType().equals("type_identifier")) {
            return new SimpleIdentifier(getCodePiece(node));
        } else if (node.getType().equals("qualified_identifier")) {
            Identifier right = (Identifier) fromIdentifier(node.getChildByFieldName("name"));
            SimpleIdentifier left = (SimpleIdentifier) fromIdentifier(node.getChildByFieldName("scope"));
            QualifiedIdentifier qualified = rightToLeftQualified(left, right);
            // Color::RED — это то же обращение к константе перечисления, что Color.RED в
            // Java и Python, поэтому в дереве оно представляется одинаково
            if (isEnumConstantAccess(qualified)) {
                return new MemberAccess(qualified.getScope(), qualified.getMember());
            }
            return qualified;
        } else if (node.getType().equals("field_expression")) {
            Node treeNode = parseTSNode(node.getChildByFieldName("argument"));
            String operator = node.getChild(1).getType();
            boolean isPointer = operator.equals("->");
            boolean isPointerToMember = operator.equals(".*") || operator.equals("->*");
            if (treeNode instanceof SimpleIdentifier ident && !isPointer && !isPointerToMember) {
                return new MemberAccess(ident, (SimpleIdentifier) fromIdentifier(node.getChildByFieldName("field")));
            } else if (treeNode instanceof ScopedIdentifier ident && !isPointer && !isPointerToMember) {
                List<SimpleIdentifier> identList = new ArrayList<>(ident.getScopeResolution());
                Identifier fieldIdent = (Identifier) fromIdentifier(node.getChildByFieldName("field"));
                if (fieldIdent instanceof SimpleIdentifier sIdent) {
                    identList.add(sIdent);
                } else if (fieldIdent instanceof ScopedIdentifier scopedIdent) {
                    identList.addAll(scopedIdent.getScopeResolution());
                } else if (fieldIdent instanceof QualifiedIdentifier) {
                    throw new UnsupportedParsingException("Unsupported scoped and qualified identifier combination");
                }
                return new ScopedIdentifier(identList).toMemberAccess();
            } else {
                if (isPointerToMember) {
                    return new PointerToMemberAccess(
                            (Expression) parseTSNode(node.getChildByFieldName("argument")),
                            (SimpleIdentifier) parseTSNode(node.getChildByFieldName("field")),
                            operator.equals("->*")
                    );
                }
                if (isPointer) {
                    return new PointerMemberAccess((Expression) parseTSNode(node.getChildByFieldName("argument")), (SimpleIdentifier) parseTSNode(node.getChildByFieldName("field")));
                }
                return new MemberAccess((Expression) parseTSNode(node.getChildByFieldName("argument")), (SimpleIdentifier) parseTSNode(node.getChildByFieldName("field")));
            }
        } else {
            throw new UnsupportedParsingException("Unknown identifier: " + node.getType());
        }
    }

    @NotNull
    private Expression fromAssignmentExpression(@NotNull TSNode node) {
        Expression left = (Expression) parseTSNode(node.getChildByFieldName("left"));
        Expression right = (Expression) parseTSNode(node.getChildByFieldName("right"));

        String operatorType = node.getChildByFieldName("operator").getType();
        AugmentedAssignmentOperator augmentedAssignmentOperator = switch (operatorType) {
            case "=" -> AugmentedAssignmentOperator.NONE;
            case "+=" -> AugmentedAssignmentOperator.ADD;
            case "-=" -> AugmentedAssignmentOperator.SUB;
            case "*=" -> AugmentedAssignmentOperator.MUL;
            // Возможно тип AugmentedAssignmentOperator надо определять исходя из типа аргументов
            case "/=" -> AugmentedAssignmentOperator.DIV;
            case "&=" -> AugmentedAssignmentOperator.BITWISE_AND;
            case "|=" -> AugmentedAssignmentOperator.BITWISE_OR;
            case "^=" -> AugmentedAssignmentOperator.BITWISE_XOR;
            case "<<=" -> AugmentedAssignmentOperator.BITWISE_SHIFT_LEFT;
            case ">>=" -> AugmentedAssignmentOperator.BITWISE_SHIFT_RIGHT;
            case "%=" -> AugmentedAssignmentOperator.MOD;
            default -> throw new IllegalStateException("Unexpected augmented assignment type: " + operatorType);
        };

        if (left instanceof PointerUnpackOp ptrOp) {
            if (ptrOp.getArgument() instanceof ParenthesizedExpression p && p.getExpression() instanceof AddOp binOp) {
                Expression leftmost = binOp.getLeft();
                List<Expression> args = new ArrayList<>();
                args.add(binOp.getRight());
                while (leftmost instanceof AddOp op) {
                    leftmost = op.getLeft();
                    args.add(op.getRight());
                }
                left = new IndexExpression(leftmost, BinaryExpression.
                        fromManyOperands(args.reversed().toArray(new Expression[0]), 0, AddOp.class), true);
            } else if (isExpressionMode()) {
                return right;
            }
        }

        return new AssignmentExpression(left, right, augmentedAssignmentOperator);
    }

    @NotNull
    private NumericLiteral fromNumberLiteral(@NotNull TSNode node) {
        String value = getCodePiece(node);
        if (value.contains(".")) {
            return new FloatLiteral(value);
        }
        return new IntegerLiteral(value);
    }

    @NotNull
    private Node fromTranslationUnit(@NotNull TSNode node) {
        // Через BodyConstructor, как тело любого блока: так объявления верхнего уровня попадают
        // в таблицу областей по мере разбора. Без этого классы единицы трансляции в ней не
        // значились вовсе, и иерархия наследования C++ оставалась пустой
        BodyConstructor nodes = ctx.createNodeBody(false);
        Node entryPoint = null;
        for (TSNode currNode : namedMembers(node, 0)) {
            if (isSkippedDirective(currNode)) {
                continue;
            }
            Node n = parseTSNode(currNode);
            nodes.add(n);
            if (n instanceof FunctionDefinition functionDefinition
                    && functionDefinition.getName().toString().equals("main")
            ) {
                entryPoint = n;
                if (getConfigParameter("translationUnitMode").equalsValue("simple")) {
                    nodes.getNodes();
                    return new ProgramEntryPoint(List.of(functionDefinition.getBody().getNodes()), n);
                }
            }
        }
        return new ProgramEntryPoint(nodes.getNodes(), entryPoint);
    }

    @NotNull
    private Node fromExpressionStatement(@NotNull TSNode node) {
        if (getNamedChildWithoutExtras(node, 0).isNull()) {
            return new ExpressionStatement(null);
        }
        Expression expr = (Expression) parseTSNode(getNamedChildWithoutExtras(node, 0));
        if (expr instanceof AssignmentExpression assignmentExpression) {
            return assignmentExpression.toStatement();
        }
        return new ExpressionStatement(expr);
    }

    private final CppImportResolver importResolver = new CppImportResolver();

    @Override
    protected ImportResolver getImportResolver() {
        return importResolver;
    }
}
