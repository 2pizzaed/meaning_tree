package org.vstu.meaningtree.utils.scopes;

import org.vstu.meaningtree.utils.analysis.types.conversion.TypeConversionSemantics;
import org.jetbrains.annotations.NotNull;
import org.vstu.meaningtree.nodes.Type;
import org.vstu.meaningtree.nodes.types.ObjectType;
import org.vstu.meaningtree.nodes.types.TypeModifier;
import org.vstu.meaningtree.nodes.types.UserType;
import org.vstu.meaningtree.nodes.types.builtin.CharacterType;
import org.vstu.meaningtree.nodes.types.builtin.FloatType;
import org.vstu.meaningtree.nodes.types.builtin.NumericType;
import org.vstu.meaningtree.nodes.types.builtin.PointerType;
import org.vstu.meaningtree.nodes.interfaces.ScalarType;
import org.vstu.meaningtree.nodes.declarations.FunctionDeclaration;
import org.vstu.meaningtree.nodes.declarations.MethodDeclaration;
import org.vstu.meaningtree.nodes.declarations.ObjectConstructorDeclaration;
import org.vstu.meaningtree.nodes.expressions.Identifier;
import org.vstu.meaningtree.nodes.expressions.identifiers.SimpleIdentifier;
import org.vstu.meaningtree.nodes.declarations.components.DeclarationArgument;

import java.util.*;

/**
 * Правила языка о том, что считать перегрузкой.
 * <p>
 * Языки расходятся не в деталях, а в самом наличии перегрузок: в Java и C++ одноимённые
 * объявления с разными сигнатурами сосуществуют, а в Python второй {@code def} того же имени
 * просто затеняет первый — во время исполнения остаётся одна функция. Без этого различия
 * повторные Python-определения были бы приняты за перегрузку, которой в исходном коде нет.
 */
public interface OverloadSemantics {
    /**
     * Признаки параметра, которые не входят в сигнатуру: {@code void f(int)} и
     * {@code void f(const int)} в C++ — одна функция, {@code final} у параметра в Java на
     * переопределение не влияет.
     */
    Set<TypeModifier> SIGNATURE_NEUTRAL_MODIFIERS = Set.of(TypeModifier.CONST, TypeModifier.FORWARD_REFERENCE);

    /**
     * Могут ли одноимённые объявления сосуществовать как разные перегрузки.
     *
     * @return {@code false}, если позднее объявление затеняет раннее и живой остаётся
     *         последняя декларация
     */
    boolean allowsOverloading();

    default boolean supportsConstMethods() {
        return false;
    }

    /** Тип ссылки на текущий объект при передаче в качестве аргумента. */
    default Type selfArgumentType(UserType owner, Type inferred) {
        return inferred;
    }

    /**
     * Скрывает ли член класса одноимённые члены предков при вызове по имени.
     * <p>
     * В Java перегрузки предка остаются кандидатами рядом с методами потомка, исключается только
     * переопределённый метод. В C++ поиск имени останавливается на первом классе, где имя
     * объявлено: {@code B::f(int)} скрывает {@code A::f(double)}, и {@code b->f(1.5)} вызывает
     * {@code B::f}. В Python атрибут ищется по цепочке классов, и вызывается первый найденный.
     *
     * @return {@code true}, если кандидаты берутся только из ближайшего класса, где имя есть
     */
    default boolean memberNameHidesInherited() {
        return false;
    }

    /** Available methods before argument matching and overload selection. */
    default MethodSearchResult findMethods(ScopeTable scope, UserType type, SimpleIdentifier name) {
        return findMethods(scope, List.of(type), name);
    }

    default MethodSearchResult findSuperMethods(ScopeTable scope, UserType enclosing, SimpleIdentifier name) {
        return findMethods(scope, List.copyOf(scope.typeHierarchy().directParents(enclosing)), name);
    }

    default MethodSearchResult findQualifiedMethods(ScopeTable scope, UserType receiver, UserType qualifier,
                                                      SimpleIdentifier name, boolean superReceiver) {
        return scope.typeHierarchy().isSubtypeOf(receiver, qualifier)
                ? findMethods(scope, qualifier, name) : MethodSearchResult.empty();
    }

    default boolean isQualifiedTargetValid(FunctionDeclaration declaration) {
        return true;
    }

