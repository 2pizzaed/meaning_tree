package org.vstu.meaningtree.utils.analysis.symbols;

import org.junit.jupiter.api.Test;
import org.vstu.meaningtree.MeaningTree;
import org.vstu.meaningtree.iterators.utils.NodeInfo;
import org.vstu.meaningtree.languages.CppTranslator;
import org.vstu.meaningtree.languages.JavaTranslator;
import org.vstu.meaningtree.languages.LanguageTranslator;
import org.vstu.meaningtree.languages.PythonTranslator;
import org.vstu.meaningtree.nodes.Type;
import org.vstu.meaningtree.nodes.declarations.FunctionDeclaration;
import org.vstu.meaningtree.nodes.declarations.MethodDeclaration;
import org.vstu.meaningtree.nodes.declarations.VariableDeclaration;
import org.vstu.meaningtree.nodes.expressions.calls.ConstructorCall;
import org.vstu.meaningtree.nodes.expressions.calls.FunctionCall;
import org.vstu.meaningtree.nodes.expressions.calls.MethodCall;
import org.vstu.meaningtree.nodes.expressions.identifiers.SuperClassReference;
import org.vstu.meaningtree.nodes.expressions.literals.ArrayLiteral;
import org.vstu.meaningtree.nodes.expressions.newexpr.ObjectNewExpression;
import org.vstu.meaningtree.nodes.interfaces.Callable;
import org.vstu.meaningtree.nodes.types.ObjectType;
import org.vstu.meaningtree.nodes.types.UnknownType;
import org.vstu.meaningtree.nodes.types.UserType;
import org.vstu.meaningtree.nodes.types.builtin.FloatType;
import org.vstu.meaningtree.nodes.types.builtin.IntType;
import org.vstu.meaningtree.nodes.types.builtin.PointerType;
import org.vstu.meaningtree.nodes.types.builtin.ReferenceType;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Проверяет связь места вызова с декларацией. Разрешение обязано либо дать достоверный ответ,
 * либо не дать никакого: молчаливый выбор «первого подходящего» неотличим от догадки.
 */
class OverloadCallResolverTests {

    @Test
    void resolvesOverloadByArgumentCount() {
        MeaningTree tree = parse(new JavaTranslator(), """
                public class Ov {
                    static int f(int a) { return a; }
                    static int f(int a, int b) { return a + b; }
                    static void use() {
                        f(1);
                        f(1, 2);
                    }
                }
                """);

        List<Callable> calls = callsNamed(tree, "f");
        assertEquals(2, calls.size());
        assertEquals(1, resolved(calls.get(0)).getArguments().size());
        assertEquals(2, resolved(calls.get(1)).getArguments().size());
    }

    @Test
    void resolvesSameArityOverloadByArgumentType() {
        MeaningTree tree = parse(new CppTranslator(), """
                int f(int a) { return a; }
                double f(double a) { return a; }
                int main() {
                    int x = 1;
                    double y = 2.0;
                    f(x);
                    f(y);
                    return 0;
                }
                """);

        List<Callable> calls = callsNamed(tree, "f");
        assertEquals(2, calls.size());
        assertNotSame(resolved(calls.get(0)), resolved(calls.get(1)),
                "перегрузки одной арности различаются по типу аргумента");
    }

    /**
     * Аргументом здесь намеренно взята локальная переменная, а не параметр метода: тип
     * параметра {@code SimpleTypeInferrer} сейчас не выводит, и вызов остался бы неразрешённым
     * не из-за отбора кандидатов, а из-за неполноты вывода типов.
     */
    @Test
    void prefersExactTypeMatchOverConversion() {
        MeaningTree tree = parse(new JavaTranslator(), """
                public class Ov {
                    static int f(long a) { return 1; }
                    static int f(int a) { return 2; }
                    static void use() {
                        int value = 1;
                        f(value);
                    }
                }
                """);

        FunctionDeclaration declaration = resolved(callsNamed(tree, "f").getFirst());
        assertInstanceOf(IntType.class, declaration.getArguments().getFirst().getType());
        assertEquals(32, ((IntType) declaration.getArguments().getFirst().getType()).getBitsize(),
                "точное совпадение типа выигрывает у расширяющего преобразования");
    }

    /**
     * Java предпочитает меньшее расширение: {@code int -> long} выигрывает у
     * {@code int -> double}. Пока допустимые преобразования считались равнозначными, такой
     * вызов оставался несвязанным, хотя язык различает кандидатов однозначно. В C++ тот же вызов
     * неоднозначен (см. {@link #cppConversionsOfOneRankAreAmbiguous()}).
     */
    @Test
    void prefersSmallerWideningConversion() {
        MeaningTree tree = parse(new JavaTranslator(), """
                public class Ov {
                    static int f(long a) { return 1; }
                    static int f(double a) { return 2; }
                    static void use() {
                        f(1);
                    }
                }
                """);

        FunctionDeclaration declaration = resolved(callsNamed(tree, "f").getFirst());
        assertInstanceOf(IntType.class, declaration.getArguments().getFirst().getType(),
                "должна выбраться перегрузка long, а не double");
    }

    /**
     * Тип параметра функции известен в её теле: вызов с параметром ранжируется так же, как
     * с литералом (см. {@link #prefersSmallerWideningConversion()}).
     */
    @Test
    void usesParameterTypeOfTheEnclosingFunction() {
        MeaningTree tree = parse(new JavaTranslator(), """
                public class Ov {
                    static int f(long a) { return 1; }
                    static int f(double a) { return 2; }
                    static void use(int value) {
                        f(value);
                    }
                }
                """);

        FunctionDeclaration declaration = resolved(callsNamed(tree, "f").getFirst());
        assertInstanceOf(IntType.class, declaration.getArguments().getFirst().getType(),
                "должна выбраться перегрузка long, а не double");
    }

    /**
     * Внутренняя декларация затеняет внешнюю целиком. Отбор кандидатов перебором всех деклараций
     * дерева по имени считал обе видимыми одновременно, и вызов оставался несвязанным.
     */
    @Test
    void nestedDeclarationShadowsTheOuterOne() {
        MeaningTree tree = parse(new PythonTranslator(), """
                def f(a):
                    return a

                def outer():
                    def f(a, b):
                        return a
                    return f(1, 2)
                """);

        FunctionDeclaration declaration = resolved(callsNamed(tree, "f").getFirst());
        assertEquals(2, declaration.getArguments().size(),
                "должна выбраться вложенная f, а не затенённая внешняя");
    }

