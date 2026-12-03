package org.vstu.meaningtree.languages.support.features;

import org.vstu.meaningtree.languages.support.FeatureContext;
import org.vstu.meaningtree.languages.support.SemanticFeature;
import org.vstu.meaningtree.nodes.Node;
import org.vstu.meaningtree.nodes.Type;
import org.vstu.meaningtree.nodes.types.builtin.PointerType;

/**
 * Тип, явно допускающий отсутствие значения ({@code Optional[int]}, {@code Foo | None}), там, где
 * язык выражает это только указателем. Напечатать сам тип без признака значило бы молча потерять
 * {@code null}: {@code int x = nullptr} не компилируется.
 */
public class NullableValueTypeFeature extends SemanticFeature {
    @Override
    public String id() {
        return "feature-nullable-value-type";
    }

    @Override
    public boolean matches(Node node, FeatureContext featureContext) {
        return node instanceof Type type && type.isNullable() && !(type instanceof PointerType);
    }

    @Override
    public String description(Node node) {
        return "Nullable value type is not supported";
    }
}
