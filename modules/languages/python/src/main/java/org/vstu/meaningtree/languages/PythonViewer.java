package org.vstu.meaningtree.languages;

import org.jetbrains.annotations.Nullable;
import org.vstu.meaningtree.MeaningTree;
import org.vstu.meaningtree.exceptions.MeaningTreeException;
import org.vstu.meaningtree.exceptions.UnsupportedViewingException;
import org.vstu.meaningtree.languages.helpers.ContextualNodeRenderer;
import org.vstu.meaningtree.languages.helpers.LabeledJumpLowerer;
import org.vstu.meaningtree.languages.helpers.MeaningTreeTransformations;
import org.vstu.meaningtree.languages.helpers.ResourceContextLowerer;
import org.vstu.meaningtree.languages.support.features.*;
import org.vstu.meaningtree.languages.utils.PythonSpecificFeatures;
import org.vstu.meaningtree.languages.utils.Tab;
import org.vstu.meaningtree.nodes.*;
import org.vstu.meaningtree.nodes.declarations.*;
import org.vstu.meaningtree.nodes.declarations.components.DeclarationArgument;
import org.vstu.meaningtree.nodes.declarations.components.InheritanceSpecifier;
import org.vstu.meaningtree.nodes.declarations.components.PropertyAccessor;
import org.vstu.meaningtree.nodes.declarations.components.VariableDeclarator;
import org.vstu.meaningtree.nodes.definitions.*;
import org.vstu.meaningtree.nodes.definitions.components.DefinitionArgument;
import org.vstu.meaningtree.nodes.enums.AugmentedAssignmentOperator;
import org.vstu.meaningtree.nodes.enums.DeclarationModifier;
import org.vstu.meaningtree.nodes.expressions.*;
import org.vstu.meaningtree.nodes.expressions.bitwise.InversionOp;
import org.vstu.meaningtree.nodes.expressions.calls.ConstructorCall;
import org.vstu.meaningtree.nodes.expressions.calls.FunctionCall;
import org.vstu.meaningtree.nodes.expressions.calls.MethodCall;
import org.vstu.meaningtree.nodes.expressions.comparison.*;
import org.vstu.meaningtree.nodes.expressions.comprehensions.Comprehension;
import org.vstu.meaningtree.nodes.expressions.comprehensions.ContainerBasedComprehension;
import org.vstu.meaningtree.nodes.expressions.comprehensions.RangeBasedComprehension;
import org.vstu.meaningtree.nodes.expressions.identifiers.*;
import org.vstu.meaningtree.nodes.expressions.literals.*;
import org.vstu.meaningtree.nodes.expressions.logical.NotOp;
import org.vstu.meaningtree.nodes.expressions.logical.ShortCircuitAndOp;
import org.vstu.meaningtree.nodes.expressions.math.AddOp;
import org.vstu.meaningtree.nodes.expressions.math.SubOp;
import org.vstu.meaningtree.nodes.expressions.newexpr.ArrayNewExpression;
import org.vstu.meaningtree.nodes.expressions.newexpr.ObjectNewExpression;
import org.vstu.meaningtree.nodes.expressions.other.*;
import org.vstu.meaningtree.nodes.expressions.pointers.PointerPackOp;
import org.vstu.meaningtree.nodes.expressions.pointers.PointerUnpackOp;
import org.vstu.meaningtree.nodes.expressions.unary.*;
import org.vstu.meaningtree.nodes.io.FormatInput;
import org.vstu.meaningtree.nodes.io.FormatPrint;
import org.vstu.meaningtree.nodes.memory.MemoryAllocationCall;
import org.vstu.meaningtree.nodes.memory.MemoryFreeCall;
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
import org.vstu.meaningtree.nodes.statements.conditions.components.FallthroughCaseBlock;
import org.vstu.meaningtree.nodes.statements.exceptions.ExceptionCatchStatement;
import org.vstu.meaningtree.nodes.statements.exceptions.RaiseExceptionStatement;
import org.vstu.meaningtree.nodes.statements.exceptions.components.CatchClause;
import org.vstu.meaningtree.nodes.statements.loops.*;
import org.vstu.meaningtree.nodes.statements.loops.control.BreakStatement;
import org.vstu.meaningtree.nodes.statements.loops.control.ContinueStatement;
import org.vstu.meaningtree.nodes.types.*;
import org.vstu.meaningtree.nodes.types.builtin.*;
import org.vstu.meaningtree.nodes.types.containers.*;
import org.vstu.meaningtree.nodes.types.containers.components.Shape;
import org.vstu.meaningtree.utils.Label;
import org.vstu.meaningtree.utils.analysis.imports.PythonLibraryImportRegistry;
import org.vstu.meaningtree.utils.modules.ImportBuffer;
import org.vstu.meaningtree.utils.modules.ImportPathConverter;
import org.vstu.meaningtree.utils.tokens.OperatorToken;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;


public class PythonViewer extends LanguageViewer {
    public PythonViewer(LanguageTranslator translator) {
        super(translator);
        configureSupportAndRenderers();
    }

    @Override
    protected MeaningTree preprocessTree(MeaningTree tree) {
        return MeaningTreeTransformations.apply(tree, List.of(
                // `with` не совмещается с `except` в одном операторе, поэтому ресурсы java-try
                // уходят во вложенный `with` — конструкции владения в Python больше нет
                ResourceContextLowerer::nest,
                // Сначала уходят break, выходящие из switch: после следующего прохода break без
                // метки в ветке match означает уже выход из цикла, как в Python
                PythonSwitchBreakLowerer::lower,
                lowered -> LabeledJumpLowerer.lower(lowered, false)
        ));
    }