    @Test
    void leavesUnknownCallUnresolved() {
        MeaningTree tree = parse(new JavaTranslator(), """
                public class Ov {
                    static void use() {
                        somethingOutside(1);
                    }
                }
                """);

        assertNull(callsNamed(tree, "somethingOutside").getFirst().getResolvedDeclaration());
        assertEquals(CallResolution.Unresolved.UNKNOWN, callsNamed(tree, "somethingOutside").getFirst().getResolution());
    }

    @Test
    void unknownArgumentDoesNotProveAmbiguityAndReanalysisClearsIssue() {
        CppTranslator translator = new CppTranslator();
        MeaningTree tree = parse(translator, """
                int f(int x) { return 1; }
                int f(double x) { return 2; }
                int g() { return f(outside); }
                """);
        Callable call = callsNamed(tree, "f").getFirst();
        assertEquals(CallResolution.Unresolved.UNKNOWN, call.getResolution());
        assertNull(call.getResolvedDeclaration());
        call.setResolution(CallResolution.Unresolved.AMBIGUOUS);
        new org.vstu.meaningtree.utils.analysis.AnalysisPipeline(tree, translator.getParseScopeTable(), translator).run(false);
        assertEquals(CallResolution.Unresolved.UNKNOWN, call.getResolution());
        assertNull(call.getResolvedDeclaration());
    }

    @Test
    void resolvesConstructorOverload() {
        MeaningTree tree = parse(new JavaTranslator(), """
                public class Point {
                    Point() {}
                    Point(int x, int y) {}
                    static Point make() { return new Point(1, 2); }
                }
                """);

        // new Point(...) — это ObjectNewExpression; ConstructorCall в модели означает
        // делегирование конструктору (super(...) / this(...)).
        List<Callable> calls = new ArrayList<>();
        for (NodeInfo info : tree) {
            if (info.node() instanceof ObjectNewExpression call) {
                calls.add(call);
            }
        }
        assertEquals(1, calls.size());
        assertEquals(2, resolved(calls.getFirst()).getArguments().size());
    }

    @Test
    void doesNotResolveAcrossOwners() {
        MeaningTree tree = parse(new JavaTranslator(), """
                class A {
                    int f(int a) { return a; }
                }
                class B {
                    int f(int a, int b) { return a; }
                    int use() { return f(1, 2); }
                }
                """);

        FunctionDeclaration declaration = resolved(callsNamed(tree, "f").getFirst());
        assertEquals(2, declaration.getArguments().size(),
                "вызов внутри класса разрешается только в методы своего владельца");
    }

    /**
     * {@code const} различает типы как узлы дерева, но не меняет ни владельца метода, ни
     * сигнатуру: константный объект и константный аргумент обязаны разрешаться так же, как
     * обычные.
     */
    @Test
    void constQualifierDoesNotPreventResolution() {
        MeaningTree tree = parse(new CppTranslator(), """
                class Point {
                public:
                    int get() const { return 1; }
                };
                int f(long a) { return 1; }
                int f(int a) { return 2; }
                int main() {
                    const Point p;
                    p.get();
                    const int value = 1;
                    f(value);
                    return 0;
                }
                """);

        resolved(callsNamed(tree, "get").getFirst());
        FunctionDeclaration declaration = resolved(callsNamed(tree, "f").getFirst());
        assertEquals(32, ((IntType) declaration.getArguments().getFirst().getType()).getBitsize(),
                "const int совпадает с int точно, а не через расширение");
    }

    /** C++: продвижение {@code char -> int} лучше преобразования {@code char -> short}. */
    @Test
    void cppPrefersPromotionOverConversion() {
        MeaningTree tree = parse(new CppTranslator(), """
                int f(short a) { return 1; }
                int f(int a) { return 2; }
                int main() {
                    char c = 'a';
                    return f(c);
                }
                """);

        FunctionDeclaration declaration = resolved(callsNamed(tree, "f").getFirst());
        assertEquals(32, ((IntType) declaration.getArguments().getFirst().getType()).getBitsize(),
                "char продвигается в int, а в short только преобразуется");
    }

    /** C++: {@code float -> double} — продвижение, {@code float -> int} — преобразование. */
    @Test
    void cppPromotesFloatToDouble() {
        MeaningTree tree = parse(new CppTranslator(), """
                int f(int a) { return 1; }
                int f(double a) { return 2; }
                int main() {
                    float x = 1.5f;
                    return f(x);
                }
                """);

        assertInstanceOf(FloatType.class,
                resolved(callsNamed(tree, "f").getFirst()).getArguments().getFirst().getType());
    }

    /**
     * C++ не сравнивает преобразования одного ранга по «расстоянию»: {@code int -> long} и
     * {@code int -> double} равноправны, и вызов неоднозначен. Выбор по разрядности дал бы
     * {@code f(long)} там, где компилятор сообщает об ошибке.
     */
    @Test
    void cppConversionsOfOneRankAreAmbiguous() {
        MeaningTree tree = parse(new CppTranslator(), """
                int f(long a) { return 1; }
                int f(double a) { return 2; }
                int main() {
                    int x = 1;
                    return f(x);
                }
                """);

        assertNull(callsNamed(tree, "f").getFirst().getResolvedDeclaration());
        assertEquals(CallResolution.Unresolved.AMBIGUOUS, callsNamed(tree, "f").getFirst().getResolution());
    }

    /** Литерал {@code 1.5} в C++ — {@code double}, а не {@code float}. */
    @Test
    void cppDoubleLiteralMatchesDoubleExactly() {
        MeaningTree tree = parse(new CppTranslator(), """
                int f(float a) { return 1; }
                int f(double a) { return 2; }
                int main() {
                    f(1.5);
                    f(1.5f);
                    return 0;
                }
                """);

        List<Callable> calls = callsNamed(tree, "f");
        assertEquals(64, ((FloatType) resolved(calls.get(0)).getArguments().getFirst().getType()).getBitsize());
        assertEquals(32, ((FloatType) resolved(calls.get(1)).getArguments().getFirst().getType()).getBitsize());
    }

    /**
     * C++: {@code int&} для переменной {@code int} — точное совпадение и выигрывает у
     * {@code f(double)}. Литерал к {@code int&} не привязывается, и для него остаётся
     * {@code f(double)}.
     */
    @Test
    void cppReferenceParameterBindsToAnObjectOnly() {
        MeaningTree tree = parse(new CppTranslator(), """
                int f(int& a) { return 1; }
                int f(double a) { return 2; }
                int main() {
                    int x = 1;
                    f(x);
                    f(1);
                    return 0;
                }
                """);

        List<Callable> calls = callsNamed(tree, "f");
        assertInstanceOf(ReferenceType.class, resolved(calls.get(0)).getArguments().getFirst().getType());
        assertInstanceOf(FloatType.class, resolved(calls.get(1)).getArguments().getFirst().getType());
    }

