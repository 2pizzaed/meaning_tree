package org.vstu.meaningtree.languages;

import org.jetbrains.annotations.Nullable;
import org.vstu.meaningtree.MeaningTree;
import org.vstu.meaningtree.exceptions.MeaningTreeException;
import org.vstu.meaningtree.exceptions.UnsupportedViewingException;
import org.vstu.meaningtree.languages.helpers.GeneratorLowerer;
import org.vstu.meaningtree.languages.helpers.ComprehensionLowerer;
import org.vstu.meaningtree.languages.helpers.ScopeDeclarationLowerer;
import org.vstu.meaningtree.languages.helpers.LoopElseLowerer;
import org.vstu.meaningtree.languages.helpers.MeaningTreeTransformations;
import org.vstu.meaningtree.languages.helpers.TryElseLowerer;
import org.vstu.meaningtree.languages.support.SemanticFeature;
import org.vstu.meaningtree.languages.support.features.*;
import org.vstu.meaningtree.nodes.*;
import org.vstu.meaningtree.nodes.declarations.*;
import org.vstu.meaningtree.nodes.declarations.components.DeclarationArgument;
import org.vstu.meaningtree.nodes.declarations.components.InheritanceSpecifier;
import org.vstu.meaningtree.nodes.declarations.components.VariableDeclarator;
import org.vstu.meaningtree.nodes.definitions.*;
import org.vstu.meaningtree.nodes.definitions.components.DefinitionArgument;
import org.vstu.meaningtree.nodes.enums.AugmentedAssignmentOperator;
import org.vstu.meaningtree.nodes.enums.DeclarationModifier;
import org.vstu.meaningtree.nodes.expressions.*;
import org.vstu.meaningtree.nodes.expressions.bitwise.*;
import org.vstu.meaningtree.nodes.expressions.calls.ConstructorCall;
import org.vstu.meaningtree.nodes.expressions.calls.FunctionCall;
import org.vstu.meaningtree.nodes.expressions.calls.MethodCall;
import org.vstu.meaningtree.nodes.expressions.identifiers.SuperClassReference;
import org.vstu.meaningtree.nodes.expressions.comparison.*;
import org.vstu.meaningtree.nodes.expressions.identifiers.QualifiedIdentifier;
import org.vstu.meaningtree.nodes.expressions.identifiers.ScopedIdentifier;
import org.vstu.meaningtree.nodes.expressions.identifiers.SelfReference;
import org.vstu.meaningtree.nodes.expressions.identifiers.SimpleIdentifier;
import org.vstu.meaningtree.nodes.expressions.literals.*;
import org.vstu.meaningtree.nodes.expressions.logical.NotOp;
import org.vstu.meaningtree.nodes.expressions.logical.ShortCircuitAndOp;
import org.vstu.meaningtree.nodes.expressions.logical.ShortCircuitOrOp;
import org.vstu.meaningtree.nodes.expressions.math.*;
import org.vstu.meaningtree.nodes.expressions.newexpr.ArrayNewExpression;
import org.vstu.meaningtree.nodes.expressions.newexpr.ObjectNewExpression;
import org.vstu.meaningtree.nodes.expressions.other.*;
import org.vstu.meaningtree.nodes.expressions.pointers.PointerPackOp;
import org.vstu.meaningtree.nodes.expressions.pointers.PointerUnpackOp;
import org.vstu.meaningtree.nodes.expressions.unary.*;
import org.vstu.meaningtree.nodes.io.FormatInput;
import org.vstu.meaningtree.nodes.io.FormatPrint;
import org.vstu.meaningtree.nodes.io.InputCommand;
import org.vstu.meaningtree.nodes.io.PrintValues;
import org.vstu.meaningtree.nodes.memory.MemoryAllocationCall;
import org.vstu.meaningtree.nodes.memory.MemoryFreeCall;
import org.vstu.meaningtree.nodes.modules.*;
import org.vstu.meaningtree.nodes.statements.CompoundStatement;
import org.vstu.meaningtree.nodes.statements.EmptyStatement;
import org.vstu.meaningtree.nodes.statements.ExpressionStatement;
import org.vstu.meaningtree.nodes.statements.ResourceContextStatement;
import org.vstu.meaningtree.nodes.statements.ReturnStatement;
import org.vstu.meaningtree.nodes.statements.assignments.AssignmentStatement;
import org.vstu.meaningtree.nodes.statements.assignments.ChainedAssignmentStatement;
import org.vstu.meaningtree.nodes.statements.assignments.ListUnpackingAssignmentStatement;
import org.vstu.meaningtree.nodes.statements.assignments.MultipleAssignmentStatement;
import org.vstu.meaningtree.nodes.statements.conditions.IfStatement;
import org.vstu.meaningtree.nodes.statements.conditions.SwitchStatement;
import org.vstu.meaningtree.nodes.statements.conditions.components.*;
import org.vstu.meaningtree.nodes.statements.exceptions.ExceptionCatchStatement;
import org.vstu.meaningtree.nodes.statements.exceptions.RaiseExceptionStatement;
import org.vstu.meaningtree.nodes.statements.exceptions.components.CatchClause;
import org.vstu.meaningtree.nodes.statements.loops.*;
import org.vstu.meaningtree.nodes.statements.loops.control.BreakStatement;
import org.vstu.meaningtree.nodes.statements.loops.control.ContinueStatement;
import org.vstu.meaningtree.nodes.statements.loops.control.JumpStatement;
import org.vstu.meaningtree.nodes.interfaces.ScalarType;
import org.vstu.meaningtree.nodes.types.*;
import org.vstu.meaningtree.nodes.types.builtin.*;
import org.vstu.meaningtree.nodes.types.containers.*;
import org.vstu.meaningtree.nodes.types.containers.components.Shape;
import org.vstu.meaningtree.utils.analysis.imports.JavaLibraryImportRegistry;
import org.vstu.meaningtree.utils.analysis.types.SimpleTypeInferrer;
import org.vstu.meaningtree.utils.modules.ImportPathConverter;
import org.vstu.meaningtree.utils.tokens.OperatorToken;

import java.util.*;
import java.util.stream.Stream;
import java.util.stream.Collectors;

import static org.vstu.meaningtree.nodes.enums.AugmentedAssignmentOperator.POW;

public class JavaViewer extends LanguageViewer {

    private final String _indentation;
    private int _indentLevel;
    private final boolean _openBracketOnSameLine;
    private final boolean _bracketsAroundCaseBranches;
    private final boolean _autoVariableDeclaration;

    /**
     * Признак «мы внутри синтетического {@code void main}», который {@link #makeSimpleProgram}
     * печатает текстом.
     * <p>
     * Настоящий объемлющий метод спрашивается у контекста разбора
     * ({@code ctx.getEnclosingNode(MethodDefinition.class)}), но синтетического main нет в
     * дереве — на стеке кадров его узла не существует, поэтому здесь флаг законен: вопрос не
     * про предков в дереве.
     */
    private static final String SYNTHETIC_VOID_MAIN = "javaSyntheticVoidMain";

    /**
     * Имя переменной исключения, когда его нет в дереве: в Java {@code catch} без имени
     * записать нельзя, а python-форма {@code except E:} имени не несёт.
     */
    private static final String IMPLICIT_CATCH_VARIABLE = "e";

    public JavaViewer(LanguageTranslator translator, int indentSpaceCount,
                      boolean openBracketOnSameLine,
                      boolean bracketsAroundCaseBranches,
                      boolean autoVariableDeclaration
    ) {
        super(translator);
        _indentation = " ".repeat(indentSpaceCount);
        _indentLevel = 0;
        _openBracketOnSameLine = openBracketOnSameLine;
        _bracketsAroundCaseBranches = bracketsAroundCaseBranches;
        _autoVariableDeclaration = autoVariableDeclaration;
        configureSupportAndRenderers();
    }

    public JavaViewer(LanguageTranslator translator) {
        this(translator, 4, true, false, false);
    }

    /**
     * Протокол обхода в Java: класс-итератор реализует {@code java.util.Iterator<T>}, а
     * коллекция отдаёт итератор методом {@code iterator()}. Имя интерфейса квалифицировано,
     * потому что генератор импортов здесь нет: типы стандартной библиотеки Java выводятся
     * полным именем (ср. {@code java.util.ArrayList} у списков).
     */
    private static final GeneratorLowerer.IteratorProtocol ITERATOR_PROTOCOL =
            new GeneratorLowerer.IteratorProtocol("java.util.Iterator", "iterator", "hasNext", "next");

    @Override
    protected MeaningTree preprocessTree(MeaningTree tree) {
        return MeaningTreeTransformations.apply(tree, List.of(
                ScopeDeclarationLowerer::dropGlobals,
                current -> GeneratorLowerer.lower(current, ITERATOR_PROTOCOL),
                this::comprehensionLowered,
                LoopElseLowerer::lower,
                TryElseLowerer::lower
        ));
    }

    private MeaningTree comprehensionLowered(MeaningTree tree) {
        return ComprehensionLowerer.lower(tree, new ComprehensionLowerer.Target() {
            @Override
            public Type collectionType(ComprehensionLowerer.CollectionKind kind) {
                return switch (kind) {
                    case LIST -> new ListType(new UnknownType());
                    case SET -> new SetType(new UnknownType());
                    case DICTIONARY -> new OrderedDictionaryType(new UnknownType(), new UnknownType());
                };
            }

            @Override
            public Expression createCollection(ComprehensionLowerer.CollectionKind kind) {
                return new ObjectNewExpression(collectionType(kind));
            }

            @Override
            public Expression append(SimpleIdentifier collection, ComprehensionLowerer.CollectionKind kind,
                                     List<Expression> values, Node origin) {
                String method = kind == ComprehensionLowerer.CollectionKind.DICTIONARY ? "put" : "add";
                return new MethodCall(collection, new SimpleIdentifier(method).remap(origin), values);
            }

            @Override
            public String loopVariableName(String originalName, int ordinal) {
                return "_".equals(originalName) ? "_item_" + ordinal : originalName;
            }
        });
    }