    private void configureSupportAndRenderers() {
        registerTabRenderer(ProgramEntryPoint.class, this::entryPointToString);
        registerTabRenderer(AssignmentExpression.class, (node, tab) -> assignmentExpressionToString(node));
        registerTabRenderer(BinaryComparison.class, (node, tab) -> comparisonToString(node));
        registerTabRenderer(BinaryExpression.class, (node, tab) -> binaryOpToString(node));
        registerTabRenderer(IfStatement.class, this::conditionToString);
        registerTabRenderer(ExceptionCatchStatement.class, this::exceptionCatchToString);
        registerTabRenderer(CatchClause.class, this::catchClauseToString);
        registerTabRenderer(ResourceContextStatement.class, this::resourceContextToString);
        registerTabRenderer(RaiseExceptionStatement.class, (node, tab) -> raiseToString(node));
        registerTabRenderer(PointerPackOp.class, (node, tab) -> pointerPackToString(node));
        registerTabRenderer(PointerUnpackOp.class, (node, tab) -> pointerUnpackToString(node));
        registerTabRenderer(UnaryExpression.class, (node, tab) -> unaryToString(node));
        registerTabRenderer(CompoundStatement.class, this::blockToString);
        registerTabRenderer(CompoundComparison.class, (node, tab) -> compoundComparisonToString(node));
        registerTabRenderer(Type.class, (node, tab) -> typeToString(node));
        registerTabRenderer(FormatPrint.class, (node, tab) -> callsToString(node));
        registerTabRenderer(FormatInput.class, (node, tab) -> callsToString(node));
        registerTabRenderer(Identifier.class, (node, tab) -> identifierToString(node));
        registerTabRenderer(IndexExpression.class, (indexExpr, tab) ->
                String.format("%s[%s]", toString(indexExpr.getExpression()), toString(indexExpr.getIndex())));
        registerTabRenderer(MemberAccess.class, (memAccess, tab) ->
                String.format("%s.%s", toString(memAccess.getExpression()), toString(memAccess.getMember())));
        registerTabRenderer(TernaryOperator.class, (ternary, tab) ->
                String.format("%s if %s else %s", toString(ternary.getThenExpr()), toString(ternary.getCondition()), toString(ternary.getElseExpr())));
        registerTabRenderer(ParenthesizedExpression.class, (paren, tab) -> String.format("(%s)", toString(paren.getExpression())));
        registerTabRenderer(ObjectNewExpression.class, (node, tab) -> callsToString(node));
        registerTabRenderer(ArrayNewExpression.class, (node, tab) -> callsToString(node));
        registerTabRenderer(MemoryAllocationCall.class, (node, tab) -> toString(node.toNew()));
        registerTabRenderer(MemoryFreeCall.class, (node, tab) -> toString(node.toDelete()));
        registerTabRenderer(FunctionCall.class, (node, tab) -> callsToString(node));
        registerTabRenderer(BreakStatement.class, (node, tab) -> "break");
        registerTabRenderer(DeleteStatement.class, (node, tab) -> String.format("del %s", toString(node.getTarget())));
        registerTabRenderer(ScopeDeclarationStatement.class, (node, tab) -> String.format(
                "%s %s",
                node.getKind() == ScopeDeclarationStatement.Kind.GLOBAL ? "global" : "nonlocal",
                node.getNames().stream().map(this::toString).collect(Collectors.joining(", "))
        ));
        registerTabRenderer(DeleteExpression.class, (node, tab) -> toString(node.toStatement()));
        registerTabRenderer(Range.class, (node, tab) -> rangeToString(node));
        registerTabRenderer(ContinueStatement.class, (node, tab) -> "continue");
        registerTabRenderer(ConstructorCall.class, (node, tab) -> String.format("super().__init__(%s)", argumentsToString(node.getArguments())));
        registerTabRenderer(Comment.class, (node, tab) -> commentToString(node));
        registerTabRenderer(Literal.class, (node, tab) -> literalToString(node));
        registerTabRenderer(SizeofExpression.class, (node, tab) -> callsToString(node));
        registerTabRenderer(ListUnpackingVariableDeclaration.class, (node, tab) -> listUnpackingVariableToString(node));
        registerTabRenderer(ListUnpackingAssignmentStatement.class, (node, tab) -> listUnpackingAssignmentToString(node));
        registerTabRenderer(AssignmentStatement.class, (node, tab) -> assignmentToString(node));
        registerTabRenderer(VariableDeclaration.class, (node, tab) -> variableDeclarationToString(node));
        registerTabRenderer(ForLoop.class, this::loopToString);
        registerTabRenderer(InfiniteLoop.class, this::loopToString);
        registerTabRenderer(WhileLoop.class, this::loopToString);
        registerTabRenderer(DoWhileLoop.class, this::loopToString);
        registerTabRenderer(SwitchStatement.class, this::loopToString);
        registerTabRenderer(CaseBlock.class, this::caseBlockToString);
        registerTabRenderer(MethodDefinition.class, (node, tab) -> functionToString(node, tab));
        registerRenderer(PropertyAccessor.class, this::propertyAccessorToString);
        registerRenderer(InheritanceSpecifier.class, specifier -> toString(specifier.getParentType()));
        registerTabRenderer(GeneratorDefinition.class, this::generatorToString);
        registerTabRenderer(FunctionDefinition.class, (node, tab) -> functionToString(node, tab));
        registerTabRenderer(ObjectConstructorDefinition.class, this::objectConstructorToString);
        registerTabRenderer(ObjectDestructorDefinition.class, this::objectDestructorToString);
        registerTabRenderer(ClassDeclaration.class, this::classDeclToString);
        registerTabRenderer(IteratorDefinition.class, this::iteratorToString);
        registerTabRenderer(ClassDefinition.class, this::classToString);
        registerTabRenderer(EnumDeclaration.class, this::enumToString);
        registerTabRenderer(EnumConstantDeclaration.class, (constant, tab) -> enumConstantToString(constant));
        registerTabRenderer(StructureDeclaration.class, this::structDeclToString);
        registerTabRenderer(StructureDefinition.class, this::structToString);
        registerTabRenderer(FunctionDeclaration.class, this::functionDeclarationToString);
        registerTabRenderer(Import.class, (node, tab) -> importToString(node));
        registerTabRenderer(ExpressionStatement.class, (node, tab) -> toString(node));
        registerTabRenderer(ReturnStatement.class, (node, tab) -> returnToString(node));
        registerTabRenderer(YieldStatement.class, (node, tab) -> yieldToString(node));
        registerTabRenderer(ArrayInitializer.class, (node, tab) -> arrayInitializerToString(node));
        registerTabRenderer(DefinitionArgument.class, (node, tab) -> definitionArgumentToString(node));
        // Объявление пакета — не импорт: оно говорит, где лежит сам файл, а не что он
        // подключает. В Python такого объявления нет, поэтому оно просто исчезает
        registerTabRenderer(PackageDeclaration.class, (node, tab) -> "");
        registerTabRenderer(CommaExpression.class, (node, tab) -> String.join(", ", node.getExpressions().stream().map(this::toString).toList().toArray(new String[0])));
        registerTabRenderer(ExpressionSequence.class, (node, tab) -> String.join(", ", node.getExpressions().stream().map(this::toString).toList().toArray(new String[0])));
        registerTabRenderer(MultipleAssignmentStatement.class, (node, tab) -> assignmentToString(node));
        registerTabRenderer(ChainedAssignmentStatement.class, (node, tab) -> chainedAssignmentToString(node));
        registerTabRenderer(CastTypeExpression.class, (node, tab) -> callsToString(node));
        registerTabRenderer(Comprehension.class, (node, tab) -> comprehensionToString(node));
        registerTabRenderer(EmptyStatement.class, (node, tab) -> emptyStatementToString(node));

        registerPreRenderPreparation(UnaryExpression.class, parenFiller::process);
        registerPreRenderPreparation(BinaryExpression.class, parenFiller::process);
        registerPreRenderPreparation(IndexExpression.class, parenFiller::process);
        registerPreRenderPreparation(TernaryOperator.class, parenFiller::process);
        registerPreRenderPreparation(CastTypeExpression.class, parenFiller::process);
        registerPreRenderPreparation(QualifiedIdentifier.class, parenFiller::process);
        registerPreRenderPreparation(MemberAccess.class, parenFiller::process);
        registerPreRenderPreparation(AssignmentExpression.class, node -> (AssignmentExpression) parenFiller.process(node));

        registerUnsupportedFeature(new PointerSubtractionInUnpackFeature());
        registerUnsupportedFeature(new PointerToMemberOperatorFeature());
        registerUnsupportedFeature(new LabeledLoopFeature());
        registerUnsupportedFeature(new StatementJumpFeature());
        registerUnsupportedFeature(new ConstructorDelegationFeature());
        // Параметр без имени бывает только в прототипе C/C++; здесь функция объявляется
        // вместе с телом, и безымянного параметра не существует
        registerUnsupportedFeature(new UnnamedParameterFeature());
        registerUnsupportedFeature(new PointerTypeFeature());
        registerUnsupportedFeature(new ConstInFunctionSignatureFeature());
        registerUnsupportedFeature(FallthroughCaseBlock.class);
    }

    /**
     * Вывод групп перегрузок. Группировка локальна для рендерящегося тела, поэтому одинаково
     * работает и при переводе с разбором исходника, и при генерации из готового дерева.
     */
    private final PythonOverloadDispatcher overloadDispatcher = new PythonOverloadDispatcher(this);

    /**
     * Собирать ли одноимённые определения тела в один диспетчер.
     * <p>
     * Зависит от языка, из которого дерево получено. В Java и C++ одноимённые определения — это
     * перегрузки, и вывести их подряд нельзя: в Python до вызова дожило бы только последнее.
     * А вот в самом Python второй {@code def} того же имени и означает «живёт последний»,
     * поэтому там их надо оставить как есть — иначе перевод Python → Python поменял бы смысл
     * программы, сделав достижимым определение, которое было затенено.
     * <p>
     * Дерево неизвестного происхождения считается допускающим перегрузки: метка
     * {@link Label#ORIGIN} проставляется при разборе и переживает сериализацию, поэтому её
     * отсутствие означает дерево, собранное программно, а не разобранный Python.
     */
    private boolean groupsOverloads() {
        return origin == null
                || !origin.hasLabel(Label.ORIGIN)
                || origin.getLabel(Label.ORIGIN).attributeAsInt() != PythonTranslator.ID;
    }

    private <T extends Node> void registerTabRenderer(Class<T> nodeType, ContextualNodeRenderer<T, Tab> renderer) {
        registerRenderer(nodeType, (T node, Tab tab) -> renderer.render(node, tab == null ? new Tab() : tab));
    }

    public String toString(Tab tab, Node ... nodes) {
        StringBuilder builder = new StringBuilder();
        for (int i = 0; i < nodes.length; i++) {
            builder.append(toString(nodes[i], tab));
            if (i != nodes.length - 1) {
                builder.append("\n");
                builder.append(tab);
            }
        }
        return builder.toString();
    }

    /**
     * Второй путь диспетчеризации — с отступом. Идёт через {@link #renderPrepared}, иначе
     * узлы, отрендеренные этим путём (в Python — почти всё дерево), не попадут в стек кадров
     * и {@code ctx.isInNode(...)} начнёт врать.
     */
    public String toString(Node node, Tab tab) {
        Node preparedNode = applyPreRenderPreparations(node);
        return renderPrepared(preparedNode, tab);
    }

    private String emptyStatementToString(EmptyStatement emptyStatement) {
        return "pass";
    }

    private String definitionArgumentToString(DefinitionArgument arg) {
        if (arg.isListUnpacking()) {
            return "*%s".formatted(toString(arg.getInitialExpression()));
        } else if (arg.isDictUnpacking()) {
            return "**%s".formatted(toString(arg.getInitialExpression()));
        } else if (arg.hasVisibleName()) {
            return "%s=%s".formatted(toString(arg.getName()), toString(arg.getInitialExpression()));
        } else {
            return toString(arg.getInitialExpression());
        }
    }

    public String pointerPackToString(PointerPackOp ptr) {
        return toString(ptr.getArgument());
    }

    public String pointerUnpackToString(PointerUnpackOp ptr) {
        if (ptr.getArgument() instanceof SubOp) {
            throw new UnsupportedViewingException("Subtraction of pointers cannot be converted to indexing");
        }
        return toString(ptr.getArgument());
    }

    private String toString(ExpressionStatement stmt) {
        if (stmt.getExpression() == null) {
            return "\n";
        }
        if (stmt.getExpression() instanceof AssignmentExpression assignment) {
            return toString(assignment.toStatement());
        }
        return toString(stmt.getExpression());
    }

    private String comprehensionToString(Comprehension compr) {
        char startBracket = '[';
        char endBracket = ']';
        if (compr.getItem() instanceof KeyValuePair || compr.getItem() instanceof Comprehension.SetItem) {
            startBracket = '{';
            endBracket = '}';
        }

        StringBuilder comprehension = new StringBuilder();
        comprehension.append(startBracket);
        if (compr.getItem() instanceof KeyValuePair pair) {
            comprehension.append(String.format("%s: %s", toString(pair.key()), toString(pair.value())));
        } else if (compr.getItem() instanceof Comprehension.SetItem item) {
            comprehension.append(toString(item.value()));
        } else if (compr.getItem() instanceof Comprehension.ListItem item) {
            comprehension.append(toString(item.value()));
        } else {
            throw new UnsupportedViewingException("Unknown comprehension");
        }
        comprehension.append(' ');
        if (compr instanceof RangeBasedComprehension rangeBased) {
            Range range = rangeBased.getRange();

            comprehension.append(
                    String.format(
                            "for %s in %s",
                            toString(rangeBased.getRangeVariableIdentifier()),
                            rangeFunctionToString(range)
                    )
            );
        } else if (compr instanceof ContainerBasedComprehension containered) {
            comprehension.append(String.format("for %s in %s", toString(containered.getContainerItemDeclaration()), toString(containered.getContainerExpression())));
        }
        if (compr.hasCondition()) {
            comprehension.append(' ');
            comprehension.append(String.format("if %s", toString(compr.getCondition())));
        }
        comprehension.append(endBracket);
        return comprehension.toString();
    }

