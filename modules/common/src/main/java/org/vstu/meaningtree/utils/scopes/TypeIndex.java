package org.vstu.meaningtree.utils.scopes;

import org.jetbrains.annotations.NotNull;
import org.vstu.meaningtree.nodes.Declaration;
import org.vstu.meaningtree.nodes.Type;
import org.vstu.meaningtree.nodes.declarations.ClassDeclaration;
import org.vstu.meaningtree.nodes.expressions.Identifier;
import org.vstu.meaningtree.nodes.types.UserType;

import java.io.Serializable;
import java.util.*;

class TypeIndex implements Serializable {
    @NotNull
    private final TypeDeclarationIndex typeDeclarations = new TypeDeclarationIndex();

    @NotNull
    private final Map<Identifier, Type> declaredTypes = new HashMap<>();

    @NotNull
    private final TypeHierarchy hierarchy = new TypeHierarchy();

    public Identifier registerType(@NotNull Identifier name, @NotNull Type type) {
        if (!declaredTypes.containsValue(type)) {
            declaredTypes.put(name, type);
            return name;
        }

        for (var pair : declaredTypes.entrySet()) {
            if (pair.getValue().equals(type)) {
                return pair.getKey();
            }
        }
        return name;
    }

    public void registerTypeDeclaration(@NotNull Type type, @NotNull Declaration declaration) {
        typeDeclarations.register(type, declaration);
        registerHierarchy(type, declaration);
    }

    /**
     * Регистрирует рёбра «тип -> предки» в {@link TypeHierarchy}, не трогая индекс объявлений
     * ({@link #typeDeclarations}, {@link #declaredTypes}). В отличие от {@link #registerTypeDeclaration},
     * не зависит от того, в какой области видимости объявлен класс — иерархия предков описывает
     * структуру фрагмента целиком и не подчиняется правилам видимости имён, поэтому вложенные
     * классы должны попадать сюда так же, как классы верхнего уровня.
     */
    public void registerHierarchy(@NotNull Type type, @NotNull Declaration declaration) {
        if (declaration instanceof ClassDeclaration classDeclaration && type instanceof UserType userType) {
            Set<UserType> parents = new LinkedHashSet<>();
            Set<Identifier> virtualParents = new HashSet<>();
            for (int i = 0; i < classDeclaration.getParents().size(); i++) {
                Type parent = classDeclaration.getParents().get(i);
                if (parent instanceof UserType parentUserType) {
                    parents.add(parentUserType);
                    if (classDeclaration.isVirtualParent(i)) virtualParents.add(parentUserType.getQualifiedName());
                }
            }
            hierarchy.register(userType, parents, virtualParents);
        }
    }

    public Optional<Type> findType(@NotNull Identifier name) {
        return Optional.ofNullable(declaredTypes.get(name));
    }

    public Optional<Declaration> findTypeDeclaration(@NotNull Type type) {
        return typeDeclarations.find(type);
    }

    public Map<Identifier, Type> allTypes() {
        return Map.copyOf(declaredTypes);
    }

    public Map<Type, Declaration> allTypeDeclarations() {
        return typeDeclarations.asMap();
    }

    public TypeHierarchy hierarchy() {
        return hierarchy;
    }
}
