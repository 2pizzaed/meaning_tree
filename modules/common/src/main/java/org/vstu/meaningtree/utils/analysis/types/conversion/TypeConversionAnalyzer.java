package org.vstu.meaningtree.utils.analysis.types.conversion;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.vstu.meaningtree.MeaningTree;
import org.vstu.meaningtree.nodes.Expression;
import org.vstu.meaningtree.nodes.Type;
import org.vstu.meaningtree.nodes.expressions.literals.NullLiteral;
import org.vstu.meaningtree.nodes.types.GenericUserType;
import org.vstu.meaningtree.nodes.types.NoReturn;
import org.vstu.meaningtree.nodes.types.ObjectType;
import org.vstu.meaningtree.nodes.types.TypeModifier;
import org.vstu.meaningtree.nodes.types.UnknownType;
import org.vstu.meaningtree.nodes.types.UserType;
import org.vstu.meaningtree.nodes.types.builtin.*;
import org.vstu.meaningtree.utils.scopes.OverloadSemantics;
import org.vstu.meaningtree.utils.scopes.ScopeLookupMode;
import org.vstu.meaningtree.utils.scopes.ScopeTable;

import java.util.Objects;
import java.util.Optional;

/** Checks language-aware compatibility of explicit and implicit type conversions. */
public class TypeConversionAnalyzer {
    private final TypeConversionSemantics semantics;

    /**
     * Правила перегрузок нужны не самой проверке типов, а разрешению вызова, без которого не
     * узнать тип параметра в месте аргумента. Держать их здесь дешевле, чем требовать от каждого
     * вызывающего собирать те же правила отдельно.
     */
    private final OverloadSemantics overloadSemantics;

    public TypeConversionAnalyzer() {
        this(TypeConversionSemantics.common());
    }

    public TypeConversionAnalyzer(@NotNull TypeConversionSemantics semantics) {
        this(semantics, OverloadSemantics.bySignature());
    }

    public TypeConversionAnalyzer(@NotNull TypeConversionSemantics semantics,
                                  @NotNull OverloadSemantics overloadSemantics) {
        this.semantics = Objects.requireNonNull(semantics, "semantics must not be null");
        this.overloadSemantics = Objects.requireNonNull(overloadSemantics, "overloadSemantics must not be null");
    }

    /** Правила перегрузок, с которыми построен анализатор. */
    @NotNull
    public OverloadSemantics overloadSemantics() {
        return overloadSemantics;
    }

    /**
     * Доказано ли, что преобразование допустимо.
     * <p>
     * Неизвестный ответ здесь равен {@code false}: «не доказано допустимо». Там, где важно
     * отличить пробел анализа от запрета языка, нужен {@link #compatibility}.
     */
    public boolean isCompatible(
            @NotNull Type source,
            @NotNull Type target,
            @NotNull ConversionKind kind) {
        return isCompatible(source, target, kind, new ScopeTable());
    }

    public boolean isCompatible(
            @NotNull Type source,
            @NotNull Type target,
            @NotNull ConversionKind kind,
            @NotNull ScopeTable scope) {
        return compatibility(source, target, kind, null, null, scope) == ConversionCompatibility.COMPATIBLE;
    }

    /**
     * Полный ответ о преобразовании: разрешено, запрещено или неизвестно.
     *
     * @param siteKind место преобразования либо {@code null} при проверке вне конкретного места
     * @param value    преобразуемое выражение либо {@code null}, если оно недоступно
     */
    @NotNull
    public ConversionCompatibility compatibility(
            @NotNull Type source,
            @NotNull Type target,
            @NotNull ConversionKind kind,
            @Nullable ConversionSiteKind siteKind,
            @Nullable Expression value,
            @NotNull ScopeTable scope) {
        Objects.requireNonNull(source, "source must not be null");
        Objects.requireNonNull(target, "target must not be null");
        Objects.requireNonNull(kind, "kind must not be null");
        Objects.requireNonNull(scope, "scope must not be null");

        // Неизвестный тип отсекается до языковых правил: ни одно из них не может обоснованно
        // высказаться о типе, которого анализ не вывел.
        if (target instanceof UnknownType) {
            return ConversionCompatibility.UNKNOWN;
        }
        // У литерала null нет своего типа (вывод даёт неизвестный), поэтому он узнаётся по
        // выражению, а ответ зависит только от целевого типа
        if (value instanceof NullLiteral) {
            return target.isNullable()
                    ? ConversionCompatibility.COMPATIBLE
                    : semantics.nullCompatibility(target);
        }
        if (source instanceof UnknownType) {
            return ConversionCompatibility.UNKNOWN;
        }
        // Привязка ссылки разбирается до снятия ссылки с источника: что значение само ссылочного
        // типа (переменная-ссылка, вызов функции, возвращающей ссылку), языку важно
        if (target instanceof ReferenceType reference) {
            ConversionCompatibility underlying =
                    compatibility(source, reference.getTargetType(), kind, siteKind, value, scope);
            return semantics.referenceCompatibility(source, reference, kind, value, scope, underlying);
        }
        // Значение ссылки — объект, на который она указывает: int& r передаётся как int
        if (source instanceof ReferenceType reference) {
            return compatibility(reference.getTargetType(), target, kind, siteKind, value, scope);
        }
        Optional<ConversionCompatibility> object = objectCompatibility(source, target, kind);
        if (object.isPresent()) {
            return object.get();
        }
        if (source.isNullable() || target.isNullable()) {
            return nullableCompatibility(source, target, kind, siteKind, value, scope);
        }
        return semantics.overrideCompatibility(source, target, kind, siteKind, value, scope)
                .orElseGet(() -> commonCompatibility(source, target, kind, scope));
    }