    /**
     * C++: вызов функции, возвращающей {@code int&}, — объект и привязывается к {@code int&};
     * вызов, возвращающий {@code int}, — временное значение, и для него остаётся
     * {@code f(double)}.
     */
    @Test
    void cppCallResultBindsToReferenceOnlyIfItIsAReference() {
        MeaningTree tree = parse(new CppTranslator(), """
                int value = 1;
                int& shared() { return value; }
                int copy() { return value; }
                int f(int& a) { return 1; }
                int f(double a) { return 2; }
                int main() {
                    f(shared());
                    f(copy());
                    f((value));
                    return 0;
                }
                """);

        List<Callable> calls = callsNamed(tree, "f");
        assertInstanceOf(ReferenceType.class, resolved(calls.get(0)).getArguments().getFirst().getType());
        assertInstanceOf(FloatType.class, resolved(calls.get(1)).getArguments().getFirst().getType());
        assertInstanceOf(ReferenceType.class, resolved(calls.get(2)).getArguments().getFirst().getType(),
                "переменная в скобках — тот же объект");
    }

    /** C++: объект-потомок передаётся в параметр-ссылку на базовый класс. */
    @Test
    void cppDerivedObjectBindsToReferenceToBase() {
        MeaningTree tree = parse(new CppTranslator(), """
                class A {};
                class B : public A {};
                int f(A& a) { return 1; }
                int f(int a) { return 2; }
                int main() {
                    B b;
                    return f(b);
                }
                """);

        assertInstanceOf(ReferenceType.class,
                resolved(callsNamed(tree, "f").getFirst()).getArguments().getFirst().getType());
    }

    /**
     * C++: {@code f(int)} и {@code f(const int&)} для {@code int} — оба точные совпадения, вызов
     * неоднозначен. Из {@code f(int&)} и {@code f(const int&)} для переменной лучше ссылка без
     * {@code const}, а для константы подходит только {@code f(const int&)}.
     */
    @Test
    void cppComparesReferenceBindingsByConst() {
        MeaningTree tree = parse(new CppTranslator(), """
                int f(int a) { return 1; }
                int f(const int& a) { return 2; }
                int g(int& a) { return 1; }
                int g(const int& a) { return 2; }
                int main() {
                    int x = 1;
                    const int c = 2;
                    f(x);
                    g(x);
                    g(c);
                    return 0;
                }
                """);

        assertNull(callsNamed(tree, "f").getFirst().getResolvedDeclaration());
        List<Callable> calls = callsNamed(tree, "g");
        ReferenceType forVariable = (ReferenceType) resolved(calls.get(0)).getArguments().getFirst().getType();
        ReferenceType forConstant = (ReferenceType) resolved(calls.get(1)).getArguments().getFirst().getType();
        assertFalse(forVariable.getTargetType().isConst());
        assertTrue(forConstant.getTargetType().isConst());
    }

    @Test
    void cppConstReceiverSelectsMethodAndPreservesOverrides() {
        CppTranslator translator = new CppTranslator();
        MeaningTree tree = parse(translator, """
                struct A { virtual int get() const = 0; };
                struct B : A {
                    int get() const override { return 1; }
                    int get() { return 2; }
                    void change() {}
                };
                void use(B& b, const B& c, const B* p) {
                    b.get();
                    c.get();
                    p->get();
                    c.change();
                }
                """);

        List<Callable> calls = callsNamed(tree, "get");
        MethodDeclaration mutable = (MethodDeclaration) resolved(calls.get(0));
        MethodDeclaration constant = (MethodDeclaration) resolved(calls.get(1));
        assertFalse(mutable.isOverride());
        assertTrue(constant.isOverride());
        assertSame(constant, resolved(calls.get(2)));
        assertNull(callsNamed(tree, "change").getFirst().getResolvedDeclaration());
        String code = translator.getCode(tree);
        assertTrue(code.contains("get() const = 0"), code);
        assertTrue(code.contains("get() const override"), code);
    }

    @Test
    void cppConstPreferenceCompetesWithArgumentConversions() {
        MeaningTree tree = parse(new CppTranslator(), """
                struct B {
                    int f(int x) const { return 1; }
                    int f(double x) { return 2; }
                    int g() const { return 3; }
                    int g() { return 4; }
                };
                void use(B b, const B c) {
                    b.f(1);
                    c.f(1);
                    b.g();
                    c.g();
                }
                """);

        List<Callable> calls = callsNamed(tree, "f");
        assertNull(calls.get(0).getResolvedDeclaration());
        assertTrue(((MethodDeclaration) resolved(calls.get(1))).isConst());
        List<Callable> getters = callsNamed(tree, "g");
        assertFalse(((MethodDeclaration) resolved(getters.get(0))).isConst());
        assertTrue(((MethodDeclaration) resolved(getters.get(1))).isConst());
    }

    @Test
    void cppConstMethodQualifiesImplicitReceiverAndThisArgument() {
        MeaningTree tree = parse(new CppTranslator(), """
                struct B {
                    int get() { return 1; }
                    int get() const { return 2; }
                    int f(B* p) const { return 3; }
                    int f(const B* p) const { return 4; }
                    int run() const { return get() + this->get() + f(this); }
                };
                """);

        List<Callable> calls = callsNamed(tree, "get");
        assertEquals(2, calls.size());
        for (Callable call : calls) {
            assertTrue(((MethodDeclaration) resolved(call)).isConst());
        }
        PointerType parameter = (PointerType) resolved(callsNamed(tree, "f").getFirst())
                .getArguments().getFirst().getType();
        assertTrue(parameter.getTargetType().isConst());
    }

    @Test
    void cppResolvesThisAsPointerToEnclosingClass() {
        MeaningTree tree = parse(new CppTranslator(), """
                struct A {};
                int f(A value) { return 1; }
                int f(A* value) { return 2; }
                struct B : A {
                    int g(B* value) { return 3; }
                    int g(A* value) { return 4; }
                    int run() { return f(this) + this->g((this)); }
                };
                """);

        assertInstanceOf(PointerType.class, resolved(callsNamed(tree, "f").getFirst())
                .getArguments().getFirst().getType());
        PointerType parameter = assertInstanceOf(PointerType.class, resolved(methodCallsNamed(tree, "g").getFirst())
                .getArguments().getFirst().getType());
        assertEquals("B", ((UserType) parameter.getTargetType()).getName().toString());
    }

