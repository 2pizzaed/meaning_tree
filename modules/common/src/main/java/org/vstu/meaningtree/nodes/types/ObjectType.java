package org.vstu.meaningtree.nodes.types;

import org.vstu.meaningtree.nodes.Type;

/**
 * Корень иерархии объектов: {@code Object} в Java, {@code object} в Python. В отличие от
 * {@link UnknownType} тип известен — это любое значение, а не ещё не выведенный тип, — поэтому
 * вывод типов его не заменяет, а анализ преобразований считает допустимым приведение к нему
 * любого значения.
 * <p>
 * Подтипом его пользовательские типы в модели не делаются: {@link UserType} не наследует этот
 * класс, отношение «всё приводится к объекту» — правило анализа, а не иерархия узлов.
 */
public class ObjectType extends Type {
}
