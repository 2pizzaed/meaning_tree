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
import org.vstu.meaningtree.nodes.enums.DeclarationModifier;
import org.vstu.meaningtree.serializers.json.JsonDeserializer;
import org.vstu.meaningtree.serializers.json.JsonSerializer;

import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Явное переопределение ({@code @Override} в Java, {@code override} в C++) — один модификатор
 * {@link DeclarationModifier#OVERRIDE}, а виртуальность метода вычисляется по модификаторам и
 * связи с переопределённым методом.
 */
class OverrideDeclarationTests {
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
