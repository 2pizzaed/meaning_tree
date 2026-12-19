package org.vstu.meaningtree.utils.scopes;

import org.jetbrains.annotations.NotNull;
import org.vstu.meaningtree.nodes.expressions.Identifier;
import org.vstu.meaningtree.nodes.types.UserType;

import java.io.Serializable;
import java.util.*;

/**
 * Рёбра «тип -> прямые предки» пользовательских типов.
 * <p>
 * Типы сопоставляются по квалифицированному имени, а не по {@code equals}: о иерархии спрашивают
 * по типу места использования, а он может нести признаки, которых нет у типа объявления
 * ({@code const Foo}). Наружу отдаются типы в том виде, в каком их зарегистрировали.
 */
public class TypeHierarchy implements Serializable {
    private record ParentLink(Identifier parentName, boolean virtualBase) implements Serializable {}

    private final Map<Identifier, UserType> typesByName = new LinkedHashMap<>();
    private final Map<Identifier, List<ParentLink>> parents = new LinkedHashMap<>();

    public void register(@NotNull UserType type, @NotNull Set<UserType> directParents) {
        Map<UserType, Boolean> links = new LinkedHashMap<>();
        directParents.forEach(parent -> links.put(parent, false));
        register(type, links);
    }

    public void register(@NotNull UserType type, @NotNull Map<UserType, Boolean> directParents) {
        Identifier name = type.getQualifiedName();
        List<ParentLink> links = new ArrayList<>();
        typesByName.put(name, type);
        for (var entry : directParents.entrySet()) {
            UserType parent = entry.getKey();
            links.add(new ParentLink(parent.getQualifiedName(), entry.getValue()));
            typesByName.putIfAbsent(parent.getQualifiedName(), parent);
            parents.putIfAbsent(parent.getQualifiedName(), List.of());
        }
        parents.put(name, List.copyOf(links));
    }

    public boolean isVirtualParent(UserType type, UserType parent) {
        return parents.getOrDefault(type.getQualifiedName(), List.of()).stream()
                .anyMatch(link -> link.virtualBase() && link.parentName().equals(parent.getQualifiedName()));
    }

    public Set<UserType> userTypes() {
        return Collections.unmodifiableSet(new LinkedHashSet<>(typesByName.values()));
    }

    public Set<UserType> directParents(@NotNull UserType type) {
        return typesOf(parentNames(type.getQualifiedName()));
    }

    public Set<UserType> ancestors(@NotNull UserType type) {
        return typesOf(ancestorNames(type.getQualifiedName()));
    }

    public Set<UserType> descendants(@NotNull UserType type) {
        Identifier name = type.getQualifiedName();
        Set<Identifier> result = new LinkedHashSet<>();
        for (Identifier candidate : parents.keySet()) {
            if (!candidate.equals(name) && ancestorNames(candidate).contains(name)) {
                result.add(candidate);
            }
        }
        return typesOf(result);
    }

    public boolean isSubtypeOf(@NotNull UserType possibleSubtype, @NotNull UserType possibleParent) {
        Identifier parent = possibleParent.getQualifiedName();
        return possibleSubtype.getQualifiedName().equals(parent)
                || ancestorNames(possibleSubtype.getQualifiedName()).contains(parent);
    }

    /**
     * Число шагов наследования от типа до предка по кратчайшему пути: 0 для самого типа,
     * {@code -1}, если это не предок. Ближний предок для перегрузок лучше дальнего.
     */
    public int distance(@NotNull UserType possibleSubtype, @NotNull UserType possibleParent) {
        Identifier target = possibleParent.getQualifiedName();
        Identifier start = possibleSubtype.getQualifiedName();
        if (start.equals(target)) {
            return 0;
        }
        Set<Identifier> seen = new HashSet<>(Set.of(start));
        List<Identifier> level = List.of(start);
        for (int distance = 1; !level.isEmpty(); distance++) {
            List<Identifier> next = new ArrayList<>();
            for (Identifier name : level) {
                for (Identifier parent : parentNames(name)) {
                    if (parent.equals(target)) {
                        return distance;
                    }
                    if (seen.add(parent)) {
                        next.add(parent);
                    }
                }
            }
            level = next;
        }
        return -1;
    }

    public Map<UserType, Set<UserType>> asMap() {
        Map<UserType, Set<UserType>> result = new LinkedHashMap<>();
        for (Identifier name : parents.keySet()) {
            result.put(typesByName.get(name), typesOf(parentNames(name)));
        }
        return Collections.unmodifiableMap(result);
    }

    private Set<Identifier> ancestorNames(Identifier name) {
        Set<Identifier> result = new LinkedHashSet<>();
        ArrayDeque<Identifier> queue = new ArrayDeque<>(parentNames(name));
        while (!queue.isEmpty()) {
            Identifier current = queue.removeFirst();
            if (result.add(current)) {
                queue.addAll(parentNames(current));
            }
        }
        return result;
    }

    private List<Identifier> parentNames(Identifier type) {
        return parents.getOrDefault(type, List.of()).stream().map(ParentLink::parentName).toList();
    }

    private Set<UserType> typesOf(Collection<Identifier> names) {
        Set<UserType> result = new LinkedHashSet<>();
        for (Identifier name : names) {
            result.add(typesByName.get(name));
        }
        return Collections.unmodifiableSet(result);
    }
}