    private void configureSupportAndRenderers() {
        registerRenderer(ListLiteral.class, this::toStringListLiteral);
        registerRenderer(SetLiteral.class, this::toStringSetLiteral);
        registerRenderer(DictionaryLiteral.class, this::toStringDictionaryLiteral);
        registerRenderer(MultipleAssignmentStatement.class, this::toStringMultipleAssignmentStatement);
        registerRenderer(ChainedAssignmentStatement.class, this::toStringChainedAssignmentStatement);
        registerRenderer(PlainCollectionLiteral.class, this::toStringPlainCollectionLiteral);
        registerRenderer(InterpolatedStringLiteral.class, this::toStringInterpolatedStringLiteral);
        registerRenderer(FloatLiteral.class, this::toStringFloatLiteral);
        registerRenderer(IntegerLiteral.class, this::toStringIntegerLiteral);
        registerRenderer(QualifiedIdentifier.class, this::toStringQualifiedIdentifier);
        registerRenderer(StringLiteral.class, this::toStringStringLiteral);
        registerRenderer(UserType.class, this::toStringUserType);
        // Ссылка на примитив выражается объектом-обёрткой: int& -> Integer
        registerRenderer(ReferenceType.class, ref -> wrapperTypeName(ref.getTargetType()));
        registerRenderer(MemoryAllocationCall.class, m -> toString(m.toNew()));
        registerRenderer(MemoryFreeCall.class, m -> toString(m.toDelete()));
        registerRenderer(Type.class, this::toStringType);
        registerRenderer(SelfReference.class, this::toStringSelfReference);
        registerRenderer(UnaryMinusOp.class, this::toStringUnaryMinusOp);
        registerRenderer(UnaryPlusOp.class, this::toStringUnaryPlusOp);
        registerRenderer(AddOp.class, this::toStringAddOp);
        registerRenderer(SubOp.class, this::toStringSubOp);
        registerRenderer(MulOp.class, this::toStringMulOp);
        registerRenderer(DivOp.class, this::toStringDivOp);
        registerRenderer(ModOp.class, this::toStringModOp);
        registerRenderer(MatMulOp.class, this::toStringMatMulOp);
        registerRenderer(FloorDivOp.class, this::toStringFloorDivOp);
        registerRenderer(EqOp.class, this::toStringEqOp);
        registerRenderer(GeOp.class, this::toStringGeOp);
        registerRenderer(GtOp.class, this::toStringGtOp);
        registerRenderer(LeOp.class, this::toStringLeOp);
        registerRenderer(LtOp.class, this::toStringLtOp);
        registerRenderer(InstanceOfOp.class, this::toStringInstanceOfOp);
        registerRenderer(NotEqOp.class, this::toStringNotEqOp);
        registerRenderer(ShortCircuitAndOp.class, this::toStringShortCircuitAndOp);
        registerRenderer(ShortCircuitOrOp.class, this::toStringShortCircuitOrOp);
        registerRenderer(NotOp.class, this::toStringNotOp);
        registerRenderer(ParenthesizedExpression.class, this::toStringParenthesizedExpression);
        registerRenderer(AssignmentExpression.class, this::toStringAssignmentExpression);
        registerRenderer(AssignmentStatement.class, this::toStringAssignmentStatement);
        registerRenderer(FieldDeclaration.class, this::toStringFieldDeclaration);
        registerRenderer(VariableDeclaration.class, node -> toStringVariableDeclaration(node));
        registerRenderer(CompoundStatement.class, this::toStringCompoundStatement);
        registerRenderer(ExpressionStatement.class, this::toStringExpressionStatement);
        registerRenderer(MethodDeclaration.class, this::toStringMethodDeclaration);
        registerRenderer(SimpleIdentifier.class, this::toStringSimpleIdentifier);
        registerRenderer(IfStatement.class, this::toStringIfStatement);
        registerRenderer(ExceptionCatchStatement.class, this::toStringExceptionCatchStatement);
        registerRenderer(CatchClause.class, this::toStringCatchClause);
        registerRenderer(ResourceContextStatement.class, this::toStringResourceContextStatement);
        registerRenderer(RaiseExceptionStatement.class, this::toStringRaiseExceptionStatement);
        registerRenderer(GeneralForLoop.class, this::toStringGeneralForLoop);
        registerRenderer(CompoundComparison.class, this::toStringCompoundComparison);
        registerRenderer(RangeForLoop.class, this::toStringRangeForLoop);
        registerRenderer(ProgramEntryPoint.class, this::toStringProgramEntryPoint);
        registerRenderer(MethodCall.class, this::toStringMethodCall);
        registerRenderer(FormatPrint.class, this::toStringFormatPrint);
        registerRenderer(PrintValues.class, this::toStringPrintValues);
        registerRenderer(FormatInput.class, this::toStringFormatInput);
        registerRenderer(InputCommand.class, this::toStringInputCommand);
        registerRenderer(FunctionCall.class, this::toStringFunctionCall);
        registerRenderer(ConstructorCall.class, this::toStringConstructorCall);
        registerRenderer(WhileLoop.class, this::toStringWhileLoop);
        registerRenderer(ScopedIdentifier.class, this::toStringScopedIdentifier);
        registerRenderer(PostfixIncrementOp.class, this::toStringPostfixIncrementOp);
        registerRenderer(PostfixDecrementOp.class, this::toStringPostfixDecrementOp);
        registerRenderer(PrefixIncrementOp.class, this::toStringPrefixIncrementOp);
        registerRenderer(PrefixDecrementOp.class, this::toStringPrefixDecrementOp);
        registerRenderer(PowOp.class, this::toStringPowOp);
        registerRenderer(PackageDeclaration.class, this::toStringPackageDeclaration);
        registerRenderer(ClassDeclaration.class, this::toStringClassDeclaration);
        registerRenderer(InheritanceSpecifier.class, specifier -> toString(specifier.getParentType()));
        // Класс-итератор — обычный класс: и реализуемый интерфейс, и методы протокола
        // уже лежат в его объявлении и теле. Регистрация всё равно нужна явная:
        // подъём по надклассу сделал бы узел «поддержанным» и в тех языках, где его нет
        registerRenderer(IteratorDefinition.class, this::toStringClassDefinition);
        registerRenderer(ClassDefinition.class, this::toStringClassDefinition);
        registerRenderer(InterfaceDeclaration.class, this::toStringInterfaceDeclaration);
        registerRenderer(InterfaceDefinition.class, this::toStringInterfaceDefinition);
        registerRenderer(EnumDeclaration.class, this::toStringEnumDeclaration);
        registerRenderer(EnumConstantDeclaration.class, constant -> toString(constant.getName()));
        registerRenderer(Comment.class, this::toStringComment);
        registerRenderer(BreakStatement.class, this::toStringBreakStatement);
        registerRenderer(ContinueStatement.class, this::toStringContinueStatement);
        registerRenderer(ObjectConstructorDefinition.class, this::toStringObjectConstructorDefinition);
        registerRenderer(ObjectDestructorDefinition.class, this::toStringObjectDestructorDefinition);
        registerRenderer(MethodDefinition.class, this::toStringMethodDefinition);
        registerRenderer(SwitchStatement.class, this::toStringSwitchStatement);
        registerRenderer(CaseBlock.class, this::toStringCaseBlock);
        registerRenderer(NullLiteral.class, this::toStringNullLiteral);
        registerRenderer(StaticImportAll.class, this::toStringStaticImportAll);
        registerRenderer(StaticImportMembersFromModule.class, this::toStringStaticImportMembersFromModule);
        registerRenderer(ImportAllFromModule.class, this::toStringImportAllFromModule);
        registerRenderer(ImportMembersFromModule.class, this::toStringImportMembersFromModule);
        registerRenderer(ImportModule.class, this::toStringImportModule);
        registerRenderer(Include.class, this::toStringInclude);
        registerRenderer(ObjectNewExpression.class, this::toStringObjectNewExpression);
        registerRenderer(BoolLiteral.class, this::toStringBoolLiteral);
        registerRenderer(MemberAccess.class, this::toStringMemberAccess);
        registerRenderer(ArrayNewExpression.class, this::toStringArrayNewExpression);
        registerRenderer(ArrayInitializer.class, this::toStringArrayInitializer);
        registerRenderer(ReturnStatement.class, this::toStringReturnStatement);
        registerRenderer(CastTypeExpression.class, this::toStringCastTypeExpression);
        registerRenderer(IndexExpression.class, this::toStringIndexExpression);
        registerRenderer(TernaryOperator.class, this::toStringTernaryOperator);
        registerRenderer(BitwiseAndOp.class, this::toStringBitwiseAndOp);
        registerRenderer(BitwiseOrOp.class, this::toStringBitwiseOrOp);
        registerRenderer(XorOp.class, this::toStringXorOp);
        registerRenderer(InversionOp.class, this::toStringInversionOp);
        registerRenderer(LeftShiftOp.class, this::toStringLeftShiftOp);
        registerRenderer(RightShiftOp.class, this::toStringRightShiftOp);
        registerRenderer(BinaryComparison.class, this::toStringBinaryComparison);
        registerRenderer(MultipleAssignmentStatement.class, this::toStringMultipleAssignmentStatement);
        registerRenderer(InfiniteLoop.class, this::toStringInfiniteLoop);
        registerRenderer(ExpressionSequence.class, this::toStringExpressionSequence);
        registerRenderer(CharacterLiteral.class, this::toStringCharacterLiteral);
        registerRenderer(DoWhileLoop.class, this::toStringDoWhileLoop);
        registerRenderer(ForEachLoop.class, this::toStringForEachLoop);
        registerRenderer(PointerPackOp.class, this::toStringPointerPackOp);
        registerRenderer(DefinitionArgument.class, d -> toString(d.getInitialExpression()));
        registerRenderer(PointerUnpackOp.class, this::toStringPointerUnpackOp);
        registerRenderer(Annotation.class, this::toStringAnnotation);
        registerRenderer(ContainsOp.class, this::toStringContainsOp);
        registerRenderer(ReferenceEqOp.class, this::toStringReferenceEqOp);
        registerRenderer(FunctionDefinition.class, this::toStringFunctionDefinition);
        registerRenderer(EmptyStatement.class, this::toStringEmptyStatement);
        registerRenderer(ConditionBranch.class, this::toStringConditionBranch);
        registerRenderer(Shape.class, this::toStringShape);
        registerRenderer(FunctionDeclaration.class, this::toStringStandaloneFunctionDeclaration);
        registerRenderer(DeclarationArgument.class, this::toStringDeclarationArgument);
        registerRenderer(ListUnpackingVariableDeclaration.class,
                (node) -> toString(node.toVariableDeclaration()));
        registerRenderer(ListUnpackingAssignmentStatement.class,
                (node) -> toString(node.toMultipleAssignmentStstement()));

        registerPostRenderPreparation(Statement.class, (node, code) -> {
            if (node.getJumpLabel() != null) {
                // Оператор под меткой стоит на своей строке с тем же отступом, что и метка
                return "%s:\n%s".formatted(node.getJumpLabel().getName(), indent(code));
            }
            return code;
        });

        registerPreRenderPreparation(UnaryExpression.class, parenFiller::process);
        registerPreRenderPreparation(BinaryExpression.class, parenFiller::process);
        registerPreRenderPreparation(IndexExpression.class, parenFiller::process);
        registerPreRenderPreparation(TernaryOperator.class, parenFiller::process);
        registerPreRenderPreparation(CastTypeExpression.class, parenFiller::process);
        registerPreRenderPreparation(MethodCall.class, parenFiller::process);
        registerPreRenderPreparation(QualifiedIdentifier.class, parenFiller::process);
        registerPreRenderPreparation(MemberAccess.class, parenFiller::process);
        registerPreRenderPreparation(AssignmentExpression.class, node -> (AssignmentExpression) parenFiller.process(node));

        registerUnsupportedFeature(new PointerSubtractionInUnpackFeature());
        registerUnsupportedFeature(new PointerToMemberOperatorFeature());
        registerUnsupportedFeature(new ForEachMultipleDeclaratorsFeature());
        registerUnsupportedFeature(new NonDirectionalRangeForFeature());
        registerUnsupportedFeature(new PointerTypeFeature());
        // Параметр без имени бывает только в прототипе C/C++; здесь функция объявляется
        // вместе с телом, и безымянного параметра не существует
        registerUnsupportedFeature(new UnnamedParameterFeature());
        registerUnsupportedFeature(new ConstInFunctionSignatureFeature());
        registerUnsupportedFeature(new MultipleInheritanceForJavaFeature());
        registerUnsupportedFeature(new BareRaiseFeature());
        registerUnsupportedFeature(new NonlocalBindingFeature());
        registerUnsupportedFeature(new UnloweredGeneratorFeature());
    }


    private String toStringEmptyStatement(EmptyStatement emptyStatement) {
        return "";
    }

    private String toStringFunctionDefinition(FunctionDefinition functionDefinition) {
        StringBuilder builder = new StringBuilder();

        // Преобразование типа нужно, чтобы избежать вызова toString(Node node)
        String methodDeclaration = toString((FunctionDeclaration) functionDefinition.getDeclaration());
        builder.append(methodDeclaration);

        String body = toString(functionDefinition.getBody());
        if (_openBracketOnSameLine)
        { builder.append(" ").append(body).append("\n"); }
        else
        { builder.append("\n").append(indent(body)).append("\n"); }

        return builder.toString();
    }

    /**
     * Объявление функции, стоящее в программе само по себе, — предварительное объявление
     * (прототип) C/C++, которому в Java соответствия нет: метод объявляется вместе с телом, а
     * сигнатура без тела не компилируется. Поэтому прототип исчезает — всё, что он объявлял,
     * несёт определение той же функции.
     * <p>
     * Внутри определения это тот же узел, но уже заголовок метода, и печатать его надо целиком:
     * определение печатает своё объявление через общую диспетчеризацию, иначе узел не попал бы
     * ни в хуки, ни в source map.
     */
    private String toStringStandaloneFunctionDeclaration(FunctionDeclaration functionDeclaration) {
        return ctx.isDirectlyInNode(FunctionDefinition.class)
                ? toStringFunctionDeclaration(functionDeclaration)
                : "";
    }

    private String toStringFunctionDeclaration(FunctionDeclaration functionDeclaration) {
        StringBuilder builder = new StringBuilder();
        builder.append(toStringAnnotations(functionDeclaration.getAnnotations()));

        // Считаем каждую функцию доступной извне
        builder.append("public static ");

        String returnType = toString(functionDeclaration.getReturnType());
        builder.append(returnType).append(" ");

        String name = toString(functionDeclaration.getName());
        builder.append(name);

        String parameters = toStringParameters(functionDeclaration.getArguments());
        builder.append(parameters);

        return builder.toString();
    }

    private String toStringInputCommand(InputCommand inputCommand) {
        var builder = new StringBuilder();

        int i = 0;
        for (Expression stringPart : inputCommand.getArguments()) {
            if (i > 0) {
                builder
                        .append(indent(toString(inputCommand.getArguments().getFirst())))
                        .append(" = ")
                        .append("new Scanner(System.in).");
            }
            else {
                builder
                        .append(toString(inputCommand.getArguments().getFirst()))
                        .append(" = ")
                        .append("new Scanner(System.in).");
            }

            Type exprType = ctx.inferType(stringPart);
            switch (exprType) {
                case StringType stringType -> {
                    builder.append("next()");
                }
                case IntType integerType -> {
                    builder.append("nextInt()");
                }
                case FloatType floatType -> {
                    builder.append("nextDouble()");
                }
                default -> {
                    throw new IllegalStateException("Unsupported type in format input in Java: " + exprType);
                }
            }

            builder.append("\n");
            i += 1;
        }

        builder.deleteCharAt(builder.length() - 1);
        return builder.toString();
    }

    private String toStringFormatInput(FormatInput formatInput) {
        var builder = new StringBuilder();

        builder.append("new Scanner(System.in).");
        if (formatInput.getArguments().size() > 1) {
            throw new IllegalStateException("Multiple input values are not supported in Java");
        }

        for (Expression stringPart : formatInput.getArguments()) {
            Type exprType = ctx.inferType(stringPart);
            switch (exprType) {
                case StringType stringType -> {
                    builder.append("next()");
                }
                case IntType integerType -> {
                    builder.append("nextInt()");
                }
                case FloatType floatType -> {
                    builder.append("nextDouble()");
                }
                default -> {
                    throw new IllegalStateException("Unsupported type in format input in Java: " + exprType);
                }
            }
        }

        return builder.toString();
    }

    private String toStringFormatPrint(FormatPrint formatPrint) {
        return String.format(
                "System.out.printf(%s, %s)",
                formatPrint.getFormatString(),
                toStringExprList(formatPrint.getArguments())
        );
    }

    private String toStringExprList(List<Expression> arguments) {
        return arguments.stream().map(this::toString).collect(Collectors.joining(", "));
    }

    public String toStringPointerPackOp(PointerPackOp ptr) {
        return toString(ptr.getArgument());
    }

    public String toStringAnnotation(Annotation annotation) {
        StringBuilder builder = new StringBuilder();
        builder.append("@");
        builder.append(toString(annotation.getName()));
        if (annotation.getArguments().length > 0) {
            builder.append("(");
            for (Expression arg : annotation.getArguments()) {
                builder.append(toString(arg));
                builder.append(", ");
            }
            if (builder.substring(builder.length() - 2, builder.length()) == ", ") {
                builder.replace(builder.length() - 2, builder.length(), "");
            }
            builder.append(")");
        }
        return builder.toString();
    }