    /** C++: указатель на ближний базовый класс лучше указателя на дальний. */
    @Test
    void cppPrefersPointerToTheClosestBase() {
        MeaningTree tree = parse(new CppTranslator(), """
                class A {};
                class B : public A {};
                class C : public B {};
                int f(A* a) { return 1; }
                int f(B* b) { return 2; }
                int main() {
                    C* c = new C();
                    return f(c);
                }
                """);

        PointerType parameter = (PointerType) resolved(callsNamed(tree, "f").getFirst())
                .getArguments().getFirst().getType();
        assertEquals("B", ((UserType) parameter.getTargetType()).getName().toString());
    }

    /** Ближний предок лучше дальнего: так выбирают и Java (самый специфичный метод), и C++. */
    @Test
    void prefersTheClosestAncestorParameter() {
        MeaningTree tree = parse(new JavaTranslator(), """
                class A {}
                class B extends A {}
                class C extends B {}
                class Main {
                    static void accept(A value) {}
                    static void accept(B value) {}
                    static void use(C c, A a) {
                        accept(c);
                        accept(a);
                    }
                }
                """);

        List<Callable> calls = callsNamed(tree, "accept");
        assertEquals("B", parameterTypeName(resolved(calls.get(0))));
        assertEquals("A", parameterTypeName(resolved(calls.get(1))));
    }

    private static String parameterTypeName(FunctionDeclaration declaration) {
        return ((UserType) declaration.getArguments().getFirst().getType()).getName().toString();
    }

    @Test
    void resolvesMethodCalledOnDereferencedPointer() {
        MeaningTree tree = parse(new CppTranslator(), """
                class A {
                public:
                    int f(int x) { return x; }
                };
                int main() {
                    A* heap = new A();
                    return (*heap).f(1);
                }
                """);

        assertNotNull(resolved(callsNamed(tree, "f").getFirst()));
    }

    @Test
    void resolvesMethodCalledThroughPointerAndReference() {
        MeaningTree tree = parse(new CppTranslator(), """
                class Shape {
                public:
                    virtual int area(int scale) { return scale; }
                };
                int main() {
                    Shape shape;
                    Shape* pointer = &shape;
                    Shape& reference = shape;
                    pointer->area(1);
                    reference.area(2);
                    return 0;
                }
                """);

        List<Callable> calls = callsNamed(tree, "area");
        assertEquals(2, calls.size());
        for (Callable call : calls) {
            assertEquals("area", resolved(call).getName().toString());
        }
    }

    /**
     * Java выбирает перегрузку без упаковки, если такая есть (JLS 15.12.2): для int-аргумента
     * {@code f(long)} лучше {@code f(Integer)}, а упакованный аргумент точно совпадает с
     * {@code g(Integer)}, а не с {@code g(int)}.
     */
    @Test
    void wideningBeatsBoxingAndBoxedArgumentMatchesWrapperExactly() {
        MeaningTree tree = parse(new JavaTranslator(), """
                public class Ov {
                    static int f(long a) { return 1; }
                    static int f(Integer a) { return 2; }
                    static int g(int a) { return 1; }
                    static int g(Integer a) { return 2; }
                    static void use() {
                        int value = 1;
                        f(value);
                        Integer boxed = 1;
                        g(boxed);
                    }
                }
                """);

        Type fParameter = resolved(callsNamed(tree, "f").getFirst()).getArguments().getFirst().getType();
        assertFalse(fParameter.isBoxed(), "расширение int -> long лучше упаковки");
        assertEquals(64, ((IntType) fParameter).getBitsize());
        Type gParameter = resolved(callsNamed(tree, "g").getFirst()).getArguments().getFirst().getType();
        assertTrue(gParameter.isBoxed(), "Integer совпадает с Integer точно");
    }

    @Test
    void javaStrictInvocationBeatsBoxingRegardlessOfDeclarationOrder() {
        String boxing = "static int f(int x, Object y) { return 1; }";
        String widening = "static int f(long x, long y) { return 2; }";
        for (String declarations : List.of(boxing + widening, widening + boxing)) {
            MeaningTree tree = parse(new JavaTranslator(), "class Main {" + declarations
                    + "static void use() { f(1, 1); } }");
            FunctionDeclaration declaration = resolved(callsNamed(tree, "f").getFirst());
            for (var parameter : declaration.getArguments()) {
                assertEquals(64, assertInstanceOf(IntType.class, parameter.getType()).getBitsize());
            }
        }
    }

    @Test
    void javaStrictInvocationIncludesInheritedOverloads() {
        MeaningTree tree = parse(new JavaTranslator(), """
                class A {
                    public int f(long x, long y) { return 2; }
                    public int g(Object x, Object y) { return 2; }
                }
                interface I {
                    default int f(int x, Object y) { return 1; }
                    default int g(Integer x, int y) { return 1; }
                }
                class B extends A implements I {}
                class C extends A { public int f(int x, Object y) { return 1; } }
                class Main {
                    static void use(B b, C c, Integer x, Integer y) {
                        b.f(1, 1);
                        c.f(1, 1);
                        b.g(x, y);
                    }
                }
                """);

        List<Callable> calls = methodCallsNamed(tree, "f");
        assertEquals(2, calls.size());
        for (Callable call : calls) {
            assertEquals("A", ownerName(resolved(call)));
        }
        assertEquals("A", ownerName(resolved(methodCallsNamed(tree, "g").getFirst())));
    }

    @Test
    void javaStrictInvocationBeatsUnboxingAndFallsBackToLooseInvocation() {
        MeaningTree tree = parse(new JavaTranslator(), """
                class Main {
                    static int f(Integer x, int y) { return 1; }
                    static int f(Object x, Object y) { return 2; }
                    static int g(Integer x, Integer y) { return 1; }
                    static int g(Object x, Object y) { return 2; }
                    static void use(Integer x, Integer y) {
                        f(x, y);
                        g(1, 1);
                    }
                }
                """);

        assertInstanceOf(ObjectType.class, parameterType(resolved(callsNamed(tree, "f").getFirst())));
        assertTrue(parameterType(resolved(callsNamed(tree, "g").getFirst())).isBoxed());
    }

