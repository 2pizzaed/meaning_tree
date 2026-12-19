package org.vstu.meaningtree.nodes.interfaces;

import org.jetbrains.annotations.Nullable;
import org.vstu.meaningtree.nodes.Expression;
import org.vstu.meaningtree.nodes.declarations.FunctionDeclaration;
import org.vstu.meaningtree.utils.analysis.symbols.CallResolution;

import java.util.List;

public interface Callable {
    /**
     * @return возвращает выражение, обозначающее имя вызываемой сущности (например, обращение к методу как полю объекта)
     */
    Expression getCallableName();
    List<Expression> getArguments();

    CallResolution getResolution();

    void setResolution(CallResolution resolution);

    /**
     * Декларация, к которой относится вызов, если анализ определил её однозначно.
     * <p>
     * {@code null} означает «не определено», а не «не существует»: вызов может ссылаться на
     * сущность вне разбираемого фрагмента, а перегруженное имя — не давать единственного
     * подходящего кандидата. Оба случая штатные.
     *
     * @return декларация вызываемой сущности или {@code null}
     */
    @Nullable
    default FunctionDeclaration getResolvedDeclaration() {
        return getResolution().declaration();
    }

    /**
     * Связывает вызов с декларацией. Вызывается проходом разрешения вызовов; сам узел эту
     * ссылку не выводит.
     */
    default void setResolvedDeclaration(@Nullable FunctionDeclaration declaration) {
        setResolution(declaration == null ? CallResolution.Unresolved.UNKNOWN : new CallResolution.Resolved(declaration));
    }
}
