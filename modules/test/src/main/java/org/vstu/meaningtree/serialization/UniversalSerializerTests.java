package org.vstu.meaningtree.serialization;

import org.apache.jena.rdf.model.Model;
import org.apache.jena.rdf.model.ModelFactory;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestFactory;
import org.vstu.meaningtree.MeaningTree;
import org.vstu.meaningtree.nodes.Node;
import org.vstu.meaningtree.languages.CppTranslator;
import org.vstu.meaningtree.languages.JavaTranslator;
import org.vstu.meaningtree.languages.LanguageTranslator;
import org.vstu.meaningtree.languages.PythonTranslator;
import org.vstu.meaningtree.nodes.Type;
import org.vstu.meaningtree.nodes.expressions.identifiers.ScopedIdentifier;
import org.vstu.meaningtree.nodes.expressions.identifiers.SimpleIdentifier;
import org.vstu.meaningtree.nodes.expressions.literals.IntegerLiteral;
import org.vstu.meaningtree.nodes.expressions.literals.StringLiteral;
import org.vstu.meaningtree.nodes.expressions.newexpr.ArrayNewExpression;
import org.vstu.meaningtree.nodes.expressions.other.ArrayInitializer;
import org.vstu.meaningtree.nodes.expressions.other.Range;
import org.vstu.meaningtree.nodes.types.*;
import org.vstu.meaningtree.nodes.types.builtin.*;
import org.vstu.meaningtree.nodes.types.containers.*;
import org.vstu.meaningtree.nodes.types.containers.components.Shape;
import org.vstu.meaningtree.nodes.types.user.Class;
import org.vstu.meaningtree.nodes.types.user.Enum;
import org.vstu.meaningtree.nodes.types.user.GenericClass;
import org.vstu.meaningtree.nodes.types.user.GenericStructure;
import org.vstu.meaningtree.nodes.types.user.Interface;
import org.vstu.meaningtree.nodes.types.user.Structure;
import org.vstu.meaningtree.iterators.utils.NodeIterable;
import org.vstu.meaningtree.serializers.model.SerializedNode;
import org.vstu.meaningtree.serializers.model.UniversalDeserializer;
import org.vstu.meaningtree.serializers.model.UniversalSerializer;
import org.vstu.meaningtree.serializers.rdf.RDFDeserializer;
import org.vstu.meaningtree.serializers.rdf.RDFSerializer;

import java.io.StringReader;
import java.io.StringWriter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * Круговой проход через Universal-формат и построенный на нём RDF. Формат поддерживает только
 * выражения, поэтому корпус — выражения в режиме {@code expression} и типы, собранные напрямую.
 * RDF проверяется через текст в обоих форматах CLI: только так видно, что значения переживают
 * типизацию литералов.
 */
public class UniversalSerializerTests {
    private static final Map<String, Object> CONFIG = Map.of(
            "translationUnitMode", "expression",
            "skipErrors", false
    );

    /** Форматы, которые пишет и читает CLI ({@code --serialize rdf} и {@code rdf-turtle}). */
    private static final List<String> RDF_FORMATS = List.of("TURTLE", "RDF/XML");

    private record Expr(String language, String code) {}

    private record NamedNode(String name, Supplier<Node> node) {}

    @TestFactory
    List<DynamicTest> expressionsSurviveRoundTrip() {
        List<DynamicTest> tests = new ArrayList<>();
        for (Expr expr : expressions()) {
            String name = expr.language() + ": " + expr.code();
            tests.add(DynamicTest.dynamicTest("universal/" + name, () -> assertExpressionRoundTrip(expr, null)));
            for (String format : RDF_FORMATS) {
                tests.add(DynamicTest.dynamicTest(format + "/" + name, () -> assertExpressionRoundTrip(expr, format)));
            }
        }
        return tests;
    }

    @TestFactory
    List<DynamicTest> typesAndNodesSurviveRoundTrip() {
        List<DynamicTest> tests = new ArrayList<>();
        for (NamedNode node : nodes()) {
            tests.add(DynamicTest.dynamicTest("universal/" + node.name(), () -> {
                Node original = node.node().get();
                Node restored = assertDoesNotThrow(
                        () -> new UniversalDeserializer().deserialize(new UniversalSerializer().serialize(original)),
                        node.name());
                assertEquals(original, restored, node.name());
            }));
            for (String format : RDF_FORMATS) {
                tests.add(DynamicTest.dynamicTest(format + "/" + node.name(), () -> {
                    Node original = node.node().get();
                    MeaningTree restored = assertDoesNotThrow(
                            () -> throughRdf(new MeaningTree(original), format), node.name());
                    assertEquals(original, restored.getRootNode(), node.name());
                }));
            }
        }
        return tests;
    }

