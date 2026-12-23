package org.vstu.meaningtree.utils.analysis.symbols;

import org.vstu.meaningtree.utils.analysis.types.conversion.TypeConversionSemantics;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.vstu.meaningtree.MeaningTree;
import org.vstu.meaningtree.iterators.utils.NodeInfo;
import org.vstu.meaningtree.nodes.Expression;
import org.vstu.meaningtree.nodes.Node;
import org.vstu.meaningtree.nodes.Type;
import org.vstu.meaningtree.nodes.declarations.FunctionDeclaration;
import org.vstu.meaningtree.nodes.declarations.MethodDeclaration;
import org.vstu.meaningtree.nodes.declarations.ObjectConstructorDeclaration;
import org.vstu.meaningtree.nodes.declarations.VariableDeclaration;
import org.vstu.meaningtree.nodes.declarations.components.DeclarationArgument;
import org.vstu.meaningtree.nodes.definitions.ClassDefinition;
import org.vstu.meaningtree.nodes.definitions.MethodDefinition;
import org.vstu.meaningtree.nodes.definitions.components.DefinitionArgument;
import org.vstu.meaningtree.nodes.expressions.ParenthesizedExpression;
import org.vstu.meaningtree.nodes.expressions.calls.ConstructorCall;
import org.vstu.meaningtree.nodes.expressions.calls.FunctionCall;
import org.vstu.meaningtree.nodes.expressions.calls.MethodCall;
import org.vstu.meaningtree.nodes.expressions.newexpr.ObjectNewExpression;
import org.vstu.meaningtree.nodes.interfaces.Callable;
import org.vstu.meaningtree.nodes.statements.CompoundStatement;
import org.vstu.meaningtree.nodes.types.UnknownType;
import org.vstu.meaningtree.nodes.types.UserType;
import org.vstu.meaningtree.nodes.types.builtin.PointerType;
import org.vstu.meaningtree.nodes.types.builtin.ReferenceType;
import org.vstu.meaningtree.utils.analysis.types.SimpleTypeInferrer;
import org.vstu.meaningtree.utils.analysis.types.conversion.ConversionCompatibility;
import org.vstu.meaningtree.utils.analysis.types.conversion.ConversionKind;
import org.vstu.meaningtree.utils.analysis.types.conversion.ConversionSiteKind;
import org.vstu.meaningtree.utils.analysis.types.conversion.TypeConversionAnalyzer;
import org.vstu.meaningtree.nodes.expressions.Identifier;
import org.vstu.meaningtree.nodes.expressions.identifiers.QualifiedIdentifier;
import org.vstu.meaningtree.nodes.expressions.identifiers.SelfReference;
import org.vstu.meaningtree.nodes.expressions.identifiers.SimpleIdentifier;
import org.vstu.meaningtree.nodes.expressions.identifiers.SuperClassReference;
import org.vstu.meaningtree.nodes.enums.DeclarationModifier;
import org.vstu.meaningtree.utils.scopes.MethodSearchResult;
import org.vstu.meaningtree.utils.scopes.OverloadSemantics;
import org.vstu.meaningtree.utils.scopes.ScopeTable;

import java.util.*;

/**
 * Связывает места вызова с декларациями, которые они вызывают.
 *
 * <p>Ссылка ставится только тогда, когда подходящий кандидат ровно один. Ни один вызов не
 * разрешается порядком объявления: если после отбора кандидатов осталось несколько, вызов
 * остаётся несвязанным. Молчаливый выбор «первого попавшегося» был бы хуже отсутствия ответа —
 * потребитель не смог бы отличить достоверную связь от догадки.</p>
 *
 * <p>Класс — единственная реализация отбора кандидатов в проекте. Ей пользуются оба
 * потребителя: постобработка, проставляющая {@link Callable#getResolvedDeclaration()} на всё
 * дерево, и анализ преобразований типов, которому нужен выбранный кандидат для отдельного
 * места вызова. Вторая точка входа существует, чтобы анализ преобразований не зависел от того,
 * выполнялась ли постобработка: {@code TypeConversionAnalyzer} вызывается и напрямую.</p>
 */
public final class OverloadCallResolver {
    private final MeaningTree tree;
    private final ScopeTable scope;
    private final TypeConversionAnalyzer conversions;
    private final OverloadSemantics semantics;

