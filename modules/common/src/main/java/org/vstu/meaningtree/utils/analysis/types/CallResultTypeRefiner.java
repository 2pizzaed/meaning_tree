package org.vstu.meaningtree.utils.analysis.types;

import org.jetbrains.annotations.NotNull;
import org.vstu.meaningtree.MeaningTree;
import org.vstu.meaningtree.iterators.utils.NodeInfo;
import org.vstu.meaningtree.nodes.Type;
import org.vstu.meaningtree.nodes.declarations.VariableDeclaration;
import org.vstu.meaningtree.nodes.declarations.components.VariableDeclarator;
import org.vstu.meaningtree.nodes.interfaces.Callable;
import org.vstu.meaningtree.nodes.types.UnknownType;
import org.vstu.meaningtree.utils.scopes.AssignmentBinding;
import org.vstu.meaningtree.utils.scopes.ScopeTable;

import java.util.Objects;

/**
 * Уточняет тип результата вызова после разрешения перегрузок.
 * <p>
 * Python-парсер выводит тип {@code q = p.moved(1)} сразу при разборе, когда вызов метода ещё не
 * связан с декларацией: метод виден по владельцу, а не лексически, и по имени его не найти. Тип
 * результата {@link SimpleTypeInferrer} берёт из {@code resolvedDeclaration}, которую проставляет
 * {@code OverloadCallResolver} — уже после разбора. Этот проход повторяет вывод для таких
 * объявлений.
 * <p>
 * Тип самой переменной меняется только в языках, где объявление вводит присваивание ({@code AssignmentBinding.LOCAL}):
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
                changed |= scope.inScopeOf(info, () -> refine(declaration));
            }
        }
        return changed;
    }

    private boolean refine(VariableDeclaration declaration) {
        VariableDeclarator[] declarators = declaration.getDeclarators();
        boolean inferVariable = scope.getAssignmentBinding() == AssignmentBinding.LOCAL
                && declaration.getType() instanceof UnknownType && declarators.length == 1;
        for (VariableDeclarator declarator : declarators) {
            if (!(declarator.getRValue() instanceof Callable call)) {
                continue;
            }
            if (!inferVariable && (call.getResolvedDeclaration() == null
                    || !(declarator.getRealType() instanceof UnknownType))) {
                continue;
            }
            Type inferred = SimpleTypeInferrer.inference(declarator.getRValue(), scope);
            if (inferred instanceof UnknownType) {
                continue;
            }
            if (declarator.getRealType() instanceof UnknownType) {
                SimpleTypeInferrer.updateRealType(declarator, inferred);
            }
            if (!inferVariable) {
                continue;
            }
            // Имя уже могло получить тип по другому присваиванию.
            Type known = scope.getVariableType(declarator.getIdentifier());
            if (known != null && !(known instanceof UnknownType)) {
                return false;
            }
            Type type = (Type) inferred.freshClone();
            type.remap(declaration.getType());
            declaration.setType(type);
            scope.changeVariableType(declarator.getIdentifier(), (Type) inferred.freshClone(), false);
            return true;
        }
        return false;
    }
}
