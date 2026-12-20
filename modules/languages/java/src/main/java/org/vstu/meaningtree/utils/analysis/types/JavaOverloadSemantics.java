package org.vstu.meaningtree.utils.analysis.types;

import org.vstu.meaningtree.nodes.Type;
import org.vstu.meaningtree.nodes.declarations.FunctionDeclaration;
import org.vstu.meaningtree.nodes.declarations.MethodDeclaration;
import org.vstu.meaningtree.nodes.enums.DeclarationModifier;
import org.vstu.meaningtree.nodes.expressions.identifiers.SimpleIdentifier;
import org.vstu.meaningtree.nodes.interfaces.ScalarType;
import org.vstu.meaningtree.nodes.types.UserType;
import org.vstu.meaningtree.nodes.types.user.Interface;
import org.vstu.meaningtree.utils.scopes.*;

import java.util.ArrayList;
import java.util.List;

public final class JavaOverloadSemantics implements OverloadSemantics {
    @Override public boolean allowsOverloading() { return true; }

    @Override
    public boolean isStrictInvocationConversion(Type argument, Type parameter) {
        boolean primitiveArgument = argument instanceof ScalarType && !argument.isBoxed();
        boolean primitiveParameter = parameter instanceof ScalarType && !parameter.isBoxed();
        return primitiveArgument == primitiveParameter;
    }

    @Override
    public MethodSearchResult findMethods(ScopeTable scope, UserType type, SimpleIdentifier name) {
        TypeHierarchy hierarchy = scope.typeHierarchy();
        List<FunctionDeclaration> members = new ArrayList<>(scope.findMembers(type, name));
        for (UserType ancestor : hierarchy.ancestors(type)) {
            if (ancestor.hasSameName(type)) continue;
            scope.findMembers(ancestor, name).stream()
                    .filter(method -> !method.getModifiers().contains(DeclarationModifier.PRIVATE))
                    .filter(method -> !(ancestor instanceof Interface && method.getModifiers().contains(DeclarationModifier.STATIC)))
                    .forEach(members::add);
        }
        List<FunctionDeclaration> visible = members.stream().filter(candidate -> members.stream()
                .noneMatch(other -> other != candidate && preferred(other, candidate, hierarchy))).toList();
        return new MethodSearchResult(visible);
    }

    @Override
    public MethodSearchResult findSuperMethods(ScopeTable scope, UserType enclosing, SimpleIdentifier name) {
        return scope.typeHierarchy().directParents(enclosing).stream()
                .filter(parent -> !(parent instanceof Interface)).findFirst()
                .map(parent -> findMethods(scope, parent, name)).orElseGet(MethodSearchResult::empty);
    }

    @Override
    public MethodSearchResult findQualifiedMethods(ScopeTable scope, UserType receiver, UserType qualifier,
                                                     SimpleIdentifier name, boolean superReceiver) {
        if (!superReceiver) return MethodSearchResult.empty();
        TypeHierarchy hierarchy = scope.typeHierarchy();
        var parents = hierarchy.directParents(receiver);
        boolean directInterface = parents.stream().anyMatch(p -> p instanceof Interface && p.hasSameName(qualifier));
        boolean redundant = parents.stream().anyMatch(p -> !p.hasSameName(qualifier) && hierarchy.isSubtypeOf(p, qualifier));
        if (!directInterface || redundant) return MethodSearchResult.empty();
        return findMethods(scope, qualifier, name);
    }

    @Override
    public boolean isQualifiedTargetValid(FunctionDeclaration declaration) {
        return !declaration.getModifiers().contains(DeclarationModifier.ABSTRACT)
                && !declaration.getModifiers().contains(DeclarationModifier.STATIC)
                && !declaration.getModifiers().contains(DeclarationModifier.PRIVATE);
    }

    private boolean preferred(FunctionDeclaration other, FunctionDeclaration candidate, TypeHierarchy hierarchy) {
        if (!(other instanceof MethodDeclaration better) || !(candidate instanceof MethodDeclaration worse)
                || better.getOwner() == null || worse.getOwner() == null) return false;
        UserType left = better.getOwner();
        UserType right = worse.getOwner();
        if (left.hasSameName(right)) return false;
        if (!signatureOf(better).equals(signatureOf(worse)) && !better.getOverriddenFrom().contains(worse)) return false;
        if (!(left instanceof Interface) && right instanceof Interface) return true;
        if (left instanceof Interface && !(right instanceof Interface)) return false;
        return hierarchy.isSubtypeOf(left, right) && !hierarchy.isSubtypeOf(right, left);
    }
}