    /**
     * Все callable-декларации дерева. Используются, только когда таблица не проиндексирована —
     * см. {@link #candidates}.
     */
    private final List<FunctionDeclaration> callableDeclarations = new ArrayList<>();

    /**
     * @param conversions правила преобразований исходного языка; по ним отбираются кандидаты,
     *                    которым аргумент подходит без явного приведения
     * @param semantics   правила языка о перегрузках; по ним ранжируются равно допустимые
     *                    кандидаты
     */
    public OverloadCallResolver(@NotNull MeaningTree tree,
                                @NotNull ScopeTable scope,
                                @NotNull TypeConversionAnalyzer conversions,
                                @NotNull OverloadSemantics semantics) {
        this.tree = Objects.requireNonNull(tree);
        this.scope = Objects.requireNonNull(scope);
        this.conversions = Objects.requireNonNull(conversions);
        this.semantics = Objects.requireNonNull(semantics);
        indexCallables();
    }

    /** Проставляет ссылку на декларацию всем вызовам дерева, которые удалось разрешить. */
    public void resolveAll() {
        for (NodeInfo info : tree) {
            if (!(info.node() instanceof Callable call)) {
                continue;
            }
            withSiteScope(info, () -> {
                call.setResolution(resolve(info));
                return null;
            });
        }
    }

    /**
     * Декларация, которую вызывает место вызова.
     * <p>
     * Область видимости на момент вызова метода должна соответствовать месту вызова: отбор
     * опирается на видимые имена и на тип получателя. {@link #resolveAll()} переключает её сам,
     * внешний потребитель обязан сделать это до вызова.
     *
     * @return пусто, если подходящего кандидата нет или их несколько
     */
    public Optional<FunctionDeclaration> resolveCall(@NotNull NodeInfo info) {
        return Optional.ofNullable(resolve(info).declaration());
    }

    private CallResolution resolve(NodeInfo info) {
        if (!(info.node() instanceof Callable call)) {
            return CallResolution.Unresolved.UNKNOWN;
        }

        MethodSearchResult search = candidates(info);
        if (search.failure() != null) {
            return search.failure();
        }
        boolean constReceiver = semantics.supportsConstMethods() && hasConstReceiver(info);
        List<FunctionDeclaration> applicable = new ArrayList<>();
        for (FunctionDeclaration declaration : search.methods()) {
            if (constReceiver && isMutableMethod(declaration)) {
                continue;
            }
            if (mapArguments(call.getArguments(), declaration.getArguments()) != null) {
                applicable.add(declaration);
            }
        }
        CallResolution result = narrow(info, call, applicable);
        if (result.declaration() != null && call instanceof MethodCall method && method.getQualifier() != null
                && !semantics.isQualifiedTargetValid(result.declaration())) {
            return CallResolution.Unresolved.UNKNOWN;
        }
        if (result.declaration() != null && search.ambiguousReceivers().contains(result.declaration())) {
            return CallResolution.Unresolved.AMBIGUOUS;
        }
        return result;
    }

