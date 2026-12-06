package org.vstu.meaningtree.utils.analysis.types.conversion;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.vstu.meaningtree.nodes.Expression;
import org.vstu.meaningtree.nodes.Type;
import org.vstu.meaningtree.nodes.types.TypeModifier;
import org.vstu.meaningtree.nodes.types.builtin.ReferenceType;
import org.vstu.meaningtree.utils.scopes.ScopeTable;

import java.util.Optional;
import java.util.Set;

/**
 * Уточнение общих правил преобразования правилами конкретного языка.
 * <p>
 * Пустой результат передаёт решение общим правилам; присутствующий — окончателен, включая
 * {@link ConversionCompatibility#INCOMPATIBLE}.
 * <p>
 * Кроме самих типов правило получает место преобразования и само значение: без них нельзя
 * выразить контекстные правила языков. В Java, например, {@code byte small = 1;} допустим как
 * сужение константного выражения при инициализации, но тот же переход в вызове запрещён — то
 * есть ответ зависит от {@code siteKind} и от того, константа ли справа.
 */
@FunctionalInterface
public interface TypeConversionSemantics {
    /**
     * Признаки, которые не меняют набор значений типа и поэтому не влияют на преобразование:
     * {@code const int} принимает и отдаёт те же значения, что {@code int}.
     */
    Set<TypeModifier> VALUE_NEUTRAL_MODIFIERS = Set.of(TypeModifier.CONST, TypeModifier.FORWARD_REFERENCE);

    /**
     * @param siteKind место преобразования либо {@code null}, если проверка выполняется вне
     *                 конкретного места (прямой вызов API проверки типов)
     * @param value    преобразуемое выражение либо {@code null}, если оно недоступно
     */
    @NotNull
    Optional<ConversionCompatibility> overrideCompatibility(
            @NotNull Type source,
            @NotNull Type target,
            @NotNull ConversionKind kind,
            @Nullable ConversionSiteKind siteKind,
            @Nullable Expression value,
            @NotNull ScopeTable scope);

    /**
     * Может ли значение типа {@code target} получить литерал {@code null} ({@code None},
     * {@code nullptr}). Литерал отдельного типа не имеет — вывод типов даёт ему неизвестный, —
     * поэтому решение принимается по самому целевому типу.
     * <p>
     * По умолчанию {@link ConversionCompatibility#UNKNOWN}: без правил языка нельзя сказать,
     * ссылочный ли тип.
     */
    @NotNull
    default ConversionCompatibility nullCompatibility(@NotNull Type target) {
        return ConversionCompatibility.UNKNOWN;
    }

    /**
     * Можно ли привязать ссылку {@code target} к значению типа {@code source}. Ссылки есть
     * только в C++: там {@code T&} требует объект того же типа или потомка, а временное значение
     * принимает лишь {@code const T&}.
     * <p>
     * По умолчанию ответ тот же, что для преобразования в тип, на который ссылка указывает.
     *
     * @param source     тип значения; сам может быть ссылкой
     * @param underlying ответ для преобразования {@code source} в {@code target.getTargetType()}
     */
    @NotNull
    default ConversionCompatibility referenceCompatibility(
            @NotNull Type source,
            @NotNull ReferenceType target,
            @NotNull ConversionKind kind,
            @Nullable Expression value,
            @NotNull ScopeTable scope,
            @NotNull ConversionCompatibility underlying) {
        return underlying;
    }

    static TypeConversionSemantics common() {
        return (source, target, kind, siteKind, value, scope) -> Optional.empty();
    }
}
