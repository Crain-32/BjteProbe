package dev.crain.bjteprobe.spring.web;

import static org.assertj.core.api.Assertions.assertThat;

import dev.crain.bjteprobe.core.Location;
import dev.crain.bjteprobe.core.Tri;
import dev.crain.bjteprobe.dataflow.Dataflow;
import dev.crain.bjteprobe.dataflow.DomainValue;
import dev.crain.bjteprobe.dataflow.Source;
import dev.crain.bjteprobe.dataflow.Val;
import dev.crain.bjteprobe.query.schema.CoarseKey;
import dev.crain.bjteprobe.spring.web.RequestPattern.DispatcherType;
import dev.crain.bjteprobe.spring.web.RequestPattern.Hole;
import dev.crain.bjteprobe.spring.web.RequestPattern.Text;
import java.util.List;
import java.util.Optional;
import java.util.TreeSet;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

/** Building request patterns: from text, from dataflow values, and the modifiers steps 3 and 5 apply. */
class RequestPatternTest {
    private static final Location HERE = Location.member("com.acme.SecurityConfig", "chain");
    private static final Val ID = new Val.Param(1, Optional.of("id"));

    private static Val concat(Val.Concat.Part... parts) {
        return new Val.Concat(List.of(parts));
    }

    @Test
    void aPatternRendersItsMethodsPathsDispatchesAndDialect() {
        RequestPattern mapping = RequestPattern.of("/greetings/{name}", PathDialect.PATH_PATTERN.withTrailingSlash(true)).handlerMethods(List.of("get"));
        assertThat(mapping.render()).isEqualTo("GET,HEAD /greetings/{name} (PATH_PATTERN, trailing slash)");
        assertThat(RequestPattern.TYPE.render(mapping)).isEqualTo(mapping.render());
        assertThat(RequestPattern.PATHS.get(mapping)).containsExactly("/greetings/{name}");
        assertThat(RequestPattern.METHODS.get(mapping)).containsExactly("GET", "HEAD");
        assertThat(RequestPattern.DISPATCHER_TYPES.get(mapping)).isEmpty();
        assertThat(RequestPattern.DIALECT.get(mapping)).isEqualTo(PathDialect.PATH_PATTERN.withTrailingSlash(true));
        assertThat(RequestPattern.EXACT.get(mapping)).isEqualTo(Tri.TRUE);
        RequestPattern forwards = RequestPattern.of("/**", PathDialect.PATH_PATTERN).dispatcherTypes(List.of(DispatcherType.ERROR, DispatcherType.FORWARD));
        assertThat(forwards.render()).isEqualTo("/** on FORWARD,ERROR (PATH_PATTERN)");
        assertThat(RequestPattern.union(List.of(RequestPattern.of("/a", PathDialect.ANT), RequestPattern.of("/b", PathDialect.ANT))).render())
                .isEqualTo("/a, /b (ANT)");
        assertThat(RequestPattern.union(List.of(RequestPattern.of("/a", PathDialect.ANT), RequestPattern.of("/b", PathDialect.PATH_PATTERN))).render())
                .isEqualTo("/a (ANT); /b (PATH_PATTERN)");
        assertThat(RequestPattern.DIALECT.get(RequestPattern.union(List.of(RequestPattern.of("/a", PathDialect.ANT),
                RequestPattern.of("/b", PathDialect.PATH_PATTERN))))).isNull();
    }