    private String returnToString(ReturnStatement returnStmt) {
        Expression expression = returnStmt.getExpression();
        return (expression != null) ? "return %s".formatted(toString(expression)) : "return";
    }

    /**
     * Имя пользовательского типа вместе с цепочкой вложенности: {@code Outer.Inner}. Печатать
     * везде {@code getName()} значило бы терять квалификацию, которую записал парсер — в том
     * числе ту, что была в исходном коде. {@code identifierToString} уже склеивает и
     * {@code ScopedIdentifier}, и {@code QualifiedIdentifier} через точку.
     * <p>
     * Исключение — тело класса вне методов (список базовых классов, аннотации полей): оно
     * выполняется до того, как имя внешнего класса связывается в модуле, поэтому
     * {@code class Dog(Outer.Animal)} внутри {@code Outer} дал бы {@code NameError}. Там видно
     * простое имя из собираемого пространства имён класса. Внутри метода наоборот: голое
     * {@code Inner} уже не разрешается, нужна квалификация.
     */
    private String userTypeName(UserType type) {
        if (ctx.isInNode(ClassDefinition.class) && !ctx.isInNode(FunctionDefinition.class)) {
            return identifierToString(type.getName());
        }
        return identifierToString(type.getQualifiedName());
    }

    private String identifierToString(Identifier identifier) {
        if (identifier instanceof Alias alias) {
            return String.format("%s as %s", toString(alias.getRealName()), toString(alias.getAlias()));
        } else if (identifier instanceof SelfReference) {
            return "self";
        } else if (identifier instanceof SuperClassReference) {
            return "super()";
        } else if (identifier instanceof SimpleIdentifier ident) {
            return ident.getName();
        } else if (identifier instanceof ScopedIdentifier scopedIdent) {
            return String.join(".", scopedIdent.getScopeResolution().stream().map(this::identifierToString).toList().toArray(new String[0]));
        } else if (identifier instanceof QualifiedIdentifier qualifiedIdent) {
            return String.format("%s.%s", identifierToString(qualifiedIdent.getScope()), identifierToString(qualifiedIdent.getMember()));
        }
        return identifier.toString();
    }

    private boolean isLibraryInclude(Include include) {
        return include.getIncludeType() == Include.IncludeType.POINTY_BRACKETS_FORM
                || include.getResolverMetadata().map(ImportResolverMetadata::isLibrary).orElse(false);
    }

    private String importToString(Import importStmt) {
        return switch (importStmt) {
            case ImportMembersFromModule importMembersFromModule ->
                    String.format(
                            "from %s import %s",
                            toString(importMembersFromModule.getModuleName()),
                            importMembersFromModule
                                    .getMembers()
                                    .stream()
                                    .map(this::toString)
                                    .collect(Collectors.joining(", "))
                    );
            case ImportAllFromModule importAllFromModule ->
                    String.format(
                            "from %s import *",
                            toString(importAllFromModule.getModuleName())
                    );
            case ImportModules importModules ->
                    String.format(
                            "import %s",
                            importModules
                                    .getModulesNames()
                                    .stream()
                                    .map(this::toString)
                                    .collect(Collectors.joining(", "))
                    );
            case ImportModule importModule ->
                    String.format("import %s", toString(importModule.getModuleName()));
            // #include именует файл, а не модуль: имя модуля собирается из пути со снятым
            // расширением. Точнее без резолва по проекту не сказать (см. ImportResolver).
            // Подключение стандартной библиотеки C++ (<vector>, <cmath>) исчезает: в Python
            // и коллекции, и математика встроены, и import vector был бы мусором
            case Include incl -> isLibraryInclude(incl)
                    ? ""
                    : String.format(
                            "import %s",
                            ImportPathConverter.filePathToDottedName(incl.getFileName().getUnescapedValue())
                    );
            default -> throw new IllegalStateException("Unexpected import type: " + importStmt);
        };
    }

    private String functionDeclarationToString(FunctionDeclaration decl, Tab tab) {
        // Обёртка живёт только на время отрисовки, поэтому размечается самим объявлением
        if (decl instanceof MethodDeclaration method) {
            return toString(new MethodDefinition(method, new CompoundStatement().remap(decl)).remap(decl), tab);
        }
        return toString(new FunctionDefinition(decl, new CompoundStatement().remap(decl)).remap(decl), tab);
    }

    private String listUnpackingVariableToString(ListUnpackingVariableDeclaration decl) {
        return "%s = %s".formatted(String.join(", ",
                decl.getVariableNames().stream().map(this::toString).toArray(String[]::new)),
                toString(decl.getValue())
        );
    }

    private String listUnpackingAssignmentToString(ListUnpackingAssignmentStatement decl) {
        return "%s = %s".formatted(String.join(", ",
                        decl.getVariableNames().stream().map(this::toString).toArray(String[]::new)),
                toString(decl.getValue())
        );
    }

    private String yieldToString(YieldStatement statement) {
        if (!statement.hasValue()) {
            return "yield";
        }
        return "yield %s%s".formatted(statement.isDelegated() ? "from " : "", toString(statement.getValue()));
    }

    /**
     * Генератор отрисовывается как обычная функция: в Python выдача — родная конструкция.
     * Возвращаемый тип надевается обратно ({@code Iterator[T]}), потому что узел хранит тип
     * элемента, а не тип последовательности.
     */
    private String generatorToString(GeneratorDefinition generator, Tab tab) {
        Type element = generator.getElementType();
        String returnType = element == null || element instanceof UnknownType
                ? null
                : "Iterator[%s]".formatted(toString(element));
        return functionToString(generator, tab, returnType);
    }

    /**
     * Класс-итератор отрисовывается как есть, а протокол Python дописывается сверху:
     * {@code __iter__} возвращает сам объект, {@code __next__} спрашивает «есть ли следующий»
     * и переводит его отрицательный ответ в {@code StopIteration}. Тело класса при этом не
     * перестраивается — методы остаются под своими именами, и перевод получается дословным.
     * <p>
     * Интерфейс итератора из списка родителей убирается: в Python он ничего не даёт, а его
     * упоминание потребовало бы импорта из {@code typing}.
     */
    private String iteratorToString(IteratorDefinition def, Tab tab) {
        ClassDeclaration decl = def.getDeclaration();
        List<InheritanceSpecifier> parents = decl.getInheritanceSpecifiers().stream()
                .filter(specifier -> !isIteratorInterface(specifier.getParentType()))
                .toList();

        StringBuilder builder = new StringBuilder();
        if (parents.isEmpty()) {
            builder.append("class %s:\n".formatted(toString(decl.getName())));
        } else {
            builder.append("class %s(%s):\n".formatted(toString(decl.getName()),
                    String.join(", ", parents.stream().map(this::toString).toList())));
        }
        builder.append(toString(def.getBody(), tab));

        Tab memberTab = tab.up();
        Tab bodyTab = memberTab.up();
        builder.append("\n\n");
        builder.append(memberTab.concat("def __iter__(self):\n"));
        builder.append(bodyTab.concat("return self\n"));
        builder.append("\n");
        builder.append(memberTab.concat("def __next__(self):\n"));
        builder.append(bodyTab.concat("if not self.%s():\n".formatted(def.getHasNextMethod().getName())));
        builder.append(bodyTab.up().concat("raise StopIteration\n"));
        builder.append(bodyTab.concat("return self.%s()\n".formatted(def.getNextMethod().getName())));
        return builder.toString();
    }

    private boolean isIteratorInterface(Type parent) {
        return parent instanceof UserType user && user.getName().getName().equals("Iterator");
    }

    private String classToString(ClassDefinition def, Tab tab) {
        StringBuilder builder = new StringBuilder();
        ClassDeclaration decl = (ClassDeclaration) def.getDeclaration();
        if (decl.getInheritanceSpecifiers().isEmpty()) {
            builder.append(String.format("class %s:\n", toString(decl.getName())));
        } else {
            builder.append(String.format("class %s(%s):\n", toString(decl.getName()), String.join(", ", decl.getInheritanceSpecifiers().stream().map(this::toString).toList())));
        }
        builder.append(toString(def.getBody(), tab));
        return builder.toString();
    }

    private String classDeclToString(ClassDeclaration decl, Tab tab) {
        return toString(new ClassDefinition(decl, new CompoundStatement().remap(decl)).remap(decl), tab);
    }

    /**
     * Перечисление транслируется в класс, унаследованный от {@code enum.Enum}. Константам без
     * явного значения выдается {@code auto()}: пустое присваивание в Python недопустимо.
     * Нужные имена откладываются в контекст импортов — их допишет точка входа программы.
     */
    private String enumToString(EnumDeclaration decl, Tab tab) {
        Tab constantTab = tab.up();
        List<String> constants = new ArrayList<>();
        boolean needsAuto = false;
        for (EnumConstantDeclaration constant : decl.getConstants()) {
            needsAuto |= !constant.hasValue();
            constants.add(constantTab.concat(toString(constant)));
        }
        if (constants.isEmpty()) {
            constants.add(constantTab.concat("pass"));
        }

        List<Identifier> importedMembers = new ArrayList<>();
        importedMembers.add(new SimpleIdentifier("Enum").remap(decl));
        if (needsAuto) {
            importedMembers.add(new SimpleIdentifier("auto").remap(decl));
        }
        ctx.imports().preserveImport(new ImportMembersFromModule(
                new SimpleIdentifier("enum").remap(decl),
                importedMembers
        ).remap(decl));

        return "class %s(Enum):\n%s".formatted(toString(decl.getName()), String.join("\n", constants));
    }

