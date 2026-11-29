package dev.crain.bjteprobe.code.calls;

import dev.crain.bjteprobe.code.MethodRef;
import dev.crain.bjteprobe.core.Cancellation;
import dev.crain.bjteprobe.core.Completeness;
import dev.crain.bjteprobe.core.Evidence;
import dev.crain.bjteprobe.core.Fact;
import dev.crain.bjteprobe.core.Location;
import dev.crain.bjteprobe.core.Tri;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * What a method's code may reach through calls, one or more steps from it: the walk behind {@code reaches(a, b)}, over
 * any call graph ({@link Graph}), so the walk itself knows nothing of how a call is dispatched.
 *
 * <p>A step is TRUE where the call surely runs that method, or may run it as one branch of a choice the code makes
 * (an {@code AMBIGUOUS} note), and UNKNOWN where it may or may not. A method is reached <b>surely</b> where a path of
 * TRUE steps leads to it, and <b>possibly</b> where any path does. Both are breadth-first searches, so the path each
 * method keeps is a shortest one, and neither depends on the order calls are visited in: a method first met through an
 * UNKNOWN step and later through TRUE ones is surely reached, by the TRUE path. A cycle ends because a method is
 * expanded once. The start counts as reached only through a cycle back to it.
 *
 * <p>The walk is <b>open</b> where something past it may run code it doesn't list: a method whose code can't be read, a
 * class a call may run a method of that can't be read. Then nothing it didn't reach is ruled out.
 */
public final class Reachability {
    /** How many walks have run in this JVM: for tests that a join walks once per start. */
    private static final java.util.concurrent.atomic.AtomicLong WALKS = new java.util.concurrent.atomic.AtomicLong();

    private Reachability() {
    }

    /** How many walks have run in this JVM ({@link #walk}), for tests. */
    public static long walks() {
        return WALKS.get();
    }

    /** What the walk follows. */
    public interface Graph {
        /**
         * The steps {@code method}'s code takes, and why it may take others the list doesn't name. Nothing for a method
         * the walk doesn't enter (a library's, one without code).
         */
        Steps steps(MethodRef method);
    }

    /**
     * One call's step to a method that may run.
     *
     * @param to      the method
     * @param how     how sure the step is ({@link Fact#truth()}: TRUE or UNKNOWN), with its reasons and the assumptions
     *                and ambiguity notes it rests on; its value is ignored
     * @param at      the call
     * @param kind    what makes the step
     * @param site    the call site, where a call makes it (not a static field's first use)
     */
    public record Step(MethodRef to, Fact<?> how, Location at, Kind kind, Optional<CallSite> site) {
        /** What makes the step. */
        public enum Kind {
            /** The call runs the method (a call instruction's dispatch, a {@code new}'s constructor). */
            RUNS,
            /** A lambda or method reference is made: its body runs where the function object is called. */
            MADE,
            /** A library method the call runs may call the method back, with what it was given. */
            CALLBACK,
            /** A class's first use runs its static initializer. */
            INITIALIZER
        }

        /** A step a call takes to a method it runs, with no call site to name (a hand-made graph's). */
        public Step(MethodRef to, Fact<?> how, Location at) {
            this(to, how, at, Kind.RUNS, Optional.empty());
        }

        boolean sure() {
            return how.truth() == Tri.TRUE;
        }
    }

    /**
     * A call a method's code makes, as its instruction names it ({@code c.target}): where the method runs, the call is
     * made, whatever it dispatches to. {@code virtual} where the receiver's class decides what runs: an object of a
     * subtype of {@code named}'s class may run that subtype's method.
     */
    public record Call(MethodRef named, Location at, boolean virtual) {
    }

    /**
     * A method's steps, the calls its code makes, and why it may take steps the list doesn't name ({@code open}, empty
     * where it can't).
     */
    public record Steps(List<Step> steps, List<Call> calls, List<Evidence> open) {
        public static final Steps NONE = new Steps(List.of(), List.of(), List.of());

        public Steps {
            steps = List.copyOf(steps);
            calls = List.copyOf(calls);
            open = List.copyOf(open);
        }

        public Steps(List<Step> steps, List<Evidence> open) {
            this(steps, List.of(), open);
        }
    }

    /** How a method was first reached: from {@code from} by {@code step}, {@code depth} steps from the start. */
    private record Visit(MethodRef from, Step step, int depth) {
    }

    /** A call made in {@code in}'s code, first met there: the method reached nearest the start that makes it. */
    private record Made(MethodRef in, Call call) {
    }

    /** What one start reaches: kept per scan, so every {@code b} is tested against it without walking again. */
    public static final class Reach {
        private final MethodRef start;
        private final Map<MethodRef, Visit> surely;
        private final Map<MethodRef, Visit> possibly;
        /** The calls made in surely reached code (the start's among them), and in any reached code, by the method named. */
        private final Map<MethodRef, Made> surelyCalled;
        private final Map<MethodRef, Made> possiblyCalled;
        private final List<Evidence> open;
        private final Map<String, List<MethodRef>> reachedByName;
        private final Map<String, List<MethodRef>> calledByName;