    /** A dataflow value's constant parts are text, the rest holes that keep the value and cite where it was read. */
    @Test
    void aValuesUnknownPartsAreHoles() {
        RequestPattern constant = RequestPattern.of(Val.Const.of("/admin/**"), PathDialect.ANT, HERE);
        assertThat(constant).isEqualTo(RequestPattern.of("/admin/**", PathDialect.ANT));
        RequestPattern holed = RequestPattern.of(concat(new Val.Concat.Text("/users/"), new Val.Concat.Value(ID)), PathDialect.PATH_PATTERN, HERE);
        assertThat(holed.render()).isEqualTo("/users/<?> (PATH_PATTERN)");
        assertThat(holed.exact()).isFalse();
        assertThat(holed.holes()).containsExactly(new Hole("p1(id)", HERE, Optional.of(ID)));
        assertThat(RequestPattern.HOLES.get(holed)).containsExactly("p1(id)");
        assertThat(holed.sources()).containsExactly(new Source.Param(1, Optional.of("id")));
        assertThat(holed.depth()).isEqualTo(2);
        RequestPattern opaque = RequestPattern.of(new Val.Opaque("widened", new TreeSet<>()), PathDialect.PATH_PATTERN, HERE);
        assertThat(opaque.render()).isEqualTo("<?> (PATH_PATTERN)");
        // A request pattern dataflow already carries is itself.
        assertThat(RequestPattern.of(new Val.Domain(holed), PathDialect.ANT, HERE)).isSameAs(holed);
    }

    /** One of several constants is one of several readings, not a union. */
    @Test
    void aOneOfIsReadings() {
        Val either = new Val.OneOf(new TreeSet<>(List.of(Val.Const.of("/a"), Val.Const.of("/b"))));
        RequestPattern pattern = RequestPattern.of(either, PathDialect.PATH_PATTERN, HERE);
        assertThat(pattern.readings()).hasSize(2);
        assertThat(pattern.render()).isEqualTo("oneof(/a (PATH_PATTERN) | /b (PATH_PATTERN))");
        assertThat(pattern.exact()).isFalse();
        assertThat(RequestPattern.EXACT.get(pattern)).isEqualTo(Tri.FALSE);
    }

    /** The first DomainValue: two patterns where paths meet are one, as readings, while there are few enough. */
    @Test
    void dataflowMergesPatternsIntoReadings() {
        RequestPattern a = RequestPattern.of("/a", PathDialect.ANT);
        RequestPattern b = RequestPattern.of("/b", PathDialect.ANT);
        Val merged = Dataflow.merge(new Val.Domain(a), new Val.Domain(b));
        assertThat(merged).isEqualTo(new Val.Domain(RequestPattern.oneOf(List.of(a, b))));
        assertThat(merged.render()).isEqualTo("oneof(/a (ANT) | /b (ANT))");
        // Past the limit, dataflow keeps them apart, as it does any values.
        RequestPattern many = RequestPattern.oneOf(IntStream.range(0, RequestPattern.MAX_READINGS)
                .mapToObj(i -> RequestPattern.of("/" + i, PathDialect.ANT)).toList());
        assertThat(many.merge(RequestPattern.of("/x", PathDialect.ANT))).isEmpty();
        assertThat(Dataflow.merge(new Val.Domain(many), new Val.Domain(RequestPattern.of("/x", PathDialect.ANT)))).isInstanceOf(Val.OneOf.class);
        // Two patterns that print alike but hold different holes stay two in dataflow's sorted sets.
        Val p1 = new Val.Domain(RequestPattern.of(concat(new Val.Concat.Text("/users/"), new Val.Concat.Value(ID)), PathDialect.ANT, HERE));
        Val p2 = new Val.Domain(RequestPattern.of(concat(new Val.Concat.Text("/users/"), new Val.Concat.Value(new Val.Param(2, Optional.of("name")))),
                PathDialect.ANT, HERE));
        assertThat(p1.render()).isEqualTo(p2.render());
        assertThat(p1.compareTo(p2)).isNotZero();
        assertThat(new TreeSet<>(List.of(p1, p2))).hasSize(2);
    }

    /** A caller's argument in place of a parameter makes a hole text. */
    @Test
    void substitutionFillsHoles() {
        RequestPattern holed = RequestPattern.of(concat(new Val.Concat.Text("/users/"), new Val.Concat.Value(ID)), PathDialect.PATH_PATTERN, HERE);
        DomainValue filled = holed.substitute(value -> value.equals(ID) ? Val.Const.of("me") : value);
        assertThat(filled).isEqualTo(RequestPattern.of("/users/me", PathDialect.PATH_PATTERN));
        DomainValue still = holed.substitute(value -> value.equals(ID) ? new Val.Param(0, Optional.of("x")) : value);
        assertThat(still.render()).isEqualTo("/users/<?> (PATH_PATTERN)");
        assertThat(still.sources()).containsExactly(new Source.Param(0, Optional.of("x")));
    }