    private String enumConstantToString(EnumConstantDeclaration constant) {
        return "%s = %s".formatted(toString(constant.getName()),
                constant.hasValue() ? toString(constant.getValue()) : "auto()");
    }

    /**
     * Структура транслируется в класс, помеченный декоратором dataclass. Сам декоратор без
     * {@code from dataclasses import dataclass} нерабочий, поэтому импорт откладывается в
     * контекст: точка входа допишет его в шапку программы, если его там еще нет.
     */
    private String structToString(StructureDefinition def, Tab tab) {
        ctx.imports().preserveImport(new ImportMembersFromModule(
                new SimpleIdentifier("dataclasses").remap(def),
                new SimpleIdentifier("dataclass").remap(def)
        ).remap(def));
        return String.format("@dataclass\n%s%s", tab, classToString(def, tab));
    }

    private String structDeclToString(StructureDeclaration decl, Tab tab) {
        return toString(new StructureDefinition(decl, new CompoundStatement().remap(decl)).remap(decl), tab);
    }

    private String functionToString(Definition func, Tab tab) {
        return functionToString(func, tab, null);
    }

    /**
     * @param renderedReturnType готовая запись возвращаемого типа, если она не выводится из
     *                           объявления напрямую. Нужна генератору: его объявление хранит
     *                           тип элемента, а в исходнике стоит тип последовательности.
     */
    private String functionToString(Definition func, Tab tab, @Nullable String renderedReturnType) {
        StringBuilder function = new StringBuilder();
        FunctionDeclaration decl = (FunctionDeclaration) func.getDeclaration();
        PropertyAccessor accessor = decl instanceof MethodDeclaration method
                ? method.getPropertyAccessor() : null;
        List<Annotation> annotations = decl.getAnnotations();
        int accessorIndex = accessor == null ? -1
                : Math.min(accessor.getAnnotationIndex(), annotations.size());
        for (int i = 0; i <= annotations.size(); i++) {
            if (i == accessorIndex) {
                function.append("@").append(toString(accessor)).append("\n").append(tab);
            }
            if (i == annotations.size()) break;
            Annotation anno = annotations.get(i);
            if (anno.getArguments().length != 0) {
                function.append(String.format("@%s(%s)\n%s", toString(anno.getFunctionExpression()), argumentsToString(Arrays.asList(anno.getArguments())), tab));
            } else {
                function.append(String.format("@%s\n%s", toString(anno.getFunctionExpression()), tab));
            }
        }
        if (decl.getModifiers().contains(DeclarationModifier.STATIC)
                && !decl.getAnnotations().stream().anyMatch(an ->
                an.getName().equalsIdentifier("classmethod") || an.getName().equalsIdentifier("staticmethod"))
        ) {
            function.append(String.format("@staticmethod\n%s", tab));
        }
        function.append("def ");
        function.append(toString(decl.getName()));
        function.append("(");
        if (decl instanceof MethodDeclaration methodDecl
                && !methodDecl.getModifiers().contains(DeclarationModifier.STATIC)
                && ctx.isInNode(ClassDefinition.class)
        ) {
            function.append("self");
        }
        List<DeclarationArgument> declArgs = decl.getArguments();
        for (int i = 0; i < declArgs.size(); i++) {
            if (function.charAt(function.length() - 1) != '(') {
                function.append(", ");
            }
            DeclarationArgument arg = declArgs.get(i);
            if (arg.isListUnpacking()) {
                function.append('*');
            } else if (arg.isDictUnpacking()) {
                function.append("**");
            }
            function.append(toString(arg.getName()));
            if (isAnnotated(arg.getType())
                    && !arg.isListUnpacking()
                    && !arg.isDictUnpacking()) {
                function.append(": ");
                function.append(toString(arg.getType()));
            }
            if (isAnnotated(arg.getElementType()) && (arg.isListUnpacking() || arg.isDictUnpacking())) {
                function.append(": ");
                function.append(toString(arg.getElementType()));
            }
            if (arg.hasInitialExpression() && !arg.isListUnpacking() && !arg.isDictUnpacking()) {
                function.append(" = ");
                function.append(toString(arg.getInitialExpression()));
            }
        }
        function.append(")");
        if (renderedReturnType != null) {
            function.append(" -> ");
            function.append(renderedReturnType);
        } else if (isAnnotated(decl.getReturnType())
                && !(decl instanceof ObjectConstructorDeclaration || decl instanceof ObjectDestructorDeclaration)) {
            function.append(" -> ");
            function.append(toString(decl.getReturnType()));
        }
        function.append(":\n");
        if (func instanceof MethodDefinition methodDef) {
            function.append(toString(methodDef.getBody(), tab));
            function.append("\n");
        } else if (func instanceof FunctionDefinition funcDef) {
            function.append(toString(funcDef.getBody(), tab));
            function.append("\n\n");
        }
        return function.toString();
    }

    private String propertyAccessorToString(PropertyAccessor accessor) {
        if (accessor.isPropertyDefinition()) {
            return "property";
        }
        String suffix = switch (accessor.getKind()) {
            case GETTER -> "getter";
            case SETTER -> "setter";
            case DELETER -> "deleter";
        };
        return toString(accessor.getPropertyName()) + "." + suffix;
    }

    private String objectDestructorToString(ObjectDestructorDefinition destructor, Tab tab) {
        MethodDeclaration declaration = destructor.getDeclaration();
        ObjectDestructorDefinition pythonDestructor = new ObjectDestructorDefinition(
                declaration.getOwner(),
                new SimpleIdentifier("__del__").remap(declaration.getName()),
                declaration.getAnnotations(),
                declaration.getModifiers(),
                destructor.getBody()
        ).remap(destructor);
        pythonDestructor.getDeclaration().setPropertyAccessor(declaration.getPropertyAccessor());
        return functionToString(pythonDestructor, tab);
    }

    private String objectConstructorToString(ObjectConstructorDefinition constructor, Tab tab) {
        MethodDeclaration declaration = constructor.getDeclaration();
        ObjectConstructorDefinition pythonConstructor = new ObjectConstructorDefinition(
                declaration.getOwner(),
                new SimpleIdentifier("__init__").remap(declaration.getName()),
                declaration.getAnnotations(),
                declaration.getModifiers(),
                declaration.getArguments(),
                constructor.getBody()
        ).remap(constructor);
        pythonConstructor.getDeclaration().setPropertyAccessor(declaration.getPropertyAccessor());
        return functionToString(pythonConstructor, tab);
    }

    private String assignmentToString(MultipleAssignmentStatement stmtSequence) {
        AugmentedAssignmentOperator augOp = stmtSequence.getStatements().getFirst().getAugmentedOperator();
        String operator = switch (augOp) {
            case ADD -> "+=";
            case SUB -> "-=";
            case MUL -> "*=";
            case DIV -> "/=";
            case FLOOR_DIV -> "//=";
            case BITWISE_AND -> "&=";
            case BITWISE_OR -> "|=";
            case BITWISE_XOR -> "^=";
            case BITWISE_SHIFT_LEFT -> "<<=";
            case BITWISE_SHIFT_RIGHT -> ">>=";
            case MOD -> "%=";
            case POW -> "**=";
            default -> "=";
        };
        List<Expression> lvalues = new ArrayList<>();
        List<Expression> rvalues = new ArrayList<>();
        for (Statement stmt : stmtSequence.getStatements()) {
            AssignmentStatement assignment = (AssignmentStatement) stmt;
            lvalues.add(assignment.getLValue());
            rvalues.add(assignment.getRValue());
        }
        StringBuilder builder = new StringBuilder();
        builder.append(lvalues.stream().map(this::toString).collect(Collectors.joining(", ")));
        builder.append(' ');
        builder.append(operator);
        builder.append(' ');
        builder.append(rvalues.stream().map(this::toString).collect(Collectors.joining(", ")));
        return builder.toString();
    }

    private String chainedAssignmentToString(ChainedAssignmentStatement statement) {
        String targets = statement.getTargets().stream().map(this::toString).collect(Collectors.joining(" = "));
        return targets + " = " + toString(statement.getValue());
    }