        private Reach(MethodRef start, Map<MethodRef, Visit> surely, Map<MethodRef, Visit> possibly, Map<MethodRef, Made> surelyCalled,
                Map<MethodRef, Made> possiblyCalled, List<Evidence> open) {
            this.start = start;
            this.surely = Collections.unmodifiableMap(surely);
            this.possibly = Collections.unmodifiableMap(possibly);
            this.surelyCalled = Collections.unmodifiableMap(surelyCalled);
            this.possiblyCalled = Collections.unmodifiableMap(possiblyCalled);
            this.open = List.copyOf(open);
            this.reachedByName = byName(possibly.keySet());
            this.calledByName = byName(possiblyCalled.keySet());
        }

        private static Map<String, List<MethodRef>> byName(java.util.Set<MethodRef> methods) {
            Map<String, List<MethodRef>> names = new HashMap<>();
            methods.forEach(method -> names.computeIfAbsent(method.name(), key -> new ArrayList<>()).add(method));
            return names;
        }

        public MethodRef start() {
            return start;
        }

        /** Every method reached, surely or possibly. */
        public java.util.Set<MethodRef> reached() {
            return possibly.keySet();
        }

        /** Whether {@code method} is reached by a path of TRUE steps. */
        public boolean surely(MethodRef method) {
            return surely.containsKey(method);
        }

        /** Why the walk can't rule out what it didn't reach; empty where it can. */
        public List<Evidence> open() {
            return open;
        }

        /** The path to {@code method}, surely reached where it is, else possibly; empty where it isn't reached. */
        public List<Step> path(MethodRef method) {
            return path(surely.containsKey(method) ? surely : possibly, method);
        }

        private List<Step> path(Map<MethodRef, Visit> visits, MethodRef method) {
            List<Step> steps = new ArrayList<>();
            Visit visit = visits.get(method);
            // Each visit's predecessor was reached before it (the start has none), so this ends.
            while (visit != null) {
                steps.addFirst(visit.step());
                if (visit.from().equals(start)) {
                    break;
                }
                visit = visits.get(visit.from());
            }
            return steps;
        }

        /** The path to the method that makes {@code made}'s call, then the call itself, as a step. */
        private List<Step> path(Map<MethodRef, Visit> visits, Made made) {
            List<Step> steps = made.in().equals(start) ? new ArrayList<>() : path(visits, made.in());
            steps.add(new Step(made.call().named(), Fact.of(made.call().named()), made.call().at()));
            return steps;
        }

        /**
         * Whether the start reaches {@code b}, a method {@code match} says is one: TRUE where surely reached code makes a
         * call naming one, or surely reaches one, by the shortest such path; UNKNOWN where only an UNKNOWN step or match
         * leads to one, or where the walk is open; FALSE where it is complete and reaches none. {@code match} is asked
         * only of methods named {@code name}; {@code subtype}, of a virtual call's named method, whether {@code b} is a
         * library method of a subtype of its class, which the call may run on a receiver of that subtype (an
         * application one, the dispatch would list). {@code b} is what the evidence calls it.
         */
        public Fact<Tri> answer(String name, Function<MethodRef, Fact<Tri>> match, Function<MethodRef, Tri> subtype, String b) {
            Found sure = null;
            Found maybe = null;
            for (MethodRef called : calledByName.getOrDefault(name, List.of())) {
                Fact<Tri> matched = match.apply(called);
                Made made = possiblyCalled.get(called);
                Made surelyMade = surelyCalled.get(called);
                if (matched.value() == Tri.TRUE && surelyMade != null) {
                    sure = shorter(sure, new Found(path(surely, surelyMade), matched));
                    continue;
                }
                if (matched.value() != Tri.FALSE) {
                    maybe = shorter(maybe, new Found(path(surelyMade != null ? surely : possibly, surelyMade != null ? surelyMade : made), matched));
                } else if (made.call().virtual() && subtype.apply(called) != Tri.FALSE) {
                    maybe = shorter(maybe, new Found(path(possibly, made), Fact.of(Tri.UNKNOWN).because(new Evidence("the call of "
                            + Calls.render(called) + " may run " + b + ": its receiver may be of a subtype of " + called.owner().simpleName(),
                            made.call().at()))));
                }
            }
            for (MethodRef candidate : reachedByName.getOrDefault(name, List.of())) {
                Fact<Tri> matched = match.apply(candidate);
                if (matched.value() == Tri.FALSE) {
                    continue;
                }
                boolean surelyReached = surely.containsKey(candidate);
                if (surelyReached && matched.value() == Tri.TRUE) {
                    sure = shorter(sure, new Found(path(surely, candidate), matched));
                } else {
                    maybe = shorter(maybe, new Found(path(surelyReached ? surely : possibly, candidate), matched));
                }
            }
            if (sure != null) {
                return evidence(Tri.TRUE, sure, b);
            }
            if (maybe != null) {
                return evidence(Tri.UNKNOWN, maybe, b);
            }
            if (!open.isEmpty()) {
                return Fact.of(Tri.UNKNOWN).because(new Evidence(Calls.render(start) + " doesn't reach " + b
                        + " through the calls the walk follows, but it can't rule it out: " + open.getFirst().fact(), open.getFirst().at())).partial();
            }
            return Fact.of(Tri.FALSE);
        }

