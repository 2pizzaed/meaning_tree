package org.vstu.meaningtree.nodes.expressions.pointers;

import org.vstu.meaningtree.nodes.Expression;
import org.vstu.meaningtree.nodes.expressions.Identifier;
import org.vstu.meaningtree.nodes.expressions.calls.MethodCall;
import org.vstu.meaningtree.nodes.expressions.identifiers.SimpleIdentifier;

import java.util.List;

/**
 * Вызов метода объекта, на который указывает получатель: {@code p->f(x)} в C++. То же, что
 * {@code (*p).f(x)}; для полей так же устроен {@link PointerMemberAccess}.
 * <p>
 * Анализ работает с ним как с любым {@link MethodCall}: тип получателя-указателя он
 * разыменовывает сам. Отдельный узел нужен печати, иначе C++ получал {@code p.f(x)}. Языки без
 * указателей печатают его обычным вызовом метода.
 */
public class PointerMethodCall extends MethodCall {
    public PointerMethodCall(Expression object, SimpleIdentifier methodName, Expression... arguments) {
        super(object, methodName, arguments);
    }

    public PointerMethodCall(Expression object, SimpleIdentifier methodName, List<Expression> arguments) {
        super(object, methodName, arguments);
    }

    public PointerMethodCall(Expression object, Identifier qualifier, SimpleIdentifier methodName, List<Expression> arguments) {
        super(object, qualifier, methodName, arguments);
    }

    @Override
    public Expression getCallableName() {
        return new PointerMemberAccess(getObject(), getFunctionName());
    }

    @Override
    public PointerMethodCall clone() {
        return (PointerMethodCall) super.clone();
    }
}
