package org.vstu.meaningtree.utils.analysis.types;

import org.vstu.meaningtree.nodes.Type;
import org.vstu.meaningtree.nodes.declarations.FunctionDeclaration;
import org.vstu.meaningtree.nodes.declarations.ObjectConstructorDeclaration;
import org.vstu.meaningtree.utils.analysis.symbols.CallResolution;
import org.vstu.meaningtree.nodes.expressions.Identifier;
import org.vstu.meaningtree.nodes.expressions.identifiers.SimpleIdentifier;
import org.vstu.meaningtree.nodes.types.UserType;
import org.vstu.meaningtree.utils.scopes.*;

import java.util.*;
import java.util.function.Function;

public final class PythonOverloadSemantics implements OverloadSemantics {
    @Override public boolean allowsOverloading() { return false; }
    @Override public boolean memberNameHidesInherited() { return true; }
    @Override public boolean bareCallSeesClassMembers() { return false; }
    @Override public boolean constructorsInherited() { return true; }

    @Override
    public MethodSearchResult findMethods(ScopeTable scope, UserType type, SimpleIdentifier name) {
        return new MethodSearchResult(firstMethods(mro(scope.typeHierarchy(), type), t -> scope.findMembers(t, name)));
    }

    @Override
    public MethodSearchResult findSuperMethods(ScopeTable scope, UserType enclosing, SimpleIdentifier name) {
        return superLookup(scope, enclosing, t -> scope.findMembers(t, name));
    }

    @Override
    public MethodSearchResult findConstructors(ScopeTable scope, UserType type) {
        return new MethodSearchResult(firstMethods(mro(scope.typeHierarchy(), type), t -> constructors(scope, t)));
    }

    @Override
    public MethodSearchResult findSuperConstructors(ScopeTable scope, UserType enclosing, Type owner) {
        return superLookup(scope, enclosing, t -> constructors(scope, t));
    }

    private static List<FunctionDeclaration> constructors(ScopeTable scope, UserType type) {
        return scope.findMembers(type).stream().filter(ObjectConstructorDeclaration.class::isInstance).toList();
    }

    private static List<FunctionDeclaration> firstMethods(List<UserType> order,
                                                           Function<UserType, List<FunctionDeclaration>> members) {
        if (order != null) {
            for (UserType type : order) {
                List<FunctionDeclaration> result = members.apply(type);
                if (!result.isEmpty()) return result;
            }
        }
        return List.of();
    }

    private static MethodSearchResult superLookup(ScopeTable scope, UserType enclosing,
                                                    Function<UserType, List<FunctionDeclaration>> members) {
        List<UserType> receivers = new ArrayList<>(List.of(enclosing));
        receivers.addAll(scope.typeHierarchy().descendants(enclosing));
        List<FunctionDeclaration> target = null;
        boolean unknown = false;
        for (UserType receiver : receivers) {
            List<UserType> order = mro(scope.typeHierarchy(), receiver);
            if (order == null) {
                unknown = true;
                continue;
            }
            int after = 0;
            while (after < order.size() && !order.get(after).hasSameName(enclosing)) after++;
            List<FunctionDeclaration> result = firstMethods(order.subList(Math.min(after + 1, order.size()), order.size()), members);
            if (result.isEmpty()) {
                unknown = true;
            } else if (target == null) {
                target = result;
            } else if (!target.stream().map(FunctionDeclaration::getId).toList()
                    .equals(result.stream().map(FunctionDeclaration::getId).toList())) {
                return new MethodSearchResult(CallResolution.Unresolved.RECEIVER_DEPENDENT);
            }
        }
        return unknown || target == null ? MethodSearchResult.empty() : new MethodSearchResult(target);
    }

    private static List<UserType> mro(TypeHierarchy hierarchy, UserType type) {
        return linearize(hierarchy, type, new HashMap<>(), new HashSet<>());
    }

    private static List<UserType> linearize(TypeHierarchy hierarchy, UserType type,
                                             Map<Identifier, List<UserType>> cache, Set<Identifier> active) {
        Identifier name = type.getQualifiedName();
        if (cache.containsKey(name)) return cache.get(name);
        if (!active.add(name)) return null;
        List<UserType> parents = List.copyOf(hierarchy.directParents(type));
        List<List<UserType>> sequences = new ArrayList<>();
        for (UserType parent : parents) {
            List<UserType> order = linearize(hierarchy, parent, cache, active);
            if (order == null) return null;
            sequences.add(new ArrayList<>(order));
        }
        sequences.add(new ArrayList<>(parents));
        List<UserType> result = new ArrayList<>(List.of(type));
        while (sequences.stream().anyMatch(s -> !s.isEmpty())) {
            UserType head = sequences.stream().filter(s -> !s.isEmpty()).map(List::getFirst)
                    .filter(candidate -> sequences.stream().noneMatch(s -> s.stream().skip(1).anyMatch(candidate::hasSameName)))
                    .findFirst().orElse(null);
            if (head == null) return null;
            result.add(head);
            for (List<UserType> sequence : sequences) {
                if (!sequence.isEmpty() && sequence.getFirst().hasSameName(head)) sequence.removeFirst();
            }
        }
        active.remove(name);
        cache.put(name, result);
        return result;
    }
}
