package org.vstu.meaningtree.nodes;

import org.vstu.meaningtree.nodes.expressions.Identifier;
import org.vstu.meaningtree.nodes.interfaces.ScalarType;
import org.vstu.meaningtree.nodes.types.builtin.CharacterType;
import org.vstu.meaningtree.nodes.types.builtin.PointerType;
import org.vstu.meaningtree.nodes.types.containers.ArrayType;

import java.util.Objects;

public abstract class Type extends Identifier {
    private boolean isConst = false;
    private boolean isForwardReference = false;
    private boolean isBoxed = false;

    public boolean isForwardReference() {
        return isForwardReference;
    }

    /**
     * Опережающая ссылка на тип: в Python аннотация записана строкой ({@code x: 'Foo'}), потому
     * что тип в этом месте может быть ещё не объявлен. Другие языки флаг игнорируют.
     */
    public void setForwardReference(boolean forwardReference) {
        isForwardReference = forwardReference;
    }

    /**
     * Значение примитива упаковано в объект: {@code Integer}, а не {@code int}. Различие есть
     * только в языках, где примитив и объект — разные типы (Java): у упакованного значения есть
     * {@code null} и сравнение по ссылке, и только оно годится в параметр обобщённого типа.
     * Остальные языки флаг игнорируют и печатают сам примитив.
     * <p>
     * В отличие от {@link #isConst}, это не квалификатор: {@code int} и {@code Integer} — разные
     * типы и для перегрузок, поэтому {@link #unqualified} флаг сохраняет.
     */
    public boolean isBoxed() {
        return isBoxed;
    }

    /**
     * @throws IllegalArgumentException если тип не скалярный примитив: упаковать можно только
     *                                  число, символ или логическое значение
     */
    public void setBoxed(boolean boxed) {
        if (boxed && !(this instanceof ScalarType)) {
            throw new IllegalArgumentException("Only scalar primitive types can be boxed: " + getClass().getSimpleName());
        }
        isBoxed = boxed;
    }

    public boolean isConst() {
        return isConst;
    }

    // Чтобы не пришлось модифицировать конструкторы остальных типов
    public void setConst(boolean state) {
        isConst = state;
    }

    /**
     * Есть ли у типа квалификаторы верхнего уровня: признаки, которые {@link #equals} различает,
     * а сам тип значения не меняют.
     */
    public boolean isQualified() {
        return isConst || isForwardReference;
    }

    /**
     * Тот же тип без квалификаторов верхнего уровня ({@link #isQualified}). Квалификаторы
     * вложенных типов сохраняются: {@code const int *} и {@code int *} — разные типы.
     *
     * @return этот же экземпляр, если снимать нечего, иначе копию
     */
    public Type unqualified() {
        if (!isQualified()) {
            return this;
        }
        Type copy = clone();
        copy.isConst = false;
        copy.isForwardReference = false;
        return copy;
    }

    /**
     * Один ли это тип, без учёта квалификаторов верхнего уровня. Подходит там, где важен сам тип,
     * а не то, как он записан в объявлении: поиск объявления типа, иерархия, сигнатура
     * перегрузки, преобразования значений. Для сравнения узлов дерева нужен {@link #equals}.
     */
    public boolean sameTypeAs(Type other) {
        return other != null && unqualified().equals(other.unqualified());
    }

    @Override
    public boolean equals(Object o) {
        if (o == null || getClass() != o.getClass()) return false;
        Type that = (Type) o;
        return isConst == that.isConst
                && isForwardReference == that.isForwardReference
                && isBoxed == that.isBoxed;
    }

    @Override
    public int hashCode() {
        return Objects.hash(this.getClass().getName().hashCode(), "meaning_tree_type_node",
                isConst, isForwardReference, isBoxed);
    }

    @Override
    public Type clone() {
        return (Type) super.clone();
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
