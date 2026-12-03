package org.vstu.meaningtree.languages.support.features;

import org.vstu.meaningtree.languages.support.FeatureContext;
import org.vstu.meaningtree.languages.support.SemanticFeature;
import org.vstu.meaningtree.nodes.Node;
import org.vstu.meaningtree.nodes.declarations.VariableDeclaration;
import org.vstu.meaningtree.nodes.statements.loops.ForEachLoop;
import org.vstu.meaningtree.nodes.types.ObjectType;
import org.vstu.meaningtree.nodes.types.UnknownType;

import java.util.Arrays;
import java.util.function.BooleanSupplier;

/**
 * Объявление переменной без инициализатора, тип которой языку пришлось бы выводить: неизвестный
 * тип или {@link ObjectType}, у которого в языке нет своего имени. C++ печатает оба как
 * {@code auto}, а {@code auto x;} не компилируется.
 * <p>
 * Условие передаётся замыканием по той же причине, что у {@link ReferenceTypeFeature}: тот же
 * вьювер в режиме Си печатает такие типы бестиповым указателем, и объявление без инициализатора
 * там допустимо, а режим становится известен только после регистрации запретов.
 */
public class UninferableVariableTypeFeature extends SemanticFeature {
    private final BooleanSupplier unsupported;

    public UninferableVariableTypeFeature() {
        this(() -> true);
    }

    public UninferableVariableTypeFeature(BooleanSupplier unsupported) {
        this.unsupported = unsupported;
    }

    @Override
    public String id() {
        return "feature-uninferable-variable-type";
    }

    @Override
    public boolean matches(Node node, FeatureContext featureContext) {
        if (!(node instanceof VariableDeclaration declaration)
                || !(declaration.getType() instanceof UnknownType || declaration.getType() instanceof ObjectType)
                || Arrays.stream(declaration.getDeclarators()).noneMatch(declarator -> !declarator.hasInitialization())
                || !unsupported.getAsBoolean()) {
            return false;
        }

        return featureContext == null
                || !(featureContext.nodeInfo().parentNode() instanceof ForEachLoop loop
                && loop.getItem() == declaration);
    }

    @Override
    public String description(Node node) {
        return "C++ requires a type or an initializer for every declared variable";
    }
}
