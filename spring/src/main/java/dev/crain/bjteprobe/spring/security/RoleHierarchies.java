package dev.crain.bjteprobe.spring.security;

import dev.crain.bjteprobe.core.Location;
import dev.crain.bjteprobe.dataflow.grammar.Trace;
import dev.crain.bjteprobe.query.schema.FactAccess;
import dev.crain.bjteprobe.spring.grammar.AuthorityEffect;
import dev.crain.bjteprobe.spring.grammar.AuthorityEffect.Implication;
import dev.crain.bjteprobe.spring.grammar.AuthorityState;
import dev.crain.bjteprobe.spring.grammar.TraceStep;
import dev.crain.bjteprobe.spring.grammar.Traces;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;

/**
 * The role hierarchies an application declares, read from the {@code authority} traces, and the order they put roles
 * in: {@link Role}'s partial order. A role is above another when a path of the hierarchy's edges leads from it to the
 * other (ADMIN > STAFF > USER: ADMIN > USER); roles no path joins are incomparable, so {@code <} on them is UNKNOWN and
 * {@code orderedBy} labels them.
 *
 * <p>A hierarchy is one chain of the {@code authority} grammar that configures a RoleHierarchyImpl: a
 * {@code setHierarchy} or {@code fromHierarchy} text (the last text given replaces the ones before, as setHierarchy
 * does) or the builder's {@code role(..).implies(..)} steps (which add). One that can't be read (a text that isn't a
 * constant, a chain the trace read past calls on) decides nothing.
 *
 * <p><b>Several hierarchies</b>: an order is determined only where every hierarchy determines it the same way, since
 * which one Spring uses isn't modelled (in 5.7 the expression handler takes a RoleHierarchy bean only when it is the
 * only one; from 6.1 authorizeHttpRequests asks for the bean by type, which fails on several). So with two hierarchies,
 * ADMIN > USER holds only if both say so.
 *
 * <p>The listing order {@code orderedBy} uses is total: by how many roles are known to be below a role, then by name,
 * which keeps every determined pair in order (a role is listed after the roles it implies).
 */
public final class RoleHierarchies {
    /** A memo key: the hierarchies of a scan and version context. */
    private static final Object KEY = new Object() {
        @Override
        public String toString() {
            return "security.role-hierarchies";
        }
    };

    /**
     * One hierarchy: where it is, its edges, and why it can't be read, if it can't.
     *
     * @param reach each role, and every role it implies, directly or through others
     */
    record Hierarchy(Location at, List<Implication> edges, Optional<String> unread, Map<String, Set<String>> reach) {
        Hierarchy {
            edges = List.copyOf(edges);
        }

        /** Whether holding {@code higher} grants {@code lower} here, by a path of edges. */
        boolean implies(String higher, String lower) {
            return reach.getOrDefault(higher, Set.of()).contains(lower);
        }
    }

    private final List<Hierarchy> hierarchies;
    private final Map<String, Integer> below = new HashMap<>();

    RoleHierarchies(List<Hierarchy> hierarchies) {
        this.hierarchies = List.copyOf(hierarchies);
        Set<String> roles = new TreeSet<>();
        hierarchies.forEach(hierarchy -> hierarchy.edges().forEach(edge -> {
            roles.add(edge.higher());
            roles.add(edge.lower());
        }));
        for (String role : roles) {
            below.put(role, (int) roles.stream().filter(other -> !other.equals(role) && undetermined(other, role).isEmpty()
                    && known(other, role) < 0).count());
        }
    }

    /** The application's role hierarchies, read once per scan and version context. */
    static RoleHierarchies of(FactAccess facts) {
        return facts.memo(KEY, () -> read(Traces.authority(facts)));
    }

    List<Hierarchy> hierarchies() {
        return hierarchies;
    }

