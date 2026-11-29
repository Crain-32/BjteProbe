package dev.crain.bjteprobe.code.calls;

import dev.crain.bjteprobe.core.Diagnostic;
import java.util.List;
import java.util.Optional;

/**
 * One method's call sites and field accesses, each in bytecode order, and the function objects it makes;
 * {@code problem} says why they may be missing some (its class can't be read, or its code can't be lifted).
 */
public record Uses(List<CallSite> calls, List<FieldAccess> accesses, List<Made> functions, Optional<Diagnostic> problem) {
    /** No code, and no problem. */
    public static final Uses NONE = new Uses(List.of(), List.of(), Optional.empty());

    public Uses {
        calls = List.copyOf(calls);
        accesses = List.copyOf(accesses);
        functions = List.copyOf(functions);
    }

    public Uses(List<CallSite> calls, List<FieldAccess> accesses, Optional<Diagnostic> problem) {
        this(calls, accesses, List.of(), problem);
    }
}