    /**
     * {@code Object} — самый общий параметр: класс-предок, расширение числа и упаковка в обёртку
     * лучше него. Уже упакованный аргумент приводится к {@code Object} без распаковки, и Java
     * выбирает его раньше {@code int} (JLS 15.12.2). Строку принимает только {@code Object}.
     */
    @Test
    void objectParameterIsTheMostGeneral() {
        MeaningTree tree = parse(new JavaTranslator(), """
                class A {}
                class B extends A {}
                class Main {
                    static void accept(A value) {}
                    static void accept(Object value) {}
                    static void widen(long value) {}
                    static void widen(Object value) {}
                    static void box(Integer value) {}
                    static void box(Object value) {}
                    static void unbox(int value) {}
                    static void unbox(Object value) {}
                    static void use(B b, String s) {
                        accept(b);
                        accept(s);
                        int value = 1;
                        widen(value);
                        box(value);
                        Integer boxed = 1;
                        unbox(boxed);
                    }
                }
                """);

        List<Callable> accept = callsNamed(tree, "accept");
        assertEquals("A", parameterTypeName(resolved(accept.get(0))));
        assertInstanceOf(ObjectType.class, parameterType(resolved(accept.get(1))));
        assertInstanceOf(IntType.class, parameterType(resolved(callsNamed(tree, "widen").getFirst())));
        assertTrue(parameterType(resolved(callsNamed(tree, "box").getFirst())).isBoxed(),
                "упаковка в Integer лучше упаковки с приведением к Object");
        assertInstanceOf(ObjectType.class, parameterType(resolved(callsNamed(tree, "unbox").getFirst())),
                "Integer приводится к Object без распаковки");
    }

    private static Type parameterType(FunctionDeclaration declaration) {
        return declaration.getArguments().getFirst().getType();
    }

    /**
     * Переопределённый метод предка — не второй кандидат: у объекта по этой сигнатуре есть
     * только переопределение. Через промежуточный класс без своего метода связь тоже проходит.
     */
    @Test
    void overridingMethodReplacesTheOverriddenOne() {
        MeaningTree tree = parse(new JavaTranslator(), """
                class A { int f() { return 1; } int g() { return 1; } }
                class B extends A { int f() { return 2; } }
                class C extends B { }
                class D extends B { int f() { return 4; } }
                class Main {
                    static void use(B b, C c, D d) {
                        b.f();
                        c.f();
                        d.f();
                        b.g();
                    }
                }
                """);

        List<Callable> f = methodCallsNamed(tree, "f");
        assertEquals("B", ownerName(resolved(f.get(0))));
        assertEquals("B", ownerName(resolved(f.get(1))));
        assertEquals("D", ownerName(resolved(f.get(2))));
        assertEquals("A", ownerName(resolved(methodCallsNamed(tree, "g").getFirst())));
    }

    @Test
    void overridingPythonMethodReplacesTheOverriddenOne() {
        MeaningTree tree = parse(new PythonTranslator(), """
                class A:
                    def f(self):
                        return 1
                class B(A):
                    def f(self):
                        return 2
                def use(b: B):
                    return b.f()
                """);

        assertEquals("B", ownerName(resolved(methodCallsNamed(tree, "f").getFirst())));
    }

    /** В C++ поиск имени останавливается в {@code B}: {@code 1.5} преобразуется в {@code int}. */
    @Test
    void cppMemberHidesSameNamedBaseOverloads() {
        MeaningTree tree = parse(new CppTranslator(), """
                struct A { int f(double x) { return 1; } };
                struct B : A { int f(int x) { return 2; } };
                int main() {
                    B* b = new B();
                    return b->f(1.5);
                }
                """);

        assertEquals("B", ownerName(resolved(methodCallsNamed(tree, "f").getFirst())));
    }

    /** В Java перегрузка предка остаётся кандидатом и выигрывает по типу аргумента. */
    @Test
    void javaKeepsBaseOverloadsVisible() {
        MeaningTree tree = parse(new JavaTranslator(), """
                class A { int f(double x) { return 1; } }
                class B extends A { int f(int x) { return 2; } }
                class Main {
                    static void use(B b) { b.f(1.5); }
                }
                """);

        assertEquals("A", ownerName(resolved(methodCallsNamed(tree, "f").getFirst())));
    }

    /**
     * Python ищет атрибут до первого класса, где он есть: {@code b.f()} находит {@code B.f} и
     * падает на числе аргументов, метод предка не вызывается. Связи быть не должно.
     */
    @Test
    void pythonAttributeLookupStopsAtTheNearestClass() {
        MeaningTree tree = parse(new PythonTranslator(), """
                class A:
                    def f(self):
                        return 1
                class B(A):
                    def f(self, x):
                        return 2
                def use(b: B):
                    return b.f()
                """);

        assertNull(methodCallsNamed(tree, "f").getFirst().getResolvedDeclaration());
    }

    /** В Python {@code __init__} наследуется: и у создания объекта, и у {@code super().__init__}. */
    @Test
    void pythonConstructorIsInherited() {
        MeaningTree tree = parse(new PythonTranslator(), """
                class A:
                    def __init__(self, x):
                        self.x = x
                class B(A):
                    pass
                class C(B):
                    def __init__(self, x):
                        super().__init__(x)
                b = B(1)
                """);

        List<Callable> calls = constructorCalls(tree);
        assertEquals(2, calls.size());
        for (Callable call : calls) {
            assertEquals("A", ownerName(resolved(call)));
        }
    }

    /** В Java конструктор не наследуется: конструктор предка кандидатом не становится. */
    @Test
    void javaConstructorIsNotInherited() {
        MeaningTree tree = parse(new JavaTranslator(), """
                class A { A(int x) {} }
                class B extends A { B() { super(1); } }
                class Main {
                    static void use() { new B(); }
                }
                """);

        Callable creation = constructorCalls(tree).stream()
                .filter(ObjectNewExpression.class::isInstance).findFirst().orElseThrow();
        assertEquals("B", ownerName(resolved(creation)));
    }

    /** {@code this.f()} и {@code self.f()} ищут метод в охватывающем классе. */
    @Test
    void selfReceiverResolvesToEnclosingClassMember() {
        MeaningTree java = parse(new JavaTranslator(), """
                class A {
                    int f() { return 1; }
                    int g() { return this.f(); }
                }
                """);
        assertEquals("A", ownerName(resolved(methodCallsNamed(java, "f").getFirst())));

        MeaningTree cpp = parse(new CppTranslator(), """
                class A {
                public:
                    int f() { return 1; }
                    int g() { return this->f(); }
                };
                """);
        assertEquals("A", ownerName(resolved(methodCallsNamed(cpp, "f").getFirst())));

        MeaningTree python = parse(new PythonTranslator(), """
                class A:
                    def f(self):
                        return 1
                    def g(self):
                        return self.f()
                """);
        assertEquals("A", ownerName(resolved(methodCallsNamed(python, "f").getFirst())));
    }

