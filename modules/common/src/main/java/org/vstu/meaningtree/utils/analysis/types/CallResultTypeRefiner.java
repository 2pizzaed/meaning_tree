package org.vstu.meaningtree.utils.analysis.types;

import org.jetbrains.annotations.NotNull;
import org.vstu.meaningtree.MeaningTree;
import org.vstu.meaningtree.iterators.utils.NodeInfo;
import org.vstu.meaningtree.nodes.Type;
import org.vstu.meaningtree.nodes.declarations.VariableDeclaration;
import org.vstu.meaningtree.nodes.declarations.components.VariableDeclarator;
import org.vstu.meaningtree.nodes.interfaces.Callable;
import org.vstu.meaningtree.nodes.types.UnknownType;
import org.vstu.meaningtree.utils.scopes.ScopeTable;

import java.util.Objects;

/**
 * Тип неявного объявления, инициализированного вызовом, который разрешился только после разбора.
 * <p>
 * Python-парсер выводит тип {@code q = p.moved(1)} сразу при разборе, когда вызов метода ещё не
 * связан с декларацией: метод виден по владельцу, а не лексически, и по имени его не найти. Тип
 * результата {@link SimpleTypeInferrer} берёт из {@code resolvedDeclaration}, которую проставляет
 * {@code OverloadCallResolver} — уже после разбора. Этот проход повторяет вывод для таких
 * объявлений.
 * <p>
 * Касается только языков, где объявление вводит присваивание ({@code AssignmentBinding.LOCAL}):
 * там {@link UnknownType} объявления означает «тип не выведен». В Java и C++ он означает явный
 * {@code var} / {@code auto}, и его нужно сохранить.
 */
public final class CallResultTypeRefiner {
    private final MeaningTree tree;
    private final ScopeTable scope;

    public CallResultTypeRefiner(@NotNull MeaningTree tree, @NotNull ScopeTable scope) {
        this.tree = Objects.requireNonNull(tree);
        this.scope = Objects.requireNonNull(scope);
    }

    /** @return уточнён ли тип хотя бы одного объявления */
    public boolean refine() {
        boolean changed = false;
        for (NodeInfo info : tree) {
            if (info.node() instanceof VariableDeclaration declaration) {
                changed |= refine(declaration, info);
            }
        }
        return changed;
    }

    private boolean refine(VariableDeclaration declaration, NodeInfo info) {
        if (!(declaration.getType() instanceof UnknownType)
                || declaration.getDeclarators().length != 1) {
            return false;
        }
        VariableDeclarator declarator = declaration.getFirstDeclarator();
        // Только вызов: вывод для него не имеет побочных эффектов, в отличие от выражений,
        // по которым SimpleTypeInferrer дописывает типы операндов в таблицу
        if (!(declarator.getRValue() instanceof Callable)) {
            return false;
        }
        return scope.inScopeOf(info, () -> {
            Type known = scope.getVariableType(declarator.getIdentifier());
            if (known != null && !(known instanceof UnknownType)) {
                // Имя уже получило тип по другому присваиванию: его не перебиваем
                return false;
            }
            Type inferred = SimpleTypeInferrer.inference(declarator.getRValue(), scope);
            if (inferred instanceof UnknownType) {
                return false;
            }
            Type type = (Type) inferred.freshClone();
            type.remap(declaration.getType());
            declaration.setType(type);
            if (declarator.getRealType() instanceof UnknownType) {
                declarator.setRealType((Type) inferred.freshClone());
            }
            scope.changeVariableType(declarator.getIdentifier(), (Type) inferred.freshClone(), false);
            return true;
        });
    }
}
