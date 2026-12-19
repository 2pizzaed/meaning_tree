package org.vstu.meaningtree.utils.scopes;

import org.jetbrains.annotations.Nullable;
import org.vstu.meaningtree.nodes.declarations.FunctionDeclaration;
import org.vstu.meaningtree.utils.analysis.symbols.CallResolution;

import java.util.List;
import java.util.Set;

/** Methods found by name lookup, before overload resolution. */
public record MethodSearchResult(List<FunctionDeclaration> methods,
                                 @Nullable CallResolution.Unresolved failure,
                                 Set<FunctionDeclaration> ambiguousReceivers) {
    public MethodSearchResult {
        methods = List.copyOf(methods);
        ambiguousReceivers = Set.copyOf(ambiguousReceivers);
    }

    public MethodSearchResult(List<FunctionDeclaration> methods) {
        this(methods, null, Set.of());
    }

    public MethodSearchResult(CallResolution.Unresolved failure) {
        this(List.of(), failure, Set.of());
    }

    public static MethodSearchResult empty() {
        return new MethodSearchResult(List.of());
    }
}