    public String toStringPointerUnpackOp(PointerUnpackOp ptr) {
        if (SemanticFeature.test(this, PointerSubtractionInUnpackFeature.class, ptr)) {
            throw new UnsupportedViewingException("Subtraction of pointers cannot be converted to indexing");
        }
        return toString(ptr.getArgument());
    }

    public String toStringListLiteral(ListLiteral list) {
        var builder = new StringBuilder();
        String typeHint = "";
        builder.append(String.format("new %s<%s>(%s.of(",
                libraryClass("ArrayList", list), typeHint, libraryClass("List", list)));
        for (Expression expression : list.getList()) {
            builder.append(String.format("%s, ", toString(expression)));
        }
        if (builder.toString().endsWith(", ")) {
            builder.delete(builder.length() - 2, builder.length());
        }
        builder.append("))");
        return builder.toString();
    }

    public String toStringSetLiteral(SetLiteral list) {
        var builder = new StringBuilder();
        String typeHint = list.getTypeHint() == null ? "" : toString(list.getTypeHint());
        builder.append(String.format("new %s<%s>() {{", libraryClass("HashSet", list), typeHint));
        for (Expression expression : list.getList()) {
            builder.append(String.format("add(%s);", toString(expression)));
        }
        builder.append("}}");
        return builder.toString();
    }

    public String toStringDictionaryLiteral(DictionaryLiteral list) {
        var builder = new StringBuilder();
        String keyTypeHint = list.getKeyTypeHint() == null ? "" : toString(list.getKeyTypeHint());
        String valueTypeHint = list.getValueTypeHint() == null || keyTypeHint.isEmpty() ? "" : ", ".concat(toString(list.getValueTypeHint()));
        builder.append(String.format("new %s<%s%s>() {{",
                libraryClass("TreeMap", list), keyTypeHint, valueTypeHint));
        for (Map.Entry<Expression, Expression> entry : list.getDictionary().entrySet()) {
            builder.append(String.format("put(%s, %s);", toString(entry.getKey()), toString(entry.getValue())));
        }
        builder.append("}}");
        return builder.toString();
    }

    public String toStringPlainCollectionLiteral(PlainCollectionLiteral unmodifiableListLiteral) {
        var builder = new StringBuilder();
        String typeHint = unmodifiableListLiteral.getTypeHint() == null ? "Object" : toString(unmodifiableListLiteral.getTypeHint());
        builder.append(String.format("new %s[] {", typeHint));

        for (Expression expression : unmodifiableListLiteral.getList()) {
            builder.append(toString(expression)).append(", ");
        }

        if (builder.length() > 2) {
            builder.deleteCharAt(builder.length() - 1);
            builder.deleteCharAt(builder.length() - 1);
        }

        builder.append("}");
        return builder.toString();
    }

    public String toStringInterpolatedStringLiteral(InterpolatedStringLiteral interpolatedStringLiteral) {
        var builder = new StringBuilder();
        var argumentsBuilder = new StringBuilder();

        builder.append("String.format(\"");
        for (Expression stringPart : interpolatedStringLiteral.components()) {
            Type exprType = ctx.inferType(stringPart);
            switch (exprType) {
                case StringType stringType -> {
                    var string = toString(stringPart);
                    builder.append(string, 1, string.length() - 1);
                }
                case IntType integerType -> {
                    builder.append("%d");
                    argumentsBuilder.append(toString(stringPart)).append(", ");
                }
                case FloatType floatType -> {
                    builder.append("%f");
                    argumentsBuilder.append(toString(stringPart)).append(", ");
                }
                default -> {
                    builder.append("%s");
                    argumentsBuilder.append(toString(stringPart)).append(", ");
                }
            }
        }
        builder.append("\"");

        if (argumentsBuilder.length() > 2) {
            argumentsBuilder.deleteCharAt(argumentsBuilder.length() - 1);
            argumentsBuilder.deleteCharAt(argumentsBuilder.length() - 1);

            builder
                    .append(", ")
                    .append(argumentsBuilder.toString());
        }

        builder.append(")");
        return builder.toString();
    }

    public String toStringPrintValues(PrintValues printValues) {
        StringBuilder builder = new StringBuilder();

        builder.append("System.out.");
        builder.append(printValues.addsNewLine() ? "println" : "print");
        builder.append("(");

        if (printValues.valuesCount() > 1) {
            builder.append("String.join(");

            if (printValues.separator != null) {
                builder
                        .append(toString(printValues.separator))
                        .append(", ");
            }

            for (Expression value : printValues.getArguments()) {
                builder
                        .append(toString(value))
                        .append(", ");
            }
            builder.deleteCharAt(builder.length() - 1);
            builder.deleteCharAt(builder.length() - 1);

            if (!printValues.addsNewLine() && printValues.end != null && !printValues.end.getUnescapedValue().isEmpty()) {
                builder.append(", ");
                builder.append(toString(printValues.end));
            }

            builder.append(")");
        }
        else if (printValues.valuesCount() == 1) {
            builder.append(
                    toString(printValues.getArguments().getFirst())
            );
        }

        builder.append(")");

        return builder.toString();
    }

    public String toStringUnaryPlusOp(UnaryPlusOp unaryPlusOp) {
        return "+" + toString(unaryPlusOp.getArgument());
    }

    public String toStringUnaryMinusOp(UnaryMinusOp unaryMinusOp) {
        return "-" + toString(unaryMinusOp.getArgument());
    }

    private String toStringDoWhileLoop(DoWhileLoop doWhileLoop) {
        return toStringDoWhile(doWhileLoop.getBody(), doWhileLoop.getCondition());
    }

    /**
     * @param condition условие продолжения; {@code null} — бесконечный цикл, условие {@code true}
     */
    private String toStringDoWhile(Statement body, @Nullable Expression condition) {
        StringBuilder builder = new StringBuilder();

        builder.append("do");

        if (_openBracketOnSameLine) {
            builder.append(" {\n");
        }
        else {
            builder.append("\n").append(indent("{\n"));
        }

        List<Node> nodes = new ArrayList<>();
        if (body instanceof CompoundStatement) {
            nodes.addAll(Arrays.asList(((CompoundStatement) body).getNodes()));
        }
        else {
            nodes.add(body);
        }

        increaseIndentLevel();
        var constructor = ctx.viewingIterateBody(nodes);
        for (Node node : constructor) {
            constructor.appendString(indent(toString(node)));
        }
        builder.append(String.join("\n", constructor.stringBuffer())).append("\n");
        decreaseIndentLevel();

        String tail = "while (%s);".formatted(condition == null ? "true" : toString(condition));
        if (_openBracketOnSameLine) {
            builder
                    .append(indent("} "))
                    .append(tail);
        }
        else {
            builder
                    .append(indent("}\n"))
                    .append(indent(tail));
        }

        return builder.toString();
    }

    private String toStringForEachLoop(ForEachLoop forEachLoop) {
        var type = toString(forEachLoop.getItem().getType());
        if (SemanticFeature.test(this, ForEachMultipleDeclaratorsFeature.class, forEachLoop)) {
            throw new UnsupportedViewingException("Java doesn't have multiple declarators in for-each loop");
        }
        var iterVarId = toString(forEachLoop.getItem().getDeclarators()[0].getIdentifier());
        var iterable = toString(forEachLoop.getExpression());

        StringBuilder builder = new StringBuilder()
                .append("for (")
                .append(type)
                .append(" ")
                .append(iterVarId)
                .append(" : ")
                .append(iterable)
                .append(")");

        // Отступ нужен только телу на новой строке: на строке заголовка он раздвигал ") {"
        Statement body = forEachLoop.getBody();
        if (rendersAsBlock(body) && _openBracketOnSameLine) {
            builder.append(" ").append(toStringBodyAsBlock(body));
        } else if (rendersAsBlock(body)) {
            builder.append("\n").append(indent(toStringBodyAsBlock(body)));
        } else {
            increaseIndentLevel();
            builder.append("\n").append(indent(toString(body)));
            decreaseIndentLevel();
        }
        return builder.toString();
    }

    private String toStringCharacterLiteral(CharacterLiteral characterLiteral) {
        String symbol = characterLiteral.escapedString();
        return "'" + symbol + "'";
    }

    private String toStringExpressionSequence(ExpressionSequence expressionSequence) {
         StringBuilder builder = new StringBuilder();

         for (Expression expression : expressionSequence.getExpressions()) {
             builder.append(toString(expression)).append(", ");
         }

         // Удаляем лишние пробел и запятую
         if (builder.length() > 2) {
             builder.deleteCharAt(builder.length() - 1);
             builder.deleteCharAt(builder.length() - 1);
         }

         return builder.toString();
    }

    private String toStringInfiniteLoop(InfiniteLoop infiniteLoop) {
        if (infiniteLoop.getLoopType() == LoopType.DO_WHILE) {
            return toStringDoWhile(infiniteLoop.getBody(), null);
        }

        StringBuilder builder = new StringBuilder();
        var loopHeader = infiniteLoop.getLoopType() == LoopType.FOR ? "for (;;)" : "while (true)";

        builder.append(loopHeader);
        Statement body = infiniteLoop.getBody();

        if (rendersAsBlock(body)) {
            if (_openBracketOnSameLine) {
                builder
                        .append(" ")
                        .append(toStringBodyAsBlock(body));
            }
            else {
                builder.append("\n");
                builder.append(indent(toStringBodyAsBlock(body)));
            }
        }
        else {
            builder.append("\n");
            increaseIndentLevel();
            builder.append(indent(toString(body)));
            decreaseIndentLevel();
        }

        return builder.toString();
    }

    private String toStringSelfReference(SelfReference selfReference) {
        return "this";
    }

    private String toStringObjectConstructorDefinition(ObjectConstructorDefinition objectConstructor) {
        MethodDeclaration constructorDeclaration = objectConstructor.getDeclaration();

        StringBuilder builder = new StringBuilder();
        builder.append(toStringAnnotations(constructorDeclaration.getAnnotations()));

        String modifiers = toString(constructorDeclaration.getModifiers());
        if (!modifiers.isEmpty()) {
            builder.append(modifiers).append(" ");
        }

        String name;
        if (constructorDeclaration.getOwner() != null) {
            name = toString(constructorDeclaration.getOwner().getName());
        } else if (constructorDeclaration.getParentDeclaration() != null) {
            name = toString(constructorDeclaration.getParentDeclaration().getName());
        } else {
            name = toString(objectConstructor.getName());
        }
        builder.append(name);

        String parameters = toStringParameters(constructorDeclaration.getArguments());
        if (!parameters.isEmpty()) {
            builder.append(parameters);
        }

        String body = toString(objectConstructor.getBody());
        if (_openBracketOnSameLine)
            { builder.append(" ").append(body); }
        else
            { builder.append("\n").append(indent(body)); }

        return builder.toString();
    }

    private String toStringObjectDestructorDefinition(ObjectDestructorDefinition destructor) {
        MethodDeclaration declaration = destructor.getDeclaration();
        ObjectDestructorDefinition javaDestructor = new ObjectDestructorDefinition(
                declaration.getOwner(),
                new SimpleIdentifier("finalize").remap(declaration.getName()),
                declaration.getAnnotations(),
                declaration.getModifiers(),
                destructor.getBody()
        ).remap(destructor);
        return toStringMethodDefinition(javaDestructor);
    }

    private String toStringMultipleAssignmentStatement(MultipleAssignmentStatement multipleAssignmentStatement) {
        StringBuilder builder = new StringBuilder();

        for (AssignmentStatement stmt : multipleAssignmentStatement.getStatements()) {
            builder.append(toString(stmt)).append("\n");
        }

        // Удаляем последний перевод строки
        if (builder.length() > 1) {
            builder.deleteCharAt(builder.length() - 1);
        }

        return builder.toString();
    }

    private String toStringRightShiftOp(RightShiftOp rightShiftOp) {
        return toString(rightShiftOp, ">>");
    }

    private String toStringLeftShiftOp(LeftShiftOp leftShiftOp) {
        return toString(leftShiftOp, "<<");
    }

    private String toStringInversionOp(InversionOp inversionOp) {
        return "~" + toString(inversionOp.getArgument());
    }

    private String toStringXorOp(XorOp xorOp) {
        return toString(xorOp, "^");
    }

    private String toStringBitwiseOrOp(BitwiseOrOp bitwiseOrOp) {
        return toString(bitwiseOrOp, "|");
    }

    private String toStringBitwiseAndOp(BitwiseAndOp bitwiseAndOp) {
        return toString(bitwiseAndOp, "&");
    }

    private String toStringTernaryOperator(TernaryOperator ternaryOperator) {
        String condition = toString(ternaryOperator.getCondition());
        String consequence = toString(ternaryOperator.getThenExpr());
        String alternative = toString(ternaryOperator.getElseExpr());
        return "%s ? %s : %s".formatted(condition, consequence, alternative);
    }

    private String toStringIndexExpression(IndexExpression indexExpression) {
        Expression arrayName = indexExpression.getExpression();
        String name = toString(arrayName);
        String index = toString(indexExpression.getIndex());
        return "%s[%s]".formatted(name, index);
    }

    private String toStringCastTypeExpression(CastTypeExpression castTypeExpression) {
        String castType = toString(castTypeExpression.getCastType());
        String value = toString(castTypeExpression.getValue());
        return "(%s) %s".formatted(castType, value);
    }

