package org.vstu.meaningtree.languages;

import org.treesitter.TSNode;
import org.vstu.meaningtree.utils.TreeSitterUtils;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

import static org.vstu.meaningtree.utils.TreeSitterUtils.getNamedChildCountWithoutExtras;
import static org.vstu.meaningtree.utils.TreeSitterUtils.getNamedChildWithoutExtras;

/**
 * Предварительный обход фрагмента: какие простые имена в вызове {@code Имя(...)} означают создание
 * объекта класса, а не вызов функции.
 * <p>
 * Синтаксически {@code B(1)} и {@code f(1)} не различаются, а класс попадает в таблицу областей
 * только после разбора всего своего тела. Обход до разбора снимает зависимость от порядка: вызов
 * класса в его же методе и в функции, объявленной выше класса, распознаётся так же, как и ниже.
 * <p>
 * Правило намеренно осторожное: имя считается классом, только если во фрагменте ровно одно
 * объявление класса с этим именем и больше ничто это имя не связывает — ни функция, ни параметр,
 * ни присваивание, ни импорт, ни цель {@code for}/{@code with}/{@code except}, ни {@code :=}.
 * Иначе какая из привязок видна в месте вызова, решилось бы порядком выполнения, которого разбор
 * не знает. Не распознаются также перечисления ({@code Color(1)} — поиск значения, а не создание
 * объекта) и классы, вложенные в класс: снаружи тела класса их простое имя не видно.
 */
final class PythonClassScanner {
    private final String code;
    /** Имя класса → объявлен ли он через {@code @dataclass}. */
    private final Map<String, Boolean> classes = new HashMap<>();
    /** Имена, которые связывает что-то кроме единственного объявления обычного класса. */
    private final Set<String> otherBindings = new HashSet<>();

    private PythonClassScanner(String code) {
        this.code = code;
    }

    /**
     * @return простое имя класса → объявлен ли он через {@code @dataclass}; только имена, вызов
     *         которых создаёт объект
     */
    static Map<String, Boolean> constructibleClasses(TSNode root, String code) {
        PythonClassScanner scanner = new PythonClassScanner(code);
        scanner.visit(root);
        Map<String, Boolean> result = new HashMap<>();
        scanner.classes.forEach((name, dataclass) -> {
            if (!scanner.otherBindings.contains(name)) {
                result.put(name, dataclass);
            }
        });
        return Map.copyOf(result);
    }

    /** Наследование от {@code enum.Enum} объявляет перечисление, а не обычный класс. */
    static boolean isEnumClass(TSNode classDefinition, String code) {
        TSNode superclasses = classDefinition.getChildByFieldName("superclasses");
        if (superclasses.isNull()) {
            return false;
        }
        for (int i = 0; i < getNamedChildCountWithoutExtras(superclasses); i++) {
            String superclass = TreeSitterUtils.getCodePiece(code, getNamedChildWithoutExtras(superclasses, i));
            if (superclass.equals("Enum") || superclass.equals("enum.Enum")) {
                return true;
            }
        }
        return false;
    }

    private void visit(TSNode node) {
        switch (node.getType()) {
            case "class_definition" -> addClass(node);
            case "function_definition" -> bind(node.getChildByFieldName("name"));
            case "parameters", "lambda_parameters" -> {
                for (int i = 0; i < getNamedChildCountWithoutExtras(node); i++) {
                    bindParameter(getNamedChildWithoutExtras(node, i));
                }
            }
            case "assignment", "augmented_assignment", "for_statement", "for_in_clause" ->
                    bindTarget(node.getChildByFieldName("left"));
            case "as_pattern" -> bindTarget(node.getChildByFieldName("alias"));
            case "named_expression" -> bind(node.getChildByFieldName("name"));
            case "import_statement", "import_from_statement" -> bindImports(node);
            default -> { }
        }
        for (int i = 0; i < node.getNamedChildCount(); i++) {
            visit(node.getNamedChild(i));
        }
    }

    private void addClass(TSNode node) {
        String name = text(node.getChildByFieldName("name"));
        // Второе объявление того же имени исключает оба: какое видно в месте вызова, разбор не знает
        if (isEnumClass(node, code) || isNestedInClass(node)
                || classes.putIfAbsent(name, isDataclass(node)) != null) {
            otherBindings.add(name);
        }
    }

    /** Класс в теле класса; подъём останавливается на функции, как в {@code qualifiedClassName}. */
    private static boolean isNestedInClass(TSNode node) {
        for (TSNode ancestor = node.getParent(); !ancestor.isNull(); ancestor = ancestor.getParent()) {
            switch (ancestor.getType()) {
                case "function_definition", "lambda" -> {
                    return false;
                }
                case "class_definition" -> {
                    return true;
                }
                default -> { }
            }
        }
        return false;
    }

    /** {@code @dataclass}, {@code @dataclasses.dataclass}, в том числе с аргументами. */
    private boolean isDataclass(TSNode classDefinition) {
        TSNode parent = classDefinition.getParent();
        if (parent.isNull() || !parent.getType().equals("decorated_definition")) {
            return false;
        }
        for (int i = 0; i < getNamedChildCountWithoutExtras(parent); i++) {
            TSNode decorator = getNamedChildWithoutExtras(parent, i);
            if (!decorator.getType().equals("decorator")) {
                continue;
            }
            TSNode expression = getNamedChildWithoutExtras(decorator, 0);
            if (expression.getType().equals("call")) {
                expression = expression.getChildByFieldName("function");
            }
            String name = text(expression);
            if (name.equals("dataclass") || name.equals("dataclasses.dataclass")) {
                return true;
            }
        }
        return false;
    }

    private void bindParameter(TSNode parameter) {
        switch (parameter.getType()) {
            case "identifier" -> bind(parameter);
            case "typed_parameter", "default_parameter", "typed_default_parameter",
                 "list_splat_pattern", "dictionary_splat_pattern" ->
                    bindParameter(getNamedChildWithoutExtras(parameter, 0));
            default -> { }
        }
    }

    /** Цель присваивания: имя или распаковка; атрибут и индекс имени не связывают. */
    private void bindTarget(TSNode target) {
        if (target.isNull()) {
            return;
        }
        switch (target.getType()) {
            case "identifier" -> bind(target);
            case "pattern_list", "tuple_pattern", "list_pattern", "tuple", "list", "expression_list",
                 "parenthesized_expression", "list_splat_pattern", "as_pattern_target" -> {
                for (int i = 0; i < getNamedChildCountWithoutExtras(target); i++) {
                    bindTarget(getNamedChildWithoutExtras(target, i));
                }
            }
            default -> { }
        }
    }

    /** {@code import a.b} связывает {@code a}; {@code from m import x} — {@code x}; псевдоним — себя. */
    private void bindImports(TSNode node) {
        for (int i = 0; i < node.getChildCount(); i++) {
            if (!"name".equals(node.getFieldNameForChild(i))) {
                continue;
            }
            TSNode name = node.getChild(i);
            switch (name.getType()) {
                case "aliased_import" -> bind(name.getChildByFieldName("alias"));
                case "dotted_name" -> bind(getNamedChildWithoutExtras(name,
                        node.getType().equals("import_statement") ? 0 : getNamedChildCountWithoutExtras(name) - 1));
                default -> { }
            }
        }
    }

    private void bind(TSNode identifier) {
        if (!identifier.isNull() && identifier.getType().equals("identifier")) {
            otherBindings.add(text(identifier));
        }
    }

    private String text(TSNode node) {
        return TreeSitterUtils.getCodePiece(code, node);
    }
}
