package org.vstu.meaningtree.serialization;

import org.apache.commons.lang3.tuple.Pair;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.vstu.meaningtree.MeaningTree;
import org.vstu.meaningtree.languages.*;
import org.vstu.meaningtree.nodes.Comment;
import org.vstu.meaningtree.nodes.Node;
import org.vstu.meaningtree.nodes.ProgramEntryPoint;
import org.vstu.meaningtree.nodes.declarations.components.InheritanceSpecifier;
import org.vstu.meaningtree.nodes.declarations.components.PropertyAccessor;
import org.vstu.meaningtree.nodes.expressions.identifiers.SimpleIdentifier;
import org.vstu.meaningtree.nodes.expressions.literals.IntegerLiteral;
import org.vstu.meaningtree.nodes.expressions.literals.StringLiteral;
import org.vstu.meaningtree.nodes.expressions.math.AddOp;
import org.vstu.meaningtree.nodes.expressions.math.MulOp;
import org.vstu.meaningtree.nodes.statements.ExpressionStatement;
import org.vstu.meaningtree.nodes.statements.conditions.IfStatement;
import org.vstu.meaningtree.nodes.statements.conditions.components.CaseBlock;
import org.vstu.meaningtree.nodes.statements.conditions.components.DefaultCaseBlock;
import org.vstu.meaningtree.nodes.statements.loops.WhileLoop;
import org.vstu.meaningtree.utils.SourceMap;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.stream.StreamSupport;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Тесты разметки сгенерированного кода. {@link SourceMapGenerator} оборачивает каждый узел
 * невидимыми маркерами, поэтому проверяется и чистота итогового кода, и то, что байтовые
 * границы действительно указывают на текст соответствующего узла.
 */
public class SourceMapGeneratorTests {
    private static final Map<String, Object> CONFIG = Map.of(
            "translationUnitMode", "simple",
            "skipErrors", false
    );

    /** Маркеры разметки: если хоть один остался в коде, границы посчитаны неверно. */
    private static final String WORD_JOINER = "⁠";

    @Test
    void inheritanceSpecifiersAndParentTypesHaveSourceMapRanges() {
        record InheritanceSample(LanguageTranslator translator, String code, List<String> rendered) {}
        for (InheritanceSample sample : List.of(
                new InheritanceSample(new CppTranslator(CONFIG), "struct A {}; struct B {}; struct D : virtual A, B {};",
                        List.of("public virtual A", "public B")),
                new InheritanceSample(new JavaTranslator(CONFIG), "class A {} interface I {} class D extends A implements I {}",
                        List.of("A", "I")),
                new InheritanceSample(new PythonTranslator(CONFIG), "class A: pass\nclass B: pass\nclass D(A, B): pass",
                        List.of("A", "B")))) {
            MeaningTree tree = sample.translator().getMeaningTree(sample.code());
            SourceMap map = new SourceMapGenerator(sample.translator()).process(tree);
            byte[] code = map.code().getBytes(StandardCharsets.UTF_8);
            List<InheritanceSpecifier> specifiers = nodesOf(tree, InheritanceSpecifier.class);
            assertEquals(2, specifiers.size());
            for (int i = 0; i < specifiers.size(); i++) {
                InheritanceSpecifier specifier = specifiers.get(i);
                assertEquals(sample.rendered().get(i), textOf(code, map.bytePositions().get(specifier.getId())));
                assertEquals(specifier.getParentType().internalRepresentation(), textOf(code, map.bytePositions().get(specifier.getParentType().getId())));
            }
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "class A:\n    def m(self, x):\n        return x\ny = 1  # <! T >",
            "class A:\n    def m(self):\n        return 1",
            "class A:\n    def m(self):\n        return 1\nclass B:\n    def n(self):\n        return 2\ny = 1",
            "def f():\n    return 1\ny = 1",
            "def outer():\n    def inner():\n        return 1\ny = 1",
            "def outer():\n    def inner():\n        return 1\n    return inner()\ny = 1",
            "if ready:\n    def f():\n        return 1\ny = 1",
            "if ready:\n    x = 1\nelse:\n    def f():\n        return 1\ny = 1",
            "while ready:\n    def f():\n        return 1\ny = 1",
            "try:\n    def f():\n        return 1\nexcept ValueError:\n    pass\ny = 1",
            "with open('a') as stream:\n    def f():\n        return 1\ny = 1",
            "class A:\n    def m(self):\n        return 'текст'\nконец = 1  # <! T >"
    })
    void pythonDefinitionsKeepSourceMapAndTokenOffsetsAligned(String source) {
        PythonTranslator translator = new PythonTranslator(Map.of(
                "translationUnitMode", "procedural", "skipErrors", false));
        MeaningTree tree = translator.getMeaningTree(source);
        String plainCode = translator.getCode(tree);
        SourceMap sourceMap = new SourceMapGenerator(translator).process(tree);

        assertEquals(plainCode, sourceMap.code(), "Watermarking changed whitespace");
        byte[] code = sourceMap.code().getBytes(StandardCharsets.UTF_8);
        for (var token : translator.getCodeAsTokens(tree, true, false, false)) {
            var position = token.bytePos();
            if (position != null) {
                assertEquals(token.value, new String(code, Math.toIntExact(position.offset()),
                        position.length(), StandardCharsets.UTF_8), "Wrong offset for " + token);
            }
        }
        for (Comment comment : nodesOf(tree, Comment.class)) {
            assertTrue(textOf(code, sourceMap.bytePositions().get(comment.getId()))
                    .contains(comment.getUnescapedContent().strip()));
        }
    }

