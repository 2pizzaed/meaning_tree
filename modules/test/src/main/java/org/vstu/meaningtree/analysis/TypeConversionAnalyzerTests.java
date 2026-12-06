package org.vstu.meaningtree.analysis;

import org.junit.jupiter.api.Test;
import org.vstu.meaningtree.languages.CppTranslator;
import org.vstu.meaningtree.languages.JavaTranslator;
import org.vstu.meaningtree.nodes.Type;
import org.vstu.meaningtree.nodes.declarations.VariableDeclaration;
import org.vstu.meaningtree.nodes.types.NoReturn;
import org.vstu.meaningtree.nodes.types.ObjectType;
import org.vstu.meaningtree.nodes.types.UnknownType;
import org.vstu.meaningtree.nodes.types.builtin.PointerType;
import org.vstu.meaningtree.nodes.types.builtin.ReferenceType;
import org.vstu.meaningtree.nodes.expressions.literals.NullLiteral;
import org.vstu.meaningtree.utils.scopes.ScopeTable;
import org.vstu.meaningtree.nodes.types.builtin.BooleanType;
import org.vstu.meaningtree.nodes.types.builtin.CharacterType;
import org.vstu.meaningtree.nodes.types.builtin.FloatType;
import org.vstu.meaningtree.nodes.types.builtin.IntType;
import org.vstu.meaningtree.utils.analysis.types.CppTypeConversionSemantics;
import org.vstu.meaningtree.utils.analysis.types.JavaTypeConversionSemantics;
import org.vstu.meaningtree.utils.analysis.types.PythonTypeConversionSemantics;
import org.vstu.meaningtree.utils.analysis.types.conversion.*;

import java.util.EnumSet;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

public class TypeConversionAnalyzerTests {
    private static final Map<String, Object> JAVA_CONFIG = Map.of(
            "translationUnitMode", "simple",
            "skipErrors", false
    );

    @Test
    void commonRulesAreConservative() {
        TypeConversionAnalyzer analyzer = new TypeConversionAnalyzer();

        assertTrue(analyzer.isCompatible(new IntType(16), new IntType(32), ConversionKind.IMPLICIT));
        assertFalse(analyzer.isCompatible(new IntType(32), new IntType(16), ConversionKind.IMPLICIT));
        assertTrue(analyzer.isCompatible(new IntType(32), new FloatType(32), ConversionKind.IMPLICIT));
        assertFalse(analyzer.isCompatible(new FloatType(32), new IntType(32), ConversionKind.IMPLICIT));
        assertTrue(analyzer.isCompatible(new FloatType(32), new IntType(32), ConversionKind.EXPLICIT));
        assertFalse(analyzer.isCompatible(new BooleanType(), new IntType(), ConversionKind.EXPLICIT));
        assertFalse(analyzer.isCompatible(new UnknownType(), new IntType(), ConversionKind.IMPLICIT));
    }

    @Test
    void commonRulesAccountForSignedness() {
        TypeConversionAnalyzer analyzer = new TypeConversionAnalyzer();

        assertTrue(analyzer.isCompatible(new IntType(16, true), new IntType(32), ConversionKind.IMPLICIT));
        assertFalse(analyzer.isCompatible(new IntType(32, true), new IntType(32), ConversionKind.IMPLICIT));
        assertFalse(analyzer.isCompatible(new IntType(16), new IntType(32, true), ConversionKind.IMPLICIT));
    }

    @Test
    void javaRulesDistinguishWideningAndExplicitNarrowing() {
        TypeConversionAnalyzer analyzer = new TypeConversionAnalyzer(new JavaTypeConversionSemantics());

        assertTrue(analyzer.isCompatible(new IntType(8), new IntType(64), ConversionKind.IMPLICIT));
        assertTrue(analyzer.isCompatible(new IntType(64), new FloatType(32), ConversionKind.IMPLICIT));
        assertFalse(analyzer.isCompatible(new IntType(64), new IntType(32), ConversionKind.IMPLICIT));
        assertTrue(analyzer.isCompatible(new IntType(64), new IntType(32), ConversionKind.EXPLICIT));
        assertTrue(analyzer.isCompatible(new CharacterType(16), new IntType(32), ConversionKind.IMPLICIT));
        assertTrue(analyzer.isCompatible(new CharacterType(8), new CharacterType(16), ConversionKind.IMPLICIT));
        assertFalse(analyzer.isCompatible(new BooleanType(), new IntType(), ConversionKind.EXPLICIT));
    }

