package org.vstu.meaningtree.utils.analysis.types;

import org.jetbrains.annotations.NotNull;
import org.vstu.meaningtree.nodes.Type;
import org.vstu.meaningtree.nodes.expressions.identifiers.SimpleIdentifier;
import org.vstu.meaningtree.nodes.types.NoReturn;
import org.vstu.meaningtree.nodes.types.UserType;
import org.vstu.meaningtree.nodes.types.builtin.BooleanType;
import org.vstu.meaningtree.nodes.types.builtin.CharacterType;
import org.vstu.meaningtree.nodes.types.builtin.FloatType;
import org.vstu.meaningtree.nodes.types.builtin.IntType;
import org.vstu.meaningtree.nodes.types.builtin.NumericType;
import org.vstu.meaningtree.nodes.types.builtin.PointerType;
import org.vstu.meaningtree.nodes.types.builtin.ReferenceType;
import org.vstu.meaningtree.nodes.types.user.Class;
import org.vstu.meaningtree.utils.analysis.types.conversion.TypeConversionSemantics;
import org.vstu.meaningtree.utils.scopes.OverloadSemantics;
import org.vstu.meaningtree.utils.scopes.MethodSearchResult;
import org.vstu.meaningtree.utils.scopes.ScopeTable;
import org.vstu.meaningtree.utils.scopes.TypeHierarchy;

import java.util.Optional;

/**
 * Перегрузки C++: член потомка скрывает одноимённые члены предков, а лучшее определение
 * выбирается по рангам стандартных преобразований ([over.ics.rank]).
 * <p>
 * Ранг аргумента — точное совпадение, продвижение или преобразование. Ранги сравниваются
 * целиком: {@code f(long)} и {@code f(double)} для аргумента {@code int} — оба преобразования,
 * и вызов неоднозначен, хотя целое к целому «ближе». Внутри ранга преобразования язык различает
 * только три случая: указатель в {@code bool} хуже прочих, ближний базовый класс лучше дальнего,
 * указатель на базовый класс лучше {@code void*}. Внутри точного совпадения ссылка без
 * {@code const} лучше ссылки с {@code const}.
 */
public final class CppOverloadSemantics implements OverloadSemantics {

    /** Ранг стандартного преобразования аргумента в параметр, от лучшего к худшему. */
    public enum Rank {
        /** Тип тот же с точностью до {@code const} и ссылки. */
        EXACT,
        /** {@code char}, {@code short}, {@code bool} и прочие узкие целые в {@code int}; {@code float} в {@code double}. */
        PROMOTION,
        /** Любое другое арифметическое преобразование, к базовому классу, указателя в {@code bool} или {@code void*}. */
        CONVERSION
    }

    @Override
    public boolean allowsOverloading() {
        return true;
    }

    @Override
    public boolean supportsConstMethods() {
        return true;
    }

    @Override
    public Type selfArgumentType(UserType owner, Type inferred) {
        // CppParser представляет имя B в параметре B* как Class даже для struct B.
        Class target = new Class(owner.getQualifiedName());
        target.setConst(owner.isConst());
        return new PointerType(target);
    }

    @Override
    public boolean memberNameHidesInherited() {
        return true;
    }

    @Override
    public MethodSearchResult findMethods(ScopeTable scope, UserType type, SimpleIdentifier name) {
        return new CppMethodLookup(scope, name).find(type, null);
    }

    @Override
    public MethodSearchResult findSuperMethods(ScopeTable scope, UserType enclosing, SimpleIdentifier name) {
        var parents = scope.typeHierarchy().directParents(enclosing);
        return parents.size() == 1 ? findQualifiedMethods(scope, enclosing, parents.iterator().next(), name, true)
                : MethodSearchResult.empty();
    }

    @Override
    public MethodSearchResult findQualifiedMethods(ScopeTable scope, UserType receiver, UserType qualifier,
                                                     SimpleIdentifier name, boolean superReceiver) {
        return new CppMethodLookup(scope, name).find(receiver, qualifier);
    }

    @Override
    public int compareConversions(@NotNull Type argument, @NotNull Type left, @NotNull Type right,
                                  @NotNull TypeHierarchy hierarchy) {
        Type source = referenced(argument);
        Type leftTarget = referenced(left);
        Type rightTarget = referenced(right);
        Optional<Rank> leftRank = rank(source, leftTarget, hierarchy);
        Optional<Rank> rightRank = rank(source, rightTarget, hierarchy);
        if (leftRank.isEmpty() || rightRank.isEmpty()) {
            return 0;
        }
        int byRank = leftRank.get().compareTo(rightRank.get());
        if (byRank != 0) {
            return byRank;
        }
        return switch (leftRank.get()) {
            case EXACT -> compareReferenceBindings(left, right);
            case PROMOTION -> 0;
            case CONVERSION -> compareWithinConversion(source, leftTarget, rightTarget, hierarchy);
        };
    }

