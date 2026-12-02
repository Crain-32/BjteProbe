package dev.crain.bjteprobe.code.calls;

import static org.assertj.core.api.Assertions.assertThat;

import dev.crain.bjteprobe.code.MethodRef;
import dev.crain.bjteprobe.code.TypeName;
import dev.crain.bjteprobe.core.Evidence;
import dev.crain.bjteprobe.core.Fact;
import dev.crain.bjteprobe.core.Location;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

/**
 * The methods between a flow's ends, on graphs written by hand: a source's side is everything reached from its callers
 * and theirs; a sink's, its callers and theirs; an open method may call anything.
 *
 * <pre>
 *   top -> left -> src          (left calls the source)
 *   top -> right -> sink        (right calls the sink)
 *   other -> sink               (calls the sink, unrelated to the source)
 *   left -> helper
 * </pre>
 */
class ChopTest {
    private static MethodRef method(String name) {
        return MethodRef.of(TypeName.of("app.C"), name, "()V");
    }

    private static final MethodRef TOP = method("top");
    private static final MethodRef LEFT = method("left");
    private static final MethodRef RIGHT = method("right");
    private static final MethodRef SRC = method("src");
    private static final MethodRef SINK = method("sink");
    private static final MethodRef OTHER = method("other");
    private static final MethodRef HELPER = method("helper");
    private static final List<MethodRef> ALL = List.of(TOP, LEFT, RIGHT, SRC, SINK, OTHER, HELPER);

    private static class Hand implements Reachability.Graph {
        final Map<MethodRef, List<Reachability.Step>> steps = new LinkedHashMap<>();
        final Map<MethodRef, List<Evidence>> open = new LinkedHashMap<>();

        Hand step(MethodRef from, MethodRef to) {
            steps.computeIfAbsent(from, key -> new ArrayList<>()).add(new Reachability.Step(to, Fact.of(null), Location.NOWHERE));
            return this;
        }

        @Override
        public Reachability.Steps steps(MethodRef method) {
            return new Reachability.Steps(steps.getOrDefault(method, List.of()), open.getOrDefault(method, List.of()));
        }
    }

    private static Hand graph() {
        return new Hand().step(TOP, LEFT).step(TOP, RIGHT).step(LEFT, SRC).step(RIGHT, SINK).step(OTHER, SINK).step(LEFT, HELPER);
    }

    @Test
    void theChopIsWhatTheSourceSideReachesAndTheSinkSideComesFrom() {
        Edges edges = Edges.of(graph(), ALL);
        Set<MethodRef> source = Chop.forward(edges, edges.calling(SRC::equals));
        Set<MethodRef> sink = Chop.backward(edges, edges.calling(SINK::equals));

        assertThat(source).containsExactlyInAnyOrder(LEFT, TOP, RIGHT, SRC, SINK, HELPER);
        assertThat(sink).containsExactlyInAnyOrder(RIGHT, OTHER, TOP);
        assertThat(Chop.between(source, sink)).containsExactlyInAnyOrder(TOP, RIGHT);
    }

    @Test
    void endsWithNothingBetweenThemHaveAnEmptyChop() {
        Edges edges = Edges.of(new Hand().step(LEFT, SRC).step(OTHER, SINK), ALL);

        assertThat(Chop.between(Chop.forward(edges, edges.calling(SRC::equals)), Chop.backward(edges, edges.calling(SINK::equals)))).isEmpty();
        assertThat(Chop.forward(edges, edges.calling(method("nowhere")::equals))).isEmpty();
    }

    @Test
    void anOpenMethodMayCallAnything() {
        Hand hand = new Hand().step(LEFT, SRC).step(OTHER, SINK).step(LEFT, HELPER);
        hand.open.put(HELPER, List.of(new Evidence("native", Location.NOWHERE)));
        Edges edges = Edges.of(hand, ALL);

        // HELPER is open: it may call the sink, so LEFT, its caller, is on the sink side; and a source side that
        // reaches it is everything.
        assertThat(Chop.backward(edges, edges.calling(SINK::equals))).contains(HELPER, LEFT);
        assertThat(Chop.forward(edges, edges.calling(SRC::equals))).containsExactlyInAnyOrderElementsOf(ALL);
    }

    @Test
    void aCallNamingAnEndCountsAsCallingIt() {
        Hand hand = new Hand() {
            @Override
            public Reachability.Steps steps(MethodRef method) {
                return method.equals(LEFT) ? new Reachability.Steps(List.of(), List.of(new Reachability.Call(SRC, Location.NOWHERE, true)), List.of())
                        : super.steps(method);
            }
        };
        Edges edges = Edges.of(hand, ALL);

        assertThat(edges.calling(SRC::equals)).containsExactly(LEFT);
    }
}