    @Test
    void javaRulesForBoxingAreStricterThanForPrimitives() {
        TypeConversionAnalyzer analyzer = new TypeConversionAnalyzer(new JavaTypeConversionSemantics());

        // упаковка: только из того же примитива, и приведение этого не меняет
        assertTrue(analyzer.isCompatible(new IntType(32), boxed(new IntType(32)), ConversionKind.IMPLICIT));
        assertFalse(analyzer.isCompatible(new IntType(32), boxed(new IntType(64)), ConversionKind.IMPLICIT));
        assertFalse(analyzer.isCompatible(new IntType(32), boxed(new IntType(64)), ConversionKind.EXPLICIT));
        // распаковка с последующим расширением допустима, с сужением — нет
        assertTrue(analyzer.isCompatible(boxed(new IntType(32)), new IntType(32), ConversionKind.IMPLICIT));
        assertTrue(analyzer.isCompatible(boxed(new IntType(32)), new FloatType(64), ConversionKind.IMPLICIT));
        assertFalse(analyzer.isCompatible(boxed(new IntType(32)), new IntType(8), ConversionKind.EXPLICIT));
        // между разными обёртками перехода нет
        assertTrue(analyzer.isCompatible(boxed(new BooleanType()), boxed(new BooleanType()), ConversionKind.IMPLICIT));
        assertFalse(analyzer.isCompatible(boxed(new IntType(32)), boxed(new IntType(64)), ConversionKind.EXPLICIT));
    }

    private static Type boxed(Type type) {
        type.setBoxed(true);
        return type;
    }

    @Test
    void cppRulesAllowAllArithmeticConversions() {
        TypeConversionAnalyzer analyzer = new TypeConversionAnalyzer(new CppTypeConversionSemantics());

        assertTrue(analyzer.isCompatible(new FloatType(64), new IntType(8, true), ConversionKind.IMPLICIT));
        assertTrue(analyzer.isCompatible(new BooleanType(), new FloatType(32), ConversionKind.IMPLICIT));
        assertTrue(analyzer.isCompatible(new CharacterType(), new BooleanType(), ConversionKind.EXPLICIT));
    }

    @Test
    void pythonRulesFollowTheTypingNumericTower() {
        TypeConversionAnalyzer analyzer = new TypeConversionAnalyzer(new PythonTypeConversionSemantics());

        assertTrue(analyzer.isCompatible(new BooleanType(), new FloatType(), ConversionKind.IMPLICIT));
        assertTrue(analyzer.isCompatible(new IntType(), new FloatType(), ConversionKind.IMPLICIT));
        assertFalse(analyzer.isCompatible(new FloatType(), new IntType(), ConversionKind.IMPLICIT));
        assertTrue(analyzer.isCompatible(new FloatType(), new IntType(), ConversionKind.EXPLICIT));
        assertFalse(analyzer.isCompatible(new CharacterType(), new IntType(), ConversionKind.EXPLICIT));
    }

    @Test
    void javaParserPreservesPrimitiveWidths() {
        JavaTranslator translator = new JavaTranslator(JAVA_CONFIG);
        var tree = translator.getMeaningTree("""
                class Main {
                    void test() {
                        byte a;
                        short b;
                        int c;
                        long d;
                        char e;
                    }
                }
                """);

        List<VariableDeclaration> declarations = tree.iterate().stream()
                .map(info -> info.node())
                .filter(VariableDeclaration.class::isInstance)
                .map(VariableDeclaration.class::cast)
                .toList();

        assertEquals(5, declarations.size());
        assertEquals(8, ((IntType) declarations.get(0).getType()).getBitsize());
        assertEquals(16, ((IntType) declarations.get(1).getType()).getBitsize());
        assertEquals(32, ((IntType) declarations.get(2).getType()).getBitsize());
        assertEquals(64, ((IntType) declarations.get(3).getType()).getBitsize());
        assertEquals(16, ((CharacterType) declarations.get(4).getType()).getBitsize());
    }

