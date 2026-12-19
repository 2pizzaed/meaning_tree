package org.vstu.meaningtree.nodes.declarations.components;

import org.vstu.meaningtree.iterators.utils.TreeNode;
import org.vstu.meaningtree.nodes.Node;
import org.vstu.meaningtree.nodes.Type;
import org.vstu.meaningtree.utils.InternalNode;

import java.util.Objects;

@InternalNode
public class InheritanceSpecifier extends Node {
    @TreeNode private Type parentType;
    private final boolean virtualBase;

    public InheritanceSpecifier(Type parentType) {
        this(parentType, false);
    }

    public InheritanceSpecifier(Type parentType, boolean virtualBase) {
        this.parentType = Objects.requireNonNull(parentType);
        this.virtualBase = virtualBase;
    }

    public Type getParentType() {
        return parentType;
    }

    public boolean isVirtualBase() {
        return virtualBase;
    }

    @Override
    public boolean equals(Object o) {
        return o instanceof InheritanceSpecifier other && super.equals(o)
                && virtualBase == other.virtualBase && parentType.equals(other.parentType);
    }

    @Override
    public int hashCode() {
        return Objects.hash(super.hashCode(), parentType, virtualBase);
    }

    @Override
    public InheritanceSpecifier clone() {
        InheritanceSpecifier clone = (InheritanceSpecifier) super.clone();
        clone.parentType = parentType.clone();
        return clone;
    }
}