    /**
     * Возвращает ли объемлющий метод {@code void}.
     * <p>
     * Порядок проверок существенный. Синтетический main — это <b>самый внешний</b> контекст:
     * узла в дереве у него нет, и он объемлет всё, что печатается внутри него. Поэтому флаг
     * спрашивается последним — любое настоящее определение метода на стеке кадров ближе, и
     * отвечать должно оно. Проверь флаг первым — и {@code return x;} внутри метода
     * анонимного класса, объявленного в теле main, схлопнется в {@code return;}.
     */
    private boolean isInVoidMethod() {
        Optional<MethodDefinition> enclosing = ctx.getEnclosingNode(MethodDefinition.class);
        if (enclosing.isPresent()) {
            return enclosing.get().getDeclaration().getReturnType() instanceof NoReturn;
        }
        return ctx.getFlag(SYNTHETIC_VOID_MAIN).orElse(false);
    }

    private String toStringReturnStatement(ReturnStatement returnStatement) {
        if (isInVoidMethod())
            return "return;";

        Expression expression = returnStatement.getExpression();
        return (expression != null) ? "return %s;".formatted(toString(expression)) : "return;";
    }

    private String toStringArrayInitializer(ArrayInitializer initializer) {
        StringBuilder builder = new StringBuilder();
        builder.append("{");

        List<Expression> values = initializer.getValues();
        for (Expression value : values) {
            builder
                    .append(toString(value))
                    .append(", ");
        }

        if (builder.length() > 1) {
            // Удаляем лишние пробел и запятую
            builder.deleteCharAt(builder.length() - 1);
            builder.deleteCharAt(builder.length() - 1);
        }

        builder.append("}");
        return builder.toString();
    }

    private String toStringArrayNewExpression(ArrayNewExpression arrayNewExpression) {
        StringBuilder builder = new StringBuilder();
        builder.append("new ");

        String type = toString(arrayNewExpression.getType());
        builder.append(type);

        String dimensions = toString(arrayNewExpression.getShape());
        builder.append(dimensions);

        ArrayInitializer optionalInitializer = arrayNewExpression.getInitializer();
        if (optionalInitializer != null) {
            String initializer = toString(optionalInitializer);
            builder.append(" ").append(initializer);
        }

        return builder.toString();
    }

    private String toStringMemberAccess(MemberAccess memberAccess) {
        String object = toString(memberAccess.getExpression());
        String member = toString(memberAccess.getMember());
        return "%s.%s".formatted(object, member);
    }

    private String toStringBoolLiteral(BoolLiteral boolLiteral) {
        return boolLiteral.getValue() ? "true" : "false";
    }

    private String toStringObjectNewExpression(ObjectNewExpression objectNewExpression) {
        String typeName = toString(objectNewExpression.getType());

        String arguments = objectNewExpression
                .getConstructorArguments()
                .stream()
                .map(this::toString)
                .collect(Collectors.joining(", "));

        return "new %s(%s)".formatted(typeName, arguments);
    }

    private String toStringMethodCall(MethodCall methodCall) {
        String object = toString(methodCall.getObject());
        if (methodCall.getQualifier() != null) {
            if (!(methodCall.getObject() instanceof SuperClassReference)) {
                throw new UnsupportedViewingException("Java supports qualified method calls only through interface super");
            }
            object = toString(methodCall.getQualifier()) + "." + object;
        }
        String methodName = toString(methodCall.getFunctionName());

        String arguments = methodCall
                .getArguments()
                .stream()
                .map(this::toString)
                .collect(Collectors.joining(", "));

        return "%s.%s(%s)".formatted(object, methodName, arguments);
    }

    private String toStringUserType(UserType userType) {
        if (userType instanceof GenericUserType generic) {
            String args = Arrays.stream(generic.getTypeParameters()).map(this::wrapperTypeName).collect(Collectors.joining(", "));
            return String.format("%s<%s>", toStringUserTypeName(generic), args);
        }
        return toStringUserTypeName(userType);
    }

    /**
     * Имя пользовательского типа вместе с цепочкой вложенности: {@code Outer.Inner}. Печатать
     * здесь {@code getName()} значило бы терять квалификацию, которую записал парсер — в том
     * числе ту, что была в исходном коде.
     */
    private String toStringUserTypeName(UserType userType) {
        return switch (userType.getQualifiedName()) {
            case ScopedIdentifier scoped ->
                    scoped.getScopeResolution().stream().map(this::toString).collect(Collectors.joining("."));
            case QualifiedIdentifier qualified ->
                    "%s.%s".formatted(toStringUserTypeNamePart(qualified.getScope()), toString(qualified.getMember()));
            case Identifier identifier -> toString(identifier);
        };
    }

    private String toStringUserTypeNamePart(Identifier identifier) {
        return identifier instanceof QualifiedIdentifier qualified
                ? "%s.%s".formatted(toStringUserTypeNamePart(qualified.getScope()), toString(qualified.getMember()))
                : toString(identifier);
    }

    private String toStringStaticImportAll(StaticImportAll staticImportAll) {
        String importTemplate = "import static %s.*;";
        return importTemplate.formatted(toStringImportedName(staticImportAll.getModuleName()));
    }

    private String toStringStaticImportMembersFromModule(StaticImportMembersFromModule staticImportMembers) {
        StringBuilder builder = new StringBuilder();

        String importTemplate = "import static %s.%s;";
        for (Identifier member : staticImportMembers.getMembers()) {
            builder
                    .append(
                            importTemplate.formatted(
                                    toStringImportedName(staticImportMembers.getModuleName()),
                                    toStringImportedName(member)
                            )
                    )
                    .append("\n");
            ;
        }

        // Удаляем последний символ перевода строки
        builder.deleteCharAt(builder.length() - 1);

        return builder.toString();
    }

    private String toStringImportAllFromModule(ImportAllFromModule importAll) {
        String importTemplate = "import %s.*;";
        return importTemplate.formatted(toStringImportedName(importAll.getModuleName()));
    }

    private String toStringImportModule(ImportModule importModule) {
        return "import %s;".formatted(toStringImportedName(importModule.getModuleName()));
    }

    /**
     * {@code #include} именует файл, а Java-импорт — тип: имя собирается из пути, у которого
     * снято расширение, а разделители каталогов заменены точками. Точнее без резолва по
     * проекту не сказать (см. {@code ImportResolver}).
     */
    private String toStringInclude(Include include) {
        if (isLibraryInclude(include)) {
            return "";
        }
        return "import %s;".formatted(
                ImportPathConverter.filePathToDottedName(include.getFileName().getUnescapedValue()));
    }

    /**
     * {@code #include <...>} подключает стандартную библиотеку C++, у которой в Java нет
     * соответствия: коллекции здесь печатаются полными именами, математика живёт в
     * {@code java.lang}. Поэтому такое подключение исчезает — {@code import vector;} был бы
     * не переводом, а мусором.
     */
    private boolean isLibraryInclude(Include include) {
        return include.getIncludeType() == Include.IncludeType.POINTY_BRACKETS_FORM
                || include.getResolverMetadata().map(ImportResolverMetadata::isLibrary).orElse(false);
    }

    /**
     * Импорт, которому в Java нечего соответствовать: C++-only {@code #include <...>} (см.
     * {@link #isLibraryInclude}), либо библиотечный импорт другого языка (Python {@code random}
     * и т. п.), чьё имя не значится в {@link JavaLibraryImportRegistry} — то есть родом не из
     * Java. Метка "библиотечный" ставится либо резолвером с контекстом проекта, либо сразу при
     * разборе (см. {@code JavaParser}/{@code PythonParser}), так что проверка работает и без
     * него.
     */
    private boolean isUnrenderableImport(Import importNode) {
        if (importNode instanceof Include include) {
            return isLibraryInclude(include);
        }
        if (!importNode.getResolverMetadata().map(ImportResolverMetadata::isLibrary).orElse(false)) {
            return false;
        }
        return moduleNamesOf(importNode).stream().noneMatch(JavaLibraryImportRegistry::isLibraryModule);
    }

    /**
     * Алиасинг импорта ({@code import x as y}) Java не поддерживает, поэтому от алиаса
     * остаётся только настоящее имя — тихая, но неизбежная потеря.
     */
    private String toStringImportedName(Identifier identifier) {
        return toString(identifier instanceof Alias alias ? alias.getRealName() : identifier);
    }

    private String toStringImportMembersFromModule(ImportMembersFromModule importMembers) {
        StringBuilder builder = new StringBuilder();

        String importTemplate = "import %s.%s;";
        for (Identifier member : importMembers.getMembers()) {
            builder
                    .append(
                        importTemplate.formatted(
                            toStringImportedName(importMembers.getModuleName()),
                            toStringImportedName(member)
                        )
                    )
                    .append("\n");
            ;
        }

        // Удаляем последний символ перевода строки
        if (!importMembers.getMembers().isEmpty()) {
            builder.deleteCharAt(builder.length() - 1);
        }

        return builder.toString();
    }

    private String toStringNullLiteral(NullLiteral nullLiteral) {
        return "null";
    }

    private static boolean endsWithJump(List<Node> nodes) {
        return !nodes.isEmpty() && (nodes.getLast() instanceof JumpStatement
                || nodes.getLast() instanceof ReturnStatement
                || nodes.getLast() instanceof RaiseExceptionStatement);
    }

    private String toStringCaseBlock(CaseBlock caseBlock) {
        StringBuilder builder = new StringBuilder();

        Statement caseBlockBody;
        if (caseBlock instanceof MatchValueCaseBlock mvcb) {
            builder.append("case ");
            builder.append(mvcb.getMatchValues().stream()
                    .map(matchValue -> toString(matchValue))
                    .collect(Collectors.joining(", ")));
            builder.append(":");
            caseBlockBody = mvcb.getBody();
        }
        else if (caseBlock instanceof DefaultCaseBlock dcb) {
            builder.append("default:");
            caseBlockBody = dcb.getBody();
        }
        else {
            throw new IllegalStateException("Unsupported case block type: " + caseBlock.getClass());
        }

        List<Node> nodesList;
        if (caseBlockBody instanceof CompoundStatement compoundStatement) {
            nodesList = Arrays.asList(compoundStatement.getNodes());
        }
        else {
            nodesList = List.of(caseBlockBody);
        }

        // Внутри case веток нельзя объявлять переменные, нужно обернуть их скобками,
        // поэтому проверяем наличие деклараций переменных
        boolean hasDeclarationInside = false;
        for (Node node : nodesList) {
            if (node instanceof VariableDeclaration) {
                hasDeclarationInside = true;
                break;
            }
        }

        // Пустая ветка тоже заканчивается break, иначе она провалится в следующую. После
        // безусловного перехода break недостижим, а в Java это ошибка компиляции
        boolean endsWithBreak = (caseBlock instanceof BasicCaseBlock || caseBlock instanceof DefaultCaseBlock)
                && !endsWithJump(nodesList);
        if (!nodesList.isEmpty() || endsWithBreak) {
            if (_bracketsAroundCaseBranches || hasDeclarationInside) {
                if (_openBracketOnSameLine) {
                    builder.append(" {\n");
                }
                else {
                    builder.append("\n").append(indent("{\n"));
                }
            }
            else {
                builder.append("\n");
            }

            increaseIndentLevel();

            if (!nodesList.isEmpty()) {
                builder.append(indent(caseBodyToString(caseBlockBody, nodesList))).append("\n");
            }

            if (endsWithBreak) {
                builder.append(indent("break;"));
            }
            else {
                builder.deleteCharAt(builder.length() - 1);
            }

            decreaseIndentLevel();

            if (_bracketsAroundCaseBranches || hasDeclarationInside) {
                builder
                        .append("\n")
                        .append(indent("}"));
            }
        }

        return builder.toString();
    }

    /**
     * Операторы тела ветки case без скобок блока, первая строка - без отступа. Рендерер блока
     * здесь не вызывается, поэтому хуки (разметка карты кода, комментарии) применяются к телу
     * явно: иначе у тела не было бы позиции, а его диапазон начинается с первого оператора.
     */
    private String caseBodyToString(Statement body, List<Node> nodes) {
        String statements = nodes.stream()
                .map(node -> toString(node))
                .collect(Collectors.joining("\n" + indent("")));
        return body instanceof CompoundStatement ? applyHooks(body, statements) : statements;
    }

    private String toStringSwitchStatement(SwitchStatement switchStatement) {
        StringBuilder builder = new StringBuilder();

        builder.append("switch (");
        builder.append(toString(switchStatement.getTargetExpression()));
        builder.append(") ");

        if (_openBracketOnSameLine) {
            builder.append("{\n");
        }
        else {
            builder.append("\n").append(indent("{\n"));
        }

        increaseIndentLevel();
        for (CaseBlock caseBlock : switchStatement.getCases()) {
            builder
                    .append(indent(toString(caseBlock)))
                    .append("\n");
        }

        if (switchStatement.hasDefaultCase()) {
            builder
                    .append(indent(toString(switchStatement.getDefaultCase())))
                    .append("\n");
        }

        decreaseIndentLevel();

        builder.append(indent("}"));
        return builder.toString();
    }

    private String toStringDeclarationArgument(DeclarationArgument parameter) {
        var builder = new StringBuilder();

        String type = toString(parameter.getElementType());
        builder.append(type);

        if (parameter.isListUnpacking()) {
            builder.append(" ...");
        }

        String name = toString(parameter.getName());
        builder.append(" ").append(name);

        return builder.toString();
    }

    // В отличие от всех остальных методов, данный называется так,
    // чтобы избежать конфликтов с другими методами:
    // toStringParameters(List<Modifier> modifiers)
    // и toStringParameters(List<DeclarationArgument> parameters)
    // с точки зрения Java один и тот же тип...
    private String toStringParameters(List<DeclarationArgument> parameters) {
        StringBuilder builder = new StringBuilder();
        builder.append("(");

        int i;
        for (i = 0; i < parameters.size(); i++) {
            DeclarationArgument parameter = parameters.get(i);
            builder.append("%s, ".formatted(toString(parameter)));
        }

        // Удаляем последний пробел и запятую, если был хотя бы один параметр
        if (i > 0) {
            builder.deleteCharAt(builder.length() - 1);
            builder.deleteCharAt(builder.length() - 1);
        }

        builder.append(")");
        return builder.toString();
    }

