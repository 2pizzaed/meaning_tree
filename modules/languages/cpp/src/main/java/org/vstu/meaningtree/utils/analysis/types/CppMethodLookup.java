package org.vstu.meaningtree.utils.analysis.types;

import org.vstu.meaningtree.nodes.declarations.FunctionDeclaration;
import org.vstu.meaningtree.utils.analysis.symbols.CallResolution;
import org.vstu.meaningtree.nodes.enums.DeclarationModifier;
import org.vstu.meaningtree.nodes.expressions.Identifier;
import org.vstu.meaningtree.nodes.expressions.identifiers.SimpleIdentifier;
import org.vstu.meaningtree.nodes.types.UserType;
import org.vstu.meaningtree.utils.scopes.MethodSearchResult;
import org.vstu.meaningtree.utils.scopes.ScopeTable;
import org.vstu.meaningtree.utils.scopes.TypeHierarchy;

import java.util.*;
import java.util.stream.Collectors;

/** C++ member lookup sets ([class.member.lookup]) for a single receiver. */
final class CppMethodLookup {
    // Nonvirtual edges extend the path; a virtual edge starts at the shared base subobject.
    private record Subobject(UserType type, List<Identifier> path) {}

    private record Lookup(List<FunctionDeclaration> methods, Set<Subobject> subobjects, boolean conflict) {
        static final Lookup EMPTY = new Lookup(List.of(), Set.of(), false);

        Set<Long> declarationIds() {
            return methods.stream().map(FunctionDeclaration::getId).collect(Collectors.toSet());
        }
    }

    private final ScopeTable scope;
    private final TypeHierarchy hierarchy;
    private final SimpleIdentifier name;
    private final Map<Subobject, List<Subobject>> bases = new LinkedHashMap<>();
    private final Map<Subobject, Lookup> lookups = new HashMap<>();

    CppMethodLookup(ScopeTable scope, SimpleIdentifier name) {
        this.scope = scope;
        this.hierarchy = scope.typeHierarchy();
        this.name = name;
    }

    MethodSearchResult find(UserType receiver, UserType qualifier) {
        Subobject root = new Subobject(receiver, List.of(receiver.getQualifiedName()));
        if (!collect(root, new HashSet<>())) return MethodSearchResult.empty();
        Lookup result = Lookup.EMPTY;
        if (qualifier == null) {
            result = lookup(root);
        } else {
            for (Subobject subobject : bases.keySet()) {
                if (subobject.type().hasSameName(qualifier)) result = merge(result, lookup(subobject));
            }
        }
        if (result.conflict()) return new MethodSearchResult(CallResolution.Unresolved.AMBIGUOUS);
        Set<FunctionDeclaration> ambiguousReceivers = result.subobjects().size() <= 1 ? Set.of()
                : result.methods().stream().filter(m -> !m.getModifiers().contains(DeclarationModifier.STATIC))
                .collect(Collectors.toSet());
        return new MethodSearchResult(result.methods(), null, ambiguousReceivers);
    }

    private boolean collect(Subobject object, Set<Identifier> active) {
        if (!active.add(object.type().getQualifiedName())) return false;
        if (!bases.containsKey(object)) {
            List<Subobject> parents = new ArrayList<>();
            for (UserType parent : hierarchy.directParents(object.type())) {
                List<Identifier> path = new ArrayList<>();
                if (!hierarchy.isVirtualParent(object.type(), parent)) path.addAll(object.path());
                path.add(parent.getQualifiedName());
                Subobject base = new Subobject(parent, List.copyOf(path));
                if (!collect(base, active)) return false;
                parents.add(base);
            }
            bases.put(object, parents);
        }
        active.remove(object.type().getQualifiedName());
        return true;
    }

    private Lookup lookup(Subobject object) {
        Lookup cached = lookups.get(object);
        if (cached != null) return cached;
        List<FunctionDeclaration> local = scope.findMembers(object.type(), name);
        Lookup result = local.isEmpty() ? Lookup.EMPTY : new Lookup(local, Set.of(object), false);
        if (local.isEmpty()) {
            for (Subobject base : bases.get(object)) result = merge(result, lookup(base));
        }
        lookups.put(object, result);
        return result;
    }

    private Lookup merge(Lookup left, Lookup right) {
        if (left.subobjects().isEmpty()) return right;
        if (right.subobjects().isEmpty()) return left;
        if (dominatedBy(left.subobjects(), right.subobjects())) return right;
        if (dominatedBy(right.subobjects(), left.subobjects())) return left;
        Set<Subobject> combined = new LinkedHashSet<>(left.subobjects());
        combined.addAll(right.subobjects());
        boolean conflict = left.conflict() || right.conflict() || !left.declarationIds().equals(right.declarationIds());
        return new Lookup(conflict ? List.of() : left.methods(), combined, conflict);
    }

    private boolean dominatedBy(Set<Subobject> from, Set<Subobject> by) {
        return from.stream().allMatch(base -> by.stream().anyMatch(derived -> containsBase(derived, base)));
    }

    private boolean containsBase(Subobject derived, Subobject base) {
        return derived.equals(base) || bases.get(derived).stream().anyMatch(parent -> containsBase(parent, base));
    }
}