    @Test
    void automaticPassReportsAllValueTransferKinds() {
        JavaTranslator translator = new JavaTranslator(JAVA_CONFIG);
        translator.getMeaningTree("""
                class Main {
                    long widen(int value) {
                        return value;
                    }

                    void test() {
                        byte small = 1;
                        long wide = small;
                        wide = small;
                        widen(small);
                        int narrowed = (int) wide;
                        byte truncated = wide;
                    }
                }
                """);

        TypeConversionReport report = translator.getLatestTypeConversionReport().orElseThrow();
        EnumSet<ConversionSiteKind> kinds = report.checks().stream()
                .map(TypeConversionCheck::siteKind)
                .collect(() -> EnumSet.noneOf(ConversionSiteKind.class), EnumSet::add, EnumSet::addAll);

        assertEquals(EnumSet.allOf(ConversionSiteKind.class), kinds);
        assertTrue(report.checks().stream()
                .anyMatch(check -> check.siteKind() == ConversionSiteKind.ARGUMENT && isCompatible(check)));
        assertTrue(report.checks().stream()
                .anyMatch(check -> check.siteKind() == ConversionSiteKind.RETURN && isCompatible(check)),
                report.checks().toString());
        // byte small = 1 — сужение константного выражения при инициализации (JLS 5.2): Java его
        // допускает, и раньше отчёт называл этот допустимый код несовместимым.
        assertTrue(report.checks().stream()
                .anyMatch(check -> check.siteKind() == ConversionSiteKind.INITIALIZER && isCompatible(check)));
        // byte truncated = wide — то же сужение, но не от константы: вот это запрещено.
        assertTrue(report.incompatibleChecks().stream()
                .anyMatch(check -> check.siteKind() == ConversionSiteKind.INITIALIZER),
                report.checks().toString());
        assertFalse(report.isCompatible());
    }

    /**
     * {@code ObjectNewExpression} — тоже {@code Callable} и тоже резолвится, но в разбор мест
     * преобразования не входил, поэтому аргументы обычного {@code new Point(...)} не попадали в
     * отчёт вовсе.
     */
    @Test
    void constructorArgumentsOfNewExpressionAreAnalyzed() {
        JavaTranslator translator = new JavaTranslator(JAVA_CONFIG);

        translator.getMeaningTree("""
                class Point {
                    Point(int x, long y) {}
                }
                class Main {
                    void test() { Point p = new Point(1, 2); }
                }
                """);

        List<TypeConversionCheck> arguments = translator.getLatestTypeConversionReport().orElseThrow()
                .checks().stream()
                .filter(check -> check.siteKind() == ConversionSiteKind.ARGUMENT)
                .toList();

        assertEquals(2, arguments.size(), arguments.toString());
        assertTrue(arguments.stream().allMatch(TypeConversionAnalyzerTests::isCompatible), arguments.toString());
    }

    /**
     * У литерала {@code null} нет своего типа, и раньше любая его передача давала «неизвестно»:
     * даже {@code int primitive = null}, которое Java не компилирует.
     */
    @Test
    void javaNullFitsReferenceAndBoxedTypesButNotPrimitives() {
        JavaTranslator translator = new JavaTranslator(JAVA_CONFIG);
        translator.getMeaningTree("""
                class Main {
                    void test() {
                        Integer boxed = null;
                        String text = null;
                        int primitive = null;
                    }
                }
                """);

        List<ConversionCompatibility> initializers = translator.getLatestTypeConversionReport().orElseThrow()
                .checks().stream()
                .filter(check -> check.siteKind() == ConversionSiteKind.INITIALIZER)
                .map(TypeConversionCheck::compatibility)
                .toList();

        assertEquals(List.of(ConversionCompatibility.COMPATIBLE, ConversionCompatibility.COMPATIBLE,
                ConversionCompatibility.INCOMPATIBLE), initializers);
    }

    @Test
    void nullRulesOfOtherLanguagesAnswerOnlyWhatTheyKnow() {
        assertEquals(ConversionCompatibility.UNKNOWN,
                nullTo(new TypeConversionAnalyzer(), new IntType()), "общие правила не знают, ссылочный ли тип");
        TypeConversionAnalyzer cpp = new TypeConversionAnalyzer(new CppTypeConversionSemantics());
        assertEquals(ConversionCompatibility.COMPATIBLE, nullTo(cpp, new PointerType(new IntType())));
        assertEquals(ConversionCompatibility.UNKNOWN, nullTo(cpp, new IntType()), "литерал может быть NULL, а это 0");
        TypeConversionAnalyzer python = new TypeConversionAnalyzer(new PythonTypeConversionSemantics());
        assertEquals(ConversionCompatibility.COMPATIBLE, nullTo(python, nullable(new IntType())));
        assertEquals(ConversionCompatibility.UNKNOWN, nullTo(python, new IntType()));
    }