    @Test
    void propertyAccessorDecoratorsHaveStableSourceMapRanges() {
        PythonTranslator translator = new PythonTranslator(CONFIG);
        MeaningTree tree = translator.getMeaningTree("""
                class Box:
                    @property
                    def value(self) -> int:
                        return 1

                    @value.setter
                    def set_value(self, value: int) -> None:
                        pass

                    @value.getter
                    def get_value(self) -> int:
                        return 2

                    @value.deleter
                    def delete_value(self) -> None:
                        pass
                """);
        SourceMap first = new SourceMapGenerator(translator).process(tree);
        SourceMap second = new SourceMapGenerator(translator).process(tree);
        assertEquals(translator.getCode(tree), first.code());
        assertEquals(first.bytePositions(), second.bytePositions());
        byte[] code = first.code().getBytes(StandardCharsets.UTF_8);
        List<PropertyAccessor> accessors = nodesOf(tree, PropertyAccessor.class);
        assertEquals(4, accessors.size());
        for (PropertyAccessor accessor : accessors) {
            var position = first.bytePositions().get(accessor.getId());
            assertNotNull(position);
            String decorator = textOf(code, position);
            assertTrue(List.of("property", "value.setter", "value.getter", "value.deleter").contains(decorator),
                    () -> "Unexpected accessor source range: " + decorator);
        }
    }

    @Test
    void generatedCodeMatchesPlainGenerationForEveryLanguage() {
        for (Sample sample : samples()) {
            LanguageTranslator translator = sample.translator();
            MeaningTree tree = translator.getMeaningTree(sample.code());

            SourceMap sourceMap = new SourceMapGenerator(translator).process(tree);

            assertEquals(translator.getCode(tree), sourceMap.code(),
                    "Watermarking changed generated code for " + sample.language());
            assertFalse(sourceMap.code().contains(WORD_JOINER),
                    "Watermark markers left in generated code for " + sample.language());
            assertEquals(sample.language(), sourceMap.language());
            assertFalse(sourceMap.bytePositions().isEmpty(),
                    "Source map is empty for " + sample.language());
        }
    }

    @Test
    void generalForLoopWithMissingInitializerOrConditionCanBePreprocessed() {
        for (Sample sample : List.of(
                new Sample("java", """
                        for (; ready; advance()) {
                        }
                        for (;;) {
                        }
                        """, () -> new JavaTranslator(CONFIG)),
                new Sample("c++", """
                        for (; ready; advance()) {
                        }
                        for (;;) {
                        }
                        """, () -> new CppTranslator(CONFIG))
        )) {
            MeaningTree tree = sample.translator().getMeaningTree(sample.code());

            assertDoesNotThrow(() -> new SourceMapGenerator(sample.translator()).process(tree),
                    "Nullable general-for header parts must survive preprocessing for " + sample.language());
        }
    }

