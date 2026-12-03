package org.vstu.meaningtree.analysis;

import com.google.gson.JsonObject;
import org.junit.jupiter.api.Test;
import org.vstu.meaningtree.MeaningTree;
import org.vstu.meaningtree.languages.CppTranslator;
import org.vstu.meaningtree.languages.JavaTranslator;
import org.vstu.meaningtree.languages.PythonTranslator;
import org.vstu.meaningtree.nodes.declarations.VariableDeclaration;
import org.vstu.meaningtree.nodes.declarations.components.VariableDeclarator;
import org.vstu.meaningtree.serializers.json.JsonDeserializer;
import org.vstu.meaningtree.serializers.json.JsonSerializer;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Признак «переменная не переприсваивается после объявления», который анализ ставит каждой
 * локальной переменной и выгружает в JSON.
 */
class EffectivelyConstantVariableTests {
    private static final Map<String, Object> CONFIG = Map.of("translationUnitMode", "full", "skipErrors", false);

    @Test
    void javaVariablesAreMarkedByWhetherTheyAreRebound() {
        MeaningTree tree = new JavaTranslator(CONFIG).getMeaningTree("""
                class A {}
                class B extends A {}
                class Main {
                    int field = 1;
                    void test(int n) {
                        A kept = new B();
                        A changed = new B();
                        changed = new A();
                        int counter = 0;
                        counter++;
                        final int limit = n;
                        int a = 1, b = 2;
                        b += a;
                    }
                }
                """);

        Map<String, Optional<Boolean>> marks = marks(tree);
        assertEquals(Optional.of(true), marks.get("kept"));
        assertEquals(Optional.of(false), marks.get("changed"));
        assertEquals(Optional.of(false), marks.get("counter"));
        assertEquals(Optional.of(true), marks.get("limit"));
        assertEquals(Optional.of(true), marks.get("a"), "переменные одного объявления отмечаются порознь");
        assertEquals(Optional.of(false), marks.get("b"));
        assertEquals(Optional.empty(), marks.get("field"), "поля не отмечаются");
    }

    /** В C++ переменную меняют и через адрес, и через неконстантную ссылку. */
    @Test
    void cppAliasesAndReferenceArgumentsCountAsChanges() {
        MeaningTree tree = new CppTranslator(CONFIG).getMeaningTree("""
                void increment(int& value) { value++; }
                void read(const int& value) {}
                int main() {
                    int addressed = 1;
                    int* pointer = &addressed;
                    int passed = 2;
                    increment(passed);
                    int readOnly = 3;
                    read(readOnly);
                    return 0;
                }
                """);

        Map<String, Optional<Boolean>> marks = marks(tree);
        assertEquals(Optional.of(false), marks.get("addressed"));
        assertEquals(Optional.of(true), marks.get("pointer"));
        assertEquals(Optional.of(false), marks.get("passed"));
        assertEquals(Optional.of(true), marks.get("readOnly"));
    }

    @Test
    void pythonReassignmentCountsAsChange() {
        MeaningTree tree = new PythonTranslator(CONFIG).getMeaningTree("""
                def f():
                    kept: int = 1
                    changed: int = 1
                    changed = 2
                """);

        Map<String, Optional<Boolean>> marks = marks(tree);
        assertEquals(Optional.of(true), marks.get("kept"));
        assertEquals(Optional.of(false), marks.get("changed"));
    }

    @Test
    void markSurvivesJsonRoundTrip() {
        MeaningTree tree = new JavaTranslator(CONFIG).getMeaningTree("""
                class Main {
                    void test() {
                        int kept = 1;
                        int changed = 1;
                        changed = 2;
                    }
                }
                """);

        for (VariableDeclaration declaration : declarations(tree)) {
            JsonObject json = new JsonSerializer().serialize(declaration);
            VariableDeclarator original = declaration.getDeclarators()[0];
            assertEquals(original.getEffectivelyConstant().orElseThrow(),
                    json.getAsJsonArray("declarators").get(0).getAsJsonObject()
                            .get("is_effectively_constant").getAsBoolean());

            VariableDeclaration restored = (VariableDeclaration) new JsonDeserializer().deserialize(json);
            assertEquals(original.getEffectivelyConstant(),
                    restored.getDeclarators()[0].getEffectivelyConstant());
        }
    }

    /** Признак без анализа не выдумывается: в JSON его нет, при чтении — пусто. */
    @Test
    void unanalyzedDeclaratorHasNoMark() {
        VariableDeclarator declarator = new VariableDeclarator(
                new org.vstu.meaningtree.nodes.expressions.identifiers.SimpleIdentifier("x"));
        VariableDeclaration declaration = new VariableDeclaration(
                new org.vstu.meaningtree.nodes.types.builtin.IntType(), declarator);

        JsonObject json = new JsonSerializer().serialize(declaration);
        assertFalse(json.getAsJsonArray("declarators").get(0).getAsJsonObject().has("is_effectively_constant"));
        VariableDeclaration restored = (VariableDeclaration) new JsonDeserializer().deserialize(json);
        assertEquals(Optional.empty(), restored.getDeclarators()[0].getEffectivelyConstant());
    }

    private static Map<String, Optional<Boolean>> marks(MeaningTree tree) {
        Map<String, Optional<Boolean>> marks = new LinkedHashMap<>();
        for (VariableDeclaration declaration : declarations(tree)) {
            for (VariableDeclarator declarator : declaration.getDeclarators()) {
                marks.put(declarator.getIdentifier().getName(), declarator.getEffectivelyConstant());
            }
        }
        return marks;
    }

    private static java.util.List<VariableDeclaration> declarations(MeaningTree tree) {
        java.util.List<VariableDeclaration> declarations = new java.util.ArrayList<>();
        for (var info : tree) {
            if (info.node() instanceof VariableDeclaration declaration) {
                declarations.add(declaration);
            }
        }
        return declarations;
    }
}
