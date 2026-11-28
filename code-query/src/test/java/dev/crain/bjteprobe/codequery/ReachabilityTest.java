package dev.crain.bjteprobe.codequery;

import static org.assertj.core.api.Assertions.assertThat;

import dev.crain.bjteprobe.code.MethodRef;
import dev.crain.bjteprobe.core.Assumption;
import dev.crain.bjteprobe.core.Completeness;
import dev.crain.bjteprobe.core.Evidence;
import dev.crain.bjteprobe.core.Fact;
import dev.crain.bjteprobe.core.Location;
import dev.crain.bjteprobe.core.Tri;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import org.junit.jupiter.api.Test;

/**
 * The walk behind {@code reaches(a, b)}, over call graphs written by hand: what is TRUE, UNKNOWN and FALSE, recursion,
 * the order calls are visited in, the evidence, and an open walk.
 */
class ReachabilityTest {
    private static MethodRef method(String name) {
        return MethodRef.of(dev.crain.bjteprobe.code.TypeName.of("app.C"), name, "()V");
    }

    private static final MethodRef A = method("a");
    private static final MethodRef B = method("b");
    private static final MethodRef C = method("c");
    private static final MethodRef D = method("d");
    private static final MethodRef E = method("e");

    /** A graph of steps added by hand, each listed in the order given. */
    private static final class Hand implements Reachability.Graph {
        final Map<MethodRef, List<Reachability.Step>> steps = new LinkedHashMap<>();
        final Map<MethodRef, List<Reachability.Call>> calls = new LinkedHashMap<>();
        final Map<MethodRef, List<Evidence>> open = new LinkedHashMap<>();

        Hand sure(MethodRef from, MethodRef to) {
            return step(from, to, Fact.of(null));
        }

        Hand maybe(MethodRef from, MethodRef to) {
            return step(from, to, Fact.of(null).withTruth(Tri.UNKNOWN).because(new Evidence("maybe " + from.name() + to.name(), Location.NOWHERE)));
        }

        Hand step(MethodRef from, MethodRef to, Fact<?> how) {
            steps.computeIfAbsent(from, key -> new ArrayList<>()).add(new Reachability.Step(to, how, Location.NOWHERE));
            return this;
        }

        Hand call(MethodRef from, MethodRef named) {
            calls.computeIfAbsent(from, key -> new ArrayList<>()).add(new Reachability.Call(named, Location.NOWHERE, false));
            return this;
        }

        Hand open(MethodRef in, String why) {
            open.computeIfAbsent(in, key -> new ArrayList<>()).add(new Evidence(why, Location.NOWHERE));
            return this;
        }

        @Override
        public Reachability.Steps steps(MethodRef method) {
            return new Reachability.Steps(steps.getOrDefault(method, List.of()), calls.getOrDefault(method, List.of()),
                    open.getOrDefault(method, List.of()));
        }
    }

    private static Fact<Tri> reaches(Reachability.Graph graph, MethodRef from, MethodRef to) {
        return Reachability.walk(from, graph).answer(to.name(), method -> Fact.of(Tri.of(method.equals(to))), method -> Tri.FALSE,
                CodeTypes.render(to));
    }

    @Test
    void aSurePathIsTrueAndNamesTheShortest() {
        Hand graph = new Hand().sure(A, B).sure(B, C).sure(C, D).sure(A, D);
        Fact<Tri> answer = reaches(graph, A, D);
        assertThat(answer.value()).isEqualTo(Tri.TRUE);
        assertThat(answer.evidence().getFirst().fact()).isEqualTo("reaches app.C#d(): app.C#a() -> app.C#d()");
        assertThat(reaches(graph, A, C).evidence().getFirst().fact()).isEqualTo("reaches app.C#c(): app.C#a() -> app.C#b() -> app.C#c()");
    }

    @Test
    void onlyAnUnknownStepIsUnknownAndSaysWhich() {
        Hand graph = new Hand().sure(A, B).maybe(B, C).sure(C, D);
        Fact<Tri> answer = reaches(graph, A, D);
        assertThat(answer.value()).isEqualTo(Tri.UNKNOWN);
        assertThat(answer.evidence()).extracting(Evidence::fact)
                .containsExactly("may reach app.C#d(): app.C#a() -> app.C#b() -> app.C#c() -> app.C#d()", "the step to app.C#c() is unknown: maybe bc");
    }

    @Test
    void aCompleteWalkThatMissesIsFalse() {
        Hand graph = new Hand().sure(A, B).maybe(B, C);
        assertThat(reaches(graph, A, E)).isEqualTo(Fact.of(Tri.FALSE));
    }