    default MethodSearchResult findMethods(ScopeTable scope, List<UserType> firstLevel, SimpleIdentifier name) {
        List<UserType> level = firstLevel.stream().filter(Objects::nonNull).toList();
        if (level.isEmpty() || name == null) {
            return MethodSearchResult.empty();
        }
        List<FunctionDeclaration> result = new ArrayList<>();
        Set<FunctionDeclaration> overridden = new HashSet<>();
        Set<Identifier> visited = new HashSet<>();
        while (!level.isEmpty()) {
            List<UserType> next = new ArrayList<>();
            boolean found = false;
            for (UserType type : level) {
                if (!visited.add(type.getQualifiedName())) {
                    continue;
                }
                for (FunctionDeclaration member : scope.findMembers(type, name)) {
                    found = true;
                    if (!overridden.contains(member)) {
                        result.add(member);
                    }
                    if (member instanceof MethodDeclaration method) {
                        overridden.addAll(method.getOverriddenFrom());
                    }
                }
                next.addAll(scope.typeHierarchy().directParents(type));
            }
            if (found && memberNameHidesInherited()) {
                break;
            }
            level = next;
        }
        return new MethodSearchResult(result);
    }

    /**
     * Видит ли вызов без получателя внутри метода члены охватывающего класса. В Java и C++
     * {@code f()} в методе — обращение к методу класса, и найденный член скрывает одноимённую
     * свободную функцию. В Python тело класса из метода не видно: метод вызывается только через
     * {@code self}, а {@code f()} — всегда функция модуля.
     */
    default boolean bareCallSeesClassMembers() {
        return true;
    }

    /**
     * Наследуются ли конструкторы. В Java и C++ нет: у класса свои конструкторы, а
     * {@code using A::A;} разбор не поддерживает. В Python {@code __init__} — обычный атрибут:
     * {@code B(1)} без своего {@code __init__} вызывает {@code __init__} ближайшего предка.
     */
    default boolean constructorsInherited() {
        return false;
    }

    default MethodSearchResult findConstructors(ScopeTable scope, UserType type) {
        Set<Identifier> visited = new HashSet<>();
        List<UserType> level = List.of(type);
        while (!level.isEmpty()) {
            List<FunctionDeclaration> result = new ArrayList<>();
            List<UserType> next = new ArrayList<>();
            for (UserType current : level) {
                if (visited.add(current.getQualifiedName())) {
                    scope.findMembers(current).stream()
                            .filter(ObjectConstructorDeclaration.class::isInstance)
                            .forEach(result::add);
                    next.addAll(scope.typeHierarchy().directParents(current));
                }
            }
            if (!result.isEmpty() || !constructorsInherited()) return new MethodSearchResult(result);
            level = next;
        }
        return MethodSearchResult.empty();
    }

    default MethodSearchResult findSuperConstructors(ScopeTable scope, UserType enclosing, Type owner) {
        return owner instanceof UserType user ? findConstructors(scope, user) : MethodSearchResult.empty();
    }

    /**
     * Сигнатура в том виде, в каком язык различает по ней перегрузки.
     * <p>
     * Возвращаемый тип по умолчанию не входит: ни Java, ни C++, ни Python не позволяют
     * перегружать по нему. Метод существует, чтобы язык, который это позволяет, мог включить
     * его, не трогая сам проход индексации.
     * <p>
     * Признаки из {@link #SIGNATURE_NEUTRAL_MODIFIERS} у параметров сняты.
     */
    @NotNull
    default List<Type> signatureOf(@NotNull FunctionDeclaration declaration) {
        return declaration.getArguments().stream()
                .map(DeclarationArgument::getType)
                .map(type -> type == null ? null : type.without(SIGNATURE_NEUTRAL_MODIFIERS))
                .toList();
    }

    /** Whether an already compatible argument conversion belongs to the first applicability phase. */
    default boolean isStrictInvocationConversion(@NotNull Type argument, @NotNull Type parameter) {
        return true;
    }