    private String entryPointToString(ProgramEntryPoint programEntryPoint, Tab tab) {
        IfStatement entryPointIf = null;
        boolean omitEntryPointInNonFullMode = false;
        FunctionDefinition entryPointFunction = null;
        FunctionDefinition collapsedDelegateWrapper = null;
        if (programEntryPoint.hasEntryPoint()) {
            Node entryPointNode = programEntryPoint.getEntryPoint();
            if (entryPointNode instanceof FunctionDefinition func) {
                entryPointFunction = func;
                if (!getConfigParameter("translationUnitMode").equalsValue("full")) {
                    omitEntryPointInNonFullMode = true;
                } else {
                    // Точка входа чужого языка (C++ int main() { ...; return 0; }, аналогично
                    // Java) часто является тривиальной обёрткой, которая ничего не делает, кроме
                    // вызова другой функции: в питоне такой посредник не нужен — вызываем целевую
                    // функцию прямо под if __name__, как это делает сам PythonParser для своих же
                    // программ (см. findEntryPointFunction)
                    FunctionDefinition delegateTarget = !(func.getDeclaration() instanceof MethodDeclaration)
                            ? resolveTrivialDelegateTarget(func, programEntryPoint.getBody())
                            : null;
                    FunctionDefinition callTarget = delegateTarget != null ? delegateTarget : func;

                    Identifier ident;
                    FunctionDeclaration funcDecl = callTarget.getDeclaration();
                    if (funcDecl instanceof MethodDeclaration method) {
                        ident = new ScopedIdentifier(method.getOwner().getName(), method.getName())
                                .remap(method.getName());
                    } else {
                        ident = callTarget.getName();
                    }
                    //NOTE: default behaviour - ignore arguments in call main function
                    List<Expression> nulls = new ArrayList<>();
                    for (DeclarationArgument arg : funcDecl.getArguments()) {
                        if (!arg.isListUnpacking()) {
                            nulls.add(new NullLiteral().remap(arg));
                        }
                    }
                    FunctionCall funcCall = new FunctionCall(ident, nulls.toArray(new Expression[0])).remap(func);
                    entryPointIf = makeEntryPointCondition(new CompoundStatement(funcCall).remap(func), func);
                    if (delegateTarget != null) {
                        // Саму обёртку-делегат (main) из вывода исключаем — иначе останется
                        // бесполезная функция, которую никто не вызывает
                        collapsedDelegateWrapper = func;
                    }
                }
            } else if (entryPointNode instanceof CompoundStatement compound) {
                entryPointIf = makeEntryPointCondition(compound, compound);
            }
        }
        List<Node> nodes = new ArrayList<>(programEntryPoint.getBody());
        if (collapsedDelegateWrapper != null) {
            long wrapperId = collapsedDelegateWrapper.getId();
            nodes.removeIf(node -> node.getId() == wrapperId);
        }
        if (omitEntryPointInNonFullMode && entryPointFunction != null && canFlattenEntryPointFunction(entryPointFunction)) {
            long entryPointId = entryPointFunction.getId();
            boolean entryPointWasInBody = nodes.removeIf(node -> node.getId() == entryPointId);
            if (entryPointWasInBody) {
                nodes.addAll(entryPointFunction.getBody().getNodeList());
            }
        }
        if (!getConfigParameter("translationUnitMode").equalsValue("full") && entryPointIf != null && !omitEntryPointInNonFullMode) {
            Statement body = entryPointIf.getBranches().getFirst().getBody();
            if (body instanceof CompoundStatement compoundStatement) {
                nodes.addAll(compoundStatement.getNodeList());
            } else {
                nodes.add(body);
            }
        } else if (getConfigParameter("translationUnitMode").equalsValue("full") && entryPointIf != null) {
            nodes.add(entryPointIf);
        }
        boolean hadTopLevelNodes = !nodes.isEmpty();
        List<Node> bodyNodes = ctx.imports().bufferTopLevelImports(nodes);
        // Тело печатается до отбрасывания импортов: решение о том, можно ли убрать импорт без
        // соответствия, принимается по готовому коду — не осталось ли в нём ссылок на него
        // (см. requireDroppableImports).
        String body = nodeListToString(bodyNodes, tab, !hadTopLevelNodes);
        pruneUnrenderableImports(this::isUnrenderableImport, body);
        return ctx.imports().prependPreserved(body, bodyNodes, tab.toString(), imp -> toString(imp, tab));
    }

    /**
     * Импорт, которому в Python нечего соответствовать: C++-only {@code #include <...>} (см.
     * {@link #isLibraryInclude}), либо библиотечный импорт другого языка (Java), чьё имя не
     * значится в {@link PythonLibraryImportRegistry} — то есть родом не из Python. Метка
     * "библиотечный" ставится либо резолвером с контекстом проекта, либо сразу при разборе
     * (см. {@code JavaParser}/{@code PythonParser}), так что проверка работает и без него.
     */
    private boolean isUnrenderableImport(Import importNode) {
        if (importNode instanceof Include include) {
            return isLibraryInclude(include);
        }
        if (!importNode.getResolverMetadata().map(ImportResolverMetadata::isLibrary).orElse(false)) {
            return false;
        }
        return moduleNamesOf(importNode).stream().noneMatch(PythonLibraryImportRegistry::isLibraryModule);
    }

    /**
     * Собирает обёртку {@code if __name__ == "__main__":}. Ни одного из этих узлов нет во
     * входном дереве, поэтому все они размечаются узлом точки входа: иначе в source map
     * появятся id, которых у потребителя нет.
     */
    private IfStatement makeEntryPointCondition(Statement body, Node entryPointNode) {
        EqOp condition = new EqOp(
                new SimpleIdentifier("__name__").remap(entryPointNode),
                StringLiteral.fromUnescaped("__main__", StringLiteral.Type.NONE).remap(entryPointNode)
        ).remap(entryPointNode);
        return new IfStatement(condition, body, null).remap(entryPointNode);
    }

    private boolean canFlattenEntryPointFunction(FunctionDefinition functionDefinition) {
        for (var nodeInfo : functionDefinition.getBody()) {
            if (nodeInfo.node() instanceof ReturnStatement) {
                return false;
            }
        }
        return true;
    }

    /**
     * Находит функцию, которую {@code wrapper} тривиально вызывает и больше ничего не делает
     * (например, C++ {@code int main() { run(); return 0; }}). В этом случае {@code wrapper} —
     * не самостоятельная логика, а технический мост к настоящей точке входа, и его не нужно
     * печатать отдельной функцией: в Python ближе прямой вызов цели под if __name__.
     */
    private FunctionDefinition resolveTrivialDelegateTarget(FunctionDefinition wrapper, List<Node> body) {
        List<Node> statements = wrapper.getBody().getNodeList();
        if (statements.isEmpty() || statements.size() > 2) {
            return null;
        }
        if (statements.size() == 2 && !isTrivialTerminalReturn(statements.get(1))) {
            return null;
        }

        Expression callExpression = switch (statements.getFirst()) {
            case ExpressionStatement exprStmt -> exprStmt.getExpression();
            case Expression expr -> expr;
            default -> null;
        };
        if (!(callExpression instanceof FunctionCall call)
                || !call.getArguments().isEmpty()
                || !(call.getFunction() instanceof SimpleIdentifier identifier)) {
            return null;
        }

        for (Node node : body) {
            if (node instanceof FunctionDefinition candidate
                    && candidate.getId() != wrapper.getId()
                    && candidate.getName().toString().equals(identifier.getName())
                    && candidate.getDeclaration().getArguments().isEmpty()) {
                return candidate;
            }
        }
        return null;
    }

    /**
     * {@code return 0;} или пустой {@code return;} — стандартная заглушка C-подобного main,
     * не несущая смысла. Любой другой return означает, что обёртка возвращает содержательное
     * значение и не является чистым делегатом.
     */
    private boolean isTrivialTerminalReturn(Node statement) {
        if (!(statement instanceof ReturnStatement returnStatement)) {
            return false;
        }
        Expression value = returnStatement.getExpression();
        return value == null || (value instanceof IntegerLiteral literal && literal.getLongValue() == 0);
    }

    private String loopToString(Statement stmt, Tab tab) {
        StringBuilder builder = new StringBuilder();
        if (stmt instanceof RangeForLoop rangeFor) {
            builder.append(
                    String.format(
                            "for %s in %s:\n",
                            toString(rangeFor.getIdentifier()),
                            rangeFunctionToString(rangeFor.getRange())
                    )
            );
            builder.append(branchStmtToString(rangeFor.getBody(), tab));
            builder.append(loopElseToString(rangeFor, tab));
        } else if (stmt instanceof GeneralForLoop generalFor) {
            return toString(tab, PythonSpecialNodeTransformations.representGeneralFor(generalFor));
        } else if (stmt instanceof DoWhileLoop doWhile) {
            return toString(tab, PythonSpecialNodeTransformations.representDoWhile(doWhile));
        } else if (stmt instanceof WhileLoop whileLoop) {
            builder.append(String.format("while %s:\n", toString(whileLoop.getCondition())));
            builder.append(branchStmtToString(whileLoop.getBody(), tab));
            builder.append(loopElseToString(whileLoop, tab));
        } else if (stmt instanceof ForEachLoop forEachLoop) {
            List<Expression> identifiers = new ArrayList<>();
            for (VariableDeclarator decl : forEachLoop.getItem().getDeclarators()) {
                identifiers.add(decl.getIdentifier());
            }
            builder.append(String.format("for %s in %s:\n", argumentsToString(identifiers), toString(forEachLoop.getExpression())));
            builder.append(branchStmtToString(forEachLoop.getBody(), tab));
            builder.append(loopElseToString(forEachLoop, tab));
        } else if (stmt instanceof SwitchStatement switchStmt) {
            tab = tab.up();
            builder.append(String.format("match %s:\n", toString(switchStmt.getTargetExpression())));
            for (CaseBlock caseBranch : switchStmt.getCases()) {
                if (caseBranch == null) {
                    continue;
                }
                builder.append(tab).append(toString(caseBranch, tab)).append("\n");
            }

            if (switchStmt.hasDefaultCase()) {
                builder.append(tab).append(toString(switchStmt.getDefaultCase(), tab)).append("\n");
            }
        } else if (stmt instanceof InfiniteLoop infLoop) {
            builder.append("while True:\n");
            builder.append(branchStmtToString(infLoop.getBody(), tab));
            builder.append(loopElseToString(infLoop, tab));
        }
        return builder.toString();
    }

    private String caseBlockToString(CaseBlock caseBlock, Tab tab) {
        return switch (caseBlock) {
            case BasicCaseBlock basicCaseBlock -> String.format(
                    "case %s:\n%s",
                    basicCaseBlock.getMatchValues().stream()
                            .map(matchValue -> toString(matchValue))
                            .collect(Collectors.joining(" | ")),
                    branchStmtToString(basicCaseBlock.getBody(), tab)
            );
            case DefaultCaseBlock defaultCaseBlock -> String.format(
                    "case _:\n%s", toString(defaultCaseBlock.getBody(), tab)
            );
            default -> throw new IllegalStateException("Unexpected case block: " + caseBlock.getClass());
        };
    }