    /**
     * Сужает кандидатов до одного по типам аргументов.
     * <p>
     * Сначала точное совпадение типов, затем допустимые неявные преобразования — так работает
     * разрешение перегрузок в Java и C++: точное совпадение выигрывает у преобразования, даже
     * если подходят оба.
     * <p>
     * Сужение по типам применяется только тогда, когда кандидатов больше одного. Иначе
     * единственный кандидат, у которого не удалось вывести тип аргумента, был бы отвергнут, и
     * заведомо верная связь потерялась бы из-за неполноты вывода типов.
     */
    private CallResolution narrow(NodeInfo info, Callable call, List<FunctionDeclaration> applicable) {
        if (applicable.size() <= 1) {
            return applicable.isEmpty() ? CallResolution.Unresolved.UNKNOWN : new CallResolution.Resolved(applicable.getFirst());
        }

        List<Type> argumentTypes = call.getArguments().stream().map(arg -> argumentType(info, arg)).toList();
        if (argumentTypes.stream().anyMatch(UnknownType.class::isInstance)) return CallResolution.Unresolved.UNKNOWN;

        List<FunctionDeclaration> exact = applicable.stream()
                .filter(declaration -> allArgumentsMatch(call, argumentTypes, declaration, this::isExactMatch))
                .toList();
        // У const-метода преимущество по аргументам может конкурировать с худшей привязкой объекта.
        if (exact.size() == 1 && !(exact.getFirst() instanceof MethodDeclaration method && method.isConst()
                && applicable.stream().anyMatch(OverloadCallResolver::isMutableMethod))) {
            return new CallResolution.Resolved(exact.getFirst());
        }

        List<FunctionDeclaration> convertible = applicable.stream()
                .filter(declaration -> allArgumentsMatch(
                        call, argumentTypes, declaration, this::isImplicitlyCompatible))
                .toList();
        List<FunctionDeclaration> strict = convertible.stream()
                .filter(declaration -> allArgumentsMatch(call, argumentTypes, declaration,
                        (argument, parameter, value) -> semantics.isStrictInvocationConversion(argument, parameter)))
                .toList();
        if (!strict.isEmpty()) {
            convertible = strict;
        }
        if (convertible.size() <= 1) {
            return convertible.isEmpty() ? CallResolution.Unresolved.UNKNOWN : new CallResolution.Resolved(convertible.getFirst());
        }
        Optional<FunctionDeclaration> best = mostSpecific(call, argumentTypes, convertible);
        if (best.isPresent()) return new CallResolution.Resolved(best.get());
        boolean unknown = convertible.stream().flatMap(d -> mapArguments(call.getArguments(), d.getArguments()).stream())
                .anyMatch(t -> t == null || t instanceof UnknownType);
        return unknown ? CallResolution.Unresolved.UNKNOWN : CallResolution.Unresolved.AMBIGUOUS;
    }

    /**
     * Выбирает кандидата, чьи преобразования аргументов язык считает не хуже, чем у любого
     * другого, и хотя бы для одного аргумента строго лучше.
     * <p>
     * Без этого шага {@code f(1)} при перегрузках {@code f(long)} и {@code f(double)} оставался бы
     * неразрешённым: оба преобразования допустимы, и «допустим» — это всё, что о них было
     * известно. Если строго лучшего кандидата нет, вызов остаётся несвязанным: выбор порядком
     * объявления был бы догадкой.
     */
    private Optional<FunctionDeclaration> mostSpecific(Callable call,
                                                       List<Type> argumentTypes,
                                                       List<FunctionDeclaration> candidates) {
        List<FunctionDeclaration> best = new ArrayList<>();
        for (FunctionDeclaration candidate : candidates) {
            boolean betterThanAll = candidates.stream()
                    .filter(other -> other != candidate)
                    .allMatch(other -> comparePreference(call, argumentTypes, candidate, other) < 0);
            if (betterThanAll) {
                best.add(candidate);
            }
        }
        return best.size() == 1 ? Optional.of(best.getFirst()) : Optional.empty();
    }

    /**
     * @return отрицательное, если {@code left} предпочтительнее {@code right} по всем аргументам
     *         и строго лучше хотя бы по одному; иначе неотрицательное
     */
    private int comparePreference(Callable call,
                                  List<Type> argumentTypes,
                                  FunctionDeclaration left,
                                  FunctionDeclaration right) {
        List<Type> leftTargets = mapArguments(call.getArguments(), left.getArguments());
        List<Type> rightTargets = mapArguments(call.getArguments(), right.getArguments());
        if (leftTargets == null || rightTargets == null
                || leftTargets.size() != argumentTypes.size()
                || rightTargets.size() != argumentTypes.size()) {
            return 0;
        }
        if (left instanceof MethodDeclaration method && method.isConst() && isMutableMethod(right)) {
            return 1;
        }
        boolean strictlyBetterSomewhere = isMutableMethod(left)
                && right instanceof MethodDeclaration method && method.isConst();
        for (int index = 0; index < argumentTypes.size(); index++) {
            int verdict = semantics.compareConversions(
                    argumentTypes.get(index), leftTargets.get(index), rightTargets.get(index),
                    scope.typeHierarchy());
            if (verdict > 0) {
                return verdict;
            }
            strictlyBetterSomewhere |= verdict < 0;
        }
        return strictlyBetterSomewhere ? -1 : 0;
    }

    /** Проверка одного аргумента: его тип, тип параметра и само выражение-аргумент. */
    @FunctionalInterface
    private interface ArgumentCheck {
        boolean accepts(Type argument, Type parameter, Expression value);
    }

