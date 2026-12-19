package org.vstu.meaningtree.utils.analysis.symbols;

import org.jetbrains.annotations.Nullable;
import org.vstu.meaningtree.iterators.utils.NodeReference;
import org.vstu.meaningtree.nodes.declarations.FunctionDeclaration;

import java.io.Serializable;
import java.util.Objects;

/** Analysis metadata; the resolved declaration is a nonstructural reference. */
public sealed interface CallResolution extends Serializable {
    record Resolved(@NodeReference FunctionDeclaration declaration) implements CallResolution {
        public Resolved {
            Objects.requireNonNull(declaration);
        }
    }

    enum Unresolved implements CallResolution {
        /** Analysis has not run or could not establish a more specific result. */
        UNKNOWN,
        AMBIGUOUS,
        RECEIVER_DEPENDENT
    }

    @Nullable
    default FunctionDeclaration declaration() {
        return this instanceof Resolved resolved ? resolved.declaration() : null;
    }
}