    private String exceptionCatchToString(ExceptionCatchStatement stmt, Tab tab) {
        StringBuilder builder = new StringBuilder();
        builder.append("try:\n").append(branchStmtToString(stmt.getBody(), tab));

        for (CatchClause clause : stmt.getCatchClauses()) {
            builder.append("\n").append(tab).append(toString(clause, tab));
        }
        if (stmt.hasElseBranch()) {
            builder.append(String.format("\n%selse:\n%s", tab, branchStmtToString(stmt.getElseBranch(), tab)));
        }
        if (stmt.hasFinallyBranch()) {
            builder.append(String.format("\n%sfinally:\n%s", tab, branchStmtToString(stmt.getFinallyBranch(), tab)));
        }

        return builder.toString();
    }

    /**
     * Ресурс с именем — это {@code as}, без имени печатается одно выражение. Тип объявления
     * в {@code with} записать нечем, поэтому он и не печатается.
     */
    private String resourceContextToString(ResourceContextStatement stmt, Tab tab) {
        String items = stmt.getResourceDeclarations().stream()
                .map(resource -> {
                    SimpleIdentifier name = ResourceContextStatement.resourceName(resource);
                    if (name == null) {
                        return toString(resource, tab);
                    }
                    VariableDeclaration declaration = (VariableDeclaration) resource;
                    Expression value = declaration.getFirstDeclarator().getRValue();
                    // Объявление без инициализатора ресурсом в `with` не записать: печатается
                    // одно имя — ближайшее, что вообще имеет смысл в этой позиции
                    return value == null
                            ? toString(name, tab)
                            : String.format("%s as %s", toString(value, tab), toString(name, tab));
                })
                .collect(Collectors.joining(", "));

        return String.format("with %s:\n%s", items, branchStmtToString(stmt.getBody(), tab));
    }

    private String catchClauseToString(CatchClause clause, Tab tab) {
        StringBuilder header = new StringBuilder("except");
        if (!clause.catchesAny()) {
            List<Type> types = clause.getExceptionTypes();
            String rendered = types.stream().map(this::toString).collect(Collectors.joining(", "));
            header.append(" ").append(types.size() > 1 ? "(" + rendered + ")" : rendered);
        }
        if (clause.hasName()) {
            header.append(" as ").append(toString(clause.getName()));
        }

        return String.format("%s:\n%s", header, branchStmtToString(clause.getBody(), tab));
    }

    private String raiseToString(RaiseExceptionStatement stmt) {
        return stmt.hasException() ? String.format("raise %s", toString(stmt.getException())) : "raise";
    }

    private String loopElseToString(Loop loop, Tab tab) {
        if (!loop.hasElseBranch()) {
            return "";
        }
        return String.format("\n%selse:\n%s\n", tab, branchStmtToString(loop.getElseBranch(), tab));
    }

    private String variableDeclarationToString(VariableDeclaration varDecl) {
        StringBuilder lValues = new StringBuilder();
        StringBuilder rValues = new StringBuilder();
        VariableDeclarator[] decls = varDecl.getDeclarators();

        long rValuesCount = Arrays.stream(decls)
                .filter(decl -> hasDeclarationInitialValue(decl, varDecl.getType()))
                .count();

        for (int i = 0; i < decls.length; i++) {
            lValues.append(toString(decls[i].getIdentifier()));
            // NEED DISCUSSION, see typeToString notes
            // UPDATE: хинты о типах не добавляются в случае, если много переменных,
            // т.к. это синтаксическая ошибка
            if (decls.length == 1 && isAnnotated(varDecl.getType())
                    && !getConfigParameter("disableTypeAnnotations").asBoolean()) {
                 lValues.append(String.format(": %s", toString(varDecl.getType())));
            }
            String initialValue = declarationInitialValueToString(decls[i], varDecl.getType());
            if (initialValue != null) {
                rValues.append(initialValue);
            } else if (rValuesCount > 0) {
                rValues.append("None");
            }
            if (i != decls.length - 1) {
                lValues.append(", ");
                if (rValuesCount > 0) {
                    rValues.append(", ");
                }
            }
        }
        if (rValuesCount == 0) {
            return lValues.toString();
        }
        return String.format("%s = %s", lValues, rValues);
    }

    private boolean hasDeclarationInitialValue(VariableDeclarator declarator, Type declaredType) {
        return (declarator.hasInitialization() && declarator.getRValue() != null)
                || (declaredType instanceof ArrayType arrayType
                && arrayType.getShape().getDimensions().stream().allMatch(dimension -> dimension != null));
    }

    private String declarationInitialValueToString(VariableDeclarator declarator, Type declaredType) {
        if (declarator.hasInitialization() && declarator.getRValue() != null) {
            return toString(declarator.getRValue());
        }
        if (declaredType instanceof ArrayType arrayType
                && arrayType.getShape().getDimensions().stream().allMatch(dimension -> dimension != null)) {
            return arrayAllocationToString(arrayType.getItemType(), arrayType.getShape());
        }
        return null;
    }

    /**
     * Нужна ли аннотация верхнего уровня. Неизвестный тип записать нечем, а {@code object}
     * ничего не ограничивает: {@code def f(a)} и {@code def f(a: object)} значат одно и то же.
     * Внутри составного типа ({@code list[object]}) {@code object} печатается.
     */
    private static boolean isAnnotated(Type type) {
        return type != null && !(type instanceof UnknownType) && !(type instanceof ObjectType);
    }

    private String typeToString(Type type) {
        //NOTE: python 3.9+ typing support, without using typing library
        String typeStr = "object";
        if (type instanceof IntType) {
            typeStr = "int";
        } else if (type instanceof FloatType) {
            typeStr = "float";
        } else if (type instanceof DictionaryType dictType) {
            if (dictType.getKeyType() != null && dictType.getValueType() != null) {
                typeStr = String.format("dict[%s, %s]", toString(dictType.getKeyType()), toString(dictType.getValueType()));
            } else {
                typeStr = "dict";
            }
        } else if (type instanceof StringType) {
            typeStr = "str";
        } else if (type instanceof BooleanType) {
            typeStr = "bool";
        } else if (type instanceof ListType listType) {
            if (listType.getItemType() != null) {
                typeStr = String.format("list[%s]",  toString(listType.getItemType()));
            } else {
                typeStr = "list";
            }
        } else if (type instanceof ArrayType arrayType) {
            if (arrayType.getItemType() == null) {
                typeStr = "list";
            } else {
                typeStr = typeToString(arrayType.getItemType());
                for (int i = 0; i < arrayType.getDimensionsCount(); i++) {
                    typeStr = "list[%s]".formatted(typeStr);
                }
            }
        } else if (type instanceof SetType setType) {
            if (setType.getItemType() != null) {
                typeStr = String.format("set[%s]",  toString(setType.getItemType()));
            } else {
                typeStr = "set";
            }
        } else if (type instanceof UnmodifiableListType tupleType) {
            if (tupleType.getItemType() != null) {
                typeStr = String.format("tuple[%s]", toString(tupleType.getItemType()));
            } else {
                typeStr = "tuple";
            }
        } else if (type instanceof TupleType tupleType) {
            typeStr = "tuple[%s]".formatted(tupleType.getTupleElementTypes().stream().map(this::toString).collect(Collectors.joining(", ")));
        } else if (type instanceof GenericUserType generic) {
            typeStr = String.format("%s[%s]", userTypeName(generic), String.join(", ", Arrays.stream(generic.getTypeParameters()).map(this::typeToString).toList().toArray(new String[0])));
        } else if (type instanceof UserType userType) {
            typeStr = userTypeName(userType);
        } else if (type instanceof NoReturn) {
            typeStr = "None";
        } else if (type instanceof ObjectType) {
            typeStr = "object";
        } else if (type instanceof PointerType) {
            throw new UnsupportedViewingException("Pointer type cannot be converted to Python");
        } else if (type instanceof ReferenceType ref) {
            typeStr = toString(ref.getTargetType());
        } else if (type instanceof LiteralType literal) {
            typeStr = "Literal[%s]".formatted(literal.getLiteral());
        } else if (type instanceof TypeAlternatives typeAlt) {
            typeStr = typeAlt.get().stream().map(this::typeToString).collect(Collectors.joining(" | "));
        }
        if (type.isNullable()) {
            typeStr = "%s | None".formatted(typeStr);
        }
        // Кавычки охватывают и None: 'Foo' | None во время исполнения — ошибка (str | None)
        return type.isForwardReference() ? "'%s'".formatted(typeStr) : typeStr;
    }

    private String assignmentExpressionToString(AssignmentExpression expr) {
        if (!(expr.getLValue() instanceof SimpleIdentifier) || (expr.getRValue() instanceof AssignmentExpression)) {
            if (isExpressionMode()) {
                return String.format("%s = %s", toString(expr.getLValue()), toString(expr.getRValue()));
            } else {
                throw new UnsupportedViewingException("Assignment expressions in Python supports only simple identifiers");
            }
        }
        AugmentedAssignmentOperator augOp = expr.getAugmentedOperator();
        String operator = switch (augOp) {
            case ADD -> "+";
            case SUB -> "-";
            case MUL -> "*";
            case DIV -> "/";
            case FLOOR_DIV -> "//";
            case BITWISE_AND -> "&";
            case BITWISE_OR -> "|";
            case BITWISE_XOR -> "^";
            case BITWISE_SHIFT_LEFT -> "<<";
            case BITWISE_SHIFT_RIGHT -> ">>";
            case MOD -> "%";
            case POW -> "**";
            default -> "=";
        };
        String prefix = "";
        if (!operator.equals("=")) {
            prefix = toString(expr.getLValue()) + " " + operator + " ";
        }
        return String.format("%s := %s%s", toString(expr.getLValue()), prefix, toString(expr.getRValue()));
    }