    /**
     * Какое из двух допустимых преобразований аргумента язык считает лучшим при выборе
     * перегрузки.
     * <p>
     * Без этого сравнения все допустимые преобразования равнозначны, и вызов {@code f(1)} при
     * перегрузках {@code f(long)} и {@code f(double)} остаётся неразрешённым, хотя и Java, и C++
     * выбирают здесь {@code long}. Возвращать «оба одинаковы» там, где язык на самом деле
     * различает, — значит терять достоверную связь.
     * <p>
     * Умолчание: сохранение категории важнее ширины (целое к целому лучше, чем целое к
     * дробному), а внутри категории лучше меньшее расширение. Для классов лучше ближний предок:
     * {@code g(B)} для аргумента-потомка {@code B} лучше {@code g(A)}. C++ сравнивает иначе — по
     * рангам, и переопределяет метод в своих правилах ({@code CppOverloadSemantics}).
     *
     * @return отрицательное, если лучше {@code left}; положительное, если {@code right}; ноль,
     *         если язык эти преобразования не различает
     */
    default int compareConversions(@NotNull Type argument, @NotNull Type left, @NotNull Type right,
                                   @NotNull TypeHierarchy hierarchy) {
        long leftCost = conversionCost(argument, left, hierarchy);
        long rightCost = conversionCost(argument, right, hierarchy);
        return Long.compare(leftCost, rightCost);
    }

    /**
     * Стоимость преобразования: меньше — лучше, {@link Long#MAX_VALUE} — язык не берётся
     * ранжировать. Разные непревращаемые пары получают одну и ту же максимальную стоимость и
     * потому считаются неразличимыми, а не произвольно упорядоченными.
     */
    private static long conversionCost(Type argument, Type target, TypeHierarchy hierarchy) {
        if (argument.equalsIgnoring(target, TypeConversionSemantics.VALUE_NEUTRAL_MODIFIERS)) {
            return 0;
        }
        if (target instanceof ObjectType) {
            return objectCost(argument);
        }
        Type argumentClass = argument;
        Type targetClass = target;
        if (argument instanceof PointerType argumentPointer && target instanceof PointerType targetPointer) {
            argumentClass = argumentPointer.getTargetType();
            targetClass = targetPointer.getTargetType();
        }
        if (argumentClass instanceof UserType subclass && targetClass instanceof UserType ancestor) {
            int distance = hierarchy.distance(subclass, ancestor);
            return distance < 0 ? Long.MAX_VALUE : distance;
        }
        if (!(argument instanceof NumericType source) || !(target instanceof NumericType destination)) {
            return Long.MAX_VALUE;
        }
        int categoryPenalty = sameCategory(argument, target) ? 0 : 1000;
        // Упаковка/распаковка учитывается при сравнении оставшихся кандидатов.
        int boxingPenalty = argument.isBoxed() == target.isBoxed() ? 0 : 10_000;
        int width = destination.getBitsize() - source.getBitsize();
        // Сужение хуже любого расширения: оно теряет значение, а не только точность.
        return categoryPenalty + boxingPenalty + (width < 0 ? 100_000 - width : width);
    }

    /**
     * Стоимость приведения к {@link ObjectType} — корню иерархии, то есть самого общего из
     * допустимых преобразований. Она больше любого расстояния до предка и любого расширения
     * числа: {@code f(A)} лучше {@code f(Object)} для потомка {@code A}, {@code f(long)} лучше
     * {@code f(Object)} для {@code int}. Примитив перед этим упаковывается, поэтому для него
     * объект дороже обёртки ({@code f(Integer)} лучше {@code f(Object)} для {@code int}), а
     * уже упакованное значение приводится к объекту без распаковки и дешевле её
     * ({@code f(Object)} лучше {@code f(int)} для {@code Integer}: JLS 15.12.2 сначала ищет
     * метод без упаковки и распаковки).
     */
    private static long objectCost(Type argument) {
        boolean primitive = argument instanceof ScalarType && !argument.isBoxed();
        // 5 000 — между расширением числа (меньше 2 000) и упаковкой (10 000)
        return 5_000 + (primitive ? 10_000 : 0);
    }

    private static boolean sameCategory(Type left, Type right) {
        return left instanceof FloatType == right instanceof FloatType
                && left instanceof CharacterType == right instanceof CharacterType;
    }

    /** Перегрузка по сигнатуре, перегрузки предков видны: Java. */
    static OverloadSemantics bySignature() {
        return () -> true;
    }

    /** Затенение вместо перегрузки, атрибут ищется до первого класса, где он есть: Python. */
    static OverloadSemantics shadowing() {
        return new OverloadSemantics() {
            @Override
            public boolean allowsOverloading() {
                return false;
            }

            @Override
            public boolean memberNameHidesInherited() {
                return true;
            }

            @Override
            public boolean constructorsInherited() {
                return true;
            }

            @Override
            public boolean bareCallSeesClassMembers() {
                return false;
            }
        };
    }
}