    @Test
    void nullableAddsOnlyNullToTheValuesOfAType() {
        TypeConversionAnalyzer java = new TypeConversionAnalyzer(new JavaTypeConversionSemantics());

        // T -> U? и T? -> U? сводятся к T -> U
        assertTrue(java.isCompatible(new IntType(32), nullable(new IntType(64)), ConversionKind.IMPLICIT));
        assertFalse(java.isCompatible(nullable(new IntType(64)), nullable(new IntType(32)), ConversionKind.IMPLICIT));
        // T? -> U, где U принимает null (обёртка в Java), — тоже
        assertTrue(java.isCompatible(nullable(new IntType(32)), boxed(new IntType(32)), ConversionKind.IMPLICIT));
        // T? -> примитив зависит от того, проверено ли значение на null, а это не вопрос типов
        assertEquals(ConversionCompatibility.UNKNOWN, java.compatibility(nullable(new IntType(32)), new IntType(32),
                ConversionKind.IMPLICIT, null, null, new ScopeTable()));
    }

    private static Type nullable(Type type) {
        type.setNullable(true);
        return type;
    }

    /**
     * Объект подкласса — объект предка: к предку можно неявно, к потомку только явно. Несвязанные
     * классы несовместимы, только если иерархия исходного класса целиком во фрагменте: предок
     * из библиотеки мог бы оказаться и целевым типом.
     */
    @Test
    void javaClassesConvertAlongTheHierarchy() {
        JavaTranslator translator = new JavaTranslator(JAVA_CONFIG);
        translator.getMeaningTree("""
                class A {}
                class B extends A {}
                class C {}
                class Failure extends Exception {}
                class Main {
                    void test(A a, B b, C c, Failure failure) {
                        A up = b;
                        B down = a;
                        B cast = (B) a;
                        A unrelated = c;
                        A unknownAncestry = failure;
                        Exception libraryParent = failure;
                    }
                }
                """);

        List<TypeConversionCheck> checks = translator.getLatestTypeConversionReport().orElseThrow().checks();
        assertEquals(List.of(ConversionCompatibility.COMPATIBLE, ConversionCompatibility.INCOMPATIBLE,
                        ConversionCompatibility.COMPATIBLE, ConversionCompatibility.INCOMPATIBLE,
                        ConversionCompatibility.UNKNOWN, ConversionCompatibility.COMPATIBLE),
                checks.stream()
                        .filter(check -> check.siteKind() == ConversionSiteKind.INITIALIZER)
                        .map(TypeConversionCheck::compatibility)
                        .toList());
        assertEquals(List.of(ConversionCompatibility.COMPATIBLE),
                checks.stream()
                        .filter(check -> check.siteKind() == ConversionSiteKind.CAST)
                        .map(TypeConversionCheck::compatibility)
                        .toList(), "приведение вниз явно допустимо");
    }

    @Test
    void cppPointerToDerivedConvertsToPointerToBase() {
        CppTranslator translator = new CppTranslator(Map.of("translationUnitMode", "full", "skipErrors", false));
        translator.getMeaningTree("""
                class A {};
                class B : public A {};
                int main() {
                    B* derived = nullptr;
                    A* base = derived;
                    B* back = base;
                    return 0;
                }
                """);

        assertEquals(List.of(ConversionCompatibility.COMPATIBLE, ConversionCompatibility.INCOMPATIBLE),
                translator.getLatestTypeConversionReport().orElseThrow().checks().stream()
                        .filter(check -> check.siteKind() == ConversionSiteKind.INITIALIZER)
                        .filter(check -> !(check.sourceType() instanceof UnknownType))
                        .map(TypeConversionCheck::compatibility)
                        .toList());
    }