    private boolean allArgumentsMatch(Callable call,
                                      List<Type> argumentTypes,
                                      FunctionDeclaration declaration,
                                      ArgumentCheck check) {
        List<Type> targets = mapArguments(call.getArguments(), declaration.getArguments());
        if (targets == null || targets.size() != argumentTypes.size()) {
            return false;
        }
        for (int index = 0; index < targets.size(); index++) {
            Expression value = argumentValue(call.getArguments().get(index));
            if (!check.accepts(argumentTypes.get(index), targets.get(index), value)) {
                return false;
            }
        }
        return true;
    }

    /**
     * Тот же тип с точностью до {@code const} и ссылки: {@code int} для {@code int&} — точное
     * совпадение, если ссылку вообще можно привязать к этому аргументу ({@code int&} не
     * принимает литерал {@code 1}).
     */
    private boolean isExactMatch(Type argument, Type parameter, Expression value) {
        if (!dereferenced(argument).equalsIgnoring(
                dereferenced(parameter), TypeConversionSemantics.VALUE_NEUTRAL_MODIFIERS)) {
            return false;
        }
        return !(parameter instanceof ReferenceType) || isImplicitlyCompatible(argument, parameter, value);
    }

    private static Type dereferenced(Type type) {
        return type instanceof ReferenceType reference ? reference.getTargetType() : type;
    }

    /** Выражение нужно правилам языка: {@code int&} принимает переменную, но не литерал. */
    private boolean isImplicitlyCompatible(Type source, Type target, Expression value) {
        return conversions.compatibility(source, target, ConversionKind.IMPLICIT,
                ConversionSiteKind.ARGUMENT, value, scope) == ConversionCompatibility.COMPATIBLE;
    }

    /** Значение аргумента; именованный аргумент несёт его внутри себя. */
    private static Expression argumentValue(Expression argument) {
        return argument instanceof DefinitionArgument definitionArgument
                ? definitionArgument.getInitialExpression()
                : argument;
    }

    private Type argumentType(NodeInfo info, Expression argument) {
        Expression value = argumentValue(argument);
        while (value instanceof ParenthesizedExpression parens) {
            value = parens.getExpression();
        }
        if (value instanceof SelfReference) {
            UserType owner = enclosingClassType(info);
            if (owner != null) {
                if (inConstMethod(info)) {
                    owner = (UserType) owner.freshClone();
                    owner.setConst(true);
                }
                return semantics.selfArgumentType(owner, infer(value));
            }
        }
        return infer(value);
    }

    /** Типы параметров выбранной декларации в порядке аргументов вызова. */
    @Nullable
    public List<Type> resolveArgumentTargets(@NotNull NodeInfo info) {
        if (!(info.node() instanceof Callable call)) {
            return null;
        }
        return resolveCall(info)
                .map(declaration -> mapArguments(call.getArguments(), declaration.getArguments()))
                .orElse(null);
    }