    @Test
    void bytePositionsPointToRenderedTextOfNode() {
        JavaTranslator translator = new JavaTranslator(CONFIG);
        MeaningTree tree = translator.getMeaningTree("""
                class Main {
                    public static void main(String[] args) {
                        int counter = 1;
                        while (counter < 10) {
                            counter = counter + 1;
                        }
                    }
                }
                """);
        SourceMap sourceMap = new SourceMapGenerator(translator).process(tree);
        byte[] code = sourceMap.code().getBytes(StandardCharsets.UTF_8);

        WhileLoop loop = nodesOf(tree, WhileLoop.class).getFirst();
        String loopText = textOf(code, sourceMap.bytePositions().get(loop.getId()));
        assertTrue(loopText.startsWith("while"), "Expected loop text, got: " + loopText);
        assertTrue(loopText.contains("counter = counter + 1"));

        List<SimpleIdentifier> identifiers = nodesOf(tree, SimpleIdentifier.class).stream()
                .filter(identifier -> identifier.getName().equals("counter"))
                .toList();
        assertFalse(identifiers.isEmpty());
        for (SimpleIdentifier identifier : identifiers) {
            Pair<Integer, Integer> position = sourceMap.bytePositions().get(identifier.getId());
            if (position != null) {
                assertEquals("counter", textOf(code, position));
            }
        }
    }

    @Test
    void caseBranchesAndTheirBodiesPointToTheirText() {
        List<Sample> switches = List.of(
                new Sample("java", """
                        class Main {
                            public static void main(String[] args) {
                                switch (x) {
                                    case 1:
                                        a();
                                        b();
                                        break;
                                    default:
                                        d();
                                }
                            }
                        }
                        """, () -> new JavaTranslator(CONFIG)),
                new Sample("c++", """
                        int main() {
                            switch (x) {
                                case 1:
                                    a();
                                    b();
                                    break;
                                default:
                                    d();
                            }
                        }
                        """, () -> new CppTranslator(CONFIG)),
                new Sample("python", """
                        match x:
                            case 1:
                                a()
                                b()
                            case _:
                                d()
                        """, () -> new PythonTranslator(CONFIG))
        );
        for (Sample sample : switches) {
            LanguageTranslator translator = sample.translator();
            MeaningTree tree = translator.getMeaningTree(sample.code());
            SourceMap sourceMap = new SourceMapGenerator(translator).process(tree);
            byte[] code = sourceMap.code().getBytes(StandardCharsets.UTF_8);

            List<CaseBlock> branches = nodesOf(tree, CaseBlock.class);
            assertEquals(2, branches.size(), sample.language());
            for (CaseBlock branch : branches) {
                Pair<Integer, Integer> branchPosition = sourceMap.bytePositions().get(branch.getId());
                Pair<Integer, Integer> bodyPosition = sourceMap.bytePositions().get(branch.getBody().getId());
                assertNotNull(branchPosition, sample.language() + ": no position of " + branch);
                assertNotNull(bodyPosition, sample.language() + ": no position of the body of " + branch);

                String branchText = textOf(code, branchPosition);
                String bodyText = textOf(code, bodyPosition).strip();
                boolean isDefault = branch instanceof DefaultCaseBlock;
                assertTrue(branchText.startsWith(isDefault ? "case _:" : "case 1:") || isDefault && branchText.startsWith("default:"),
                        sample.language() + ": unexpected branch text " + branchText);
                assertTrue(bodyText.startsWith(isDefault ? "d()" : "a()") && (isDefault || bodyText.contains("b()")),
                        sample.language() + ": unexpected body text " + bodyText);
                assertTrue(bodyPosition.getLeft() > branchPosition.getLeft()
                                && childEnd(bodyPosition) <= childEnd(branchPosition),
                        sample.language() + ": body is outside its branch");
            }
        }
    }

