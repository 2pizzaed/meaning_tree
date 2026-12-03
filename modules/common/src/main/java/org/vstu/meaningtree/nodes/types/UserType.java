package org.vstu.meaningtree.nodes.types;

import org.vstu.meaningtree.iterators.utils.TreeNode;
import org.vstu.meaningtree.nodes.Type;
import org.vstu.meaningtree.nodes.expressions.Identifier;
import org.vstu.meaningtree.nodes.expressions.identifiers.QualifiedIdentifier;
import org.vstu.meaningtree.nodes.expressions.identifiers.ScopedIdentifier;
import org.vstu.meaningtree.nodes.expressions.identifiers.SimpleIdentifier;

import java.util.Objects;

public abstract class UserType extends Type {
    @TreeNode private Identifier name;

    public SimpleIdentifier getName() {
        if (getQualifiedName() instanceof QualifiedIdentifier qualified) {
            return qualified.getMember();
        } else if (getQualifiedName() instanceof ScopedIdentifier scoped) {
            return scoped.getScopeResolution().getLast();
        }
        return (SimpleIdentifier) name;
    }

    // Например, для вывода имени вместе с namespace. Может быть QualifiedIdentifier в случае C++, либо ScopedIdentifier в случае Java и Python
    public Identifier getQualifiedName() {
        return name;
    }

    protected UserType(Identifier name) {
        this.name = name;
    }

    /**
     * Тот же ли это пользовательский тип по квалифицированному имени, без учёта признаков
     * ({@code const Foo}) и параметров обобщённого типа ({@code Box<int>} и {@code Box<T>}).
     * Так сопоставляют владельца члена класса и объявление типа; для сравнения узлов нужен
     * {@link #equals}.
     */
    public boolean hasSameName(Type other) {
        return other instanceof UserType userType && getQualifiedName().equals(userType.getQualifiedName());
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) { return true; }
        if (o == null || getClass() != o.getClass()) { return false; }
        if (!super.equals(o)) { return false; }
        UserType other = (UserType) o;
        return getQualifiedName().equals(other.getQualifiedName());
    }

    @Override
    public int hashCode() {
        return Objects.hash(super.hashCode(), name);
    }

    @Override
    public UserType clone() {
        UserType obj = (UserType) super.clone();
        obj.name = name.clone();
        return obj;
    }

    @Override
    public String internalRepresentation() {
        return name.internalRepresentation();
    }
}