    /**
     * Кандидаты этого места вызова: то, что действительно видно отсюда.
     * <p>
     * Свободные функции берутся из ближайшей видимой группы {@link ScopeTable}, а не перебором
     * всех деклараций дерева по имени: перебор считал бы видимыми одновременно и вложенную
     * функцию, и затенённую ею внешнюю, а заодно и декларации из соседних недоступных областей.
     * Методы и конструкторы лексической видимости не имеют — они ищутся по владельцу и его
     * предкам.
     */
    @NotNull
    private MethodSearchResult candidates(NodeInfo info) {
        if (scope.overloadGroups().isEmpty()) {
            // Таблицу не индексировали (OverloadIndexer не запускали) — отбирать по видимости
            // не из чего. Обход дерева здесь заведомо грубее, но лучше, чем отказ от разрешения
            // всех вызовов: TypeConversionAnalyzer вызывается и напрямую, без конвейера.
            return new MethodSearchResult(callableDeclarations.stream().filter(declaration -> matchesCall(info, declaration)).toList());
        }

        Node call = info.node();
        if (call instanceof ConstructorCall constructorCall) {
            UserType enclosing = enclosingClassType(info);
            return constructorCall.isBaseClassCall() && enclosing != null
                    ? semantics.findSuperConstructors(scope, enclosing, constructorCall.getOwner())
                    : constructorsOf(constructorCall.getOwner());
        }
        if (call instanceof ObjectNewExpression newExpression) {
            return constructorsOf(newExpression.getType());
        }
        if (call instanceof MethodCall methodCall) {
            Receiver receiver = receiver(info, methodCall.getObject());
            MethodSearchResult members;
            if (methodCall.getQualifier() != null) {
                boolean superReceiver = methodCall.getObject() instanceof SuperClassReference;
                UserType owner = superReceiver ? enclosingClassType(info)
                        : receiver.searchFrom().isEmpty() ? null : receiver.searchFrom().getFirst();
                Type qualifier = scope.findType(methodCall.getQualifier()).orElse(null);
                members = owner != null && qualifier instanceof UserType qualified
                        ? semantics.findQualifiedMethods(scope, owner, qualified, methodCall.getFunctionName(), superReceiver)
                        : MethodSearchResult.empty();
            } else if (methodCall.getObject() instanceof SuperClassReference) {
                UserType enclosing = enclosingClassType(info);
                members = enclosing == null ? MethodSearchResult.empty()
                        : semantics.findSuperMethods(scope, enclosing, methodCall.getFunctionName());
            } else {
                members = receiver.searchFrom().isEmpty() ? MethodSearchResult.empty()
                        : findMethods(receiver.searchFrom().getFirst(), methodCall.getFunctionName());
            }
            // Через имя класса вызывается только статический метод: в Java иначе не скомпилируется,
            // а в Python A.f(obj) передаёт self явно, и аргументы с параметрами разъехались бы.
            return receiver.className() && members.failure() == null
                    ? new MethodSearchResult(members.methods().stream().filter(OverloadCallResolver::isStatic).toList()) : members;
        }
        if (call instanceof FunctionCall functionCall
                && functionCall.getCallableName() instanceof QualifiedIdentifier qualified) {
            // C++ A::f(): поиск в названном классе. Внутри метода потомка так вызывается и
            // нестатический метод предка (без диспетчеризации), поэтому статичность не проверяется.
            if (!(scope.findType(qualified.getScope()).orElse(null) instanceof UserType owner)) {
                return MethodSearchResult.empty();
            }
            UserType enclosing = enclosingClassType(info);
            return enclosing != null && scope.typeHierarchy().isSubtypeOf(enclosing, owner)
                    ? semantics.findQualifiedMethods(scope, enclosing, owner, qualified.getMember(), false)
                    : findMethods(owner, qualified.getMember());
        }
        if (call instanceof FunctionCall functionCall && functionCall.hasFunctionName()) {
            SimpleIdentifier name = functionCall.getFunctionName();
            // Вызов без получателя внутри класса — обращение к собственному методу, и найденный
            // член скрывает одноимённую свободную функцию. В Python тело класса из метода не
            // видно: f() там — всегда функция модуля.
            ClassDefinition enclosingClass = nearestParent(info, ClassDefinition.class);
            if (enclosingClass != null && semantics.bareCallSeesClassMembers()) {
                MethodSearchResult members =
                        findMethods(enclosingClass.getDeclaration().getTypeNode(), name);
                if (!members.methods().isEmpty() || members.failure() != null) {
                    return members;
                }
            }
            return new MethodSearchResult(scope.findVisibleFunctionGroup(name)
                    .map(group -> List.copyOf(group.declarations()))
                    .orElse(List.of()));
        }
        return MethodSearchResult.empty();
    }

    /**
     * Где искать метод, вызванный на {@code object}.
     *
     * @param searchFrom ближайший уровень классов, с которого начинается поиск члена; пусто,
     *                   если тип получателя неизвестен
     * @param className  получатель — само имя класса ({@code A.f()}), а не объект
     */
    private record Receiver(List<UserType> searchFrom, boolean className) {
        static final Receiver UNKNOWN = new Receiver(List.of(), false);
    }

