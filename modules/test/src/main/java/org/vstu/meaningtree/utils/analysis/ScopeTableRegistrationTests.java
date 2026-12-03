package org.vstu.meaningtree.utils.analysis;

import org.junit.jupiter.api.Test;
import org.vstu.meaningtree.MeaningTree;
import org.vstu.meaningtree.languages.CppTranslator;
import org.vstu.meaningtree.languages.JavaTranslator;
import org.vstu.meaningtree.languages.LanguageTranslator;
import org.vstu.meaningtree.languages.PythonTranslator;
import org.vstu.meaningtree.nodes.Type;
import org.vstu.meaningtree.nodes.expressions.identifiers.SimpleIdentifier;
import org.vstu.meaningtree.nodes.types.builtin.IntType;
import org.vstu.meaningtree.nodes.types.user.Class;
import org.vstu.meaningtree.utils.analysis.types.conversion.ConversionSiteKind;
import org.vstu.meaningtree.utils.analysis.types.conversion.TypeConversionCheck;
import org.vstu.meaningtree.utils.scopes.ScopeLookupMode;
import org.vstu.meaningtree.utils.scopes.ScopeTable;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** Что попадает в таблицу областей при разборе и при её перестроении по готовому дереву. */
class ScopeTableRegistrationTests {
    private static final Map<String, Object> CONFIG = Map.of("translationUnitMode", "full", "skipErrors", false);

    /** Параметр — переменная тела функции: его тип виден не только в {@code return}. */
    @Test
    void parameterTypeIsKnownInTheFunctionBody() {
        assertInitializerSourceIsInt(new JavaTranslator(CONFIG), """
                class Main {
                    static void f(int n) { int m = n; }
                }
                """);
        assertInitializerSourceIsInt(new CppTranslator(CONFIG), """
                void f(int n) { int m = n; }
                """);
        assertInitializerSourceIsInt(new PythonTranslator(CONFIG), """
                def f(n: int):
                    m: int = n
                """);
    }

    /** Таблица, перестроенная по дереву, тоже знает параметры: анализ на ней даёт то же. */
    @Test
    void rebuiltTableKnowsParameters() {
        JavaTranslator translator = new JavaTranslator(CONFIG);
        MeaningTree tree = translator.getMeaningTree("""
                class Main {
                    static void f(int n) { int m = n; }
                }
                """);
        ScopeTable rebuilt = ScopeTableBuilder.build(tree, translator.getLanguageBehavior());
        List<TypeConversionCheck> checks = new AnalysisPipeline(tree, rebuilt, translator).run(false)
                .getTypeConversionReport().orElseThrow().checks();

        assertInstanceOf(IntType.class, initializerSource(checks));
    }

    /** Классы верхнего уровня C++ в таблице есть, а с ними и иерархия наследования. */
    @Test
    void cppTopLevelClassesFormTheHierarchy() {
        CppTranslator translator = new CppTranslator(CONFIG);
        translator.getMeaningTree("""
                class A {};
                class B : public A {};
                int main() { return 0; }
                """);
        ScopeTable scope = translator.getLatestScopeTable();
        Class a = new Class(new SimpleIdentifier("A"));
        Class b = new Class(new SimpleIdentifier("B"));

        assertTrue(scope.typeHierarchy().isSubtypeOf(b, a));
        assertTrue(scope.findTypeDeclaration(b, ScopeLookupMode.GLOBAL).isPresent());
    }

    private static void assertInitializerSourceIsInt(LanguageTranslator translator, String code) {
        translator.getMeaningTree(code);
        assertInstanceOf(IntType.class,
                initializerSource(translator.getLatestTypeConversionReport().orElseThrow().checks()),
                translator.getClass().getSimpleName());
    }

    private static Type initializerSource(List<TypeConversionCheck> checks) {
        return checks.stream()
                .filter(check -> check.siteKind() == ConversionSiteKind.INITIALIZER)
                .findFirst()
                .orElseThrow()
                .sourceType();
    }
}