    private String toStringMethodDeclaration(MethodDeclaration methodDeclaration) {
        return toStringMethodSignature(methodDeclaration, false) + ";";
    }

    private String toStringMethodSignature(MethodDeclaration methodDeclaration, boolean defaultMethod) {
        StringBuilder builder = new StringBuilder();
        if (methodDeclaration.getModifiers().contains(DeclarationModifier.OVERRIDE)) {
            builder.append("@Override\n").append(indent(""));
        }
        builder.append(toStringAnnotations(methodDeclaration.getAnnotations()));

        String modifiersList = toString(methodDeclaration.getModifiers());
        if (!modifiersList.isEmpty()) {
            builder.append(modifiersList).append(" ");
        }
        if (defaultMethod) {
            builder.append("default ");
        }

        String returnType = toString(methodDeclaration.getReturnType());
        builder.append(returnType).append(" ");

        String name = toString(methodDeclaration.getName());
        builder.append(name);

        String parameters = toStringParameters(methodDeclaration.getArguments());
        builder.append(parameters);

        return builder.toString();
    }

    private String toStringMethodDefinition(MethodDefinition methodDefinition) {
        StringBuilder builder = new StringBuilder();

        MethodDeclaration declaration = methodDefinition.getDeclaration();
        builder.append(toStringMethodSignature(declaration, isDefaultInterfaceMethod(declaration)));

        String body = toString(methodDefinition.getBody());
        if (_openBracketOnSameLine)
            { builder.append(" ").append(body).append("\n"); }
        else
            { builder.append("\n").append(indent(body)).append("\n"); }

        return builder.toString();
    }

    private boolean isDefaultInterfaceMethod(MethodDeclaration declaration) {
        boolean belongsToInterface = declaration.getParentDeclaration() instanceof InterfaceDeclaration
                || declaration.getOwner() instanceof org.vstu.meaningtree.nodes.types.user.Interface
                || declaration.getOwner() instanceof GenericInterface;
        return belongsToInterface
                && !declaration.getModifiers().contains(DeclarationModifier.STATIC)
                && !declaration.getModifiers().contains(DeclarationModifier.PRIVATE);
    }

    private String toStringContinueStatement(ContinueStatement stmt) {
        if (stmt.getJumpDestination() != null) {
            return "continue %s;".formatted(stmt.getJumpDestination().getName());
        }
        return "continue;";
    }

    private String toStringBreakStatement(BreakStatement stmt) {
        if (stmt.getJumpDestination() != null) {
            return "break %s;".formatted(stmt.getJumpDestination().getName());
        }
        return "break;";
    }

    private String toStringComment(Comment comment) {
        // Внутри блочного комментария "*/" закрыл бы его раньше времени
        String content = comment.getUnescapedContent();
        return switch (comment.getStyle()) {
            case LINE -> "//" + content.replace("\n", "\n//");
            case BLOCK -> "/*" + content.replace("*/", "* /") + "*/";
            case DOCUMENTATION -> "/**" + content.replace("*/", "* /") + "*/";
        };
    }

    private String toStringFieldDeclaration(FieldDeclaration decl) {
        StringBuilder builder = new StringBuilder();

        // final константного поля печатает объявление по типу; модификатор FINAL при константном
        // типе (дерево, собранное не разбором Java) дал бы его второй раз
        List<DeclarationModifier> fieldModifiers = decl.getType() != null && decl.getType().isConst()
                ? decl.getModifiers().stream().filter(modifier -> modifier != DeclarationModifier.FINAL).toList()
                : decl.getModifiers();
        String modifiers = toString(fieldModifiers);
        builder.append(modifiers);
        // Добавляем пробел в конце, если есть хотя бы один модификатор
        if (!builder.isEmpty()) {
            builder.append(" ");
        }

        VariableDeclaration variableDeclaration =
                new VariableDeclaration(decl.getType(), decl.getDeclarators()).remap(decl);
        builder.append(toStringVariableDeclaration(variableDeclaration, false));

        return builder.toString();
    }

    private String toString(List<DeclarationModifier> modifiers) {
        StringBuilder builder = new StringBuilder();

        List<DeclarationModifier> canonicalOrder = List.of(
                DeclarationModifier.PUBLIC,
                DeclarationModifier.PROTECTED,
                DeclarationModifier.PRIVATE,
                DeclarationModifier.STATIC,
                DeclarationModifier.ABSTRACT,
                DeclarationModifier.FINAL
        );
        for (DeclarationModifier modifier : canonicalOrder) {
            if (!modifiers.contains(modifier)) {
                continue;
            }
            builder.append(
                    switch (modifier) {
                        case PUBLIC -> "public";
                        case PRIVATE -> "private";
                        case PROTECTED -> "protected";
                        case ABSTRACT -> "abstract";
                        case FINAL -> "final";
                        case STATIC -> "static";
                        default -> throw new IllegalArgumentException();
                    }
            ).append(" ");
        }

        // Удаляем в конце ненужный пробел, если было более одного модификатора
        if (!builder.isEmpty()) {
            builder.deleteCharAt(builder.length() - 1);
        }

        return builder.toString();
    }

    private String toStringClassDeclaration(ClassDeclaration decl) {
        String modifiers = toString(decl.getModifiers());
        if (!modifiers.isEmpty()) {
            modifiers += " ";
        }

        String result = modifiers + "class " + toString(decl.getName());
        List<InheritanceSpecifier> interfaces = decl.getInheritanceSpecifiers().stream()
                .filter(specifier -> isInterfaceType(specifier.getParentType())).toList();
        List<InheritanceSpecifier> classes = decl.getInheritanceSpecifiers().stream()
                .filter(specifier -> !isInterfaceType(specifier.getParentType())).toList();
        if (!classes.isEmpty()) {
            result += " extends " + toString(classes.getFirst());
        }
        if (!interfaces.isEmpty()) {
            result += " implements " + interfaces.stream().map(this::toString).collect(Collectors.joining(", "));
        }
        return result;
    }

    private String toStringInterfaceDeclaration(InterfaceDeclaration declaration) {
        String modifiers = toString(declaration.getModifiers());
        String result = (modifiers.isEmpty() ? "" : modifiers + " ")
                + "interface " + toString(declaration.getName());
        if (!declaration.getInheritanceSpecifiers().isEmpty()) {
            result += " extends " + declaration.getInheritanceSpecifiers().stream()
                    .map(this::toString)
                    .collect(Collectors.joining(", "));
        }
        return result;
    }

    private boolean isInterfaceType(Type type) {
        if (type instanceof org.vstu.meaningtree.nodes.types.user.Interface
                || type instanceof GenericInterface) {
            return true;
        }
        if (origin == null) {
            return false;
        }
        for (var info : origin) {
            if (info.node() instanceof InterfaceDefinition definition
                    && definition.getDeclaration().getTypeNode().getQualifiedName().internalRepresentation()
                    .equals(type.internalRepresentation())) {
                return true;
            }
        }
        return false;
    }

    /**
     * Явные значения констант отбрасываются: задать их в Java можно только через конструктор
     * перечисления, а конструкторы перечислений не поддерживаются.
     */
    private String toStringEnumDeclaration(EnumDeclaration decl) {
        StringBuilder builder = new StringBuilder();
        builder.append(toStringAnnotations(decl.getAnnotations()));

        String modifiers = toString(decl.getModifiers());
        if (!modifiers.isEmpty()) {
            modifiers += " ";
        }
        builder.append(modifiers).append("enum ").append(toString(decl.getName()));

        increaseIndentLevel();
        String constants = decl.getConstants().stream()
                .map(constant -> indent(toString(constant)))
                .collect(Collectors.joining(",\n"));
        decreaseIndentLevel();
        String body = constants.isEmpty()
                ? "{\n" + indent("}")
                : "{\n" + constants + "\n" + indent("}");

        if (_openBracketOnSameLine) {
            builder.append(" ").append(body);
        } else {
            builder.append("\n").append(indent(body));
        }
        return builder.toString();
    }

    private String toStringConstructorCall(ConstructorCall call) {
        String name = call.isBaseClassCall() ? "super" : "this";
        return name + "(" + call.getArguments().stream()
                .map(this::toString)
                .collect(Collectors.joining(", ")) + ")";
    }

    private String toStringAnnotations(List<Annotation> annotations) {
        StringBuilder builder = new StringBuilder();
        for (Annotation annotation : annotations) {
            builder.append(toString(annotation));
            // Первую строку объявления отступает вызывающий, следующие — только здесь
            builder.append("\n").append(indent(""));
        }
        return builder.toString();
    }

    private String toStringClassDefinition(ClassDefinition def) {
        StringBuilder builder = new StringBuilder();
        builder.append(toStringAnnotations(def.getDeclaration().getAnnotations()));

        String declaration = toString(def.getDeclaration());
        builder.append(declaration);

        String body = toString(def.getBody());
        if (_openBracketOnSameLine)
        { builder.append(" ").append(body); }
        else
        { builder.append("\n").append(indent(body)); }

        return builder.toString();
    }

    private String toStringInterfaceDefinition(InterfaceDefinition definition) {
        StringBuilder builder = new StringBuilder();
        builder.append(toStringAnnotations(definition.getDeclaration().getAnnotations()));
        builder.append(toString(definition.getDeclaration()));
        String body = toString(definition.getBody());
        if (_openBracketOnSameLine) {
            builder.append(" ").append(body);
        } else {
            builder.append("\n").append(indent(body));
        }
        return builder.toString();
    }

    public String toStringFloatLiteral(FloatLiteral literal) {
        String s = Double.toString(literal.getDoubleValue());
        if (!literal.isDoublePrecision()) {
            s = s.concat("f");
        }
        return s;
    }

    public String toStringIntegerLiteral(IntegerLiteral literal) {
        String s = literal.getStringValue(false);
        if (literal.isLong()) {
            s = s.concat("L");
        }
        return s;
    }

    public String toStringStringLiteral(StringLiteral literal) {
        if (literal.isMultiline()) {
            return "\"\"\"%s\"\"\"".formatted(literal.getEscapedValue());
        }

        return "\"%s\"".formatted(literal.getEscapedValue());
    }

    private String toString(BinaryExpression expr, String sign) {
        Expression left = expr.getLeft();
        Expression right = expr.getRight();
        if (expr instanceof PowOp) {
            return toString(new MethodCall(
                    new SimpleIdentifier("Math").remap(expr),
                    new SimpleIdentifier("pow").remap(expr), left, right).remap(expr));
        }

        return String.format("%s %s %s", toString(left), sign, toString(right));
    }

    @Override
    public OperatorToken mapToToken(Expression expr) {
        return ctx.requireTokenizer().getOperatorByNode(expr);
    }

    public String toStringAddOp(AddOp op) {
        return toString(op, "+");
    }

    public String toStringSubOp(SubOp op) {
        return toString(op, "-");
    }

    public String toStringMulOp(MulOp op) {
        return toString(op, "*");
    }

    public String toStringDivOp(DivOp op) {
        return toString(op, "/");
    }

    public String toStringModOp(ModOp op) {
        return toString(op, "%");
    }

    public String toStringFloorDivOp(FloorDivOp op) {
        return String.format("(long) (%s)", toString(op, "/"));
    }

    public String toStringEqOp(EqOp op) {
        return toString(op, "==");
    }

    public String toStringGeOp(GeOp op) {
        return toString(op, ">=");
    }

    public String toStringGtOp(GtOp op) {
        return toString(op, ">");
    }

    public String toStringLeOp(LeOp op) {
        return toString(op, "<=");
    }

    public String toStringLtOp(LtOp op) {
        return toString(op, "<");
    }

    private String wrapperTypeName(Type possiblePrimitiveType) {
        return switch (possiblePrimitiveType) {
            case IntType t -> switch (t.size) {
                case 8 -> "Byte";
                case 16 -> "Short";
                case 32 -> "Integer";
                default -> "Long";
            };
            case CharacterType t -> "Character";
            case BooleanType t -> "Boolean";
            case FloatType t -> t.size == 32 ? "Float" : "Double";
            default -> toString(possiblePrimitiveType);
        };
    }

    public String toStringInstanceOfOp(InstanceOfOp op) {
        return toString(op.getLeft()) + " instanceof " +
                wrapperTypeName(op.getType());
    }

    public String toStringNotEqOp(NotEqOp op) {
        return toString(op, "!=");
    }

    public String toStringShortCircuitAndOp(ShortCircuitAndOp op) {
        return toString(op, "&&");
    }

    public String toStringShortCircuitOrOp(ShortCircuitOrOp op) {
        return toString(op, "||");
    }

    public String toStringNotOp(NotOp op) {
        var arg = op.getArgument();

        // These expressions don't need parentheses as they have higher precedence or are atomic
        if (arg instanceof ParenthesizedExpression ||
                arg instanceof Identifier ||  // All identifier types (SimpleIdentifier, ScopedIdentifier, QualifiedIdentifier, SelfReference, etc.)
                arg instanceof Literal ||     // All literal types
                arg instanceof FunctionCall ||
                arg instanceof MemberAccess ||
                arg instanceof IndexExpression ||
                arg instanceof CastTypeExpression ||
                arg instanceof UnaryExpression ||  // Other unary operators have same precedence level
                arg instanceof ObjectNewExpression ||
                arg instanceof ArrayNewExpression) {
            return String.format("!%s", toString(arg));
        }

        // These expressions need parentheses as they have lower precedence
        return String.format("!(%s)", toString(arg));
    }