    /**
     * Why the order between {@code left} and {@code right} isn't known; empty where it is, which it is for a role and
     * itself, and where every hierarchy puts one above the other the same way.
     */
    Optional<String> undetermined(String left, String right) {
        if (left.equals(right)) {
            return Optional.empty();
        }
        if (hierarchies.isEmpty()) {
            return Optional.of("the application declares no role hierarchy, so neither of " + left + " and " + right + " implies the other");
        }
        List<Hierarchy> unread = hierarchies.stream().filter(hierarchy -> hierarchy.unread().isPresent()).toList();
        if (!unread.isEmpty()) {
            return Optional.of("the role hierarchy at " + unread.getFirst().at().render() + " can't be read (" + unread.getFirst().unread().get()
                    + "), so whether " + left + " or " + right + " implies the other isn't known");
        }
        List<Hierarchy> cycles = hierarchies.stream().filter(hierarchy -> hierarchy.implies(left, right) && hierarchy.implies(right, left)).toList();
        if (!cycles.isEmpty()) {
            return Optional.of(left + " and " + right + " imply each other in the role hierarchy at " + cycles.getFirst().at().render()
                    + ": a cycle, which Spring refuses when it builds the hierarchy (CycleInRoleHierarchyException)");
        }
        List<Hierarchy> above = hierarchies.stream().filter(hierarchy -> hierarchy.implies(left, right)).toList();
        List<Hierarchy> underneath = hierarchies.stream().filter(hierarchy -> hierarchy.implies(right, left)).toList();
        if (above.size() == hierarchies.size() || underneath.size() == hierarchies.size()) {
            return Optional.empty();
        }
        if (above.isEmpty() && underneath.isEmpty()) {
            return Optional.of("no path of edges joins " + left + " and " + right + " in the role hierarch" + (hierarchies.size() == 1 ? "y at " : "ies at ")
                    + places(hierarchies) + ", so neither implies the other");
        }
        List<Hierarchy> silent = hierarchies.stream().filter(hierarchy -> !above.contains(hierarchy) && !underneath.contains(hierarchy)).toList();
        return Optional.of("the role hierarchies disagree on " + left + " and " + right + ": "
                + (above.isEmpty() ? "" : "the one at " + places(above) + " puts " + left + " above, ")
                + (underneath.isEmpty() ? "" : "the one at " + places(underneath) + " puts " + right + " above, ")
                + (silent.isEmpty() ? "" : "the one at " + places(silent) + " joins neither, ")
                + "and which one Spring uses isn't modelled");
    }

    /** The order roles are listed in: below a role first, by how many roles are known to be below each, then by name. */
    int compare(String left, String right) {
        int ranks = Integer.compare(below.getOrDefault(left, 0), below.getOrDefault(right, 0));
        return ranks != 0 ? ranks : left.compareTo(right);
    }

    /** For a pair whose order is known: negative when every hierarchy puts {@code left} below {@code right}. */
    private int known(String left, String right) {
        return hierarchies.stream().allMatch(hierarchy -> hierarchy.implies(right, left)) ? -1 : 1;
    }

    private static String places(List<Hierarchy> hierarchies) {
        return hierarchies.stream().map(hierarchy -> hierarchy.at().render()).collect(Collectors.joining(" and "));
    }

    /** The hierarchies the {@code authority} traces configure, chain by chain. */
    static RoleHierarchies read(List<Trace<AuthorityState, AuthorityEffect>> traces) {
        List<Hierarchy> hierarchies = new ArrayList<>();
        for (Trace<AuthorityState, AuthorityEffect> trace : traces) {
            Map<Integer, List<Trace.Step<AuthorityState, AuthorityEffect>>> chains = new LinkedHashMap<>();
            trace.steps().forEach(step -> chains.computeIfAbsent(step.root(), root -> new ArrayList<>()).add(step));
            Map<Integer, List<Trace.Step<AuthorityState, AuthorityEffect>>> partial = trace.partialChains();
            chains.forEach((root, steps) -> hierarchy(trace.steps().get(root), steps, Optional.ofNullable(partial.get(root)).map(RoleHierarchies::why))
                    .ifPresent(hierarchies::add));
        }
        return new RoleHierarchies(hierarchies);
    }