    /** A servlet path or base path before every path; an unknown prefix is a hole. A regex already matches the whole path. */
    @Test
    void aPrefixGoesBeforeEveryPath() {
        RequestPattern union = RequestPattern.union(List.of(RequestPattern.of("/a", PathDialect.ANT), RequestPattern.of("/b/**", PathDialect.ANT)));
        assertThat(union.prefixed("/app").paths()).containsExactly("/app/a", "/app/b/**");
        assertThat(union.prefixed("/app/").paths()).containsExactly("/app/a", "/app/b/**");
        assertThat(union.prefixed(List.of(Hole.of("servletPath(..)", HERE))).paths()).containsExactly("<?>/a", "<?>/b/**");
        RequestPattern regex = RequestPattern.of("/a/.*", PathDialect.REGEX);
        assertThat(regex.prefixed("/app")).isEqualTo(regex);
        assertThat(RequestPattern.of(List.of(new Text("/a"), new Text("/b")), PathDialect.ANT)).isEqualTo(RequestPattern.of("/a/b", PathDialect.ANT));
    }

    /** The coarse key: the first literal segment every path starts with, else ANY. */
    @Test
    void theBucketIsTheFirstLiteralSegment() {
        assertThat(RequestPattern.of("/Admin/**", PathDialect.ANT).bucket()).isEqualTo("admin");
        assertThat(RequestPattern.of("/admin", PathDialect.PATH_PATTERN.withTrailingSlash(true)).bucket()).isEqualTo("admin");
        assertThat(RequestPattern.of("/{tenant}/x", PathDialect.PATH_PATTERN).bucket()).isEqualTo(CoarseKey.ANY);
        assertThat(RequestPattern.of("/**", PathDialect.PATH_PATTERN).bucket()).isEqualTo(CoarseKey.ANY);
        assertThat(RequestPattern.of("/ad*/x", PathDialect.PATH_PATTERN).bucket()).isEqualTo(CoarseKey.ANY);
        assertThat(RequestPattern.of("/", PathDialect.PATH_PATTERN).bucket()).isEqualTo("");
        // An unresolved placeholder or an unknown prefix is a hole: ANY.
        assertThat(RequestPattern.of(List.of(Hole.of("${api.base}", HERE), new Text("/x")), PathDialect.PATH_PATTERN).bucket()).isEqualTo(CoarseKey.ANY);
        assertThat(RequestPattern.of(List.of(new Text("/api/"), Hole.of("p1(id)", HERE)), PathDialect.PATH_PATTERN).bucket()).isEqualTo("api");
        // Suffix patterns make a one-segment path's first segment a glob.
        assertThat(RequestPattern.of("/report", PathDialect.ANT.withSuffixPatterns(true)).bucket()).isEqualTo(CoarseKey.ANY);
        assertThat(RequestPattern.of("/api/x", PathDialect.ANT.withSuffixPatterns(true)).bucket()).isEqualTo("api");
        // A regex's literal prefix bounds it.
        assertThat(RequestPattern.of("/api/v[0-9]+/.*", PathDialect.REGEX).bucket()).isEqualTo("api");
        assertThat(RequestPattern.of(".*", PathDialect.REGEX).bucket()).isEqualTo(CoarseKey.ANY);
        assertThat(RequestPattern.unknown("a lambda", HERE).bucket()).isEqualTo(CoarseKey.ANY);
        assertThat(RequestPattern.union(List.of(RequestPattern.of("/a", PathDialect.ANT), RequestPattern.of("/b", PathDialect.ANT))).bucket())
                .isEqualTo(CoarseKey.ANY);
    }
}
