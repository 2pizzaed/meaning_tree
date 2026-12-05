package org.vstu.meaningtree.languages;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.vstu.meaningtree.MeaningTree;
import org.vstu.meaningtree.iterators.utils.NodeInfo;
import org.vstu.meaningtree.nodes.declarations.ObjectConstructorDeclaration;
import org.vstu.meaningtree.nodes.declarations.components.VariableDeclarator;
import org.vstu.meaningtree.nodes.expressions.other.CastTypeExpression;
import org.vstu.meaningtree.nodes.expressions.calls.FunctionCall;
import org.vstu.meaningtree.nodes.expressions.calls.MethodCall;
import org.vstu.meaningtree.nodes.expressions.newexpr.ObjectNewExpression;
import org.vstu.meaningtree.nodes.types.user.Class;
import org.vstu.meaningtree.nodes.types.user.Structure;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Вызов класса по простому имени ({@code B(1)}) в Python — создание объекта
 * ({@link ObjectNewExpression}), а не вызов функции.
 * <p>
 * Перевод в Java проверяет случай {@code ClassCallCreatesObject} в {@code python.test}; здесь —
 * узлы дерева, связь с конструктором и случаи, когда имя класса означает что-то другое и вызов
 * обязан остаться {@link FunctionCall}.
 */
class PythonClassCallTests {
    private static final Map<String, Object> SIMPLE = Map.of(
            "translationUnitMode", "simple",
            "skipErrors", false
    );

    @Test
    void recognizesClassCallRegardlessOfDeclarationOrder() {
        MeaningTree tree = pythonTree("""
                def origin():
                    return Point(0)
                class Point:
                    def __init__(self, x):
                        self.x = x
                    def moved(self, dx):
                        return Point(self.x + dx)
                p = Point(1)
                """);

        List<ObjectNewExpression> creations = nodes(tree, ObjectNewExpression.class);
        assertEquals(3, creations.size());
        for (ObjectNewExpression creation : creations) {
            assertInstanceOf(Class.class, creation.getType());
            assertEquals("Point", ((Class) creation.getType()).getName().getName());
        }
        assertTrue(functionCallNames(tree).isEmpty(), functionCallNames(tree).toString());
    }

    @Test
    void creationGivesVariableTypeAndResolvesConstructor() {
        MeaningTree tree = pythonTree("""
                class B:
                    def __init__(self, x):
                        self.x = x
                b = B(1)
                """);

        ObjectNewExpression creation = nodes(tree, ObjectNewExpression.class).getFirst();
        assertInstanceOf(ObjectConstructorDeclaration.class, creation.getResolvedDeclaration());

        VariableDeclarator declarator = nodes(tree, VariableDeclarator.class).stream()
                .filter(d -> d.getIdentifier().getName().equals("b"))
                .findFirst().orElseThrow();
        assertInstanceOf(Class.class, declarator.getRealType());
        assertEquals("B", ((Class) declarator.getRealType()).getName().getName());
    }

    @Test
    void dataclassCreatesStructure() {
        MeaningTree tree = pythonTree("""
                from dataclasses import dataclass
                @dataclass(frozen=True)
                class P:
                    x: int
                p = P(1)
                """);

        assertInstanceOf(Structure.class, nodes(tree, ObjectNewExpression.class).getFirst().getType());
    }

    @Test
    void enumCallIsNotObjectCreation() {
        MeaningTree tree = pythonTree("""
                from enum import Enum
                class Color(Enum):
                    RED = 1
                c = Color(1)
                """);

        assertTrue(nodes(tree, ObjectNewExpression.class).isEmpty());
    }

    /** Имя связано не только объявлением класса: какая привязка видна в вызове, разбор не знает. */
    @ParameterizedTest
    @ValueSource(strings = {
            "def B():\n    return 1\nx = B()",
            "B = make()\nx = B()",
            "from m import other as B\nx = B()",
            "import B\nx = B()",
            "def f(B):\n    return B()",
            "for B in items:\n    x = B()",
            "with ctx() as B:\n    x = B()",
            "class B:\n    pass\nx = B()",
    })
    void otherBindingOfClassNameKeepsFunctionCall(String rebinding) {
        MeaningTree tree = pythonTree("class B:\n    pass\n" + rebinding + "\n");

        assertTrue(nodes(tree, ObjectNewExpression.class).isEmpty());
        assertTrue(functionCallNames(tree).contains("B"), functionCallNames(tree).toString());
    }

    @Test
    void classNestedInClassIsNotVisibleByBareName() {
        MeaningTree tree = pythonTree("""
                class Outer:
                    class Inner:
                        pass
                    def make(self):
                        return Inner()
                """);

        assertTrue(nodes(tree, ObjectNewExpression.class).isEmpty());
    }

    @Test
    void classUsedAsDecoratorStaysDecorator() {
        MeaningTree tree = assertDoesNotThrow(() -> pythonTree("""
                class Tag:
                    def __init__(self, name):
                        self.name = name
                @Tag("x")
                def f():
                    pass
                """));

        assertTrue(nodes(tree, ObjectNewExpression.class).isEmpty());
    }

    @Test
    void builtinTypeCallStaysCast() {
        MeaningTree tree = pythonTree("""
                class B:
                    pass
                n = int("1")
                """);

        assertTrue(nodes(tree, ObjectNewExpression.class).isEmpty());
        assertEquals(1, nodes(tree, CastTypeExpression.class).size());
    }

    private static MeaningTree pythonTree(String source) {
        return new PythonTranslator(SIMPLE).getMeaningTree(source);
    }

    private static <T> List<T> nodes(MeaningTree tree, java.lang.Class<T> type) {
        List<T> result = new ArrayList<>();
        for (NodeInfo info : tree) {
            if (type.isInstance(info.node())) {
                result.add(type.cast(info.node()));
            }
        }
        return result;
    }

    /** Имена вызываемых функций; вызовы методов не входят. */
    private static List<String> functionCallNames(MeaningTree tree) {
        return nodes(tree, FunctionCall.class).stream()
                .filter(call -> !(call instanceof MethodCall) && call.hasFunctionName())
                .map(call -> call.getFunctionName().getName())
                .toList();
    }
}