    /**
     * {@code this}/{@code self} — объект охватывающего класса; {@code super} (в Python разбор
     * даёт тот же узел для {@code super()}) — поиск с прямых предков охватывающего класса; имя класса, не
     * занятое переменной, — статический вызов; иначе — выведенный тип выражения.
     */
    private Receiver receiver(NodeInfo info, Expression object) {
        if (object instanceof SuperClassReference) {
            UserType own = enclosingClassType(info);
            return own == null ? Receiver.UNKNOWN : new Receiver(List.copyOf(scope.typeHierarchy().directParents(own)), false);
        }
        if (object instanceof SelfReference) {
            UserType own = enclosingClassType(info);
            return own == null ? Receiver.UNKNOWN : new Receiver(List.of(own), false);
        }
        Type type = receiverType(object);
        if (type instanceof UserType userType) {
            return new Receiver(List.of(userType), false);
        }
        if (type instanceof UnknownType && object instanceof SimpleIdentifier name
                && scope.findDeclaration(name, VariableDeclaration.class).isEmpty()
                && scope.findType(name).orElse(null) instanceof UserType classType) {
            return new Receiver(List.of(classType), true);
        }
        return Receiver.UNKNOWN;
    }

    @Nullable
    private static UserType enclosingClassType(NodeInfo info) {
        ClassDefinition enclosing = nearestParent(info, ClassDefinition.class);
        return enclosing == null ? null : enclosing.getDeclaration().getTypeNode();
    }

    private static boolean isMutableMethod(FunctionDeclaration declaration) {
        return declaration instanceof MethodDeclaration method && !(method instanceof ObjectConstructorDeclaration)
                && !method.isConst() && !isStatic(method);
    }

    private static boolean inConstMethod(NodeInfo info) {
        MethodDefinition method = nearestParent(info, MethodDefinition.class);
        return method != null && method.getDeclaration().isConst();
    }

    private boolean hasConstReceiver(NodeInfo info) {
        if (info.node() instanceof MethodCall call && !(call.getObject() instanceof SelfReference)
                && !(call.getObject() instanceof SuperClassReference)) {
            return receiverType(call.getObject()).isConst();
        }
        return inConstMethod(info);
    }

    private static boolean isStatic(FunctionDeclaration declaration) {
        return declaration.getModifiers().contains(DeclarationModifier.STATIC);
    }

    /** Available methods before argument matching and overload selection. */
    public MethodSearchResult findMethods(@NotNull UserType type, @NotNull SimpleIdentifier name) {
        return semantics.findMethods(scope, type, name);
    }

    /**
     * Конструкторы владельца. Если язык наследует конструкторы
     * ({@link OverloadSemantics#constructorsInherited()}) и своих у класса нет, — конструкторы
     * ближайшего уровня предков, где они есть.
     */
    @NotNull
    private MethodSearchResult constructorsOf(@Nullable Type owner) {
        return owner instanceof UserType user ? semantics.findConstructors(scope, user) : MethodSearchResult.empty();
    }

    private void indexCallables() {
        Set<FunctionDeclaration> seen = Collections.newSetFromMap(new IdentityHashMap<>());
        for (NodeInfo info : tree) {
            if (info.node() instanceof FunctionDeclaration declaration && seen.add(declaration)) {
                callableDeclarations.add(declaration);
            }
        }
    }

    /** Может ли объявление вообще относиться к этому месту вызова, без учёта аргументов. */
    private boolean matchesCall(NodeInfo info, FunctionDeclaration declaration) {
        Node call = info.node();
        if (call instanceof ConstructorCall constructorCall) {
            return declaration instanceof ObjectConstructorDeclaration constructor
                    && constructor.getOwner() != null
                    && constructor.getOwner().hasSameName(constructorCall.getOwner());
        }
        if (call instanceof ObjectNewExpression newExpression) {
            return declaration instanceof ObjectConstructorDeclaration constructor
                    && constructor.getOwner() != null
                    && constructor.getOwner().hasSameName(newExpression.getType());
        }
        if (call instanceof MethodCall methodCall) {
            if (!(declaration instanceof MethodDeclaration method)
                    || !method.getName().equals(methodCall.getFunctionName())) {
                return false;
            }
            return method.getOwner() != null && receiver(info, methodCall.getObject()).searchFrom().stream()
                    .anyMatch(owner -> method.getOwner().hasSameName(owner));
        }
        if (call instanceof FunctionCall functionCall) {
            if (!functionCall.hasFunctionName()
                    || !declaration.getName().equals(functionCall.getFunctionName())) {
                return false;
            }
            if (!(declaration instanceof MethodDeclaration method)) {
                return true;
            }
            if (!semantics.bareCallSeesClassMembers()) {
                return false;
            }
            // Вызов без получателя внутри класса — обращение к собственному методу, поэтому
            // кандидатами становятся только методы охватывающего класса.
            ClassDefinition enclosingClass = nearestParent(info, ClassDefinition.class);
            return enclosingClass != null
                    && method.getOwner() != null
                    && method.getOwner().hasSameName(enclosingClass.getDeclaration().getTypeNode());
        }
        return false;
    }