    /** {@code super.f()} (Java) и {@code super().f()} (Python) вызывают метод предка, а не своё переопределение. */
    @Test
    void superReceiverResolvesToAncestorMember() {
        MeaningTree java = parse(new JavaTranslator(), """
                class A { int f() { return 1; } }
                class B extends A {
                    int f() { return 2; }
                    int g() { return super.f(); }
                }
                """);
        assertEquals("A", ownerName(resolved(methodCallsNamed(java, "f").getFirst())));

        MeaningTree python = parse(new PythonTranslator(), """
                class A:
                    def f(self):
                        return 1
                class B(A):
                    def f(self):
                        return 2
                    def g(self):
                        return super().f()
                """);
        assertEquals("A", ownerName(resolved(methodCallsNamed(python, "f").getFirst())));
    }

    /** Получатель — имя класса: статический метод этого класса. */
    @Test
    void classNameReceiverResolvesToStaticMember() {
        MeaningTree tree = parse(new JavaTranslator(), """
                class A { static int f(int x) { return x; } }
                class Main {
                    static void use() { A.f(1); }
                }
                """);
        assertEquals("A", ownerName(resolved(methodCallsNamed(tree, "f").getFirst())));
    }

    /**
     * C++ {@code A::f()} в методе потомка — метод названного класса, без диспетчеризации. При
     * единственном предке разбор даёт тот же узел, что Java {@code super.f()}; при нескольких
     * вызов остаётся квалифицированным именем.
     */
    @Test
    void cppQualifiedCallResolvesToNamedClassMember() {
        MeaningTree single = parse(new CppTranslator(), """
                struct A { virtual int f() { return 1; } };
                struct B : A {
                    int f() { return 2; }
                    int g() { return A::f(); }
                };
                """);
        Callable superCall = methodCallsNamed(single, "f").getFirst();
        assertInstanceOf(SuperClassReference.class, ((MethodCall) superCall).getObject());
        assertEquals("A", ownerName(resolved(superCall)));

        MeaningTree multiple = parse(new CppTranslator(), """
                struct A { virtual int f() { return 1; } };
                struct C { int h() { return 3; } };
                struct B : A, C {
                    int f() { return 2; }
                    int g() { return A::f(); }
                };
                """);
        Callable qualified = null;
        for (NodeInfo info : multiple) {
            if (info.node() instanceof FunctionCall candidate && !candidate.hasFunctionName()
                    && !(candidate instanceof MethodCall)) {
                qualified = candidate;
            }
        }
        assertNotNull(qualified);
        assertEquals("A", ownerName(resolved(qualified)));
    }

    /** В Python тело класса из метода не видно: {@code f()} — функция модуля, а не метод {@code A.f}. */
    @Test
    void pythonBareCallInMethodIgnoresClassMembers() {
        MeaningTree tree = parse(new PythonTranslator(), """
                def f():
                    return 0
                class A:
                    def f(self):
                        return 1
                    def g(self):
                        return f()
                """);
        Callable call = callsNamed(tree, "f").stream()
                .filter(candidate -> !(candidate instanceof MethodCall)).findFirst().orElseThrow();
        assertFalse(resolved(call) instanceof MethodDeclaration, "вызвана функция модуля");
    }

    /** В C++ метод класса скрывает одноимённую свободную функцию при вызове без получателя. */
    @Test
    void cppClassMemberHidesFreeFunction() {
        MeaningTree tree = parse(new CppTranslator(), """
                int f(int x) { return x; }
                class A {
                public:
                    int f(double x) { return 1; }
                    int g() { return f(1); }
                };
                """);
        Callable call = callsNamed(tree, "f").getFirst();
        assertEquals("A", ownerName(resolved(call)));
    }

    private static List<Callable> constructorCalls(MeaningTree tree) {
        List<Callable> calls = new ArrayList<>();
        for (NodeInfo info : tree) {
            if (info.node() instanceof ObjectNewExpression || info.node() instanceof ConstructorCall) {
                calls.add((Callable) info.node());
            }
        }
        return calls;
    }

    @Test
    void pythonC3RespectsParentOrderAndTransitivePrecedence() {
        String program = """
                class A:
                    def f(self):
                        return 1
                class B(A):
                    def f(self):
                        return super().f()
                class C(A):
                    def f(self):
                        return 3
                class D(B, C):
                    pass
                r = D().f()
                """;
        MeaningTree tree = parse(new PythonTranslator(), program);
        List<Callable> calls = methodCallsNamed(tree, "f");
        assertEquals(CallResolution.Unresolved.RECEIVER_DEPENDENT, calls.getFirst().getResolution());
        assertNull(calls.getFirst().getResolvedDeclaration());
        assertEquals("B", ownerName(resolved(calls.getLast())));
        MeaningTree reversed = parse(new PythonTranslator(), program.replace("D(B, C)", "D(C, B)"));
        assertEquals("C", ownerName(resolved(methodCallsNamed(reversed, "f").getLast())));
        assertEquals("A", ownerName(resolved(methodCallsNamed(reversed, "f").getFirst())));
    }

    @Test
    void pythonC3LooksPastFirstParentAndInheritsConstructorInMroOrder() {
        MeaningTree tree = parse(new PythonTranslator(), """
                class A:
                    def f(self):
                        return 1
                    def __init__(self):
                        pass
                class B(A):
                    pass
                class C(A):
                    def f(self):
                        return 2
                    def __init__(self):
                        pass
                class D(B, C):
                    pass
                d = D()
                r = d.f()
                """);
        assertEquals("C", ownerName(resolved(constructorCalls(tree).getLast())));
        assertEquals("C", ownerName(resolved(methodCallsNamed(tree, "f").getLast())));
    }

    @Test
    void pythonC3RejectsInconsistentOrder() {
        MeaningTree tree = parse(new PythonTranslator(), """
                class A:
                    def f(self):
                        return 1
                class B:
                    def f(self):
                        return 2
                class X(A, B):
                    pass
                class Y(B, A):
                    pass
                class Z(X, Y):
                    pass
                r = Z().f()
                """);
        Callable call = methodCallsNamed(tree, "f").getLast();
        assertNull(call.getResolvedDeclaration());
        assertEquals(CallResolution.Unresolved.UNKNOWN, call.getResolution());
        MeaningTree cycle = parse(new PythonTranslator(), """
                class A(B):
                    def f(self):
                        return 1
                class B(A):
                    pass
                r = A().f()
                """);
        Callable cyclicCall = methodCallsNamed(cycle, "f").getLast();
        assertNull(cyclicCall.getResolvedDeclaration());
        assertEquals(CallResolution.Unresolved.UNKNOWN, cyclicCall.getResolution());
    }