    /** @param rdfFormat формат RDF-текста или {@code null} для Universal-формата без RDF */
    private static void assertExpressionRoundTrip(Expr expr, String rdfFormat) {
        LanguageTranslator translator = translator(expr.language());
        MeaningTree original = translator.getMeaningTree(expr.code());
        String name = expr.language() + ": " + expr.code();
        MeaningTree restored = assertDoesNotThrow(() -> rdfFormat != null
                ? throughRdf(original, rdfFormat)
                : new UniversalDeserializer().deserializeTree(new UniversalSerializer().serialize(original)), name);

        assertEquals(translator.getCode(original), translator.getCode(restored), name);
        assertEquals(original.getRootNode(), restored.getRootNode(), name);
    }

    private static MeaningTree throughRdf(MeaningTree tree, String format) {
        StringWriter writer = new StringWriter();
        new RDFSerializer().serialize(tree).write(writer, format);
        Model model = ModelFactory.createDefaultModel();
        model.read(new StringReader(writer.toString()), null, format);
        return new RDFDeserializer().deserializeTree(model);
    }

    private static List<Expr> expressions() {
        List<Expr> list = new ArrayList<>();
        for (String code : List.of(
                "a + b * c - d / e % f",
                "a > b ? c : d",
                "f(1, \"s\", 'c', 1.5, true, null)",
                "obj.method(a)[i]",
                "new Foo(1, x)",
                "new int[5]",
                "(int) x",
                "(long) x",
                "a instanceof Foo",
                "a < b && b <= c || !d",
                "-a + ~b",
                "x++",
                "--x",
                "a.b.c",
                "x = y",
                "x += 3",
                "a == b",
                "a != b",
                "a >> 2",
                "a >>> 2",
                "0xFF",
                "10L"
        )) {
            list.add(new Expr("java", code));
        }
        for (String code : List.of(
                "a < b < c",
                "[1, 2, 3]",
                "(1, 2)",
                "f\"{a} b\"",
                "a ** 2",
                "a // b",
                "x in y",
                "x not in y",
                "a is not None",
                "a is b",
                "not a and b or c",
                "a @ b",
                "print(a, b, sep=\", \", end=\"\")",
                "int(x)",
                "range(1, 10, 2)",
                "lst[1]"
        )) {
            list.add(new Expr("python", code));
        }
        for (String code : List.of(
                "sizeof(int)",
                "*p",
                "&x",
                "p->x",
                "p->f(1)",
                "(*p).f(2)",
                "new Foo(1)",
                "(unsigned int) x",
                "(const char *) p",
                "a, b",
                "printf(\"%d\", x)",
                "a[i][j]",
                "x = y = 0"
        )) {
            list.add(new Expr("c++", code));
        }
        return list;
    }

    /**
     * Формат ветки expr-stable: до разделения на упорядоченный и неупорядоченный словарь тип назывался
     * просто {@code DictionaryType}. Такие данные должны читаться, а не падать на неизвестном узле.
     */
    @Test
    void legacyDictionaryTypeIsReadAsOrdered() {
        SerializedNode legacy = new SerializedNode("DictionaryType", new HashMap<>() {{
            put("keyType", new SerializedNode("IntType", new HashMap<>(), new HashMap<>() {{ put("size", 32); }}));
            put("valueType", new SerializedNode("BooleanType", new HashMap<>()));
        }});

        assertEquals(new OrderedDictionaryType(new IntType(32), new BooleanType()),
                new UniversalDeserializer().deserialize(legacy));
    }

    /** NodeIterable, не являющийся узлом или деревом, не сериализуется: исключение, а не бесконечная рекурсия. */
    @Test
    void nonNodeIterableIsRejected() {
        NodeIterable iterable = Collections::emptyIterator;

        assertThrows(UnsupportedOperationException.class, () -> new UniversalSerializer().serialize(iterable));
    }