    @Test
    void bytePositionsAreCountedInBytesNotCharacters() {
        PythonTranslator translator = new PythonTranslator(CONFIG);
        MeaningTree tree = translator.getMeaningTree("""
                текст = "многобайтовая строка"
                конец = 1
                """);
        SourceMap sourceMap = new SourceMapGenerator(translator).process(tree);
        byte[] code = sourceMap.code().getBytes(StandardCharsets.UTF_8);

        StringLiteral literal = nodesOf(tree, StringLiteral.class).getFirst();
        Pair<Integer, Integer> position = sourceMap.bytePositions().get(literal.getId());
        assertNotNull(position, "String literal must be present in the source map");

        String text = textOf(code, position);
        assertTrue(text.contains("многобайтовая строка"), "Expected literal text, got: " + text);
        assertTrue(position.getRight() > "многобайтовая строка".length(),
                "Length must be measured in UTF-8 bytes, not characters");
    }

    @Test
    void childPositionsAreNestedInsideParentPosition() {
        JavaTranslator translator = new JavaTranslator(CONFIG);
        MeaningTree tree = translator.getMeaningTree("""
                class Main {
                    public static void main(String[] args) {
                        int x = 1;
                        if (x > 0) {
                            x = 2;
                        }
                    }
                }
                """);
        SourceMap sourceMap = new SourceMapGenerator(translator).process(tree);

        IfStatement ifStatement = nodesOf(tree, IfStatement.class).getFirst();
        Pair<Integer, Integer> parent = sourceMap.bytePositions().get(ifStatement.getId());
        assertNotNull(parent);

        for (var info : ifStatement) {
            Pair<Integer, Integer> child = sourceMap.bytePositions().get(info.node().getId());
            if (child == null) {
                continue;
            }
            assertTrue(child.getLeft() >= parent.getLeft() && childEnd(child) <= childEnd(parent),
                    "Child position of " + info.node() + " escapes its parent bounds");
        }
    }

    @Test
    void metricsContainCyclomaticComplexity() {
        JavaTranslator translator = new JavaTranslator(CONFIG);
        MeaningTree straightLine = translator.getMeaningTree(
                "class Main { public static void main(String[] args) { int x = 1; } }"
        );
        MeaningTree branching = translator.getMeaningTree("""
                class Main {
                    public static void main(String[] args) {
                        int x = 1;
                        if (x > 0) {
                            x = 2;
                        }
                        while (x > 0) {
                            x--;
                        }
                    }
                }
                """);

        int simpleComplexity = new SourceMapGenerator(translator).process(straightLine)
                .metrics().get("cyclomatic").intValue();
        int branchingComplexity = new SourceMapGenerator(translator).process(branching)
                .metrics().get("cyclomatic").intValue();

        assertEquals(1, simpleComplexity);
        assertEquals(3, branchingComplexity, "One if branch and one loop add one each");
    }

    @Test
    void scopeTableIsAttachedToSourceMap() {
        JavaTranslator translator = new JavaTranslator(CONFIG);
        MeaningTree tree = translator.getMeaningTree("""
                class Box {
                    int value;
                    int get() {
                        return value;
                    }
                }
                """);

        SourceMap sourceMap = new SourceMapGenerator(translator).process(tree);

        assertNotNull(sourceMap.renderScopeTable());
        assertFalse(sourceMap.renderScopeTable().allScopes().isEmpty(),
                "Scope table must be attached to the source map");
    }

    /**
     * Две стороны перевода описываются двумя таблицами, потому что одна не может описать обе
     * честно: в Python тело {@code if} области не открывает, в Java открывает. Прежнее
     * единственное поле несло смесь — исходное дерево с правилами целевого языка.
     */
    @Test
    void originAndRenderScopeTablesDescribeTheirOwnLanguages() {
        PythonTranslator source = new PythonTranslator(CONFIG);
        MeaningTree tree = source.getMeaningTree("""
                def f():
                    if True:
                        x = 1
                    return x
                """);

        SourceMap sourceMap = new SourceMapGenerator(new JavaTranslator(CONFIG), source).process(tree);

        assertNotNull(sourceMap.originScopeTable());
        assertEquals(2, sourceMap.originScopeTable().allScopes().size(),
                "в Python тело if собственной области не открывает");
        assertEquals(3, sourceMap.renderScopeTable().allScopes().size(),
                "в Java блок область открывает");
    }