    public String toStringMatMulOp(MatMulOp op) {
        return String.format("matmul(%s, %s)", toString(op.getLeft()), toString(op.getRight()));
    }

    public String toStringParenthesizedExpression(ParenthesizedExpression expr) {
        return String.format("(%s)", toString(expr.getExpression()));
    }

    private String toString(AugmentedAssignmentOperator op, Expression left, Expression right) {
        // В Java нет встроенного оператора возведения в степень, следовательно,
        // нет и соотвествующего оператора присванивания, поэтому этот случай обрабатываем по особому
        if (op == POW) {
            return "%s = Math.pow(%s, %s)".formatted(toString(left), toString(left), toString(right));
        }

        String o = switch (op) {
            case NONE -> "=";
            case ADD -> "+=";
            case SUB -> "-=";
            case MUL -> "*=";
            // В Java тип деления определяется не видом операции, а типом операндов,
            // поэтому один и тот же оператор
            case DIV, FLOOR_DIV -> "/=";
            case BITWISE_AND -> "&=";
            case BITWISE_OR -> "|=";
            case BITWISE_XOR -> "^=";
            case BITWISE_SHIFT_LEFT -> "<<=";
            case BITWISE_SHIFT_RIGHT -> ">>=";
            case MOD -> "%=";
            default -> throw new IllegalStateException("Unexpected type of augmented assignment operator: " + op);
        };

        if (right instanceof IntegerLiteral integerLiteral
                && (long) integerLiteral.getValue() == 1
                && (o.equals("+=") || o.equals("-="))) {
            o = switch (o) {
                case "+=" -> "++";
                case "-=" -> "--";
                default -> throw new IllegalArgumentException();
            };

            return toString(left) + o;
        }

        return "%s %s %s".formatted(toString(left), o, toString(right));
    }

    public String toStringAssignmentExpression(AssignmentExpression expr) {
        return toString(expr.getAugmentedOperator(), expr.getLValue(), expr.getRValue());
    }

    public String toStringAssignmentStatement(AssignmentStatement stmt) {
        AugmentedAssignmentOperator assignmentOperator = stmt.getAugmentedOperator();
        Expression leftValue = stmt.getLValue();
        Expression rightValue = stmt.getRValue();

        if (leftValue instanceof SimpleIdentifier identifier
                && assignmentOperator == AugmentedAssignmentOperator.NONE) {
            Type variableType = ctx.getScopeTable().getVariableType(identifier);
            // Objects.requireNonNull(variableType);

            if (variableType == null && _autoVariableDeclaration) {
                variableType = ctx.getScopeTable().findType(identifier).orElseThrow();

                String typeName = toString(variableType);
                String variableName = toString(identifier);
                return "%s %s = %s;".formatted(typeName, variableName, toString(rightValue));
            }
        }

        return "%s;".formatted(toString(assignmentOperator, leftValue, rightValue));
    }

    private String toStringType(Type type) {
        // У примитива нет null: явно допускающий его примитив (Optional[int]) — это обёртка.
        // Ссылочный тип в Java и так допускает null, признак для него ничего не меняет
        if (type.isBoxed() || type.isNullable() && type instanceof ScalarType) {
            return wrapperTypeName(type);
        }
        return switch (type) {
            case FloatType floatType -> toStringFloatType(floatType);
            case IntType intType -> toStringIntType(intType);
            case BooleanType booleanType -> toStringBooleanType(booleanType);
            case StringType stringType -> toStringStringType(stringType);
            case NoReturn voidType -> toStringNoReturn(voidType);
            case UnknownType unknownType -> toStringUnknownType(unknownType);
            case ObjectType objectType -> "Object";
            case ArrayType arrayType -> toStringArrayType(arrayType);
            case UserType userType -> toStringUserType(userType);
            case CharacterType characterType -> toStringCharacterType(characterType);
            case SetType setType -> toStringSetType(setType);
            case DictionaryType dictType -> toStringDictionaryType(dictType);
            case PlainCollectionType plain -> toStringPlainCollectionType(plain);
            default -> throw new IllegalStateException("Unexpected value: " + type.getClass());
        };
    }

    private String toStringCharacterType(CharacterType characterType) {
        return "char";
    }

    public String toStringFloatType(FloatType type) {
        return type.size == 32 ? "float" : "double";
    }

    public String toStringIntType(IntType type) {
        return switch (type.size) {
            case 8 -> "byte";
            case 16 -> "short";
            case 32 -> "int";
            default -> "long";
        };
    }

    public String toStringBooleanType(BooleanType type) {
        return "boolean";
    }

    public String toStringSetType(SetType type) {
        var typeName = wrapperTypeName(type.getItemType());
        return String.format("%s<%s>", libraryClass("HashSet", type), typeName);
    }

    public String toStringPlainCollectionType(PlainCollectionType type) {
        var typeName = wrapperTypeName(type.getItemType());
        return String.format("%s<%s>", libraryClass("ArrayList", type), typeName);
    }

    public String toStringDictionaryType(DictionaryType type) {
        var keyTypeName = wrapperTypeName(type.getKeyType());
        var valueTypeName = wrapperTypeName(type.getValueType());
        String className = type instanceof UnorderedDictionaryType ? "HashMap" : "TreeMap";
        return String.format("%s<%s, %s>", libraryClass(className, type), keyTypeName, valueTypeName);
    }

    /**
     * Имя класса стандартной библиотеки в том виде, в каком его надо напечатать здесь.
     * <p>
     * Полное имя и простое имя с импортом — это одно и то же решение, принятое в двух местах:
     * если печатать простое имя, но не дописать {@code import}, код перестанет компилироваться.
     * Поэтому обе половины живут в одном методе: сокращая имя, он тут же откладывает импорт,
     * и разойтись им негде.
     *
     * @param simpleName простое имя класса из {@link JavaLibraryImportRegistry}
     * @param origin     узел, которым размечается созданный импорт
     */
    private String libraryClass(String simpleName, Node origin) {
        String qualifiedName = JavaLibraryImportRegistry.qualifiedName(simpleName).orElse(simpleName);
        if (prefersQualifiedReferences()) {
            return qualifiedName;
        }
        int lastDot = qualifiedName.lastIndexOf('.');
        if (lastDot < 0) {
            return qualifiedName;
        }
        ctx.imports().preserveImport(new ImportMembersFromModule(
                scopedIdentifier(qualifiedName.substring(0, lastDot), origin),
                (SimpleIdentifier) new SimpleIdentifier(simpleName).remap(origin)
        ).remap(origin));
        return simpleName;
    }

    private boolean prefersQualifiedReferences() {
        return getConfigParameter(JavaTranslator.PREFER_QUALIFIED_REFERENCES).asBoolean();
    }

    private ScopedIdentifier scopedIdentifier(String dottedName, Node origin) {
        List<SimpleIdentifier> segments = Arrays.stream(dottedName.split("\\."))
                .map(segment -> (SimpleIdentifier) new SimpleIdentifier(segment).remap(origin))
                .toList();
        return (ScopedIdentifier) new ScopedIdentifier(segments).remap(origin);
    }

    private String toStringStringType(StringType type) {
        return "String";
    }

    private String toStringNoReturn(NoReturn type) {
        return "void";
    }

    private String toStringUnknownType(UnknownType type) {
        return "Object";
    }

    private String toStringShape(Shape shape) {
        StringBuilder builder = new StringBuilder();

        for (int i = 0; i < shape.getDimensionCount(); i++) {
            builder.append("[");

            Expression dimension = shape.getDimension(i);
            if (dimension != null) {
                builder.append(toString(dimension));
            }

            builder.append("]");
        }

        return builder.toString();
    }

    private String toStringArrayType(ArrayType type) {
        StringBuilder builder = new StringBuilder();

        String baseType = toString(type.getItemType());
        builder.append(baseType);
        builder.append(toString(type.getShape()));

        return builder.toString();
    }

    private String toString(VariableDeclarator varDecl, Type type) {
        StringBuilder builder = new StringBuilder();

        SimpleIdentifier identifier = varDecl.getIdentifier();
        Type variableType = new UnknownType();
        Expression rValue = varDecl.getRValue();
        if (rValue != null) {
            variableType = ctx.inferType(rValue);
        }

        if (variableType instanceof UnknownType)
            variableType = type;

        ctx.getScopeTable().changeVariableType(
                identifier,
                SimpleTypeInferrer.chooseGeneralType(variableType, type)
        );

        String identifierName = toString(identifier);
        builder.append(identifierName);

        if (rValue instanceof ArrayLiteral arr && type instanceof ListType) {
            rValue = new ListLiteral(arr.getList()).remap(arr);
            ((ListLiteral) rValue).setTypeHint(arr.getTypeHint());
        }

        if (rValue != null) {
            builder.append(" = ");
            if (rValue instanceof ArrayLiteral arrayLiteral && type instanceof ArrayType) {
                builder.append("new ")
                        .append(toStringDeclarationType(type))
                        .append(" ")
                        .append(toStringArrayLiteralInitializer(arrayLiteral));
            } else {
                builder.append(toString(rValue));
            }
        } else if (type instanceof ArrayType arrayType && arrayType.getShape().getDimension(0) != null) {
            builder.append(" = ").append(toStringArrayAllocation(arrayType));
        }

        return builder.toString();
    }

    private String toStringArrayLiteralInitializer(PlainCollectionLiteral literal) {
        return literal.getList().stream()
                .map(value -> value instanceof PlainCollectionLiteral nested
                        ? toStringArrayLiteralInitializer(nested)
                        : toString(value))
                .collect(Collectors.joining(", ", "{", "}"));
    }

    private String toStringDeclarationType(Type type) {
        if (!(type instanceof ArrayType arrayType)) {
            return toString(type);
        }
        return toString(arrayType.getItemType()) + "[]".repeat(arrayType.getDimensionsCount());
    }

    private String toStringArrayAllocation(ArrayType type) {
        StringBuilder builder = new StringBuilder("new ").append(toString(type.getItemType()));
        for (Expression dimension : type.getShape().getDimensions()) {
            builder.append("[");
            if (dimension != null) {
                builder.append(toString(dimension));
            }
            builder.append("]");
        }
        return builder.toString();
    }

    public String toStringVariableDeclaration(VariableDeclaration stmt) {
        return toStringVariableDeclaration(stmt, true);
    }

    private String toStringVariableDeclaration(VariableDeclaration stmt, boolean allowVar) {
        StringBuilder builder = new StringBuilder();

        Type declarationType = stmt.getType();
        boolean useVar = allowVar
                && declarationType instanceof UnknownType
                && stmt.getDeclarators().length == 1
                && stmt.getFirstDeclarator().getRValue() != null;
        String type = useVar ? "var" : toStringDeclarationType(declarationType);
        if (declarationType.isConst()) {
            builder.append("final ");
        }
        builder
                .append(type)
                .append(" ");

        for (VariableDeclarator varDecl : stmt.getDeclarators()) {
            builder.append(toString(varDecl, stmt.getType())).append(", ");


        }
        // Чтобы избежать лишней головной боли на проверки "а последняя ли это декларация",
        // я автоматически после каждой декларации добавляю запятую и пробел,
        // но для последней декларации они не нужны, поэтому эти два символа удаляются,
        // как сделать красивее - не знаю...
        builder.deleteCharAt(builder.length() - 1);
        builder.deleteCharAt(builder.length() - 1);

        builder.append(";");
        return builder.toString();
    }

    private void increaseIndentLevel() {
        _indentLevel++;
    }

    private void decreaseIndentLevel() {
        _indentLevel--;

        if (_indentLevel < 0) {
            throw new MeaningTreeException("Indentation level can't be less than zero");
        }
    }

    private String indent(String s) {
        if (_indentLevel == 0) {
            return s;
        }

        return _indentation.repeat(Math.max(0, _indentLevel)) + s;
    }

    public String toStringCompoundStatement(CompoundStatement stmt) {
        StringBuilder builder = new StringBuilder();
        builder.append("{\n");
        increaseIndentLevel();
        var constructor = ctx.viewingIterateBody(stmt);
        for (Node node : constructor) {
            String s = toString(node);
            if (s.isEmpty()) {
                continue;
            }

            constructor.appendString(indent(s));
        }
        builder.append(String.join("\n", constructor.stringBuffer())).append("\n");
        decreaseIndentLevel();
        builder.append(indent("}"));
        return builder.toString();
    }

    public String toStringExpressionStatement(ExpressionStatement stmt) {
        if (stmt.getExpression() == null) {
            return ";";
        }
        return String.format("%s;", toString(stmt.getExpression()));
    }

    public String toStringSimpleIdentifier(SimpleIdentifier identifier) {
        return identifier.getName();
    }

    private String toStringConditionBranch(ConditionBranch branch) {
        StringBuilder builder = new StringBuilder();

        String cond = toString(branch.getCondition());
        builder
                .append("(")
                .append(cond)
                .append(")");

        Statement body = branch.getBody();
        if (rendersAsBlock(body)) {
            // Если телом ветки является блок кода, то необходимо определить
            // куда нужно добавить фигурные скобки и добавить само тело
            // Пример (для случая, когда скобка на той же строке):
            // if (a > b) {
            //     max = a;
            // }
            if (_openBracketOnSameLine) {
                builder
                        .append(" ")
                        .append(toStringBodyAsBlock(body));
            }
            else {
                builder
                        .append("\n")
                        .append(indent(toStringBodyAsBlock(body)));
            }
        }
        else {
            // В случае если тело ветки не блок кода, то добавляем отступ
            // и вставляем тело
            // Пример:
            // if (a > b)
            //     max = a;
            increaseIndentLevel();
            builder.append("\n").append(indent(toString(body)));
            decreaseIndentLevel();
        }

        return builder.toString();
    }

