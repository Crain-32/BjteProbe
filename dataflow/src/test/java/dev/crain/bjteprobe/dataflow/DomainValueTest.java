package dev.crain.bjteprobe.dataflow;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Optional;
import java.util.SortedSet;
import java.util.TreeSet;
import java.util.function.UnaryOperator;
import org.junit.jupiter.api.Test;

/**
 * {@link Val.Domain}: dataflow carries an area's value without reading it, merges two where the area can, and
 * substitutes the values it holds. A toy domain stands in for spring.web's request patterns, which dataflow can't see.
 */
class DomainValueTest {
    /** A set of words that merges into the union of both, unless either is "solo"; it holds one value. */
    private record Words(SortedSet<String> words, Val held) implements DomainValue {
        static Words of(Val held, String... words) {
            return new Words(new TreeSet<>(java.util.List.of(words)), held);
        }

        @Override
        public String render() {
            return "words" + words + "(" + held.render() + ")";
        }

        @Override
        public SortedSet<Source> sources() {
            return held.sources();
        }

        @Override
        public int depth() {
            return 1 + held.depth();
        }

        @Override
        public DomainValue substitute(UnaryOperator<Val> each) {
            return new Words(words, each.apply(held));
        }

        @Override
        public Optional<DomainValue> merge(DomainValue other) {
            if (!(other instanceof Words that) || words.contains("solo") || that.words.contains("solo") || !held.equals(that.held)) {
                return Optional.empty();
            }
            TreeSet<String> all = new TreeSet<>(words);
            all.addAll(that.words);
            return Optional.of(new Words(all, held));
        }
    }

    private static final Val P0 = new Val.Param(0, Optional.of("path"));

    @Test
    void mergeableValuesBecomeOne() {
        Val merged = Dataflow.merge(new Val.Domain(Words.of(P0, "a")), new Val.Domain(Words.of(P0, "b")));
        assertThat(merged).isEqualTo(new Val.Domain(Words.of(P0, "a", "b")));
        assertThat(merged.render()).isEqualTo("words[a, b](p0(path))");
        assertThat(merged.sources()).containsExactly(new Source.Param(0, Optional.of("path")));
        assertThat(merged.depth()).isEqualTo(2);
    }

    @Test
    void othersStayAlternatives() {
        Val solo = new Val.Domain(Words.of(P0, "solo"));
        Val other = new Val.Domain(Words.of(P0, "b"));
        assertThat(Dataflow.merge(solo, other)).isEqualTo(new Val.OneOf(new TreeSet<>(java.util.List.of(solo, other))));
        assertThat(Dataflow.merge(other, Val.Const.of("x"))).isInstanceOf(Val.OneOf.class);
        assertThat(Dataflow.merge(other, other)).isSameAs(other);
    }

    /** What a callee's summary does with its parameters reaches the values a domain value holds. */
    @Test
    void substitutionReachesTheHeldValues() {
        Val domain = new Val.Domain(Words.of(P0, "a"));
        Val substituted = Vals.transform(domain, node -> node.equals(P0) ? Val.Const.of("/admin") : node);
        assertThat(substituted).isEqualTo(new Val.Domain(Words.of(Val.Const.of("/admin"), "a")));
        assertThat(substituted.sources()).isEmpty();
    }
}