    @Test
    void pythonUnrelatedParentsChooseFirstAndPublicLookupMatchesCall() {
        PythonTranslator translator = new PythonTranslator();
        MeaningTree tree = parse(translator, """
                class B:
                    def f(self):
                        return 1
                class C:
                    def f(self):
                        return 2
                class D(B, C):
                    pass
                r = D().f()
                """);
        FunctionDeclaration selected = resolved(methodCallsNamed(tree, "f").getLast());
        assertEquals("B", ownerName(selected));
        var behavior = translator.getLanguageBehavior();
        var scope = translator.getParseScopeTable();
        var resolver = new OverloadCallResolver(tree, scope,
                new org.vstu.meaningtree.utils.analysis.types.conversion.TypeConversionAnalyzer(
                        behavior.typeConversionSemantics(), behavior.overloadSemantics()), behavior.overloadSemantics());
        var type = (UserType) scope.findType(new org.vstu.meaningtree.nodes.expressions.identifiers.SimpleIdentifier("D")).orElseThrow();
        var found = resolver.findMethods(type, new org.vstu.meaningtree.nodes.expressions.identifiers.SimpleIdentifier("f"));
        assertEquals(List.of(selected), found.methods());
    }

    @Test
    void javaInheritedClassMethodTakesPrecedenceOverDefault() {
        MeaningTree tree = parse(new JavaTranslator(), """
                interface I { default int f() { return 1; } default int f(int a) { return a; } }
                class A { public int f() { return 2; } }
                class B extends A implements I {}
                class Main { int use(B b) { return b.f() + b.f(3); } }
                """);
        List<Callable> calls = methodCallsNamed(tree, "f");
        assertEquals("A", ownerName(resolved(calls.getFirst())));
        assertEquals("I", ownerName(resolved(calls.getLast())));
    }

    @Test
    void javaMostSpecificDefaultIsIndependentOfParentOrder() {
        String program = """
                interface I { default int f() { return 1; } }
                interface J extends I { default int f() { return 2; } }
                class A implements I, J {}
                class Main { int use(A a) { return a.f(); } }
                """;
        for (String code : List.of(program, program.replace("I, J", "J, I"))) {
            MeaningTree tree = parse(new JavaTranslator(), code);
            assertEquals("J", ownerName(resolved(methodCallsNamed(tree, "f").getFirst())));
        }
    }

    @Test
    void javaUnrelatedDefaultsAreAmbiguous() {
        MeaningTree tree = parse(new JavaTranslator(), """
                interface I { default int f() { return 1; } }
                interface J { default int f() { return 2; } }
                class A implements I, J {}
                class Main { int use(A a) { return a.f(); } }
                """);
        Callable call = methodCallsNamed(tree, "f").getFirst();
        assertNull(call.getResolvedDeclaration());
        assertEquals(CallResolution.Unresolved.AMBIGUOUS, call.getResolution());
    }

    @Test
    void javaQualifiedSuperSelectsNamedInterface() {
        JavaTranslator translator = new JavaTranslator();
        MeaningTree tree = parse(translator, """
                interface I { default int f() { return 1; } }
                interface J { default int f() { return 2; } }
                class A implements I, J { public int f() { return I.super.f(); } }
                """);
        MethodCall call = (MethodCall) methodCallsNamed(tree, "f").getFirst();
        assertInstanceOf(SuperClassReference.class, call.getObject());
        assertEquals("I", call.getQualifier().toString());
        assertEquals("I", ownerName(resolved(call)));
        assertTrue(translator.getCode(tree).contains("I.super.f()"));
        assertNotNull(new org.vstu.meaningtree.languages.SourceMapGenerator(translator).process(tree)
                .bytePositions().get(call.getQualifier().getId()));
        assertTrue(translator.getCodeAsTokens(new MeaningTree(call), false, true, true).stream()
                .anyMatch(token -> token.value.equals(".super.f(")));
    }

    @Test
    void javaQualifiedSuperRejectsRedundantInterfaceAndAbstractTarget() {
        MeaningTree tree = parse(new JavaTranslator(), """
                interface I { int f(int x); default int f(double x) { return 1; } }
                interface J extends I {}
                class A implements I { public int f(int x) { return 2; } int g() { return I.super.f(1); } }
                class B implements I, J { public int f(int x) { return 3; } int g() { return I.super.f(1.5); } }
                """);
        for (Callable call : methodCallsNamed(tree, "f")) {
            assertNull(call.getResolvedDeclaration());
            assertEquals(CallResolution.Unresolved.UNKNOWN, call.getResolution());
        }
    }

    @Test
    void cppQualifiedCallsPreserveReceiverAccessAndSelectNamedBase() {
        CppTranslator translator = new CppTranslator();
        MeaningTree tree = parse(translator, """
                struct B { int f() { return 1; } };
                struct C { int f() { return 2; } };
                struct D : B, C {};
                D *p = new D(); D d;
                int r = p->C::f(); int s = d.B::f();
                """);
        List<Callable> calls = methodCallsNamed(tree, "f");
        MethodCall pointer = (MethodCall) calls.getFirst();
        MethodCall value = (MethodCall) calls.getLast();
        assertInstanceOf(org.vstu.meaningtree.nodes.expressions.pointers.PointerMethodCall.class, pointer);
        assertEquals("C", pointer.getQualifier().toString());
        assertEquals("C", ownerName(resolved(pointer)));
        assertEquals("B", value.getQualifier().toString());
        assertEquals("B", ownerName(resolved(value)));
        String rendered = translator.getCode(tree);
        assertTrue(rendered.contains("p->C::f()"));
        assertTrue(rendered.contains("d.B::f()"));
        var sourceMap = new org.vstu.meaningtree.languages.SourceMapGenerator(translator).process(tree);
        assertNotNull(sourceMap.bytePositions().get(pointer.getQualifier().getId()));
        assertNotNull(sourceMap.bytePositions().get(value.getQualifier().getId()));
        assertTrue(translator.getCodeAsTokens(new MeaningTree(pointer), false, true, true).stream()
                .anyMatch(token -> token.value.equals("->C::f(")));
    }

