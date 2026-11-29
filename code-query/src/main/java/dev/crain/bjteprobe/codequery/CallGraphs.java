package dev.crain.bjteprobe.codequery;

import dev.crain.bjteprobe.code.CodeIndex;
import dev.crain.bjteprobe.code.MethodRef;
import dev.crain.bjteprobe.code.calls.CallGraph;
import dev.crain.bjteprobe.code.calls.Dispatch;
import dev.crain.bjteprobe.code.calls.Made;
import dev.crain.bjteprobe.code.calls.Uses;
import dev.crain.bjteprobe.core.Fact;
import dev.crain.bjteprobe.query.schema.FactAccess;
import dev.crain.bjteprobe.query.schema.FunctionContext;
import java.util.ArrayList;
import java.util.List;

/**
 * The engine's {@link CallGraph} as a statement reads it: the application's code as the code built-in lifts it
 * ({@link CodeUses}), and the {@link DispatchContributor}s the statement has in scope bound to its context, so what
 * they read is read through it and named in its result.
 */
public final class CallGraphs {
    private CallGraphs() {
    }

    /** The call graph a statement in {@code context} walks: the class hierarchy, narrowed by the dispatches in scope. */
    public static CallGraph of(FunctionContext context, CodeIndex index) {
        return new CallGraph(index, code(context), dispatch(context));
    }

    /** What the graph reads of the code: each method's sites, lifted once per scan, and the functions the application makes. */
    public static CallGraph.Code code(FactAccess facts) {
        return new CallGraph.Code() {
            @Override
            public Uses uses(MethodRef method) {
                return CodeUses.of(method, facts);
            }

            @Override
            public List<Made> functions() {
                return CodeUses.applicationFunctions(facts).facts().stream().<Made>map(Fact::value).toList();
            }
        };
    }

    /** The contributors {@code context} has in scope, as one dispatch bound to it (the class hierarchy where none). */
    public static Dispatch dispatch(FunctionContext context) {
        List<Dispatch> bound = new ArrayList<>();
        for (DispatchContributor contributor : DispatchContributor.active(context.domains())) {
            bound.add(call -> contributor.targets(call, context));
        }
        return Dispatch.all(bound);
    }

    /**
     * What a graph's answers depend on besides the scan, for a memo: each contributor in scope and its key (the
     * settings and assumptions it reads, read through {@code context}). Empty outside every domain.
     */
    public static List<Object> key(FunctionContext context) {
        List<Object> key = new ArrayList<>();
        for (DispatchContributor contributor : DispatchContributor.active(context.domains())) {
            key.add(contributor);
            key.add(contributor.key(context));
        }
        return List.copyOf(key);
    }
}