    private String toStringBinaryComparison(BinaryComparison binComp) {
        return switch (binComp) {
            case EqOp op -> toStringEqOp(op);
            case GeOp op -> toStringGeOp(op);
            case GtOp op -> toStringGtOp(op);
            case LeOp op -> toStringLeOp(op);
            case LtOp op -> toStringLtOp(op);
            case NotEqOp op -> toStringNotEqOp(op);
            case ContainsOp op -> toStringContainsOp(op);
            case ReferenceEqOp op -> toStringReferenceEqOp(op);
            default -> throw new IllegalStateException("Unexpected value: " + binComp);
        };
    }

    private String toStringContainsOp(ContainsOp op) {
        String neg = op.isNegative() ? "!" : "";
        String left = toString(op.getRight());
        if (!(op.getRight() instanceof Identifier)) {
            left = "(".concat(left).concat(")");
        }
        return neg.concat(String.format("%s.contains(%s)", left, toString(op.getLeft())));
    }

    private String toStringReferenceEqOp(ReferenceEqOp op) {
        String neg = op.isNegative() ? "!=" : "==";
        return String.format("%s %s %s", toString(op.getLeft()), neg, toString(op.getRight()));
    }

    public String toStringCompoundComparison(CompoundComparison cmp) {
        StringBuilder builder = new StringBuilder();

        for (BinaryComparison binComp : cmp.getComparisons()) {
            builder.append(toString(binComp)).append(" && ");
        }

        builder.delete(builder.length() - 4, builder.length());

        return builder.toString();
    }

    public String toStringExceptionCatchStatement(ExceptionCatchStatement stmt) {
        StringBuilder builder = new StringBuilder();
        builder
                .append("try")
                .append(toStringResourceSpecification(stmt.getResourceDeclarations()))
                .append(toStringBlockAfterHeader(stmt.getBody()));

        for (CatchClause clause : stmt.getCatchClauses()) {
            builder.append("\n").append(indent(toString(clause)));
        }

        if (stmt.hasFinallyBranch()) {
            builder
                    .append("\n")
                    .append(indent("finally"))
                    .append(toStringBlockAfterHeader(stmt.getFinallyBranch()));
        }

        return builder.toString();
    }

    private String toStringResourceContextStatement(ResourceContextStatement stmt) {
        return "try"
                + toStringResourceSpecification(stmt.getResourceDeclarations())
                + toStringBlockAfterHeader(stmt.getBody());
    }

    /**
     * Заголовок try-with-resources. Пустой список ресурсов — это обычный {@code try},
     * у которого скобок нет вовсе.
     */
    private String toStringResourceSpecification(List<Node> resources) {
        if (resources.isEmpty()) {
            return "";
        }

        return resources.stream()
                .map(resource -> resource instanceof VariableDeclaration declaration
                        // var читается только там, где тип выводится из инициализатора;
                        // без него объявление уже отрендерено с точкой с запятой
                        ? stripStatementSeparator(toStringVariableDeclaration(declaration, true))
                        : toString(resource))
                .collect(Collectors.joining("; ", " (", ")"));
    }

    private static String stripStatementSeparator(String rendered) {
        return rendered.endsWith(";") ? rendered.substring(0, rendered.length() - 1) : rendered;
    }

    private String toStringCatchClause(CatchClause clause) {
        // В Java нет перехвата без типа: ближайшее к python-форме `except:` — Exception,
        // а имя переменной обязательно, поэтому при его отсутствии подставляется своё
        String types = clause.catchesAny()
                ? "Exception"
                : clause.getExceptionTypes().stream().map(this::toString).collect(Collectors.joining(" | "));
        String name = clause.hasName() ? toString(clause.getName()) : IMPLICIT_CATCH_VARIABLE;

        return String.format("catch (%s %s)%s", types, name, toStringBlockAfterHeader(clause.getBody()));
    }

    private String toStringRaiseExceptionStatement(RaiseExceptionStatement stmt) {
        return String.format("throw %s;", toString(stmt.getException()));
    }

    /**
     * Тело, следующее за заголовком блочной конструкции ({@code try}, {@code catch},
     * {@code finally}), с учётом настройки положения открывающей скобки.
     */
    private String toStringBlockAfterHeader(Statement body) {
        // Java не разрешает одиночный оператор в этих позициях
        String rendered = toStringBodyAsBlock(body);
        return _openBracketOnSameLine ? " " + rendered : "\n" + indent(rendered);
    }

    /**
     * Тело в фигурных скобках. Одиночному оператору скобки дописываются текстом: создавать
     * узел на каждый вызов рендера нельзя — у него был бы новый id, и карта исходников
     * менялась бы от прохода к проходу. Вывод совпадает с выводом блока из одного оператора.
     */
    private String toStringBodyAsBlock(Statement body) {
        if (body instanceof CompoundStatement) {
            return toString(body);
        }
        increaseIndentLevel();
        String inner = toString(body);
        inner = inner.isEmpty() ? "" : indent(inner);
        decreaseIndentLevel();
        return "{\n" + inner + "\n" + indent("}");
    }

    public String toStringIfStatement(IfStatement stmt) {
        StringBuilder builder = new StringBuilder();

        builder.append("if ");
        List<ConditionBranch> branches = stmt.getBranches();
        builder
                .append(toString(branches.getFirst()))
                .append("\n");

        for (ConditionBranch branch : branches.subList(1, branches.size())) {
            builder
                    .append(indent("else if "))
                    .append(toString(branch))
                    .append("\n");
        }

        if (stmt.hasElseBranch()) {
            builder.append(indent("else"));

            Statement elseBranch = stmt.getElseBranch();
            if (elseBranch instanceof IfStatement innerIfStmt) {
                builder
                        .append(" ")
                        .append(toString(innerIfStmt));
            }
            else if (rendersAsBlock(elseBranch)) {
                if (_openBracketOnSameLine) {
                    builder
                            .append(" ")
                            .append(toStringBodyAsBlock(elseBranch));
                }
                else {
                    builder
                            .append("\n")
                            .append(indent(toStringBodyAsBlock(elseBranch)));
                }
            }
            else {
                increaseIndentLevel();
                builder
                        .append("\n")
                        .append(indent(toString(elseBranch)));
                decreaseIndentLevel();
            }
        }
        else {
            // Удаляем лишний перевод строки, если ветки else нет
            builder.deleteCharAt(builder.length() - 1);
        }

        return builder.toString();
    }

    private String toStringForInitializer(MultipleAssignmentStatement multipleAssignmentStatement) {
        // Трансляция MultipleAssignmentStatement по умолчанию не подходит -
        // в результате будут получены присваивания, написанные через точку с запятой.
        // Поэтому вручную получаем список присваиваний и создаем правильное отображение.
        StringBuilder builder = new StringBuilder();

        for (AssignmentStatement assignmentStatement : multipleAssignmentStatement.getStatements()) {
            AssignmentExpression assignmentExpression = new AssignmentExpression(
                    assignmentStatement.getLValue(),
                    assignmentStatement.getRValue()
            ).remap(assignmentStatement);
            builder
                    .append(toString(assignmentExpression))
                    .append(", ");
        }

        // Удаляем лишние пробел и запятую в конце последнего присвоения
        if (builder.length() > 2) {
            builder.deleteCharAt(builder.length() - 1);
            builder.deleteCharAt(builder.length() - 1);
        }

        return builder.toString();
    }

    public String toStringGeneralForLoop(GeneralForLoop generalForLoop) {
        StringBuilder builder = new StringBuilder();

        builder.append("for (");

        boolean addSemi = true;
        if (generalForLoop.hasInitializer()) {
            String init = generalForLoop.getInitializer() instanceof MultipleAssignmentStatement multipleAssignmentStatement
                    ? toStringForInitializer(multipleAssignmentStatement)
                    : toString(generalForLoop.getInitializer());
            if (generalForLoop.getInitializer() instanceof VariableDeclaration) {
                addSemi = false;
            }
            builder.append(init);
        }
        if (addSemi) {
            builder.append("; ");
        }
        else {
            builder.append(" ");
        }

        if (generalForLoop.hasCondition()) {
            String condition = toString(generalForLoop.getCondition());
            builder.append(condition);
        }
        builder.append("; ");

        if (generalForLoop.hasUpdate()) {
            String update = toString(generalForLoop.getUpdate());
            builder.append(update);
        }

        Statement body = generalForLoop.getBody();
        if (rendersAsBlock(body)) {
            builder.append(")");

            if (_openBracketOnSameLine) {
                builder
                        .append(" ")
                        .append(toStringBodyAsBlock(body));
            }
            else {
                builder.append("\n");
                builder.append(indent(toStringBodyAsBlock(body)));
            }
        }
        else {
            builder.append(")\n");
            increaseIndentLevel();
            builder.append(indent(toString(body)));
            decreaseIndentLevel();
        }

        return builder.toString();
    }

    private String toStringChainedAssignmentStatement(ChainedAssignmentStatement statement) {
        String assignments = statement.getTargets().stream()
                .map(this::toString)
                .collect(Collectors.joining(" = "))
                + " = " + toString(statement.getValue()) + ";";
        if (statement.getVariableDeclarations().isEmpty()) {
            return assignments;
        }
        String declarations = statement.getVariableDeclarations().stream()
                .map(this::toString)
                .collect(Collectors.joining("\n"));
        return declarations + "\n" + assignments;
    }

    private String getForRangeUpdate(RangeForLoop forRangeLoop) {
        if (forRangeLoop.getRangeType() == Range.Direction.UP) {
            long stepValue;
            try {
                stepValue = forRangeLoop.getRange().getStepValueAsLong();
            } catch (IllegalStateException exception) {
                if (forRangeLoop.getStep() == null) {
                    return String.format("%s++", toString(forRangeLoop.getIdentifier()));
                }
                return String.format("%s += %s", toString(forRangeLoop.getIdentifier()), toString(forRangeLoop.getStep()));
            }

            if (stepValue == 1) {
                return String.format("%s++", toString(forRangeLoop.getIdentifier()));
            }
            else {
                return String.format("%s += %d", toString(forRangeLoop.getIdentifier()), stepValue);
            }
        }
        else if (forRangeLoop.getRangeType() == Range.Direction.DOWN) {
            // Шаг убывающего диапазона хранится со знаком (-1, -3, -s), а в коде вычитается модуль
            long stepValue;
            try {
                stepValue = forRangeLoop.getRange().getStepValueAsLong();
            } catch (IllegalStateException exception) {
                if (forRangeLoop.getStep() == null) {
                    return String.format("%s--", toString(forRangeLoop.getIdentifier()));
                }
                if (forRangeLoop.getStep() instanceof UnaryMinusOp minus) {
                    return String.format("%s -= %s", toString(forRangeLoop.getIdentifier()), toString(minus.getArgument()));
                }
                return String.format("%s += %s", toString(forRangeLoop.getIdentifier()), toString(forRangeLoop.getStep()));
            }

            if (stepValue == -1) {
                return String.format("%s--", toString(forRangeLoop.getIdentifier()));
            }
            else if (stepValue < 0) {
                return String.format("%s -= %d", toString(forRangeLoop.getIdentifier()), -stepValue);
            }
            else {
                // Положительный шаг при направлении вниз: цикл как есть, а не «исправленный»
                return String.format("%s += %d", toString(forRangeLoop.getIdentifier()), stepValue);
            }
        }

        throw new UnsupportedViewingException("Can't determine range type in for loop");
    }

    private String getForRangeHeader(RangeForLoop forRangeLoop) {
        if (forRangeLoop.getRangeType() == Range.Direction.UP) {
            String header = "int %s = %s; %s %s %s; %s"; //TODO: fix me. type may be long
            String compOperator = forRangeLoop.getRange().isExcludingEnd() ? "<" : "<=";
            String result = header.formatted(
                    toString(forRangeLoop.getIdentifier()),
                    toString(forRangeLoop.getStart()),
                    toString(forRangeLoop.getIdentifier()),
                    compOperator,
                    toString(forRangeLoop.getStop()),
                    getForRangeUpdate(forRangeLoop)
            );
            result = this.applyHooks(forRangeLoop.getRange(), result);
            return result;
        }
        else if (forRangeLoop.getRangeType() == Range.Direction.DOWN) {
            String header = "int %s = %s; %s %s %s; %s";
            String compOperator = forRangeLoop.getRange().isExcludingEnd() ? ">" : ">=";
            String result = header.formatted(
                    toString(forRangeLoop.getIdentifier()),
                    toString(forRangeLoop.getStart()),
                    toString(forRangeLoop.getIdentifier()),
                    compOperator,
                    toString(forRangeLoop.getStop()),
                    getForRangeUpdate(forRangeLoop)
            );
            result = this.applyHooks(forRangeLoop.getRange(), result);
            return result;
        }

        throw new UnsupportedViewingException("Can't determine range type in for loop");
    }

    public String toStringRangeForLoop(RangeForLoop forRangeLoop) {
        StringBuilder builder = new StringBuilder();

        String header = "for (" + getForRangeHeader(forRangeLoop) + ")";
        builder.append(header);

        Statement body = forRangeLoop.getBody();
        if (rendersAsBlock(body)) {
            if (_openBracketOnSameLine) {
                builder
                        .append(" ")
                        .append(toStringBodyAsBlock(body));
            }
            else {
                builder.append("\n");
                builder.append(indent(toStringBodyAsBlock(body)));
            }
        }
        else {
            builder.append("\n");
            increaseIndentLevel();
            builder.append(indent(toString(body)));
            decreaseIndentLevel();
        }

        return builder.toString();
    }

