package dev.crain.bjteprobe.code.calls;

import static org.assertj.core.api.Assertions.assertThat;

import dev.crain.bjteprobe.code.MethodRef;
import dev.crain.bjteprobe.code.TypeName;
import dev.crain.bjteprobe.core.Fact;
import dev.crain.bjteprobe.core.Location;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** The call graph's recursion cycles: mutual recursion, a method calling itself, and methods in none. */
class ComponentsTest {
    private static MethodRef method(String name) {
        return MethodRef.of(TypeName.of("app.C"), name, "()V");
    }

    private static final MethodRef A = method("a");
    private static final MethodRef PING = method("ping");
    private static final MethodRef PONG = method("pong");
    private static final MethodRef SELF = method("self");
    private static final MethodRef LEAF = method("leaf");

    @Test
    void cyclesAreTheMethodsThatCallEachOther() {
        Map<MethodRef, List<Reachability.Step>> steps = new LinkedHashMap<>();
        java.util.function.BiConsumer<MethodRef, MethodRef> step = (from, to) -> steps.computeIfAbsent(from, key -> new ArrayList<>())
                .add(new Reachability.Step(to, Fact.of(null), Location.NOWHERE));
        step.accept(A, PING);
        step.accept(PING, PONG);
        step.accept(PONG, PING);
        step.accept(PONG, LEAF);
        step.accept(A, SELF);
        step.accept(SELF, SELF);
        Edges edges = Edges.of(method -> new Reachability.Steps(steps.getOrDefault(method, List.of()), List.of()), List.of(A, PING, PONG, SELF, LEAF));
        Components components = Components.of(edges);

        assertThat(components.cycle(PING)).contains(new java.util.TreeSet<>(List.of(PING, PONG)));
        assertThat(components.cycle(PONG)).contains(new java.util.TreeSet<>(List.of(PING, PONG)));
        assertThat(components.cycle(SELF)).contains(java.util.Set.of(SELF));
        assertThat(components.cycle(A)).isEmpty();
        assertThat(components.cycle(LEAF)).isEmpty();
    }
}