    /** Code past which anything may run (unreadable, a dispatch that gave up) rules nothing out: UNKNOWN, partial, never FALSE. */
    @Test
    void anOpenWalkIsNeverFalse() {
        Hand graph = new Hand().sure(A, B).open(B, "B's code can't be read");
        Fact<Tri> answer = reaches(graph, A, E);
        assertThat(answer.value()).isEqualTo(Tri.UNKNOWN);
        assertThat(answer.completeness()).isEqualTo(Completeness.PARTIAL);
        assertThat(answer.evidence().getFirst().fact()).endsWith("can't rule it out: B's code can't be read");
        // What it does reach is still TRUE.
        assertThat(reaches(graph, A, B).value()).isEqualTo(Tri.TRUE);
    }

    /** A method reaches itself only through a cycle; a cycle anywhere ends. */
    @Test
    void recursionEndsAndSelfReachIsACycle() {
        Hand graph = new Hand().sure(A, A).sure(B, C).sure(C, B).sure(D, E);
        assertThat(reaches(graph, A, A).value()).isEqualTo(Tri.TRUE);
        assertThat(reaches(graph, B, B).evidence().getFirst().fact()).isEqualTo("reaches app.C#b(): app.C#b() -> app.C#c() -> app.C#b()");
        assertThat(reaches(graph, D, D).value()).isEqualTo(Tri.FALSE);
        assertThat(reaches(graph, D, E).value()).isEqualTo(Tri.TRUE);
    }

    /**
     * A method first met through an UNKNOWN step and later through a TRUE one is TRUE, and what it reaches is too,
     * whatever order the steps are listed in.
     */
    @Test
    void theAnswerDoesntDependOnVisitOrder() {
        List<String[]> edges = List.of(new String[] {"a", "c", "?"}, new String[] {"a", "b", "!"}, new String[] {"b", "c", "!"},
                new String[] {"c", "d", "!"}, new String[] {"d", "c", "?"}, new String[] {"c", "e", "?"});
        Random random = new Random(7);
        for (int round = 0; round < 50; round++) {
            List<String[]> shuffled = new ArrayList<>(edges);
            Collections.shuffle(shuffled, random);
            Hand graph = new Hand();
            for (String[] edge : shuffled) {
                if (edge[2].equals("!")) {
                    graph.sure(method(edge[0]), method(edge[1]));
                } else {
                    graph.maybe(method(edge[0]), method(edge[1]));
                }
            }
            assertThat(reaches(graph, A, C).value()).isEqualTo(Tri.TRUE);
            assertThat(reaches(graph, A, D).value()).isEqualTo(Tri.TRUE);
            assertThat(reaches(graph, A, D).evidence().getFirst().fact()).isEqualTo("reaches app.C#d(): app.C#a() -> app.C#b() -> app.C#c() -> app.C#d()");
            assertThat(reaches(graph, A, E).value()).isEqualTo(Tri.UNKNOWN);
        }
    }

    /** An ambiguity note and an assumption on a TRUE step travel with the answer; a sure step's reasons don't. */
    @Test
    void labelsTravelWithThePath() {
        Assumption assumed = () -> "profiles(\"mail\")";
        Fact<Object> ambiguous = Fact.of(null).because(new Evidence(Evidence.AMBIGUOUS + "two beans", Location.NOWHERE))
                .because(new Evidence("a call on a field", Location.NOWHERE)).assuming(List.of(assumed));
        Hand graph = new Hand().step(A, B, ambiguous).sure(B, C);
        Fact<Tri> answer = reaches(graph, A, C);
        assertThat(answer.value()).isEqualTo(Tri.TRUE);
        assertThat(answer.ambiguous()).isTrue();
        assertThat(answer.assumptions()).containsExactly(assumed);
        assertThat(answer.evidence()).extracting(Evidence::fact).doesNotContain("a call on a field");
    }

    /** A call made in reached code reaches the method it names, whatever it dispatches to. */
    @Test
    void aCallReachesTheMethodItNames() {
        Hand graph = new Hand().sure(A, B).call(B, E).maybe(B, D);
        assertThat(reaches(graph, A, E).value()).isEqualTo(Tri.TRUE);
        assertThat(reaches(graph, A, E).evidence().getFirst().fact()).isEqualTo("reaches app.C#e(): app.C#a() -> app.C#b() -> app.C#e()");
        Hand unsure = new Hand().maybe(A, B).call(B, E);
        assertThat(reaches(unsure, A, E).value()).isEqualTo(Tri.UNKNOWN);
    }
}