    private static List<NamedNode> nodes() {
        return List.of(
                new NamedNode("range", () -> new Range(new IntegerLiteral("1"), new IntegerLiteral("10"),
                        new IntegerLiteral("2"), false, true, Range.Direction.UP)),
                new NamedNode("range without step", () -> new Range(new IntegerLiteral("1"), new SimpleIdentifier("n"))),
                new NamedNode("array new with initializer", () -> new ArrayNewExpression(new IntType(),
                        new Shape(1, List.of(new IntegerLiteral("2"))),
                        new ArrayInitializer(List.of(new IntegerLiteral("1"), new IntegerLiteral("2"))))),

                new NamedNode("bool", BooleanType::new),
                new NamedNode("int", IntType::new),
                new NamedNode("unsigned short", () -> new IntType(16, true)),
                new NamedNode("char16", () -> new CharacterType(16)),
                new NamedNode("double", () -> new FloatType(64)),
                new NamedNode("c string", () -> new StringType(8, true, false, new IntegerLiteral("16"))),
                new NamedNode("python str", () -> new StringType(16, false, true, null)),
                new NamedNode("pointer", () -> new PointerType(new IntType())),
                new NamedNode("reference", () -> new ReferenceType(new FloatType())),
                new NamedNode("array", () -> new ArrayType(new IntType(), 2, new IntegerLiteral("3"), new IntegerLiteral("4"))),
                new NamedNode("list", () -> new ListType(new IntType())),
                new NamedNode("set", () -> new SetType(new StringType())),
                new NamedNode("tuple-like list", () -> new UnmodifiableListType(new IntType())),
                new NamedNode("ordered dict", () -> new OrderedDictionaryType(new IntType(), new StringType())),
                new NamedNode("unordered dict", () -> new UnorderedDictionaryType(new IntType(), new StringType())),
                new NamedNode("tuple", () -> new TupleType(List.of(new IntType(), new BooleanType()))),
                new NamedNode("alternatives", () -> new TypeAlternatives(List.of(new IntType(), new StringType()))),
                new NamedNode("literal", () -> new LiteralType(StringLiteral.fromUnescaped("on", StringLiteral.Type.NONE))),
                new NamedNode("class", () -> new Class(new SimpleIdentifier("Foo"))),
                new NamedNode("scoped class", () -> new Class(new ScopedIdentifier(
                        new SimpleIdentifier("ns"), new SimpleIdentifier("Foo")))),
                new NamedNode("structure", () -> new Structure(new SimpleIdentifier("Point"))),
                new NamedNode("enum", () -> new Enum(new SimpleIdentifier("Color"))),
                new NamedNode("interface", () -> new Interface(new SimpleIdentifier("Shape"))),
                new NamedNode("generic user type", () -> new GenericUserType(new SimpleIdentifier("Box"), new IntType())),
                new NamedNode("generic class", () -> new GenericClass(new SimpleIdentifier("Box"), new IntType())),
                new NamedNode("generic structure", () -> new GenericStructure(new SimpleIdentifier("Pair"), new IntType(), new FloatType())),
                new NamedNode("generic interface", () -> new GenericInterface(new SimpleIdentifier("List"), new StringType())),
                new NamedNode("unknown", UnknownType::new),
                new NamedNode("object", ObjectType::new),
                new NamedNode("no return", NoReturn::new),
                new NamedNode("const int", () -> modified(new IntType(), TypeModifier.CONST)),
                new NamedNode("boxed int", () -> modified(new IntType(), TypeModifier.BOXED)),
                new NamedNode("nullable class", () -> modified(new Class(new SimpleIdentifier("Foo")), TypeModifier.NULLABLE)),
                new NamedNode("forward reference", () -> modified(new Class(new SimpleIdentifier("Foo")),
                        TypeModifier.FORWARD_REFERENCE)),
                new NamedNode("all modifiers", () -> modified(new IntType(), TypeModifier.values())),
                new NamedNode("modifiers of nested types", () -> new PointerType(modified(new IntType(), TypeModifier.CONST)))
        );
    }

    private static Type modified(Type type, TypeModifier... modifiers) {
        for (TypeModifier modifier : modifiers) {
            type.set(modifier, true);
        }
        return type;
    }

    private static LanguageTranslator translator(String language) {
        return switch (language) {
            case "java" -> new JavaTranslator(CONFIG);
            case "python" -> new PythonTranslator(CONFIG);
            case "c++" -> new CppTranslator(CONFIG);
            default -> throw new IllegalArgumentException(language);
        };
    }
}
