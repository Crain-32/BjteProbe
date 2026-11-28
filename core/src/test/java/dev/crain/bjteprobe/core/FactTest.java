package dev.crain.bjteprobe.core;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.TreeSet;
import org.junit.jupiter.api.Test;

/** {@link Fact#and}'s shortcuts for plain facts give what conjoining every part would. */
class FactTest {
    private record Named(String render) implements Assumption {
    }

    private static final Evidence ONE = new Evidence("one", Location.NOWHERE);
    private static final Evidence TWO = new Evidence("two", Location.NOWHERE);

    /** Conjunction without the shortcuts: copy everything, add the other's evidence and assumptions. */
    private static <T> Fact<T> reference(Fact<T> left, Fact<?> right) {
        List<Evidence> all = new ArrayList<>(left.evidence());
        right.evidence().stream().filter(item -> !all.contains(item)).forEach(all::add);
        TreeSet<Assumption> assumed = new TreeSet<>(left.assumptions());
        assumed.addAll(right.assumptions());
        return new Fact<>(left.value(), left.truth().and(right.truth()), left.completeness().and(right.completeness()), all, assumed);
    }

    private static List<Fact<Object>> facts() {
        List<Fact<Object>> facts = new ArrayList<>();
        for (Tri truth : Tri.values()) {
            for (Completeness completeness : Completeness.values()) {
                for (List<Evidence> evidence : List.of(List.<Evidence>of(), List.of(ONE), List.of(TWO, ONE), List.of(TWO, TWO))) {
                    for (List<Assumption> assumptions : List.<List<Assumption>>of(List.of(), List.of(new Named("a")), List.of(new Named("b"), new Named("a")))) {
                        facts.add(new Fact<>("v", truth, completeness, evidence, new TreeSet<>(assumptions)));
                    }
                }
            }
        }
        return facts;
    }

    @Test
    void conjoiningAgreesWithConjoiningEveryPart() {
        for (Fact<Object> left : facts()) {
            for (Fact<Object> right : facts()) {
                Fact<Object> conjoined = left.and(right);
                assertThat(conjoined).as(left + " and " + right).isEqualTo(reference(left, right));
                assertThat(conjoined.evidence()).as(left + " and " + right).containsExactlyElementsOf(reference(left, right).evidence());
                assertThat(conjoined.assumptions()).containsExactlyElementsOf(reference(left, right).assumptions());
            }
        }
    }

    @Test
    void aPlainFactLeavesTheOtherAsItIs() {
        Fact<String> labelled = Fact.of("x", ONE).withTruth(Tri.UNKNOWN).partial();
        assertThat(labelled.and(Fact.of("plain"))).isSameAs(labelled);
        assertThat(Fact.of("plain").and(labelled)).isEqualTo(new Fact<>("plain", Tri.UNKNOWN, Completeness.PARTIAL, List.of(ONE), new TreeSet<>()));
        assertThat(Fact.of("x").assumptions()).isEmpty();
        assertThat(Fact.of("x").withTruth(Tri.TRUE)).isEqualTo(Fact.of("x"));
    }

    /** The fact's collections can't be changed through it, nor through what they were made from. */
    @Test
    void labelsAreImmutable() {
        List<Evidence> evidence = new ArrayList<>(List.of(ONE));
        TreeSet<Assumption> assumptions = new TreeSet<>(List.of(new Named("a")));
        Fact<String> fact = new Fact<>("x", Tri.TRUE, Completeness.COMPLETE, evidence, assumptions);
        evidence.add(TWO);
        assumptions.add(new Named("b"));
        assertThat(fact.evidence()).containsExactly(ONE);
        assertThat(fact.assumptions()).extracting(Assumption::render).containsExactly("a");
        assertThat(fact.and(Fact.of("y", TWO)).assumptions()).extracting(Assumption::render).containsExactly("a");
    }
}
