package dev.crain.bjteprobe.codequery;

import dev.crain.bjteprobe.code.CodeIndex;
import dev.crain.bjteprobe.code.MethodRef;
import dev.crain.bjteprobe.code.calls.CallGraph;
import dev.crain.bjteprobe.code.calls.Dispatch;
import dev.crain.bjteprobe.code.calls.Components;
import dev.crain.bjteprobe.code.calls.Edges;
import dev.crain.bjteprobe.code.calls.Made;
import dev.crain.bjteprobe.code.calls.Uses;
import dev.crain.bjteprobe.code.MethodInfo;
import dev.crain.bjteprobe.code.TypeInfo;
import dev.crain.bjteprobe.code.calls.CallSite;
import dev.crain.bjteprobe.code.calls.Reachability;
import dev.crain.bjteprobe.core.Completeness;
import dev.crain.bjteprobe.core.Diagnostic;
import dev.crain.bjteprobe.core.Evidence;
import dev.crain.bjteprobe.core.Fact;
import dev.crain.bjteprobe.core.Tri;
import dev.crain.bjteprobe.query.schema.FactAccess;
import dev.crain.bjteprobe.query.schema.FunctionContext;
import dev.crain.bjteprobe.query.schema.Rows;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The engine's {@link CallGraph} as a statement reads it: the application's code as the code built-in lifts it
 * ({@link CodeUses}), and the {@link DispatchContributor}s the statement has in scope bound to its context, so what
 * they read is read through it and named in its result.
 */
public final class CallGraphs {
    private static final Object CALLERS = new Object();
    private static final Object EDGES = new Object();
    private static final Object COMPONENTS = new Object();

    private CallGraphs() {
    }

    /** {@code m.callers}' index: the graph's steps reversed, and why some may be missing. */
    private record Reversed(Map<MethodRef, List<Fact<CallSite>>> callers, Completeness completeness, List<Diagnostic> problems) {
    }

    /**
     * {@code m.callers}: outside every domain that contributes a dispatch, the call sites whose instruction names
     * {@code method} ({@link CodeUses#callers}); under one, the call graph's steps reversed: each call site whose call
     * may run {@code method}, as the dispatch in scope says, so {@code m.callers} and {@code reaches} read one graph.
     * A row is as sure as the step (TRUE, with an {@code AMBIGUOUS} note where it is one of several candidates; UNKNOWN
     * with the reason). Built once per scan and dispatch key, on first use.
     */
    static Rows<CallSite> callers(MethodRef method, FactAccess facts) {
        if (!(facts instanceof FunctionContext context) || DispatchContributor.active(context.domains()).isEmpty()) {
            return CodeUses.callers(method, facts);
        }
        Reversed reversed = reversed(context);
        return new Rows<>(reversed.callers().getOrDefault(method, List.of()), reversed.completeness(), reversed.problems(), List.of());
    }

    /**
     * The graph read whole over the application's methods with code ({@link Edges}), under the dispatches
     * {@code context} has in scope: built once per scan and dispatch key, on first use.
     */
    public static Edges edges(FunctionContext context, CodeIndex index) {
        List<Object> key = new ArrayList<>();
        key.add(EDGES);
        key.addAll(key(context));
        return context.memo(List.copyOf(key), () -> Edges.of(of(context, index), applicationMethods(index)));
    }

    /** The graph's recursion cycles ({@link Components}), under the dispatches {@code context} has in scope, kept as {@link #edges} is. */
    public static Components components(FunctionContext context, CodeIndex index) {
        List<Object> key = new ArrayList<>();
        key.add(COMPONENTS);
        key.addAll(key(context));
        return context.memo(List.copyOf(key), () -> Components.of(edges(context, index)));
    }

    /** Every application method with code, class by class in the index's order. */
    public static List<MethodRef> applicationMethods(CodeIndex index) {
        List<MethodRef> all = new ArrayList<>();
        for (TypeInfo type : index.applicationTypes()) {
            for (MethodInfo method : type.methods()) {
                if (method.hasCode()) {
                    all.add(method.ref());
                }
            }
        }
        return all;
    }

    /** Builds {@code m.callers}' index as a statement in {@code context} would: for a domain's prime. */
    public static void primeCallers(FunctionContext context) {
        if (!DispatchContributor.active(context.domains()).isEmpty() && context.scan().facet(CodeIndex.class).isPresent()) {
            reversed(context);
        }
    }

    private static Reversed reversed(FunctionContext context) {
        List<Object> key = new ArrayList<>();
        key.add(CALLERS);
        key.addAll(key(context));
        return context.memo(List.copyOf(key), () -> reverse(context));
    }

    /**
     * Every application call's steps to the methods it runs, reversed, method by method in the order
     * {@link CodeUses#applicationCalls} lists their sites. Only a call's own steps count (what it runs), not a function
     * object it makes, a library's call back, or a static initializer.
     */
    private static Reversed reverse(FunctionContext context) {
        Rows<CallSite> sites = CodeUses.applicationCalls(context);
        Map<MethodRef, List<Fact<CallSite>>> callers = new HashMap<>();
        java.util.Optional<CodeIndex> index = context.scan().facet(CodeIndex.class);
        if (index.isEmpty()) {
            return new Reversed(Map.of(), sites.completeness(), sites.diagnostics());
        }
        CallGraph graph = of(context, index.get());
        Set<MethodRef> methods = new LinkedHashSet<>();
        sites.facts().forEach(site -> methods.add(site.value().method()));
        for (MethodRef method : methods) {
            Set<List<Object>> seen = new HashSet<>();
            for (Reachability.Step step : graph.each(method)) {
                if (step.kind() != Reachability.Step.Kind.RUNS || step.site().isEmpty()
                        || !seen.add(List.of(step.site().get().index(), step.to()))) {
                    continue;
                }
                callers.computeIfAbsent(step.to(), target -> new ArrayList<>()).add(row(step));
            }
        }
        callers.replaceAll((target, list) -> List.copyOf(list));
        return new Reversed(callers, sites.completeness(), sites.diagnostics());
    }

    /**
     * A step as a caller's row: a TRUE step keeps only its {@code AMBIGUOUS} notes (each candidate's method has the site
     * as a caller that may run it), an UNKNOWN one its reasons and assumptions too.
     */
    private static Fact<CallSite> row(Reachability.Step step) {
        CallSite site = step.site().orElseThrow();
        if (step.how().truth() != Tri.TRUE) {
            return step.how().withValue(site);
        }
        Fact<CallSite> row = Fact.of(site);
        for (Evidence note : step.how().ambiguities()) {
            row = row.because(note);
        }
        return row;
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