    /**
     * Без транслятора языка-источника таблица источника не строится вовсе: подставить вместо
     * его правил целевые — значит описать программу, которой нет.
     */
    @Test
    void originScopeTableIsAbsentWithoutTheSourceLanguage() {
        PythonTranslator translator = new PythonTranslator(CONFIG);
        MeaningTree tree = translator.getMeaningTree("x = 1\n");

        assertNull(new SourceMapGenerator(translator).process(tree).originScopeTable());
    }

    @Test
    void processAcceptsBothTreeAndRootNode() {
        PythonTranslator translator = new PythonTranslator(CONFIG);
        MeaningTree tree = translator.getMeaningTree("x = 1\ny = x + 2\n");
        Node root = tree.getRootNode();

        SourceMap fromTree = new SourceMapGenerator(translator).process(tree);
        SourceMap fromNode = new SourceMapGenerator(translator).process(root);

        assertEquals(fromTree.code(), fromNode.code());
        assertEquals(fromTree.bytePositions(), fromNode.bytePositions());
        assertEquals(fromTree.metrics().get("cyclomatic"), fromNode.metrics().get("cyclomatic"));
        assertSame(tree, fromTree.root());
        assertSame(root, fromNode.root());
    }

    @Test
    void repeatedGenerationProducesIdenticalSourceMaps() {
        CppTranslator translator = new CppTranslator(CONFIG);
        MeaningTree tree = translator.getMeaningTree("""
                int main() {
                    int x = 1;
                    for (int i = 0; i < 3; i++) {
                        x += i;
                    }
                    return x;
                }
                """);

        SourceMap first = new SourceMapGenerator(translator).process(tree);
        SourceMap second = new SourceMapGenerator(translator).process(tree);

        assertEquals(first.code(), second.code());
        assertEquals(first.bytePositions(), second.bytePositions());
    }

    @Test
    void generatorDoesNotLeaveMarkersInTranslatorUsedAfterwards() {
        JavaTranslator translator = new JavaTranslator(CONFIG);
        MeaningTree tree = translator.getMeaningTree(
                "class Main { public static void main(String[] args) { int x = 1; } }"
        );

        new SourceMapGenerator(translator).process(tree);
        String plainCode = translator.getCode(tree);

        assertFalse(plainCode.contains(WORD_JOINER),
                "Watermarking hook must not outlive the generator");
    }

    @Test
    void sourceContextOfTranslatorIsCarriedIntoSourceMap() {
        JavaTranslator translator = new JavaTranslator(CONFIG);
        MeaningTree tree = translator.getMeaningTree(
                "class Main { public static void main(String[] args) { int x = 1; } }"
        );
        // Разбор сбрасывает привязку к файлу (см. finalizeParsingState), поэтому контекст
        // выставляется перед генерацией — генератор обязан перенести его на свою копию транслятора
        translator.withSourceContext(Path.of("/projects/demo").toAbsolutePath(), Path.of("src/Main.java"));

        SourceMap sourceMap = new SourceMapGenerator(translator).process(tree);

        assertEquals(Path.of("/projects/demo").toAbsolutePath().toString(), sourceMap.projectRootPath());
        assertEquals(Path.of("src/Main.java").toString(), sourceMap.projectFileRelPath());
    }

    @Test
    void rootAndTopLevelStatementsAreMarked() {
        for (Sample sample : samples()) {
            LanguageTranslator translator = sample.translator();
            MeaningTree tree = translator.getMeaningTree(sample.code());
            SourceMap sourceMap = new SourceMapGenerator(translator).process(tree);

            assertTrue(sourceMap.bytePositions().containsKey(tree.getRootNode().getId()),
                    "Tree root is not marked (" + sample.language() + ")");

            ProgramEntryPoint entryPoint = assertInstanceOf(ProgramEntryPoint.class, tree.getRootNode());
            for (Node statement : entryPoint.getBody()) {
                assertTrue(sourceMap.bytePositions().containsKey(statement.getId()),
                        "Top level statement is not marked (" + sample.language() + "): " + statement);
            }
        }
    }

