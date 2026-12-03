package org.vstu.meaningtree.utils.scopes;

import org.jetbrains.annotations.NotNull;
import org.vstu.meaningtree.nodes.Declaration;
import org.vstu.meaningtree.nodes.Type;
import org.vstu.meaningtree.nodes.expressions.Identifier;
import org.vstu.meaningtree.nodes.types.UserType;

import java.io.Serializable;
import java.util.*;

/**
 * Объявления пользовательских типов по квалифицированному имени.
 * <p>
 * Ключ — имя, а не {@link Type}: объявление ищут по типу места использования, а он может нести
 * признаки, которых нет у типа объявления ({@code const Foo}, {@code 'Foo'}). Имя от них не
 * зависит, поэтому снимать что-либо перед поиском не нужно.
 */
final class TypeDeclarationIndex implements Serializable {
    private record Entry(UserType type, Declaration declaration) implements Serializable {
    }

    private final Map<Identifier, Entry> byName = new LinkedHashMap<>();

    /**
     * @throws IllegalArgumentException если тип не пользовательский: объявление есть только у
     *                                  класса, структуры, интерфейса или перечисления
     */
    void register(@NotNull Type type, @NotNull Declaration declaration) {
        if (!(type instanceof UserType userType)) {
            throw new IllegalArgumentException("Only user types have declarations: " + type);
        }
        byName.put(userType.getQualifiedName(), new Entry(userType, declaration));
    }

    Optional<Declaration> find(@NotNull Type type) {
        if (!(type instanceof UserType userType)) {
            return Optional.empty();
        }
        return Optional.ofNullable(byName.get(userType.getQualifiedName())).map(Entry::declaration);
    }

    void remove(@NotNull Type type) {
        if (type instanceof UserType userType) {
            byName.remove(userType.getQualifiedName());
        }
    }

    /** Тип объявления — объявление, в порядке регистрации. */
    Map<Type, Declaration> asMap() {
        Map<Type, Declaration> result = new LinkedHashMap<>();
        for (Entry entry : byName.values()) {
            result.put(entry.type(), entry.declaration());
        }
        return Collections.unmodifiableMap(result);
    }
}