    /**
     * {@link TypeModifier#NULLABLE} добавляет к значениям типа {@code null}, поэтому сводится к
     * преобразованию самих типов:
     * <ul>
     *     <li>{@code T} или {@code T?} в {@code U?} — как {@code T} в {@code U};</li>
     *     <li>{@code T?} в {@code U}, который {@code null} принимает по правилам языка (ссылочный
     *     тип в Java), — тоже;</li>
     *     <li>{@code T?} в прочий {@code U} — неизвестно: допустимо, только если значение в этом
     *     месте уже проверено на {@code null}, а это вопрос анализа потока, а не типов.</li>
     * </ul>
     */
    private ConversionCompatibility nullableCompatibility(
            Type source,
            Type target,
            ConversionKind kind,
            @Nullable ConversionSiteKind siteKind,
            @Nullable Expression value,
            ScopeTable scope) {
        if (source.isNullable() && !target.isNullable()
                && semantics.nullCompatibility(target) != ConversionCompatibility.COMPATIBLE) {
            return ConversionCompatibility.UNKNOWN;
        }
        return compatibility(source.without(TypeModifier.NULLABLE), target.without(TypeModifier.NULLABLE),
                kind, siteKind, value, scope);
    }

    /** Performs a non-mutating pass over all supported value-transfer sites. */
    public TypeConversionReport analyze(@NotNull MeaningTree tree, @NotNull ScopeTable scope) {
        Objects.requireNonNull(tree, "tree must not be null");
        Objects.requireNonNull(scope, "scope must not be null");
        return new TypeConversionSiteAnalyzer(this, tree, scope).analyze();
    }

    private ConversionCompatibility commonCompatibility(Type source, Type target, ConversionKind kind, ScopeTable scope) {
        return inheritanceCompatibility(source, target, kind, scope)
                .orElseGet(() -> commonlyAllowed(source, target, kind)
                        ? ConversionCompatibility.COMPATIBLE
                        : ConversionCompatibility.INCOMPATIBLE);
    }

    /**
     * Преобразование между классами одной иерархии — общее для Java, C++ и Python:
     * <ul>
     *     <li>к предку — допустимо всегда: объект подкласса и есть объект предка (в C++ по
     *     значению — со срезкой, через указатель — без неё);</li>
     *     <li>к потомку — только явно: объект предка может им не быть;</li>
     *     <li>между несвязанными классами неявно — недопустимо, но только если все предки
     *     исходного класса объявлены во фрагменте. Предок из библиотеки ({@code extends
     *     Exception}) мог бы оказаться и целевым типом, поэтому иначе ответ — «неизвестно».</li>
     * </ul>
     * В C++ правило проходит и через один уровень указателя: {@code B*} к {@code A*}. Обобщённые
     * типы связаны иерархией без учёта аргументов, и проверить аргументы она не может.
     *
     * @return пусто, если это не преобразование между разными пользовательскими типами
     */
    private Optional<ConversionCompatibility> inheritanceCompatibility(
            Type source, Type target, ConversionKind kind, ScopeTable scope) {
        if (source instanceof PointerType sourcePointer && target instanceof PointerType targetPointer) {
            source = sourcePointer.getTargetType();
            target = targetPointer.getTargetType();
        }
        if (!(source instanceof UserType sourceClass) || !(target instanceof UserType targetClass)
                || sourceClass.hasSameName(targetClass)) {
            return Optional.empty();
        }
        boolean generic = sourceClass instanceof GenericUserType || targetClass instanceof GenericUserType;
        if (scope.isSubtypeOf(sourceClass, targetClass)) {
            return Optional.of(generic ? ConversionCompatibility.UNKNOWN : ConversionCompatibility.COMPATIBLE);
        }
        if (scope.isSubtypeOf(targetClass, sourceClass)) {
            if (kind == ConversionKind.IMPLICIT) {
                return Optional.of(ConversionCompatibility.INCOMPATIBLE);
            }
            return Optional.of(generic ? ConversionCompatibility.UNKNOWN : ConversionCompatibility.COMPATIBLE);
        }
        // Явное приведение к несвязанному типу в Java допустимо, если это интерфейс, — оставляем
        // вопрос открытым, а не разбираем виды типов
        if (kind == ConversionKind.IMPLICIT && hierarchyIsComplete(sourceClass, scope)) {
            return Optional.of(ConversionCompatibility.INCOMPATIBLE);
        }
        return Optional.of(ConversionCompatibility.UNKNOWN);
    }

