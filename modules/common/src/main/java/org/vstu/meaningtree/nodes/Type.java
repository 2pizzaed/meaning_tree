package org.vstu.meaningtree.nodes;

import org.vstu.meaningtree.nodes.expressions.Identifier;
import org.vstu.meaningtree.nodes.interfaces.ScalarType;
import org.vstu.meaningtree.nodes.types.TypeModifier;
import org.vstu.meaningtree.nodes.types.builtin.CharacterType;
import org.vstu.meaningtree.nodes.types.builtin.PointerType;
import org.vstu.meaningtree.nodes.types.containers.ArrayType;

import java.util.Collection;
import java.util.EnumSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

public abstract class Type extends Identifier {
    private EnumSet<TypeModifier> modifiers = EnumSet.noneOf(TypeModifier.class);

    public boolean has(TypeModifier modifier) {
        return modifiers.contains(modifier);
    }

    /**
     * @throws IllegalArgumentException если признак {@link TypeModifier#BOXED} ставится не
     *                                  скалярному примитиву: упаковать можно только число,
     *                                  символ или логическое значение
     */
    public void set(TypeModifier modifier, boolean present) {
        if (!present) {
            modifiers.remove(modifier);
            return;
        }
        if (modifier == TypeModifier.BOXED && !(this instanceof ScalarType)) {
            throw new IllegalArgumentException("Only scalar primitive types can be boxed: " + getClass().getSimpleName());
        }
        modifiers.add(modifier);
    }

    /** Признаки этого типа; изменять тип через возвращённое множество нельзя. */
    public Set<TypeModifier> modifiers() {
        return modifiers.isEmpty() ? Set.of() : Set.copyOf(modifiers);
    }

    public boolean isConst() {
        return has(TypeModifier.CONST);
    }

    public void setConst(boolean state) {
        set(TypeModifier.CONST, state);
    }

    public boolean isForwardReference() {
        return has(TypeModifier.FORWARD_REFERENCE);
    }

    public void setForwardReference(boolean forwardReference) {
        set(TypeModifier.FORWARD_REFERENCE, forwardReference);
    }

    public boolean isBoxed() {
        return has(TypeModifier.BOXED);
    }

    public void setBoxed(boolean boxed) {
        set(TypeModifier.BOXED, boxed);
    }

    public boolean isNullable() {
        return has(TypeModifier.NULLABLE);
    }

    public void setNullable(boolean nullable) {
        set(TypeModifier.NULLABLE, nullable);
    }

    /**
     * Равны ли типы, если не учитывать перечисленные признаки верхнего уровня. Признаки
     * вложенных типов сравниваются всегда: {@code const int *} и {@code int *} различаются при
     * любом {@code ignored}.
     */
    public boolean equalsIgnoring(Type other, TypeModifier... ignored) {
        return equalsIgnoring(other, List.of(ignored));
    }

    public boolean equalsIgnoring(Type other, Collection<TypeModifier> ignored) {
        return other != null && without(ignored).equals(other.without(ignored));
    }

    /**
     * Тот же тип без перечисленных признаков верхнего уровня.
     *
     * @return этот же экземпляр, если снимать нечего, иначе копию
     */
    public Type without(TypeModifier... removed) {
        return without(List.of(removed));
    }

    public Type without(Collection<TypeModifier> removed) {
        if (removed.stream().noneMatch(modifiers::contains)) {
            return this;
        }
        Type copy = clone();
        copy.modifiers.removeAll(removed);
        return copy;
    }

    @Override
    public boolean equals(Object o) {
        if (o == null || getClass() != o.getClass()) return false;
        Type that = (Type) o;
        return modifiers.equals(that.modifiers);
    }

    @Override
    public int hashCode() {
        return Objects.hash(this.getClass().getName().hashCode(), "meaning_tree_type_node", modifiers);
    }

    @Override
    public Type clone() {
        Type copy = (Type) super.clone();
        copy.modifiers = modifiers.clone();
        return copy;
    }

    @Override
    public int contentSize() {
        return 1;
    }

    @Override
    public boolean contains(Identifier o) {
        return false;
    }

    @Override
    public String internalRepresentation() {
        return getClass().getSimpleName();
    }

    public static boolean isCStyleString(Type t) {
        return (t instanceof PointerType ptr && ptr.getTargetType() instanceof CharacterType) ||
                (t instanceof ArrayType arr && arr.getDimensionsCount() == 1 && arr.getItemType() instanceof CharacterType);
    }
}