    private String assignmentToString(AssignmentStatement stmt) {
        AugmentedAssignmentOperator augOp = stmt.getAugmentedOperator();
        String operator = switch (augOp) {
            case ADD -> "+=";
            case SUB -> "-=";
            case MUL -> "*=";
            case DIV -> "/=";
            case FLOOR_DIV -> "//=";
            case BITWISE_AND -> "&=";
            case BITWISE_OR -> "|=";
            case BITWISE_XOR -> "^=";
            case BITWISE_SHIFT_LEFT -> "<<=";
            case BITWISE_SHIFT_RIGHT -> ">>=";
            case MOD -> "%=";
            case POW -> "**=";
            default -> "=";
        };
        if (stmt.getRValue() instanceof AssignmentExpression assign) {
            return String.format("%s %s %s", toString(stmt.getLValue()), operator, toString(assign.toStatement()));
        } else {
            return String.format("%s %s %s", toString(stmt.getLValue()), operator, toString(stmt.getRValue()));
        }
    }

    private String literalToString(Literal literal) {
        if (literal instanceof NumericLiteral numLiteral) {
            return numLiteral.getStringValue(false);
        } else if (literal instanceof StringLiteral strLiteral) {
            String prefix;
            switch (strLiteral.getStringType()) {
                case RAW ->  prefix = "r";
                default -> prefix = "";
            }
            String value;
            if (strLiteral.getStringType().equals(StringLiteral.Type.RAW)) {
                value = strLiteral.getUnescapedValue();
            } else {
                value = strLiteral.getEscapedValue();
            }
            return String.format("%s\"%s\"", prefix, value);
        } else if (literal instanceof InterpolatedStringLiteral interpolation) {
            String prefix = "f";
            switch (interpolation.getStringType()) {
                case RAW ->  prefix += "r";
                default -> prefix += "";
            }
            StringBuilder builder = new StringBuilder();
            for (Expression expr : interpolation.components()) {
                if (expr instanceof StringLiteral simpleString) {
                    if (interpolation.getStringType().equals(StringLiteral.Type.RAW)) {
                        builder.append(simpleString.getUnescapedValue());
                    } else {
                        builder.append(simpleString.getEscapedValue());
                    }
                } else {
                    builder.append(String.format("{%s}", toString(expr)));
                }
            }
            return String.format("%s\"%s\"", prefix, builder);
        } else if (literal instanceof BoolLiteral bool) {
           if (bool.getValue()) {
               return "True";
           } else {
               return "False";
           }
        } else if (literal instanceof ListLiteral list) {
            return String.format("[%s]", argumentsToString(list.getList()));
        } else if (literal instanceof ArrayLiteral list) {
            return String.format("[%s]", argumentsToString(list.getList()));
        } else if (literal instanceof SetLiteral set) {
            return String.format("{%s}", argumentsToString(set.getList()));
        } else if (literal instanceof UnmodifiableListLiteral tuple) {
            return String.format("(%s)", argumentsToString(tuple.getList()));
        } else if (literal instanceof DictionaryLiteral dict) {
            Map<Expression, Expression> map = dict.getDictionary();
            StringBuilder builder = new StringBuilder();
            builder.append('{');
            for (Expression key : map.keySet()) {
                builder.append(String.format("%s: %s, ", toString(key), toString(map.get(key))));
            }
            if (!map.isEmpty()) {
                builder.setCharAt(builder.length() - 2, '}');
                builder.setLength(builder.length() - 1);
            } else {
                builder.append("}");
            }
            return builder.toString();
        } else if (literal instanceof CharacterLiteral ch) {
            return "\"" + ch.escapedString() + "\"";
        }
        else {
            return "None";
        }
    }

    /**
     * Выводится ли комментарий строкой-оператором {@code """..."""}. Такая строка — настоящий
     * оператор Python, в отличие от {@code #}, и сама делает блок непустым.
     */
    private static boolean rendersAsStringStatement(Comment comment) {
        return switch (comment.getStyle()) {
            case LINE -> false;
            // Строка-оператор нужна только многострочному тексту, однострочный читается как #
            case BLOCK -> comment.hasNewline();
            case DOCUMENTATION -> true;
        };
    }

    private String commentToString(Comment comment) {
        String content = comment.getUnescapedContent();
        if (rendersAsStringStatement(comment)) {
            // Внутри строки-оператора """ закрыл бы её раньше времени
            return "\"\"\"%s\"\"\"".formatted(content.replace("\"\"\"", "\\\"\"\""));
        }
        return "#" + content.replace("\n", "\n#");
    }

    private String rangeToString(Range range) {
        Expression start = range.getStart();
        Expression stop = range.getStop();
        Expression step = range.getStep();

        // Двоеточие между началом и концом обязательно даже без обеих границ:
        // без него `x[:1]` вырождается в индекс `x[1]`, а `x[:]` — в `x[]`
        StringBuilder builder = new StringBuilder();
        if (start != null) {
            builder.append(toString(start));
        }
        builder.append(":");
        if (stop != null) {
            builder.append(toString(stop));
        }
        if (step != null) {
            builder.append(":").append(toString(step));
        }
        return builder.toString();
    }

    /**
     * Граница, включаемая в диапазон ({@code i <= 5}, {@code i >= 0}), в {@code range} записывается
     * исключающей: на единицу дальше в сторону движения. Без этого последнее значение терялось бы
     * молча.
     */
    private Expression exclusiveStop(Range range, Expression stop) {
        boolean descending = isDescending(range);
        try {
            return new IntegerLiteral(Math.addExact(range.getStopValueAsLong(), descending ? -1 : 1)).remap(range);
        } catch (IllegalStateException | ArithmeticException exception) {
            Expression one = new IntegerLiteral(1).remap(range);
            return descending ? new SubOp(stop, one) : new AddOp(stop, one);
        }
    }

    private boolean isDescending(Range range) {
        if (range.getDirection() != Range.Direction.UNKNOWN) {
            return range.getDirection() == Range.Direction.DOWN;
        }
        try {
            return range.getStepValueAsLong() < 0;
        } catch (IllegalStateException exception) {
            return range.getStep() instanceof UnaryMinusOp;
        }
    }

    public String rangeFunctionToString(Range range) {
        Expression start = range.getStart();
        Expression stop = range.getStop();
        Expression step = range.getStep();

        boolean isStartDefault = range.getStart() instanceof IntegerLiteral intLit && intLit.getLongValue() == 0;
        boolean isStepDefault = range.getStep() instanceof IntegerLiteral intLit && intLit.getLongValue() == 1;

        if (stop == null) {
            throw new UnsupportedViewingException("Range must contain stop condition at least");
        }
        if (!range.isExcludingEnd()) {
            stop = exclusiveStop(range, stop);
        }

        if ((start == null || isStartDefault) && (step == null || isStepDefault)) {
            return this.applyHooks(range, String.format("range(%s)", toString(stop)));
        } else if (start != null && (step == null || isStepDefault)) {
            return this.applyHooks(range, String.format("range(%s, %s)", toString(start), toString(stop)));
        }

        if (start == null || isStartDefault) {
            start = new IntegerLiteral(0).remap(range);
        }

        var result = String.format("range(%s, %s, %s)", toString(start), toString(stop), toString(step));
        result = this.applyHooks(range, result);
        return result;
    }

    private String binaryOpToString(BinaryExpression node) {
        String pattern = "";
        Expression left = node.getLeft();
        Expression right = node.getRight();
        String token = mapToToken(node).value;

        if (node instanceof ShortCircuitAndOp) {
            try {
                Node result = PythonSpecialNodeTransformations.detectCompoundComparison(node);
                if (result instanceof CompoundComparison
                        && !getConfigParameter("disableCompoundComparisons").asBoolean()) {
                    return compoundComparisonToString((CompoundComparison) result);
                } else {
                    return preferExplicitAndOpToString(result);
                }
            } catch (MeaningTreeException e) {
                return preferExplicitAndOpToString(node);
            }
        } else if (node instanceof InstanceOfOp) {
            return String.format("isinstance(%s, %s)", toString(node.getLeft()), toString(node.getRight()));
        } else {
            if (token.equals("%")) token = "%%";
            pattern = "%s " + token + " %s";
        }
        return String.format(pattern, toString(left), toString(right));
    }

    private String preferExplicitAndOpToString(Node node) {
        if (node instanceof ShortCircuitAndOp op) {
            return String.format("%s and %s", preferExplicitAndOpToString(op.getLeft()), preferExplicitAndOpToString(op.getRight()));
        } else if (node instanceof CompoundComparison op && getConfigParameter("disableCompoundComparisons").asBoolean()) {
           return preferExplicitAndOpToString(BinaryExpression.fromManyOperands
                   (op.getComparisons().toArray(new BinaryComparison[0]), 0, ShortCircuitAndOp.class));
        } else {
            return toString(node);
        }
    }