    /**
     * Имя класса, в который {@link #makeSimpleProgram} заворачивает программу без главного
     * класса. Класс существует только в выводе: узла у него нет, поэтому и владельца его
     * методов приходится собирать здесь — см. {@link #simpleProgramOwner()}.
     */
    private static final String SIMPLE_PROGRAM_CLASS_NAME = "Main";

    /**
     * Владелец методов синтетического класса.
     * <p>
     * Раньше сюда передавался {@code null}, и {@code FunctionDefinition.makeMethod} падал на
     * {@code owner.freshClone()} — то есть {@link #makeSimpleProgram} ломался на любой
     * функции верхнего уровня, а ветка с {@code mainMethod != null} была недостижима вовсе.
     */
    private UserType simpleProgramOwner() {
        return new org.vstu.meaningtree.nodes.types.user.Class(
                new SimpleIdentifier(SIMPLE_PROGRAM_CLASS_NAME));
    }

    private String makeSimpleProgram(ProgramEntryPoint entryPoint) {
        List<Node> nodes = entryPoint.getBody();
        StringBuilder builder = new StringBuilder();

        builder.append("public class %s {\n\n".formatted(SIMPLE_PROGRAM_CLASS_NAME));
        increaseIndentLevel();

        var mainMethod = getMainMethod(nodes);
        var otherMethods = getOtherMethods(nodes);
        var fields = getFieldDeclarations(nodes);
        // Операторы верхнего уровня, которые не являются ни функцией, ни объявлением переменной
        // (сами по себе — редкость: почти всегда это либо декларации, либо код внутри main)
        var looseStatements = getLooseStatements(nodes);

        if (!fields.isEmpty()) {
            var fieldsConstructor = ctx.viewingIterateBody(fields);
            for (Node field : fields) {
                fieldsConstructor.appendString(indent(toString(field)));
            }
            builder.append(String.join("\n", fieldsConstructor.stringBuffer())).append("\n\n");
        }

        if (mainMethod != null) {
            // У main уже есть содержательное тело (например, C++ int main() { ...; return 0; }):
            // глобальные переменные ушли в поля класса выше, здесь их дописывать не нужно —
            // раньше их добавляли в конец тела main, из-за чего они попадали после return
            var mainBody = mainMethod.getBody();
            for (int i = looseStatements.size() - 1; i >= 0; i--) {
                mainBody.insert(0, looseStatements.get(i));
            }

            builder.append(indent("public static void main(String[] args) {\n"));
            ctx.set(SYNTHETIC_VOID_MAIN, true);
            increaseIndentLevel();
            try {
                var constructor = ctx.viewingIterateBody(mainBody);
                for (var node : constructor) {
                    constructor.appendString(indent(toString(node)));
                }
                if (!constructor.stringBuffer().isEmpty()) {
                builder.append(String.join("\n", constructor.stringBuffer())).append("\n");
            }
            } finally {
                ctx.remove(SYNTHETIC_VOID_MAIN);
            }

            decreaseIndentLevel();
            builder.append(indent("}\n"));
        }
        else {
            builder.append(indent("public static void main(String[] args) {\n"));
            ctx.set(SYNTHETIC_VOID_MAIN, true);
            increaseIndentLevel();
            try {
                List<Node> mainBodyNodes = new ArrayList<>(looseStatements);
                // Нет буквальной функции main — настоящая точка входа осталась одной из
                // otherMethods (например, python def run(): ... под if __name__), и её нужно
                // явно вызвать, иначе синтетический main ничего не делает
                if (entryPoint.hasEntryPoint()
                        && entryPoint.getEntryPoint() instanceof FunctionDefinition entryFunction
                        && !entryFunction.getName().toString().equals("main")
                        && entryFunction.getDeclaration().getArguments().isEmpty()) {
                    FunctionCall entryCall = new FunctionCall(entryFunction.getName().clone()).remap(entryFunction);
                    mainBodyNodes.add(new ExpressionStatement(entryCall).remap(entryFunction));
                }

                var constructor = ctx.viewingIterateBody(mainBodyNodes);
                for (var node : constructor) {
                    constructor.appendString(indent(toString(node)));
                }
                if (!constructor.stringBuffer().isEmpty()) {
                builder.append(String.join("\n", constructor.stringBuffer())).append("\n");
            }
            } finally {
                ctx.remove(SYNTHETIC_VOID_MAIN);
            }

            decreaseIndentLevel();
            builder.append(indent("}\n"));
        }

        // Вставляем все другие методы
        var otherMethodsConstructor = ctx.viewingIterateBody(otherMethods);
        for (Node methodMode : otherMethods) {
            MethodDefinition method = (MethodDefinition) methodMode;
            otherMethodsConstructor.appendString(indent(toString(method)));
        }
        builder.append(String.join("\n", otherMethodsConstructor.stringBuffer())).append("\n");

        decreaseIndentLevel();
        builder.append("}\n");

        return "package main;\n\n" + withProgramImports(builder.toString(), nodes);
    }

    /**
     * Собирает шапку импортов перед готовым телом программы.
     * <p>
     * Строится она после тела, а не до: часть импортов становится известна только по ходу
     * отрисовки ({@link #libraryClass} откладывает их, когда печатает простое имя класса), и
     * шапка, собранная заранее, их бы не увидела.
     * <p>
     * Импорты обязаны стоять до объявления класса: попав в общий список тела, они оказываются
     * внутри синтетического {@code main}, где Java их не принимает.
     */
    private String withProgramImports(String body, List<Node> nodes) {
        List<Import> declared = getImports(nodes).stream().map(Import.class::cast).toList();
        List<Import> buffered = ctx.imports().flushMissing(nodes);
        // Шапка — второе место, где импорт может исчезнуть из вывода; политика та же, что у буфера.
        requireDroppableImports(Stream.concat(declared.stream(), buffered.stream())
                .filter(this::isUnrenderableImport)
                .toList(), body);

        List<Node> header = new ArrayList<>(declared.stream()
                .filter(node -> !isUnrenderableImport(node))
                .toList());
        header.addAll(buffered.stream().filter(imp -> !isUnrenderableImport(imp)).toList());
        if (header.isEmpty()) {
            return body;
        }
        var imports = ctx.viewingIterateBody(header);
        for (Node importNode : imports) {
            imports.appendString(toString(importNode));
        }
        return String.join("\n", imports.stringBuffer()) + "\n\n" + body;
    }

    @Nullable
    /**
     * Метод-обёртка вокруг функции верхнего уровня существует только на время отрисовки:
     * размечаем и его, и его объявление исходной функцией.
     */
    private MethodDefinition remapSynthesizedMethod(MethodDefinition method, FunctionDefinition origin) {
        method.getDeclaration().remap(origin.getDeclaration());
        return method.remap(origin);
    }

    private MethodDefinition getMainMethod(List<Node> nodes) {
        for (var node : nodes) {
            if (node instanceof FunctionDefinition functionDefinition
                    && functionDefinition.getName().toString().equals("main")) {
                return remapSynthesizedMethod(
                        functionDefinition.makeMethod(
                                simpleProgramOwner(),
                                List.of(DeclarationModifier.PUBLIC, DeclarationModifier.STATIC)
                        ),
                        functionDefinition
                );
            }
        }

        return null;
    }

    private List<Node> getOtherMethods(List<Node> nodes) {
        var methods = new ArrayList<Node>();

        for (var node : nodes) {
            if (node instanceof FunctionDefinition functionDefinition
                    && !functionDefinition.getName().toString().equals("main")) {
                methods.add(remapSynthesizedMethod(
                        functionDefinition.makeMethod(
                                simpleProgramOwner(),
                                // STATIC обязателен: у синтетического класса нет и не будет
                                // экземпляра, через который можно было бы вызвать метод
                                List.of(DeclarationModifier.PUBLIC, DeclarationModifier.STATIC)
                        ),
                        functionDefinition
                ));
            }
        }

        return methods;
    }

    /**
     * Глобальные переменные исходной программы (C++/Python) — единственный их естественный
     * аналог в синтетическом классе — статическое поле, а не локальная переменная внутри main:
     * иначе другие перенесённые в методы функции не смогут до них дотянуться.
     */
    private List<Node> getFieldDeclarations(List<Node> nodes) {
        var fields = new ArrayList<Node>();
        for (var node : nodes) {
            if (node instanceof VariableDeclaration variableDeclaration && !(node instanceof FieldDeclaration)) {
                fields.add(variableDeclaration.makeField(
                        List.of(DeclarationModifier.PUBLIC, DeclarationModifier.STATIC)
                ).remap(variableDeclaration));
            }
        }
        return fields;
    }

    private List<Node> getLooseStatements(List<Node> nodes) {
        var notMethods = new ArrayList<Node>();
        for (var node : nodes) {
            // Объявление пакета отбрасывается: синтетический класс живёт в package main,
            // который makeSimpleProgram печатает сам. Функции и переменные тоже отбрасываются —
            // они уже стали методами и полями класса (см. getOtherMethods/getFieldDeclarations)
            if (!(node instanceof FunctionDefinition)
                    && !(node instanceof VariableDeclaration)
                    && !isProgramHeaderNode(node)) {
                notMethods.add(node);
            }
        }
        return notMethods;
    }

    private List<Node> getImports(List<Node> nodes) {
        return nodes.stream().filter(node -> node instanceof Import).toList();
    }

    private boolean isProgramHeaderNode(Node node) {
        return node instanceof Import || node instanceof PackageDeclaration;
    }

    public String toStringProgramEntryPoint(ProgramEntryPoint entryPoint) {
        if (getConfigParameter("translationUnitMode").equalsValue("procedural") && entryPoint.hasMainClass()) {
            entryPoint = JavaProceduralProgramTransformer.transform(
                    new ArrayList<>(entryPoint.getBody()),
                    entryPoint.getMainClass(),
                    entryPoint.hasEntryPoint() && entryPoint.getEntryPoint() instanceof FunctionDefinition functionDefinition
                            ? functionDefinition
                            : null
            );
        }

        List<Node> nodes = entryPoint.getBody();

        if (getConfigParameter("translationUnitMode").equalsValue("full") && !entryPoint.hasMainClass()) {
            return makeSimpleProgram(entryPoint);
        }

        // Импорты верхнего уровня уходят в общий буфер вместе с отложенными по ходу отрисовки
        // (см. libraryClass) — единая дедуплицированная шапка вместо печати по месту
        List<Node> bodyNodes = ctx.imports().bufferTopLevelImports(nodes);
        var constructor = ctx.viewingIterateBody(bodyNodes);
        for (Node node : constructor) {
            constructor.appendString(toString(node));
        }

        String body = String.join("\n", constructor.stringBuffer()) + "\n";
        // Библиотечный импорт чужого языка (python random и т. п.) не имеет соответствия в Java.
        // Убирается после печати тела: законность удаления проверяется по готовому коду — не
        // осталось ли в нём ссылок на этот импорт (см. requireDroppableImports).
        pruneUnrenderableImports(this::isUnrenderableImport, body);
        // В simple-режиме шапки не бывает вообще: buffered import в вывод не идут, но буфер
        // всё равно дренируется (без печати результата), иначе он утечёт в следующий рендер
        // того же контекста
        if (getConfigParameter("translationUnitMode").equalsValue("simple")) {
            ctx.imports().flush();
            return body;
        }
        return ctx.imports().prependPreserved(body, bodyNodes, "", this::toString);
    }

    public String toStringScopedIdentifier(ScopedIdentifier scopedIdent) {
        StringBuilder builder = new StringBuilder();

        for (var ident : scopedIdent.getScopeResolution()) {
            builder.append(toString(ident)).append(".");
        }
        builder.deleteCharAt(builder.length() - 1); // Удаляем последнюю точку

        return builder.toString();
    }

    public String toStringQualifiedIdentifier(QualifiedIdentifier qualIdent) {
        StringBuilder builder = new StringBuilder();
        builder.append(toString(qualIdent.getScope()));
        builder.append("::");
        builder.append(toString(qualIdent.getMember()));
        return builder.toString();
    }

    public String toStringFunctionCall(FunctionCall funcCall) {
        StringBuilder builder = new StringBuilder();

        builder.append(toString(funcCall.getFunction())).append("(");
        for (Expression expr : funcCall.getArguments()) {
            builder.append(toString(expr)).append(", ");
        }

        if (!funcCall.getArguments().isEmpty()) {
            // Удаляем два последних символа - запятую и пробел
            builder.deleteCharAt(builder.length() - 1);
            builder.deleteCharAt(builder.length() - 1);
        }
        builder.append(")");

        return builder.toString();
    }

    public String toStringWhileLoop(WhileLoop whileLoop) {
        String header = "while (" + toString(whileLoop.getCondition()) + ")";

        Statement body = whileLoop.getBody();
        if (rendersAsBlock(body)) {
            return header + (_openBracketOnSameLine ? " " : "\n") + toStringBodyAsBlock(body);
        }
        else {
            increaseIndentLevel();
            String result = header + "\n" + indent(toString(body));
            decreaseIndentLevel();
            return result;
        }
    }

    private String toStringPostfixIncrementOp(PostfixIncrementOp inc) {
        return toString(inc.getArgument()) + "++";
    }

    private String toStringPostfixDecrementOp(PostfixDecrementOp dec) {
        return toString(dec.getArgument()) + "--";
    }

    private String toStringPrefixIncrementOp(PrefixIncrementOp inc) {
        return "++" + toString(inc.getArgument());
    }

    private String toStringPrefixDecrementOp(PrefixDecrementOp dec) {
        return "--" + toString(dec.getArgument());
    }

    private String toStringPowOp(PowOp op) {
        return "Math.pow(%s, %s)".formatted(toString(op.getLeft()), toString(op.getRight()));
    }

    private String toStringPackageDeclaration(PackageDeclaration decl) {
        return "package %s;".formatted(toString(decl.getPackageName()));
    }
}