    /**
     * {@code T&} привязывается только к объекту того же типа или потомка, {@code const T&} —
     * к любому значению, приводимому к {@code T}. Значение ссылки передаётся как объект, на
     * который она указывает.
     */
    @Test
    void cppReferenceBindsToAnObjectOrConstToAnyConvertibleValue() {
        CppTranslator translator = new CppTranslator(Map.of("translationUnitMode", "full", "skipErrors", false));
        translator.getMeaningTree("""
                class A {};
                class B : public A {};
                int main() {
                    int x = 1;
                    const int c = 2;
                    double d = 1.5;
                    B b;
                    int& toObject = x;
                    int& toLiteral = 1;
                    const int& constToLiteral = 1;
                    int& toOtherType = d;
                    const int& constToOtherType = d;
                    int& toConstObject = c;
                    A& toDerived = b;
                    double fromReference = toObject;
                    return 0;
                }
                """);

        List<TypeConversionCheck> initializers = translator.getLatestTypeConversionReport().orElseThrow()
                .checks().stream()
                .filter(check -> check.siteKind() == ConversionSiteKind.INITIALIZER)
                .toList();
        assertEquals(List.of(
                        ConversionCompatibility.COMPATIBLE,
                        ConversionCompatibility.INCOMPATIBLE,
                        ConversionCompatibility.COMPATIBLE,
                        ConversionCompatibility.INCOMPATIBLE,
                        ConversionCompatibility.COMPATIBLE,
                        ConversionCompatibility.INCOMPATIBLE,
                        ConversionCompatibility.COMPATIBLE),
                initializers.stream()
                        .filter(check -> check.targetType() instanceof ReferenceType)
                        .map(TypeConversionCheck::compatibility)
                        .toList());
        assertEquals(ConversionCompatibility.COMPATIBLE, initializers.getLast().compatibility(),
                "значение int& приводится к double как int");
    }

    /** В Java {@code new} даёт сам объект: его тип — созданный класс, а не объявленный. */
    @Test
    void javaNewExpressionHasTheTypeOfTheCreatedObject() {
        JavaTranslator translator = new JavaTranslator(JAVA_CONFIG);
        translator.getMeaningTree("""
                class A {}
                class B extends A {}
                class Main {
                    void test() {
                        A base = new B();
                        int[] numbers = new int[5];
                        B wrong = new A();
                    }
                }
                """);

        assertEquals(List.of(ConversionCompatibility.COMPATIBLE, ConversionCompatibility.COMPATIBLE,
                        ConversionCompatibility.INCOMPATIBLE),
                initializers(translator.getLatestTypeConversionReport().orElseThrow().checks()));
    }

    /**
     * {@code Object} — известный корень иерархии, а не неизвестный тип: к нему приводится любое
     * значение, в том числе примитив (через упаковку), а обратно — только явно. Объявленный тип
     * {@code Object} выводом не заменяется типом инициализатора, иначе {@code A back = o} оказалось
     * бы допустимым.
     */
    @Test
    void javaObjectAcceptsAnyValueAndNarrowsOnlyExplicitly() {
        JavaTranslator translator = new JavaTranslator(JAVA_CONFIG);
        var tree = translator.getMeaningTree("""
                class A {}
                class Main {
                    void test(A a, int i, Integer boxed) {
                        Object fromClass = a;
                        Object fromPrimitive = i;
                        Object fromBoxed = boxed;
                        Object fromString = "text";
                        Object o = new A();
                        A back = o;
                        int unboxed = o;
                        A cast = (A) o;
                    }
                }
                """);

        List<TypeConversionCheck> checks = translator.getLatestTypeConversionReport().orElseThrow().checks();
        assertEquals(List.of(ConversionCompatibility.COMPATIBLE, ConversionCompatibility.COMPATIBLE,
                        ConversionCompatibility.COMPATIBLE, ConversionCompatibility.COMPATIBLE,
                        ConversionCompatibility.COMPATIBLE, ConversionCompatibility.INCOMPATIBLE,
                        ConversionCompatibility.INCOMPATIBLE, ConversionCompatibility.COMPATIBLE),
                initializers(checks), "последний — A cast = (A) o: результат приведения уже A");
        assertEquals(List.of(ConversionCompatibility.COMPATIBLE),
                checks.stream()
                        .filter(check -> check.siteKind() == ConversionSiteKind.CAST)
                        .map(TypeConversionCheck::compatibility)
                        .toList(), "приведение объекта к классу явно допустимо");

        VariableDeclaration declared = tree.iterate().stream()
                .map(info -> info.node())
                .filter(VariableDeclaration.class::isInstance)
                .map(VariableDeclaration.class::cast)
                .filter(declaration -> declaration.getFirstDeclarator().getIdentifier().toString().equals("o"))
                .findFirst()
                .orElseThrow();
        assertInstanceOf(ObjectType.class, declared.getType(), "объявленный Object не заменяется выведенным A");
    }