    private String callsToString(Node node) {
        switch (node) {
            case ArrayNewExpression newExpr -> {
                if (newExpr.getInitializer() != null) {
                    return toString(newExpr.getInitializer());
                } else {
                    return arrayAllocationToString(newExpr.getType(), newExpr.getShape());
                }
            }
            case ObjectNewExpression newExpr -> {
                FunctionCall call = new FunctionCall(newExpr.getType(), newExpr.getConstructorArguments())
                        .remap(newExpr);
                return callsToString(call);
            }
            case MethodCall funcCall -> {
                if (funcCall.getQualifier() != null) throw new UnsupportedViewingException("Qualified base method call is unsupported in Python");
                MemberAccess methodAccess = new MemberAccess(funcCall.getObject(), funcCall.getFunctionName());
                methodAccess.remap(funcCall.getFunctionName());
                MemberAccess memAcc = parenFiller.process(methodAccess);
                return String.format("%s(%s)", toString(memAcc), argumentsToString(funcCall.getArguments()));
            }
            case FunctionCall funcCall -> {
                funcCall = parenFiller.processForPython(funcCall);
                return String.format("%s(%s)", toString(PythonSpecificFeatures.getFunctionExpression(funcCall)), argumentsToString(funcCall.getArguments()));
            }
            case CastTypeExpression cast -> {
                FunctionCall call = new FunctionCall(cast.getCastType(), cast.getValue()).remap(cast);
                return callsToString(call);
            }
            case null, default -> throw new UnsupportedViewingException("Not a callable object");
        }
    }

    private String arrayAllocationToString(Type itemType, Shape shape) {
        String result = _getListComprehensionByDimension(shape.getDimensionCount(),
                shape.getDimension(shape.getDimensionCount() - 1), "%s()".formatted(toString(itemType)));
        for (int i = shape.getDimensionCount() - 2; i >= 0; i--) {
            result = _getListComprehensionByDimension(i + 1, shape.getDimension(i), result);
        }
        return result;
    }

    private String arrayInitializerToString(ArrayInitializer initializer) {
        return String.format("[%s]", argumentsToString(initializer.getValues()));
    }

    private String _getListComprehensionByDimension(int depth, Expression dimension, String fillExpression) {
        return String.format("[%s for %s in range(%s)]", fillExpression, "_".repeat(depth), toString(dimension));
    }

    private String argumentsToString(List<Expression> expressions) {
        String[] exprStrings = new String[expressions.size()];
        for (int i = 0; i < exprStrings.length; i++) {
            exprStrings[i] = toString(expressions.get(i));
        }
        return String.join(", ", exprStrings);
    }

    /**
     * Тело после заголовка с двоеточием. Блок сам сдвигает свои строки на уровень глубже
     * ({@link #blockToString}), одиночный оператор сдвигается здесь.
     */
    private String branchStmtToString(Statement branchStmt, Tab tab) {
        if (branchStmt instanceof CompoundStatement) {
            return toString(branchStmt, tab);
        }
        Tab inner = tab.up();
        if (isEmptyStatement(branchStmt)) {
            return inner.concat("pass");
        }
        return inner.concat(toString(branchStmt, inner));
    }

    /** Пустой оператор {@code ;} из C-подобных языков: в Python у него нет записи, кроме {@code pass}. */
    private static boolean isEmptyStatement(Node node) {
        return node instanceof ExpressionStatement stmt && stmt.getExpression() == null;
    }

    private String conditionToString(IfStatement node, Tab tab) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < node.getBranches().size(); i++) {
            ConditionBranch branch = node.getBranches().get(i);
            if (i == 0) {
                sb.append(String.format("if %s:\n%s\n", toString(branch.getCondition()), branchStmtToString(branch.getBody(), tab)));
            } else {
                sb.append(String.format("%selif %s:\n%s\n", tab, toString(branch.getCondition()), branchStmtToString(branch.getBody(), tab)));
            }
        }
        if (node.hasElseBranch()) {
            sb.append(String.format("%selse:\n%s\n", tab, branchStmtToString(node.getElseBranch(), tab)));
        }
        return sb.toString().stripTrailing();
    }

    private String unaryToString(UnaryExpression node) {
        String pattern = "";
        Expression expr = node.getArgument();

        boolean expressionMode = isExpressionMode();

        if (node instanceof UnaryPlusOp) {
            pattern = "+%s";
        } else if (node instanceof UnaryMinusOp) {
            pattern = "-%s";
        } else if (node instanceof NotOp) {
            if (expr instanceof ParenthesizedExpression p && p.getExpression() instanceof InstanceOfOp op) {
                expr = op;
            }
            pattern = "not %s";
        } else if (node instanceof InversionOp) {
            pattern = "~%s";
        } else if (node instanceof PostfixDecrementOp || node instanceof PrefixDecrementOp) {
            boolean exprRepr = origin == null && expressionMode;
            Node parent = origin == null ? null : origin.findParentOfNode(node);
            if (exprRepr || parent instanceof Expression) {
                return String.format("%s := %s + 1", toString(expr), toString(expr));
            } else {
                pattern = "%s -= 1";
            }
        } else if (node instanceof PostfixIncrementOp || node instanceof PrefixIncrementOp) {
            boolean exprRepr = origin == null && expressionMode;
            Node parent = origin == null ? null : origin.findParentOfNode(node);
            if (exprRepr || parent instanceof Expression) {
                return String.format("%s := %s + 1", toString(expr), toString(expr));
            } else {
                pattern = "%s += 1";
            }
        } else if (node instanceof PointerPackOp || node instanceof PointerUnpackOp) {
            return toString(node);
        }
        return String.format(pattern, toString(expr));
    }

    private String blockToString(CompoundStatement node, Tab tab) {
        tab = tab.up();
        if (node.getNodes().length == 0) {
            return tab.toString().concat("pass");
        }
        var overloads = groupsOverloads()
                ? PythonOverloadDispatcher.plan(List.of(node.getNodes()))
                : PythonOverloadDispatcher.none();
        var constructor = ctx.viewingIterateBody(node);
        for (Node child : constructor) {
            if (overloads.suppressed().contains(child.getId()) || isEmptyStatement(child)) {
                continue;
            }
            StringBuilder builder = new StringBuilder();
            builder.append(tab);
            if (overloads.dispatchers().containsKey(child.getId())) {
                builder.append(overloadDispatcher.render(overloads.dispatchers().get(child.getId()), tab));
            } else if (child instanceof CompoundStatement) {
                // Схлопываем лишний таб, так как блоки как самостоятельная сущность в Python не поддерживаются
                builder.append(toString(child, tab.down().down()));
            } else {
                builder.append(toString(child, tab));
            }
            constructor.appendString(builder.toString());
        }
        String body = String.join("\n", constructor.stringBuffer()).stripTrailing();
        // Комментарий # — не оператор, пустой оператор не печатается вовсе: блок только из них
        // без pass синтаксически неверен
        if (Arrays.stream(node.getNodes()).allMatch(n ->
                n instanceof Comment c && !rendersAsStringStatement(c) || isEmptyStatement(n))) {
            body = body.isEmpty() ? tab.concat("pass") : body + "\n" + tab.concat("pass");
        }
        return body;
    }

    private String nodeListToString(List<Node> nodes, Tab tab) {
        return nodeListToString(nodes, tab, true);
    }

    /**
     * @param padWithPass печатать ли {@code pass} для пустого списка. Ложь нужна, когда список
     *                     опустел из-за того, что импорты verhнего уровня вынесены в буфер
     *                     ({@link ImportBuffer#bufferTopLevelImports}) — тогда пустое тело
     *                     не значит пустую программу, и {@code pass} был бы лишним.
     */
    private String nodeListToString(List<Node> nodes, Tab tab, boolean padWithPass) {
        if (nodes.isEmpty()) {
            return padWithPass ? "pass" : "";
        }
        var overloads = groupsOverloads()
                ? PythonOverloadDispatcher.plan(nodes)
                : PythonOverloadDispatcher.none();
        var constructor = ctx.viewingIterateBody(nodes);
        for (Node child : constructor) {
            if (overloads.suppressed().contains(child.getId()) || isEmptyStatement(child)) {
                continue;
            }
            StringBuilder builder = new StringBuilder();
            builder.append(tab);
            if (overloads.dispatchers().containsKey(child.getId())) {
                builder.append(overloadDispatcher.render(overloads.dispatchers().get(child.getId()), tab));
            } else if (child instanceof CompoundStatement) {
                // Схлопываем лишний таб, так как блоки как самостоятельная сущность в Python не поддерживаются
                var result = toString(child, tab.down().down());
                builder.append(result);
            } else {
                var result = toString(child, tab);
                builder.append(result);
            }
            constructor.appendString(builder.toString());
        }
        return String.join("\n", constructor.stringBuffer()).stripTrailing();
    }

    private String comparisonToString(BinaryComparison node) {
        String pattern = "";
        Expression left = node.getLeft();
        Expression right = node.getRight();
        String token = mapToToken(node).value;
        if (node instanceof ReferenceEqOp eq) {
            if (eq.isNegative()) {
                pattern = "%s is not %s";
            } else {
                pattern = "%s is %s";
            }
        } else if (node instanceof ContainsOp cnt) {
            if (cnt.isNegative()) {
                pattern = "%s not in %s";
            } else {
                pattern = "%s in %s";
            }
        } else {
            if (token.equals("%")) token = "%%";
            pattern = "%s " + token + " %s";
        }
        return String.format(pattern, toString(left), toString(right));
    }

    private String compoundComparisonToString(CompoundComparison node) {
        StringBuilder sb = new StringBuilder();
        sb.append(toString(node.getComparisons().getFirst().getLeft()));
        for (BinaryComparison cmp : node.getComparisons()) {
            if (cmp instanceof EqOp) {
                sb.append(" == ");
            } else if (cmp instanceof NotEqOp) {
                sb.append(" != ");
            } else if (cmp instanceof GeOp) {
                sb.append(" >= ");
            } else if (cmp instanceof LeOp) {
                sb.append(" <= ");
            } else if (cmp instanceof GtOp) {
                sb.append(" > ");
            } else if (cmp instanceof LtOp) {
                sb.append(" < ");
            }
            sb.append(toString(cmp.getRight()));
        }
        return sb.toString();
    }

    @Override
    public OperatorToken mapToToken(Expression expr) {
        return ctx.requireTokenizer().getOperatorByNode(expr);
    }
}