    /**
     * [over.ics.rank]/3.2.6: из двух ссылок на один тип лучше та, что без {@code const}.
     * {@code f(int&)} лучше {@code f(const int&)} для переменной {@code int}; а {@code f(int)}
     * и {@code f(const int&)} неразличимы, и вызов неоднозначен.
     */
    private static int compareReferenceBindings(Type left, Type right) {
        if (left instanceof ReferenceType leftReference && right instanceof ReferenceType rightReference) {
            return Boolean.compare(leftReference.getTargetType().isConst(), rightReference.getTargetType().isConst());
        }
        return 0;
    }

    /**
     * Ранг преобразования аргумента в параметр либо пусто, если это не стандартное
     * преобразование, которое здесь умеют ранжировать (пользовательское, неизвестный тип).
     * Ссылка у аргумента и параметра не учитывается: прямая привязка ссылки имеет ранг
     * преобразования того типа, на который она ссылается.
     */
    @NotNull
    public static Optional<Rank> rank(@NotNull Type argument, @NotNull Type parameter,
                                      @NotNull TypeHierarchy hierarchy) {
        Type source = referenced(argument);
        Type target = referenced(parameter);
        if (source.equalsIgnoring(target, TypeConversionSemantics.VALUE_NEUTRAL_MODIFIERS)) {
            return Optional.of(Rank.EXACT);
        }
        if (isArithmetic(source) && isArithmetic(target)) {
            return Optional.of(isPromotion(source, target) ? Rank.PROMOTION : Rank.CONVERSION);
        }
        if (source instanceof PointerType pointer
                && (target instanceof BooleanType || isVoidPointer(target)
                    || ancestorDistance(pointer, target, hierarchy) > 0)) {
            return Optional.of(Rank.CONVERSION);
        }
        if (source instanceof UserType && ancestorDistance(source, target, hierarchy) > 0) {
            return Optional.of(Rank.CONVERSION);
        }
        return Optional.empty();
    }

    /**
     * [conv.prom]: целые уже {@code int} (в том числе символьные и {@code bool}) продвигаются в
     * {@code int}, {@code float} — в {@code double}. В {@code long}, {@code unsigned} или
     * {@code long double} продвижения нет, это уже преобразование.
     */
    private static boolean isPromotion(Type source, Type target) {
        if (target instanceof IntType integer && integer.getBitsize() == 32 && !integer.isUnsigned) {
            return source instanceof BooleanType
                    || (source instanceof IntType || source instanceof CharacterType)
                        && ((NumericType) source).getBitsize() < 32;
        }
        return source instanceof FloatType single && single.getBitsize() == 32
                && target instanceof FloatType wide && wide.getBitsize() == 64;
    }

    /** [over.ics.rank]/4: единственные различия внутри ранга преобразования. */
    private static int compareWithinConversion(Type source, Type left, Type right, TypeHierarchy hierarchy) {
        if (source instanceof PointerType) {
            boolean leftToBool = left instanceof BooleanType;
            boolean rightToBool = right instanceof BooleanType;
            if (leftToBool != rightToBool) {
                return leftToBool ? 1 : -1;
            }
            boolean leftToBase = ancestorDistance(source, left, hierarchy) > 0;
            boolean rightToBase = ancestorDistance(source, right, hierarchy) > 0;
            if (leftToBase && isVoidPointer(right)) {
                return -1;
            }
            if (rightToBase && isVoidPointer(left)) {
                return 1;
            }
        }
        // Ближний базовый класс лучше, только если он сам потомок дальнего: два несвязанных
        // базовых класса при множественном наследовании дают неоднозначность, а не выбор по
        // числу шагов.
        if (classOf(left) instanceof UserType leftClass && classOf(right) instanceof UserType rightClass
                && ancestorDistance(source, left, hierarchy) > 0 && ancestorDistance(source, right, hierarchy) > 0) {
            if (hierarchy.distance(leftClass, rightClass) > 0) {
                return -1;
            }
            if (hierarchy.distance(rightClass, leftClass) > 0) {
                return 1;
            }
        }
        return 0;
    }

    /**
     * Число шагов наследования от класса аргумента до класса параметра; для указателей —
     * между классами, на которые они указывают. {@code -1}, если это не предок или типы не классы.
     */
    private static int ancestorDistance(Type source, Type target, TypeHierarchy hierarchy) {
        if (source instanceof PointerType != target instanceof PointerType) {
            return -1;
        }
        if (classOf(source) instanceof UserType subclass && classOf(target) instanceof UserType ancestor) {
            return hierarchy.distance(subclass, ancestor);
        }
        return -1;
    }

    private static Type classOf(Type type) {
        return type instanceof PointerType pointer ? pointer.getTargetType() : type;
    }

    private static boolean isVoidPointer(Type type) {
        return type instanceof PointerType pointer && pointer.getTargetType() instanceof NoReturn;
    }

    private static boolean isArithmetic(Type type) {
        return type instanceof NumericType || type instanceof BooleanType;
    }

    private static Type referenced(Type type) {
        return type instanceof ReferenceType reference ? reference.getTargetType() : type;
    }
}