    /**
     * Класс, в котором ищется метод. Через ссылку и указатель метод вызывается у самого объекта;
     * указатель снимается без проверки оператора: C++-парсер записывает {@code p->f()} тем же
     * {@link MethodCall}, что и {@code p.f()}, а у указателя других методов нет.
     */
    private Type receiverType(Expression object) {
        Type type = infer(object);
        if (type instanceof ReferenceType reference) {
            type = reference.getTargetType();
        }
        if (type instanceof PointerType pointer) {
            type = pointer.getTargetType();
        }
        return type;
    }

    private Type infer(Expression expression) {
        return expression == null ? new UnknownType() : SimpleTypeInferrer.inference(expression, scope);
    }

    /** Разрешение кандидатов идёт в области самого вызова, а не там, где его нашёл обход. */
    private <T> T withSiteScope(NodeInfo info, java.util.function.Supplier<T> action) {
        return scope.inScopeOf(info, action);
    }

    private static <T extends Node> T nearestParent(NodeInfo info, Class<T> type) {
        for (NodeInfo current = info.parent(); current != null; current = current.parent()) {
            if (type.isInstance(current.node())) {
                return type.cast(current.node());
            }
        }
        return null;
    }

    /**
     * Сопоставляет аргументы вызова параметрам объявления с учётом позиционных, именованных,
     * умолчательных и variadic-параметров.
     *
     * @return типы параметров в порядке аргументов вызова либо {@code null}, если вызов этому
     *         объявлению не подходит: не хватает обязательного параметра, имя не найдено,
     *         параметр занят дважды или в вызове есть распаковка
     */
    @Nullable
    private static List<Type> mapArguments(@NotNull List<Expression> arguments,
                                          @NotNull List<DeclarationArgument> parameters) {
        List<Type> mapped = new ArrayList<>(arguments.size());
        Set<Integer> usedParameters = new HashSet<>();
        int nextPositional = 0;

        for (Expression argument : arguments) {
            if (argument instanceof DefinitionArgument definitionArgument
                    && (definitionArgument.isListUnpacking() || definitionArgument.isDictUnpacking())) {
                return null;
            }

            int parameterIndex;
            if (argument instanceof DefinitionArgument definitionArgument
                    && definitionArgument.hasVisibleName()) {
                parameterIndex = findNamedParameter(parameters, definitionArgument);
            } else {
                while (nextPositional < parameters.size() && usedParameters.contains(nextPositional)) {
                    nextPositional++;
                }
                parameterIndex = nextPositional;
                if (parameterIndex < parameters.size()
                        && !parameters.get(parameterIndex).isListUnpacking()) {
                    nextPositional++;
                }
            }

            if (parameterIndex < 0 || parameterIndex >= parameters.size()) {
                return null;
            }
            DeclarationArgument parameter = parameters.get(parameterIndex);
            if (parameter.isDictUnpacking()
                    || argument instanceof DefinitionArgument && parameter.isListUnpacking()) {
                return null;
            }
            if (!parameter.isListUnpacking() && !usedParameters.add(parameterIndex)) {
                return null;
            }
            mapped.add(parameter.isListUnpacking() ? parameter.getElementType() : parameter.getType());
        }

        for (int index = 0; index < parameters.size(); index++) {
            DeclarationArgument parameter = parameters.get(index);
            if (!usedParameters.contains(index)
                    && !parameter.hasInitialExpression()
                    && !parameter.isListUnpacking()
                    && !parameter.isDictUnpacking()) {
                return null;
            }
        }
        return mapped;
    }

    private static int findNamedParameter(@NotNull List<DeclarationArgument> parameters,
                                          @NotNull DefinitionArgument argument) {
        for (int index = 0; index < parameters.size(); index++) {
            DeclarationArgument parameter = parameters.get(index);
            if (parameter.hasName() && parameter.getName().equals(argument.getName())) {
                return index;
            }
        }
        return -1;
    }
}