    @Test
    void cppDiamondDistinguishesVirtualAndNonvirtualSubobjects() {
        String program = """
                struct A { int f() { return 1; } static int s() { return 2; } };
                struct B : A {};
                struct C : A {};
                struct D : B, C {};
                D *d = new D(); int r = d->f(); int t = d->s();
                """;
        for (String code : List.of(program, program.replace("B : A", "B : virtual A"))) {
            MeaningTree tree = parse(new CppTranslator(), code);
            Callable call = methodCallsNamed(tree, "f").getFirst();
            assertNull(call.getResolvedDeclaration());
            assertEquals(CallResolution.Unresolved.AMBIGUOUS, call.getResolution());
            assertEquals("A", ownerName(resolved(methodCallsNamed(tree, "s").getFirst())));
        }
        MeaningTree shared = parse(new CppTranslator(), program.replace(": A", ": virtual A"));
        assertEquals("A", ownerName(resolved(methodCallsNamed(shared, "f").getFirst())));
    }

    @Test
    void cppLookupHidesNamesWithinEachBranchAndHonorsDominance() {
        String program = """
                struct A { int f(int x) { return x; } };
                struct B : virtual A { int f(double x) { return 2; } };
                struct C : virtual A {};
                struct D : B, C {};
                D *d = new D(); int r = d->f(1);
                """;
        MeaningTree shared = parse(new CppTranslator(), program);
        assertEquals("B", ownerName(resolved(methodCallsNamed(shared, "f").getFirst())));
        MeaningTree split = parse(new CppTranslator(), program.replace("virtual A", "A"));
        Callable conflict = methodCallsNamed(split, "f").getFirst();
        assertEquals(CallResolution.Unresolved.AMBIGUOUS, conflict.getResolution());
        assertNull(conflict.getResolvedDeclaration());
    }

    @Test
    void cppQualifiedCallCannotSelectUnrelatedClassOrRepeatedNonvirtualBase() {
        MeaningTree tree = parse(new CppTranslator(), """
                struct A { int f() { return 1; } };
                struct B : A {};
                struct C : A {};
                struct D : B, C {};
                struct E { int f() { return 2; } };
                D *d = new D(); int r = d->A::f(); int s = d->B::f(); int t = d->E::f();
                """);
        List<Callable> calls = methodCallsNamed(tree, "f");
        assertEquals(CallResolution.Unresolved.AMBIGUOUS, calls.get(0).getResolution());
        assertEquals("A", ownerName(resolved(calls.get(1))));
        assertNull(calls.get(2).getResolvedDeclaration());
        assertEquals(CallResolution.Unresolved.UNKNOWN, calls.get(2).getResolution());
    }

    @Test
    void cppRepeatedBaseAllowsOnlyStaticOverloadAfterSelection() {
        MeaningTree tree = parse(new CppTranslator(), """
                struct A { static int f(int x) { return 1; } int f(double x) { return 2; } };
                struct B : A {}; struct C : A {}; struct D : B, C {};
                D *d = new D(); int r = d->f(1); int s = d->f(1.5);
                """);
        List<Callable> calls = methodCallsNamed(tree, "f");
        assertEquals("A", ownerName(resolved(calls.getFirst())));
        assertEquals(CallResolution.Unresolved.AMBIGUOUS, calls.getLast().getResolution());
    }

    @Test
    void cppInitializerTypes() {
        CppTranslator translator = new CppTranslator();
        MeaningTree tree = parse(translator, """
                struct B { int f() { return 2; } };
                struct factory {};
                int factory() { return 1; }
                void run() {
                    B b;
                    B c{};
                    B d = B();
                    double i = b.f();
                    auto k = b.f();
                    B arr[2]{};
                    int j = factory();
                }
                """);
        var variables = new HashMap<String, VariableDeclaration>();
        for (NodeInfo info : tree) {
            if (info.node() instanceof VariableDeclaration declaration) {
                variables.put(declaration.getFirstDeclarator().getIdentifier().toString(), declaration);
            }
        }
        assertFalse(variables.get("b").getFirstDeclarator().hasInitialization());
        for (String name : List.of("c", "d")) {
            var variable = variables.get(name).getFirstDeclarator();
            assertTrue(assertInstanceOf(ObjectNewExpression.class, variable.getRValue()).isStackAllocated());
            assertEquals("B", assertInstanceOf(UserType.class, variable.getRealType()).getName().toString());
        }
        assertInstanceOf(FloatType.class, variables.get("i").getType());
        assertInstanceOf(IntType.class, variables.get("i").getFirstDeclarator().getRealType());
        assertInstanceOf(UnknownType.class, variables.get("k").getType());
        assertInstanceOf(IntType.class, variables.get("k").getFirstDeclarator().getRealType());
        assertInstanceOf(ArrayLiteral.class, variables.get("arr").getFirstDeclarator().getRValue());
        assertInstanceOf(FunctionCall.class, variables.get("j").getFirstDeclarator().getRValue());
        String rendered = translator.getCode(tree);
        assertTrue(rendered.contains("c{}"));
        assertTrue(rendered.contains("d = B()") || rendered.contains("d{}"));
        assertFalse(rendered.contains("new B"));
    }

    private static String ownerName(FunctionDeclaration declaration) {
        return ((MethodDeclaration) declaration).getOwner().getName().toString();
    }

    private static List<Callable> methodCallsNamed(MeaningTree tree, String name) {
        return callsNamed(tree, name).stream().filter(MethodCall.class::isInstance).toList();
    }

    @Test
    void clearedOnClone() {
        MeaningTree tree = parse(new JavaTranslator(), """
                public class Ov {
                    static int f(int a) { return a; }
                    static void use() { f(1); }
                }
                """);

        Callable call = callsNamed(tree, "f").getFirst();
        assertNotNull(call.getResolvedDeclaration());
        assertNull(((FunctionCall) call).clone().getResolvedDeclaration(),
                "клон — ещё не разобранный вызов");
    }

    private static MeaningTree parse(LanguageTranslator translator, String code) {
        return translator.getMeaningTree(code);
    }

    private static List<Callable> callsNamed(MeaningTree tree, String name) {
        List<Callable> calls = new ArrayList<>();
        for (NodeInfo info : tree) {
            if (info.node() instanceof FunctionCall call
                    && call.hasFunctionName()
                    && call.getFunctionName().toString().equals(name)) {
                calls.add(call);
            }
        }
        return calls;
    }

    private static FunctionDeclaration resolved(Callable call) {
        FunctionDeclaration declaration = call.getResolvedDeclaration();
        assertNotNull(declaration, () -> "вызов должен был разрешиться: " + call);
        return declaration;
    }
}
