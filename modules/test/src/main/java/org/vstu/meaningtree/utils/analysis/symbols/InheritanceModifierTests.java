package org.vstu.meaningtree.utils.analysis.symbols;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import org.junit.jupiter.api.Test;
import org.vstu.meaningtree.MeaningTree;
import org.vstu.meaningtree.languages.CppTranslator;
import org.vstu.meaningtree.languages.JavaTranslator;
import org.vstu.meaningtree.languages.LanguageTranslator;
import org.vstu.meaningtree.languages.PythonTranslator;
import org.vstu.meaningtree.nodes.declarations.MethodDeclaration;
import org.vstu.meaningtree.nodes.declarations.ObjectDestructorDeclaration;
import org.vstu.meaningtree.nodes.enums.DeclarationModifier;
import org.vstu.meaningtree.serializers.json.JsonDeserializer;
import org.vstu.meaningtree.serializers.json.JsonSerializer;

import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Модификаторы наследования одинаковы для языков: {@code @Override} в Java и {@code override} в
 * C++ — {@link DeclarationModifier#OVERRIDE}, {@code final} метода и класса —
 * {@link DeclarationModifier#FINAL}. Виртуальность метода вычисляется по модификаторам и связи с
 * переопределённым методом.
 */
class InheritanceModifierTests {
    private static final Map<String, Object> CONFIG = Map.of("translationUnitMode", "full", "skipErrors", false);

    private static final String JAVA = """
            class A {
                public int f(int x) { return x; }
                private int hidden() { return 1; }
            }
            class B extends A {
                @Override
                public int f(int x) { return x + 1; }
                private int hidden() { return 2; }
            }
            """;

    private static final String CPP = """
            class A {
            public:
                virtual int f(int x) { return x; }
                int g() { return 1; }
            };
            class B : public A {
            public:
                int f(int x) override { return x + 1; }
                int g() { return 2; }
            };
            class C : public B {
            public:
                int f(int x) { return 0; }
            };
            """;

    @Test
    void javaOverrideAnnotationBecomesModifier() {
        MethodDeclaration override = methods(new JavaTranslator(CONFIG).getMeaningTree(JAVA)).get("B.f");

        assertTrue(override.getModifiers().contains(DeclarationModifier.OVERRIDE));
        assertTrue(override.getAnnotations().isEmpty(), "@Override хранится модификатором, а не аннотацией");
    }

    /** Закрытый метод Java не виртуален и ничего не переопределяет. */
    @Test
    void javaPrivateMethodIsNeitherVirtualNorOverriding() {
        Map<String, MethodDeclaration> methods = methods(new JavaTranslator(CONFIG).getMeaningTree(JAVA));

        assertFalse(methods.get("B.hidden").isVirtual());
        assertFalse(methods.get("B.hidden").isOverride());
        assertTrue(methods.get("B.f").isOverride());
        assertTrue(methods.get("A.f").isVirtual());
    }

    /**
     * {@code override} разбирается, а виртуальность наследуется: {@code C::f} без {@code virtual}
     * виртуален, потому что переопределяет виртуальный метод. {@code B::g} лишь скрывает
     * невиртуальный {@code A::g}.
     */
    @Test
    void cppVirtualityFollowsTheOverriddenMethod() {
        Map<String, MethodDeclaration> methods = methods(new CppTranslator(CONFIG).getMeaningTree(CPP));

        assertTrue(methods.get("B.f").getModifiers().contains(DeclarationModifier.OVERRIDE));
        assertFalse(methods.get("B.f").getModifiers().contains(DeclarationModifier.VIRTUAL),
                "модификаторы — то, что написано в коде");
        assertTrue(methods.get("B.f").isVirtual());
        assertTrue(methods.get("C.f").isVirtual());
        assertFalse(methods.get("B.g").isVirtual());
        assertTrue(methods.get("B.g").isOverride(), "сокрытие связано с методом базы, но не виртуально");
    }

    /**
     * Деструктор потомка переопределяет деструктор ближайшего предка, у которого он есть, и
     * виртуален, если тот виртуален: {@code ~C()} — через {@code B} без своего деструктора.
     * Невиртуальный деструктор базы связь даёт, а виртуальности — нет.
     */
    @Test
    void cppDestructorVirtualityFollowsTheBase() {
        MeaningTree tree = new CppTranslator(CONFIG).getMeaningTree("""
                class A { public: virtual ~A() {} };
                class B : public A { };
                class C : public B { public: ~C() {} };
                class D { public: ~D() {} };
                class E : public D { public: ~E() {} };
                """);

        MethodDeclaration c = destructorOf(tree, "C");
        assertTrue(c.isVirtual());
        assertSame(destructorOf(tree, "A"), c.getOverriddenFromSingle());
        MethodDeclaration e = destructorOf(tree, "E");
        assertFalse(e.isVirtual());
        assertSame(destructorOf(tree, "D"), e.getOverriddenFromSingle());
        assertFalse(destructorOf(tree, "A").isOverride());
    }

    private static MethodDeclaration destructorOf(MeaningTree tree, String owner) {
        for (var info : tree) {
            if (info.node() instanceof ObjectDestructorDeclaration destructor
                    && destructor.getOwner().getName().toString().equals(owner)) {
                return destructor;
            }
        }
        throw new AssertionError("нет деструктора " + owner);
    }

    @Test
    void pythonMethodsAreVirtual() {
        Map<String, MethodDeclaration> methods = methods(new PythonTranslator(CONFIG).getMeaningTree("""
                class A:
                    def __init__(self):
                        pass
                    def f(self):
                        return 1
                    @staticmethod
                    def make():
                        return A()
                """));

        assertTrue(methods.get("A.f").isVirtual());
        assertFalse(methods.get("A.make").isVirtual());
        assertFalse(methods.get("A.__init__").getModifiers().contains(DeclarationModifier.VIRTUAL));
    }

    @Test
    void overrideIsPrintedInTheSyntaxOfEachLanguage() {
        String cppFromJava = new CppTranslator(CONFIG).getCode(new JavaTranslator(CONFIG).getMeaningTree(JAVA));
        assertTrue(cppFromJava.contains("int f(int x) override"), cppFromJava);

        String javaFromCpp = new JavaTranslator(CONFIG).getCode(new CppTranslator(CONFIG).getMeaningTree(CPP));
        assertTrue(javaFromCpp.matches("(?s).*\\n( *)@Override\\n\\1public int f\\(int x\\).*"),
                "аннотация и сигнатура на одном отступе:\n" + javaFromCpp);

        assertRoundTripKeeps(new CppTranslator(CONFIG), CPP, "override");
        assertRoundTripKeeps(new JavaTranslator(CONFIG), JAVA, "@Override");
    }

    @Test
    void jsonCarriesTheModifierAndVirtuality() {
        Map<String, MethodDeclaration> methods = methods(new CppTranslator(CONFIG).getMeaningTree(CPP));

        JsonObject override = new JsonSerializer().serialize(methods.get("B.f"));
        assertTrue(contains(override.getAsJsonArray("modifiers"), "override"));
        assertTrue(override.get("is_virtual").getAsBoolean());
        assertFalse(new JsonSerializer().serialize(methods.get("B.g")).get("is_virtual").getAsBoolean());

        MethodDeclaration restored = (MethodDeclaration) new JsonDeserializer().deserialize(override);
        assertEquals(methods.get("B.f").getModifiers(), restored.getModifiers());
        assertTrue(restored.isVirtual());
    }

    /** {@code final} в C++ допустим только у виртуального метода; закрытый метод Java его теряет. */
    @Test
    void finalIsOneModifierForMethodsAndClasses() {
        String java = """
                final class B extends A {
                    public final int f(int x) { return x; }
                    private final int g() { return 1; }
                    static final int h() { return 2; }
                }
                """;
        MeaningTree tree = new JavaTranslator(CONFIG).getMeaningTree(java);
        Map<String, MethodDeclaration> methods = methods(tree);

        assertTrue(methods.get("B.f").getModifiers().contains(DeclarationModifier.FINAL));
        assertTrue(methods.get("B.f").isVirtual());
        assertFalse(methods.get("B.g").isVirtual(), "закрытый final не виртуален");
        assertFalse(methods.get("B.h").isVirtual(), "статический final не виртуален");

        String cpp = new CppTranslator(CONFIG).getCode(tree);
        assertTrue(cpp.contains("class B final : public A"), cpp);
        assertTrue(cpp.contains("int f(int x) final"), cpp);
        assertFalse(cpp.contains("int g() final"), cpp);

        Map<String, MethodDeclaration> fromCpp = methods(new CppTranslator(CONFIG).getMeaningTree("""
                class B final : public A {
                public:
                    int f(int x) final { return x; }
                };
                """));
        assertTrue(fromCpp.get("B.f").getModifiers().contains(DeclarationModifier.FINAL));
        assertTrue(fromCpp.get("B.f").isVirtual(), "final в C++ бывает только у виртуального метода");
    }

    @Test
    void jsonWritesFinalAndStillReadsTheFormerConst() {
        MethodDeclaration method = methods(new JavaTranslator(CONFIG).getMeaningTree("""
                class B {
                    public final int f(int x) { return x; }
                }
                """)).get("B.f");

        JsonObject json = new JsonSerializer().serialize(method);
        assertTrue(contains(json.getAsJsonArray("modifiers"), "final"));
        assertFalse(contains(json.getAsJsonArray("modifiers"), "const"));

        JsonArray legacy = new JsonArray();
        legacy.add("public");
        legacy.add("const");
        json.add("modifiers", legacy);
        MethodDeclaration restored = (MethodDeclaration) new JsonDeserializer().deserialize(json);
        assertTrue(restored.getModifiers().contains(DeclarationModifier.FINAL));
    }

    private static void assertRoundTripKeeps(LanguageTranslator translator, String code, String marker) {
        String printed = translator.getCode(translator.getMeaningTree(code));
        assertTrue(printed.contains(marker), printed);
    }

    private static boolean contains(JsonArray array, String value) {
        for (var element : array) {
            if (element.getAsString().equals(value)) {
                return true;
            }
        }
        return false;
    }

    /** Методы по ключу «Класс.метод». */
    private static Map<String, MethodDeclaration> methods(MeaningTree tree) {
        Map<String, MethodDeclaration> methods = new LinkedHashMap<>();
        for (var info : tree) {
            if (info.node() instanceof MethodDeclaration method) {
                String owner = method.getParentDeclaration() != null
                        ? method.getParentDeclaration().getName().toString()
                        : String.valueOf(method.getOwner().getName());
                methods.put(owner + "." + method.getName(), method);
            }
        }
        return methods;
    }
}
