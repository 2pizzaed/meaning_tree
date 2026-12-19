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
    private final Map<Identifier, UserType> typesByName = new LinkedHashMap<>();
    private final Map<Identifier, Set<Identifier>> parentNames = new LinkedHashMap<>();
    private final Map<Identifier, Set<Identifier>> virtualParentNames = new LinkedHashMap<>();

    public void register(@NotNull UserType type, @NotNull Set<UserType> parents) {
        register(type, parents, Set.of());
    }

    public void register(@NotNull UserType type, @NotNull Set<UserType> parents, @NotNull Set<Identifier> virtualParents) {
        Identifier name = type.getQualifiedName();
        Set<Identifier> names = new LinkedHashSet<>();
        parents.forEach(parent -> names.add(parent.getQualifiedName()));
        if (!names.containsAll(virtualParents)) throw new IllegalArgumentException("Virtual parent must be a direct parent");
        typesByName.put(name, type);
        for (UserType parent : parents) {
            typesByName.putIfAbsent(parent.getQualifiedName(), parent);
            parentNames.putIfAbsent(parent.getQualifiedName(), new LinkedHashSet<>());
        }
        parentNames.put(name, names);
        virtualParentNames.put(name, Set.copyOf(virtualParents));
    }

    public boolean isVirtualParent(UserType type, UserType parent) {
        return virtualParentNames.getOrDefault(type.getQualifiedName(), Set.of()).contains(parent.getQualifiedName());
    }

    public Set<UserType> userTypes() {
        return Collections.unmodifiableSet(new LinkedHashSet<>(typesByName.values()));
    }

    public Set<UserType> directParents(@NotNull UserType type) {
        return typesOf(parentNames.getOrDefault(type.getQualifiedName(), Set.of()));
    }

    public Set<UserType> ancestors(@NotNull UserType type) {
        return typesOf(ancestorNames(type.getQualifiedName()));
    }

    public Set<UserType> descendants(@NotNull UserType type) {
        Identifier name = type.getQualifiedName();
        Set<Identifier> result = new LinkedHashSet<>();
        for (Identifier candidate : parentNames.keySet()) {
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
                for (Identifier parent : parentNames.getOrDefault(name, Set.of())) {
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
        for (var entry : parentNames.entrySet()) {
            result.put(typesByName.get(entry.getKey()), typesOf(entry.getValue()));
        }
        return Collections.unmodifiableMap(result);
    }

    private Set<Identifier> ancestorNames(Identifier name) {
        Set<Identifier> result = new LinkedHashSet<>();
        ArrayDeque<Identifier> queue = new ArrayDeque<>(parentNames.getOrDefault(name, Set.of()));
        while (!queue.isEmpty()) {
            Identifier current = queue.removeFirst();
            if (result.add(current)) {
                queue.addAll(parentNames.getOrDefault(current, Set.of()));
            }
        }
        return result;
    }

    private Set<UserType> typesOf(Collection<Identifier> names) {
        Set<UserType> result = new LinkedHashSet<>();
        for (Identifier name : names) {
            result.add(typesByName.get(name));
        }
        return Collections.unmodifiableSet(result);
    }
}
