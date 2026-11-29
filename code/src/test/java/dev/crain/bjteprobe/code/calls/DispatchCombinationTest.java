package dev.crain.bjteprobe.code.calls;

import static org.assertj.core.api.Assertions.assertThat;

import dev.crain.bjteprobe.code.MethodRef;
import dev.crain.bjteprobe.code.TypeName;
import dev.crain.bjteprobe.core.Evidence;
import dev.crain.bjteprobe.core.Fact;
import dev.crain.bjteprobe.core.Location;
import dev.crain.bjteprobe.core.Tri;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/**
 * How the call graph combines several dispatches' answers for one call: each lists every method the
 * call may run, so the call runs what all of them list.
 */
class DispatchCombinationTest {
    private static final MethodRef X = MethodRef.of(TypeName.of("app.X"), "m", "()V");
    private static final MethodRef Y = MethodRef.of(TypeName.of("app.Y"), "m", "()V");

    private static Dispatch.Targets sure(MethodRef... methods) {
        return new Dispatch.Targets(Fact.of(List.of(methods)));
    }

    private static Dispatch.Targets maybe(String why, MethodRef... methods) {
        return new Dispatch.Targets(Fact.of(List.of(methods)).withTruth(Tri.UNKNOWN)
                .because(new Evidence(why, Location.NOWHERE)));
    }

    @Test
    void theCallRunsWhatEveryAnswerLists() {
        Optional<Dispatch.Targets> combined = Dispatch.combined(List.of(sure(X, Y), sure(X)));

        assertThat(combined).isPresent();
        assertThat(combined.get().methods().value()).containsExactly(X);
        assertThat(combined.get().methods().truth()).isEqualTo(Tri.TRUE);
    }

    @Test
    void eachMethodIsAsSureAsTheLeastSureAnswer() {
        Fact<List<MethodRef>> methods = Dispatch.combined(List.of(sure(X), maybe("a field set elsewhere", X, Y)))
                .orElseThrow().methods();

        assertThat(methods.value()).containsExactly(X);
        assertThat(methods.truth()).isEqualTo(Tri.UNKNOWN);
        assertThat(methods.evidence()).extracting(Evidence::fact).contains("a field set elsewhere");
    }

    @Test
    void oneAnswerIsKeptAsItIs() {
        Dispatch.Targets only = maybe("why", X);

        assertThat(Dispatch.combined(List.of(only))).contains(only);
    }

    @Test
    void anUndeterminedAnswerRestrictsNothing() {
        Dispatch.Targets undetermined = new Dispatch.Targets(Fact.<List<MethodRef>>of(null)
                .withTruth(Tri.UNKNOWN));

        assertThat(Dispatch.combined(List.of(undetermined, sure(X, Y))).orElseThrow().methods().value())
                .containsExactly(X, Y);
        assertThat(Dispatch.combined(List.of(undetermined))).isEmpty();
    }

    @Test
    void noAnswerLeavesTheCallToTheClassHierarchy() {
        assertThat(Dispatch.combined(List.of())).isEmpty();
    }
}