    @Test
    void everyMarkedIdBelongsToTheProcessedTree() {
        // Узлы, создаваемые viewer\'ами во время отрисовки, обязаны нести метку REMAPPED
        // на свой прообраз: id, которого нет во входном дереве, потребителю карты некуда деть
        for (Sample sample : samples()) {
            LanguageTranslator translator = sample.translator();
            MeaningTree tree = translator.getMeaningTree(sample.code());
            SourceMap sourceMap = new SourceMapGenerator(translator).process(tree);

            List<Long> treeIds = StreamSupport.stream(tree.spliterator(), false)
                    .map(info -> info.node().getId())
                    .toList();

            for (Long markedId : sourceMap.bytePositions().keySet()) {
                assertTrue(treeIds.contains(markedId),
                        "Marked id " + markedId + " is missing from the tree (" + sample.language() + ")");
            }
        }
    }

    @Test
    void trailingCommentsArePlacedOnceAndPointToTheirText() {
        for (Sample sample : samples()) {
            LanguageTranslator translator = sample.translator();
            MeaningTree tree = translator.getMeaningTree(sample.code());
            SourceMap sourceMap = new SourceMapGenerator(translator).process(tree);
            byte[] code = sourceMap.code().getBytes(StandardCharsets.UTF_8);

            List<Comment> comments = StreamSupport.stream(tree.spliterator(), false)
                    .flatMap(info -> info.node().getTrailingComments().stream())
                    .toList();
            assertFalse(comments.isEmpty(), "No trailing comments parsed for " + sample.language());
            for (Comment comment : comments) {
                String text = comment.getUnescapedContent().strip();
                assertEquals(1, sourceMap.code().split(java.util.regex.Pattern.quote(text), -1).length - 1,
                        "Comment `" + text + "` must be rendered exactly once in " + sample.language());
                assertTrue(textOf(code, sourceMap.bytePositions().get(comment.getId())).contains(text),
                        "Source map position of `" + text + "` points elsewhere in " + sample.language());
            }
        }
    }

    @Test
    void synthesizedNodesAreMarkedAsTheirOrigin() {
        // Скобки расставляются при отрисовке: в дереве этого узла нет, и его позиция
        // должна приписаться операнду, а не новому id
        MulOp expression = new MulOp(
                new AddOp(new IntegerLiteral("1"), new IntegerLiteral("2")),
                new IntegerLiteral("3")
        );
        MeaningTree tree = new MeaningTree(new ProgramEntryPoint(List.of(new ExpressionStatement(expression))));

        for (LanguageTranslator translator : List.of(
                new JavaTranslator(CONFIG), new PythonTranslator(CONFIG), new CppTranslator(CONFIG))) {
            SourceMap sourceMap = new SourceMapGenerator(translator).process(tree);

            assertTrue(sourceMap.code().contains("(1 + 2)"),
                    "Expected inserted parentheses for " + translator.getLanguageName());
            List<Long> treeIds = StreamSupport.stream(tree.spliterator(), false)
                    .map(info -> info.node().getId())
                    .toList();
            assertTrue(treeIds.containsAll(sourceMap.bytePositions().keySet()),
                    "Inserted parentheses leaked their own id for " + translator.getLanguageName());
            assertTrue(sourceMap.bytePositions().containsKey(expression.getLeft().getId()),
                    "Parenthesized operand lost its position for " + translator.getLanguageName());
        }
    }

    @Test
    void renderingDoesNotChangeTheTree() {
        // Вывод типов работает и на стороне viewer\'а; подмена узлов при отрисовке ломала бы
        // воспроизводимость разметки и ссылки уже выданных source map
        for (Sample sample : samples()) {
            LanguageTranslator translator = sample.translator();
            MeaningTree tree = translator.getMeaningTree(sample.code());

            List<String> before = nodeSignatures(tree);
            translator.getCode(tree);
            List<String> after = nodeSignatures(tree);

            assertEquals(before, after, "Rendering changed the tree for " + sample.language());
        }
    }

