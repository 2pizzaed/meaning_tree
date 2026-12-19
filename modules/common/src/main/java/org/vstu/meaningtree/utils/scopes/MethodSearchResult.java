package org.vstu.meaningtree.utils.scopes;

import org.jetbrains.annotations.Nullable;
import org.vstu.meaningtree.nodes.declarations.FunctionDeclaration;
import org.vstu.meaningtree.nodes.enums.CallResolutionIssue;

import java.util.List;
import java.util.Set;

/** Methods found by name lookup, before overload resolution. */
public record MethodSearchResult(List<FunctionDeclaration> methods,
                                 @Nullable CallResolutionIssue issue,
                                 Set<FunctionDeclaration> ambiguousReceivers) {
    public MethodSearchResult {
        methods = List.copyOf(methods);
        ambiguousReceivers = Set.copyOf(ambiguousReceivers);
    }

    public MethodSearchResult(List<FunctionDeclaration> methods) {
        this(methods, null, Set.of());
    }

    public MethodSearchResult(CallResolutionIssue issue) {
        this(List.of(), issue, Set.of());
    }

    public static MethodSearchResult empty() {
        return new MethodSearchResult(List.of());
    }
}
