package dev.crain.bjteprobe.code.calls;

import dev.crain.bjteprobe.code.MethodRef;
import dev.crain.bjteprobe.core.Cancellation;
import java.util.ArrayDeque;
import java.util.Collection;
import java.util.Collections;
import java.util.Deque;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Predicate;

/**
 * The call graph read whole, method to method, over a set of methods (the application's, with code): each method's
 * successors (every step, whatever made it: a call's dispatch, a function object made, a library's call back, a
 * static initializer), the methods its calls name, its predecessors, and the methods whose steps are open (code the
 * graph can't read, so a step may be missing). What the order and extent of {@code flow}'s analysis are computed on
 * ({@link Components}, {@link Chop}).
 */
public final class Edges {
    private final List<MethodRef> methods;
    private final Map<MethodRef, Set<MethodRef>> successors;
    private final Map<MethodRef, Set<MethodRef>> named;
    private final Map<MethodRef, Set<MethodRef>> predecessors;
    private final Set<MethodRef> open;

    private Edges(List<MethodRef> methods, Map<MethodRef, Set<MethodRef>> successors, Map<MethodRef, Set<MethodRef>> named,
            Map<MethodRef, Set<MethodRef>> predecessors, Set<MethodRef> open) {
        this.methods = methods;
        this.successors = successors;
        this.named = named;
        this.predecessors = predecessors;
        this.open = open;
    }

    /** {@code graph}'s steps from each of {@code methods}, read once each; a cancellation check per method. */
    public static Edges of(Reachability.Graph graph, Collection<MethodRef> methods) {
        List<MethodRef> all = methods.stream().distinct().sorted().toList();
        Map<MethodRef, Set<MethodRef>> successors = new HashMap<>();
        Map<MethodRef, Set<MethodRef>> named = new HashMap<>();
        Map<MethodRef, Set<MethodRef>> predecessors = new HashMap<>();
        Set<MethodRef> open = new TreeSet<>();
        for (MethodRef method : all) {
            Cancellation.check();
            Reachability.Steps steps = graph.steps(method);
            Set<MethodRef> to = new TreeSet<>();
            steps.steps().forEach(step -> to.add(step.to()));
            Set<MethodRef> calls = new TreeSet<>();
            steps.calls().forEach(call -> calls.add(call.named()));
            successors.put(method, Collections.unmodifiableSet(to));
            named.put(method, Collections.unmodifiableSet(calls));
            for (MethodRef target : to) {
                predecessors.computeIfAbsent(target, key -> new TreeSet<>()).add(method);
            }
            if (!steps.open().isEmpty()) {
                open.add(method);
            }
        }
        predecessors.replaceAll((key, set) -> Collections.unmodifiableSet(set));
        return new Edges(all, successors, named, predecessors, Collections.unmodifiableSet(open));
    }

    /** The methods read, in order. */
    public List<MethodRef> methods() {
        return methods;
    }

    /** The methods {@code method}'s steps go to. */
    public Set<MethodRef> successors(MethodRef method) {
        return successors.getOrDefault(method, Set.of());
    }

    /** The methods whose steps go to {@code method}. */
    public Set<MethodRef> predecessors(MethodRef method) {
        return predecessors.getOrDefault(method, Set.of());
    }

    /** The methods {@code method}'s call instructions name, whatever runs. */
    public Set<MethodRef> named(MethodRef method) {
        return named.getOrDefault(method, Set.of());
    }

    /** Methods whose steps may be missing some: code the graph can't read there. */
    public Set<MethodRef> open() {
        return open;
    }

    /**
     * The methods whose code calls an end: a step to a method {@code end} holds, or a call naming one. {@code end} is
     * asked once per method.
     */
    public Set<MethodRef> calling(Predicate<MethodRef> end) {
        Map<MethodRef, Boolean> asked = new HashMap<>();
        Predicate<MethodRef> memo = method -> asked.computeIfAbsent(method, end::test);
        Set<MethodRef> found = new TreeSet<>();
        for (MethodRef method : methods) {
            if (successors(method).stream().anyMatch(memo) || named(method).stream().anyMatch(memo)) {
                found.add(method);
            }
        }
        return found;
    }

    /** {@code seeds} and every method whose steps lead to one of them. */
    public Set<MethodRef> backward(Collection<MethodRef> seeds) {
        return closure(seeds, this::predecessors);
    }

    /** {@code seeds} and every method their steps lead to. */
    public Set<MethodRef> forward(Collection<MethodRef> seeds) {
        return closure(seeds, this::successors);
    }

    private static Set<MethodRef> closure(Collection<MethodRef> seeds, java.util.function.Function<MethodRef, Set<MethodRef>> next) {
        Set<MethodRef> seen = new LinkedHashSet<>();
        Deque<MethodRef> work = new ArrayDeque<>(seeds);
        while (!work.isEmpty()) {
            MethodRef method = work.removeFirst();
            if (seen.add(method)) {
                work.addAll(next.apply(method));
            }
        }
        return seen;
    }
}