    @Test
    void positionsStayWithinGeneratedCode() {
        for (Sample sample : samples()) {
            LanguageTranslator translator = sample.translator();
            SourceMap sourceMap = new SourceMapGenerator(translator)
                    .process(translator.getMeaningTree(sample.code()));
            int length = sourceMap.code().getBytes(StandardCharsets.UTF_8).length;

            for (var entry : sourceMap.bytePositions().entrySet()) {
                Pair<Integer, Integer> position = entry.getValue();
                assertTrue(position.getLeft() >= 0, "Negative offset in " + sample.language());
                assertTrue(position.getRight() >= 0, "Negative length in " + sample.language());
                assertTrue(childEnd(position) <= length,
                        "Position escapes generated code in " + sample.language());
            }
        }
    }

    /* -----------------------------
    |          Инструменты          |
    ------------------------------ */

    private record Sample(String language, String code, java.util.function.Supplier<LanguageTranslator> factory) {
        LanguageTranslator translator() {
            return factory.get();
        }
    }

    private static List<Sample> samples() {
        return List.of(
                new Sample("java", """
                        class Main {
                            public static void main(String[] args) {
                                int x = 1; // start
                                if (x > 0 /* positive */) { // branch
                                    x = 2;
                                } else {
                                    x = 3;
                                }
                                while (x > 0) {
                                    x--; // step
                                }
                                try {
                                    x = 4;
                                }
                                catch (ValueError | IOError e) {
                                    throw new ValueError("x");
                                }
                                finally {
                                    x = 5;
                                }
                                try (FileReader r = new FileReader("a")) {
                                    x = 6;
                                }
                            }
                        }
                        """, () -> new JavaTranslator(CONFIG)),
                new Sample("python", """
                        x = 1  # start
                        def bump():
                            global x
                            x = x + 1
                        if x > 0:
                            x = 2
                        else:
                            x = 3
                        for i in range(0, 3):  # loop
                            print(i,  # value
                                  i)
                        try:
                            x = 4
                        except ValueError as e:
                            raise
                        else:
                            x = 5
                        finally:
                            x = 6
                        with open("a") as f:
                            x = 7
                        def finish():
                            print(x)
                        """, () -> new PythonTranslator(CONFIG)),
                new Sample("c++", """
                        int main() {
                            int x = 1; // start
                            if (x > 0) {
                                x = 2;
                            } // branch
                            for (int i = 0; // init
                                 i < 3; i++) {
                                x += i; /* add */
                            }
                            try {
                                x = 4;
                            } catch (const ValueError& e) {
                                throw;
                            } catch (...) {
                                x = 5;
                            }
                            return x;
                        }
                        """, () -> new CppTranslator(CONFIG)),
                new Sample("c++", """
                        struct Point {
                            int x; // coordinate
                            int y = 1; /* initial */
                        };
                        """, () -> new CppTranslator(Map.of(
                        "translationUnitMode", "procedural",
                        "skipErrors", false))),
                new Sample("c++", """
                        enum Color {
                            RED = 1, // first color
                            GREEN, /* second color */
                            BLUE = 4 // last color
                        };
                        """, () -> new CppTranslator(CONFIG)),
                new Sample("java", """
                        enum Color {
                            RED, // first color
                            GREEN, /* second color */
                            BLUE // last color
                        }
                        """, () -> new JavaTranslator(CONFIG)),
                new Sample("python", """
                        class Color(Enum):
                            RED = auto() # first color
                            GREEN = 5 # last color
                        """, () -> new PythonTranslator(CONFIG))
        );
    }

    private static List<String> nodeSignatures(MeaningTree tree) {
        return StreamSupport.stream(tree.spliterator(), false)
                .map(info -> info.node().getClass().getSimpleName() + "#" + info.node().getId())
                .toList();
    }

    private static String textOf(byte[] code, Pair<Integer, Integer> position) {
        assertNotNull(position, "Node has no byte position");
        return new String(code, position.getLeft(), position.getRight(), StandardCharsets.UTF_8);
    }

    private static int childEnd(Pair<Integer, Integer> position) {
        return position.getLeft() + position.getRight();
    }

    private static <T extends Node> List<T> nodesOf(MeaningTree tree, Class<T> nodeClass) {
        return StreamSupport.stream(tree.spliterator(), false)
                .map(info -> info.node())
                .filter(nodeClass::isInstance)
                .map(nodeClass::cast)
                .toList();
    }
}