    /**
     * Why a partial chain's hierarchy can't be read, from the steps that make it partial ({@link Trace#partialChains}), first
     * the one that loses most: a value handed to code the tracer doesn't follow ({@code TRACE_HANDED}), one it stopped
     * following, an argument the code doesn't fix, else calls it read past. So a hierarchy handed to
     * {@code List#add} is reported as handed, not as read past.
     */
    private static String why(List<Trace.Step<AuthorityState, AuthorityEffect>> steps) {
        for (Trace.Step<AuthorityState, AuthorityEffect> step : steps) {
            if (step.outcome() == Trace.Outcome.HANDED) {
                return "the trace hands a value of its chain to code it doesn't follow, at " + TraceStep.location(step.site()).render()
                        + ", which may have changed it";
            }
        }
        for (Trace.Step<AuthorityState, AuthorityEffect> step : steps) {
            if (step.lost()) {
                return "the trace stopped following its chain at " + TraceStep.location(step.site()).render() + ", after which it may have changed";
            }
        }
        for (Trace.Step<AuthorityState, AuthorityEffect> step : steps) {
            if (!step.unfixed().isEmpty()) {
                return step.unfixed().getFirst();
            }
        }
        return "the trace read past calls on it that may have changed it";
    }

    /** A chain's hierarchy; empty for a chain that configures none (a JWT converter's). */
    private static Optional<Hierarchy> hierarchy(Trace.Step<AuthorityState, AuthorityEffect> root, List<Trace.Step<AuthorityState, AuthorityEffect>> steps,
            Optional<String> partial) {
        List<AuthorityEffect> effects = steps.stream().flatMap(step -> step.effect().stream())
                .filter(effect -> !(effect instanceof AuthorityEffect.Set)).toList();
        if (effects.isEmpty()) {
            return Optional.empty();
        }
        Location at = effects.getFirst().object().map(TraceStep::location).orElse(TraceStep.location(root.site()));
        List<Implication> edges = new ArrayList<>();
        Optional<String> unread = partial;
        for (AuthorityEffect effect : effects) {
            Optional<List<Implication>> implications = effect.implications();
            if (implications.isEmpty()) {
                unread = unread.or(() -> Optional.of(effect instanceof AuthorityEffect.Hierarchy ? "its text isn't a constant the code shows"
                        : "a role " + effect.render() + " gives isn't a constant the code shows"));
                continue;
            }
            if (effect instanceof AuthorityEffect.Hierarchy) {
                edges.clear();
            }
            edges.addAll(implications.get());
        }
        return Optional.of(hierarchy(at, edges, unread));
    }

    /** A hierarchy with these edges, read or not. */
    static Hierarchy hierarchy(Location at, List<Implication> edges, Optional<String> unread) {
        return new Hierarchy(at, edges, unread, reach(edges));
    }

    /** Every role each role implies, following the edges. */
    private static Map<String, Set<String>> reach(List<Implication> edges) {
        Map<String, Set<String>> next = new HashMap<>();
        edges.forEach(edge -> next.computeIfAbsent(edge.higher(), role -> new LinkedHashSet<>()).add(edge.lower()));
        Map<String, Set<String>> reach = new HashMap<>();
        for (String role : next.keySet()) {
            Set<String> seen = new LinkedHashSet<>();
            Deque<String> todo = new ArrayDeque<>(next.get(role));
            while (!todo.isEmpty()) {
                String lower = todo.pop();
                if (seen.add(lower)) {
                    todo.addAll(next.getOrDefault(lower, Set.of()));
                }
            }
            reach.put(role, Set.copyOf(seen));
        }
        return Map.copyOf(reach);
    }
}