    /**
     * Преобразования с {@link ObjectType} — корнем иерархии объектов:
     * <ul>
     *     <li>к объекту — допустимо любое значение, кроме отсутствия значения ({@code void}).
     *     Примитив Java при этом упаковывается, но в контексте присваивания и вызова это
     *     разрешено; дороже ли такое преобразование других, решает
     *     {@link org.vstu.meaningtree.utils.scopes.OverloadSemantics#compareConversions};</li>
     *     <li>от объекта к другому типу — только явно: неявно сужать до класса или примитива
     *     нельзя, а явное приведение проверяется во время исполнения.</li>
     * </ul>
     *
     * @return пусто, если объекта среди типов нет
     */
    private static Optional<ConversionCompatibility> objectCompatibility(
            Type source, Type target, ConversionKind kind) {
        Type sourceShape = source.without(TypeModifier.NULLABLE);
        Type targetShape = target.without(TypeModifier.NULLABLE);
        if (targetShape instanceof ObjectType) {
            return Optional.of(sourceShape instanceof NoReturn
                    ? ConversionCompatibility.INCOMPATIBLE
                    : ConversionCompatibility.COMPATIBLE);
        }
        if (sourceShape instanceof ObjectType) {
            if (targetShape instanceof NoReturn) {
                return Optional.of(ConversionCompatibility.INCOMPATIBLE);
            }
            return Optional.of(kind == ConversionKind.EXPLICIT
                    ? ConversionCompatibility.COMPATIBLE
                    : ConversionCompatibility.INCOMPATIBLE);
        }
        return Optional.empty();
    }

    /** Объявлены ли во фрагменте сам класс и все его предки: только тогда их список полон. */
    private static boolean hierarchyIsComplete(UserType type, ScopeTable scope) {
        if (scope.findTypeDeclaration(type, ScopeLookupMode.GLOBAL).isEmpty()) {
            return false;
        }
        for (UserType ancestor : scope.ancestors(type)) {
            if (scope.findTypeDeclaration(ancestor, ScopeLookupMode.GLOBAL).isEmpty()) {
                return false;
            }
        }
        return true;
    }

    private boolean commonlyAllowed(Type source, Type target, ConversionKind kind) {
        if (source.equalsIgnoring(target, TypeConversionSemantics.VALUE_NEUTRAL_MODIFIERS)) {
            return true;
        }
        if (source instanceof BooleanType || target instanceof BooleanType) {
            return false;
        }
        if (!(source instanceof NumericType sourceNumeric)
                || !(target instanceof NumericType targetNumeric)) {
            return false;
        }
        if (kind == ConversionKind.EXPLICIT) {
            return true;
        }
        if (source instanceof FloatType) {
            return target instanceof FloatType
                    && targetNumeric.getBitsize() >= sourceNumeric.getBitsize();
        }
        if (target instanceof FloatType) {
            return true;
        }
        if (source instanceof CharacterType) {
            if (target instanceof CharacterType) {
                return targetNumeric.getBitsize() >= sourceNumeric.getBitsize();
            }
            if (target instanceof IntType targetInt) {
                return targetInt.isUnsigned
                        ? targetInt.getBitsize() >= sourceNumeric.getBitsize()
                        : targetInt.getBitsize() > sourceNumeric.getBitsize();
            }
        }
        if (source instanceof IntType sourceInt && target instanceof IntType targetInt) {
            if (sourceInt.isUnsigned == targetInt.isUnsigned) {
                return targetInt.getBitsize() >= sourceInt.getBitsize();
            }
            return sourceInt.isUnsigned
                    && !targetInt.isUnsigned
                    && targetInt.getBitsize() > sourceInt.getBitsize();
        }
        return false;
    }
}