    @Test
    void nothingButAValueConvertsToObject() {
        TypeConversionAnalyzer analyzer = new TypeConversionAnalyzer(new JavaTypeConversionSemantics());

        assertFalse(analyzer.isCompatible(new NoReturn(), new ObjectType(), ConversionKind.IMPLICIT));
        assertTrue(analyzer.isCompatible(new ObjectType(), new ObjectType(), ConversionKind.IMPLICIT));
        assertTrue(analyzer.isCompatible(new BooleanType(), new ObjectType(), ConversionKind.IMPLICIT));
        assertFalse(analyzer.isCompatible(new ObjectType(), new BooleanType(), ConversionKind.IMPLICIT));
        assertTrue(analyzer.isCompatible(new ObjectType(), new BooleanType(), ConversionKind.EXPLICIT));
        assertEquals(ConversionCompatibility.UNKNOWN, analyzer.compatibility(new UnknownType(), new ObjectType(),
                ConversionKind.IMPLICIT, null, null, new ScopeTable()), "о невыведенном значении вывод не судит");
    }

    /**
     * В C++ {@code new} в куче даёт указатель, {@code &x} — указатель на тип {@code x}, а
     * {@code *p} — тип, на который указывает {@code p}.
     */
    @Test
    void cppAllocationAndPointerOperatorsHaveTypes() {
        CppTranslator translator = new CppTranslator(Map.of("translationUnitMode", "full", "skipErrors", false));
        translator.getMeaningTree("""
                class A {};
                class B : public A {};
                int main() {
                    A* heap = new B();
                    int* numbers = new int[5];
                    B local;
                    A* address = &local;
                    A copy = *heap;
                    B* wrong = new A();
                    return 0;
                }
                """);

        List<TypeConversionCheck> checks = translator.getLatestTypeConversionReport().orElseThrow().checks();
        assertEquals(List.of(ConversionCompatibility.COMPATIBLE, ConversionCompatibility.COMPATIBLE,
                        ConversionCompatibility.COMPATIBLE, ConversionCompatibility.COMPATIBLE,
                        ConversionCompatibility.INCOMPATIBLE),
                initializers(checks));
        assertInstanceOf(PointerType.class, checks.getFirst().sourceType(), "new в куче даёт указатель");
    }

    private static List<ConversionCompatibility> initializers(List<TypeConversionCheck> checks) {
        return checks.stream()
                .filter(check -> check.siteKind() == ConversionSiteKind.INITIALIZER)
                .map(TypeConversionCheck::compatibility)
                .toList();
    }

    private static ConversionCompatibility nullTo(TypeConversionAnalyzer analyzer, Type target) {
        return analyzer.compatibility(new UnknownType(), target, ConversionKind.IMPLICIT,
                ConversionSiteKind.INITIALIZER, new NullLiteral(), new ScopeTable());
    }

    private static boolean isCompatible(TypeConversionCheck check) {
        return check.compatibility() == ConversionCompatibility.COMPATIBLE;
    }

    @Test
    void skippedOptimizationsDoNotPublishAReport() {
        JavaTranslator translator = new JavaTranslator(Map.of(
                "translationUnitMode", "simple",
                "skipErrors", false,
                "skipOptimizations", true
        ));

        translator.getMeaningTree("class Main { void test() { int value = 1; } }");

        assertTrue(translator.getLatestTypeConversionReport().isEmpty());
    }

    /**
     * Цель вызова не найдена — значит про преобразование ничего не известно. Раньше отчёт называл
     * это доказанной несовместимостью: «тип параметра неизвестен» и «язык запрещает такой
     * переход» — разные факты, и путать их для статического анализатора опасно.
     */
    @Test
    void unresolvedCallArgumentsAreReportedAsUnknown() {
        JavaTranslator translator = new JavaTranslator(JAVA_CONFIG);

        translator.getMeaningTree("class Main { void test() { unknown(1); } }");

        TypeConversionReport report = translator.getLatestTypeConversionReport().orElseThrow();
        TypeConversionCheck check = report.checks().stream()
                .filter(item -> item.siteKind() == ConversionSiteKind.ARGUMENT)
                .findFirst()
                .orElseThrow();
        assertInstanceOf(UnknownType.class, check.targetType());
        assertEquals(ConversionCompatibility.UNKNOWN, check.compatibility());
        assertTrue(report.unresolvedChecks().contains(check));
        assertFalse(report.incompatibleChecks().contains(check),
                "пробел анализа не должен попадать в найденные несовместимости");
    }
}
