package org.vstu.meaningtree.nodes.expressions.calls;

import org.jetbrains.annotations.Nullable;
import org.vstu.meaningtree.iterators.utils.TreeNode;
import org.vstu.meaningtree.nodes.Expression;
import org.vstu.meaningtree.nodes.expressions.Identifier;
import org.vstu.meaningtree.nodes.expressions.identifiers.SimpleIdentifier;
import org.vstu.meaningtree.nodes.expressions.other.MemberAccess;

import java.util.List;
import java.util.Objects;

public class MethodCall extends FunctionCall {
    @TreeNode private Expression object;
    @TreeNode @Nullable private Identifier qualifier;

    public MethodCall(Expression object, SimpleIdentifier methodName, Expression... arguments) {
        super(methodName, arguments);
        this.object = object;
    }

    public MethodCall(Expression object, SimpleIdentifier methodName, List<Expression> arguments) {
        this(object, null, methodName, arguments);
    }

    public MethodCall(Expression object, @Nullable Identifier qualifier, SimpleIdentifier methodName, List<Expression> arguments) {
        super(methodName, arguments);
        this.object = object;
        this.qualifier = qualifier;
    }

    @Nullable
    public Identifier getQualifier() {
        return qualifier;
    }

    @Override
    public Expression getCallableName() {
        return new MemberAccess(object, getFunctionName());
    }

    public Expression getObject() {
        return object;
    }

    @Override
    public boolean equals(Object o) {
        if (o == null || getClass() != o.getClass()) return false;
        if (!super.equals(o)) return false;
        MethodCall that = (MethodCall) o;
        return Objects.equals(object, that.object) && Objects.equals(qualifier, that.qualifier);
    }

    @Override
    public int hashCode() {
        return Objects.hash(super.hashCode(), object, qualifier);
    }

    @Override
    public MethodCall clone() {
        MethodCall obj = (MethodCall) super.clone();
        obj.object = object.clone();
        obj.qualifier = qualifier == null ? null : qualifier.clone();
        return obj;
    }
}