        private static Found shorter(Found best, Found found) {
            return best == null || found.path().size() < best.path().size() ? found : best;
        }

        /** The answer with the path that shows it, the reasons and labels its steps carry, and the match's. */
        private Fact<Tri> evidence(Tri answer, Found found, String b) {
            StringBuilder line = new StringBuilder(Calls.render(start));
            found.path().forEach(step -> line.append(" -> ").append(Calls.render(step.to())));
            String what = answer == Tri.TRUE ? "reaches " + b + ": " : "may reach " + b + ": ";
            Fact<Tri> fact = Fact.of(answer).because(new Evidence(what + line, found.path().getFirst().at()));
            Optional<Step> doubt = found.path().stream().filter(step -> !step.sure()).findFirst();
            if (doubt.isPresent()) {
                // The step that makes the path unknown, with its first reason; its other reasons follow.
                List<Evidence> reasons = doubt.get().how().evidence();
                fact = fact.because(new Evidence("the step to " + Calls.render(doubt.get().to()) + " is unknown"
                        + (reasons.isEmpty() ? "" : ": " + reasons.getFirst().fact()), doubt.get().at()));
            }
            for (Step step : found.path()) {
                Fact<Object> labels = labels(step);
                if (doubt.isPresent() && step == doubt.get() && !labels.evidence().isEmpty()) {
                    labels = new Fact<>(null, Tri.TRUE, labels.completeness(), labels.evidence().subList(1, labels.evidence().size()),
                            labels.assumptions());
                }
                fact = fact.and(labels);
            }
            Fact<Tri> matched = found.matched();
            if (matched.value() != Tri.TRUE || !matched.evidence().isEmpty() || !matched.assumptions().isEmpty()) {
                fact = fact.and(matched.withTruth(Tri.TRUE));
            }
            return fact;
        }

        /**
         * What a step adds to an answer: a TRUE step its ambiguity notes and assumptions (a dispatch's reasons for a sure
         * step only say why it is sure); an UNKNOWN one its reasons too.
         */
        private static Fact<Object> labels(Step step) {
            Fact<?> how = step.how();
            List<Evidence> kept = step.sure() ? how.ambiguities() : how.evidence();
            return new Fact<>(null, Tri.TRUE, how.completeness(), kept, how.assumptions());
        }

        private record Found(List<Step> path, Fact<Tri> matched) {
        }

        @Override
        public String toString() {
            return Calls.render(start) + " reaches " + possibly.keySet().stream().map(Calls::render).sorted()
                    .collect(Collectors.joining(", ", "[", "]")) + (open.isEmpty() ? "" : " (open)");
        }
    }

    /** Walks {@code graph} from {@code start}: each method's steps are read once, and a cancellation check site each. */
    public static Reach walk(MethodRef start, Graph graph) {
        WALKS.incrementAndGet();
        Map<MethodRef, Steps> read = new HashMap<>();
        Function<MethodRef, Steps> steps = method -> {
            Steps known = read.get(method);
            if (known == null) {
                // A cancellation check site: each method the walk expands.
                Cancellation.check();
                known = graph.steps(method);
                read.put(method, known);
            }
            return known;
        };
        Map<MethodRef, Visit> possibly = new LinkedHashMap<>();
        Map<MethodRef, Made> possiblyCalled = new LinkedHashMap<>();
        List<Evidence> open = new ArrayList<>();
        search(start, steps, false, possibly, possiblyCalled, open);
        Map<MethodRef, Visit> surely = new LinkedHashMap<>();
        Map<MethodRef, Made> surelyCalled = new LinkedHashMap<>();
        search(start, steps, true, surely, surelyCalled, new ArrayList<>());
        return new Reach(start, surely, possibly, surelyCalled, possiblyCalled, open);
    }

    /** A breadth-first search from {@code start}, over TRUE steps only where {@code sure}. */
    private static void search(MethodRef start, Function<MethodRef, Steps> steps, boolean sure, Map<MethodRef, Visit> reached,
            Map<MethodRef, Made> called, List<Evidence> open) {
        Deque<MethodRef> work = new ArrayDeque<>();
        Map<MethodRef, Integer> depth = new HashMap<>();
        work.add(start);
        depth.put(start, 0);
        while (!work.isEmpty()) {
            MethodRef method = work.removeFirst();
            Steps out = steps.apply(method);
            for (Evidence why : out.open()) {
                if (!open.contains(why)) {
                    open.add(why);
                }
            }
            for (Call call : out.calls()) {
                called.putIfAbsent(call.named(), new Made(method, call));
            }
            int next = depth.get(method) + 1;
            for (Step step : out.steps()) {
                if (sure && !step.sure()) {
                    continue;
                }
                if (!reached.containsKey(step.to())) {
                    reached.put(step.to(), new Visit(method, step, next));
                    if (!depth.containsKey(step.to())) {
                        depth.put(step.to(), next);
                        work.addLast(step.to());
                    }
                }
            }
        }
    }
}
