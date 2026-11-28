package dev.crain.bjteprobe.spring.web;

import static org.assertj.core.api.Assertions.assertThat;

import dev.crain.bjteprobe.core.Applicability;
import dev.crain.bjteprobe.core.Fact;
import dev.crain.bjteprobe.core.Location;
import dev.crain.bjteprobe.core.Tri;
import dev.crain.bjteprobe.query.Queries;
import dev.crain.bjteprobe.query.eval.Checker;
import dev.crain.bjteprobe.query.eval.Evaluator;
import dev.crain.bjteprobe.query.eval.Result;
import dev.crain.bjteprobe.query.schema.Attr;
import dev.crain.bjteprobe.query.schema.CoarseKey;
import dev.crain.bjteprobe.query.schema.EntityType;
import dev.crain.bjteprobe.query.schema.FactStrategy;
import dev.crain.bjteprobe.query.schema.Fn2;
import dev.crain.bjteprobe.query.schema.Prim;
import dev.crain.bjteprobe.query.schema.RelationDef;
import dev.crain.bjteprobe.query.schema.Schema;
import dev.crain.bjteprobe.query.schema.SchemaProvider;
import dev.crain.bjteprobe.query.text.Parsed;
import dev.crain.bjteprobe.spring.FixtureScan;
import dev.crain.bjteprobe.spring.web.RequestPattern.DispatcherType;
import dev.crain.bjteprobe.spring.web.RequestPattern.Hole;
import dev.crain.bjteprobe.spring.web.RequestPattern.Text;
import dev.crain.bjteprobe.testkit.Fixtures;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.ServiceLoader;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BiFunction;
import org.junit.jupiter.api.Test;

/**
 * The keyed functions (see docs/performance.md): a function is FALSE, with nothing a
 * query needs from it, for two patterns whose buckets differ, so a join through it gives the same answer bucketed as
 * not. Checked on a corpus of patterns in every dialect, with holes, regexes, methods and dispatches: pair by pair, and
 * through the evaluator.
 */
class WebFunctionsTest {
    private static final Location HERE = Location.member("com.acme.Config", "chain");
    private static final PathDialect MVC_53 = PathDialect.PATH_PATTERN.withTrailingSlash(true);

    static List<RequestPattern> corpus() {
        List<RequestPattern> out = new ArrayList<>();
        for (String text : List.of("/admin", "/admin/**", "/admin/{id}", "/Admin/x", "/admin/x*", "/api/**", "/api/v1/{id}", "/api/{*rest}", "/",
                "/**", "/{tenant}/admin", "/*/admin", "/a*", "/report", "/report.pdf", "/accounts/{username}/**", "/accounts/signup/**")) {
            out.add(RequestPattern.of(text, PathDialect.PATH_PATTERN));
            out.add(RequestPattern.of(text, MVC_53));
            out.add(RequestPattern.of(text, PathDialect.ANT.withTrailingSlash(true).withSuffixPatterns(true)));
            out.add(RequestPattern.of(text, PathDialect.ANT.withLegacyDoubleWildcard(true)));
        }
        out.add(RequestPattern.of("/admin/**", PathDialect.PATH_PATTERN.withCaseSensitive(false)));
        out.add(RequestPattern.of("/ADMIN/x", PathDialect.PATH_PATTERN));
        out.add(RequestPattern.of("/api/v[0-9]+/.*", PathDialect.REGEX));
        out.add(RequestPattern.of("/admin", PathDialect.REGEX));
        out.add(RequestPattern.of(".*\\.json", PathDialect.REGEX));
        out.add(RequestPattern.unknown("a lambda", HERE));
        out.add(RequestPattern.of(List.of(new Text("/admin/"), Hole.of("p1(id)", HERE)), PathDialect.PATH_PATTERN));
        out.add(RequestPattern.of(List.of(Hole.of("servletPath(..)", HERE), new Text("/admin/**")), PathDialect.PATH_PATTERN));
        out.add(RequestPattern.of(List.of(new Text("/api/"), Hole.of("${version}", HERE), new Text("/x")), PathDialect.PATH_PATTERN));
        out.add(RequestPattern.of("/admin/**", PathDialect.PATH_PATTERN).methods(List.of("GET")));
        out.add(RequestPattern.of("/admin/{id}", MVC_53).handlerMethods(List.of("GET")));
        out.add(RequestPattern.of("/**", PathDialect.PATH_PATTERN).dispatcherTypes(List.of(DispatcherType.FORWARD)));
        out.add(RequestPattern.oneOf(List.of(RequestPattern.of("/admin/a", PathDialect.ANT), RequestPattern.of("/admin/b", PathDialect.ANT))));
        out.add(RequestPattern.oneOf(List.of(RequestPattern.of("/admin/a", PathDialect.ANT), RequestPattern.of("/api/b", PathDialect.ANT))));
        out.add(RequestPattern.union(List.of(RequestPattern.of("/api/a", PathDialect.ANT), RequestPattern.of("/api/b/**", PathDialect.ANT))));
        return out;
    }

    private static final List<BiFunction<RequestPattern, RequestPattern, Fact<Tri>>> FUNCTIONS = List.of(RequestRelations::covers,
            RequestRelations::overlaps, RequestRelations::moreSpecific);

    /** Pair by pair: differing buckets (neither ANY) are FALSE, with no evidence or assumption. */
    @Test
    void differingBucketsAreFalse() {
        List<RequestPattern> corpus = corpus();
        int differing = 0;
        for (RequestPattern a : corpus) {
            for (RequestPattern b : corpus) {
                Object one = WebFunctions.KEY.bucket(a);
                Object two = WebFunctions.KEY.bucket(b);
                if (one == CoarseKey.ANY || two == CoarseKey.ANY || one.equals(two)) {
                    continue;
                }
                differing++;
                for (BiFunction<RequestPattern, RequestPattern, Fact<Tri>> function : FUNCTIONS) {
                    Fact<Tri> answer = function.apply(a, b);
                    assertThat(answer.value()).as(a.render() + " / " + b.render()).isEqualTo(Tri.FALSE);
                    assertThat(answer.evidence()).isEmpty();
                    assertThat(answer.assumptions()).isEmpty();
                }
            }
        }
        assertThat(differing).isGreaterThan(1000);
        assertThat(WebFunctions.COVERS.def().keyed()).isTrue();
        assertThat(WebFunctions.OVERLAPS.def().keyed()).isTrue();
        assertThat(WebFunctions.MORE_SPECIFIC.def().keyed()).isTrue();
        assertThat(WebFunctions.COVERS.def().covers()).isEmpty();
    }

    /** A row holding a pattern, for joins in the evaluator. */
    record PatternRow(long index, RequestPattern pattern) {
        static final EntityType<PatternRow> TYPE = EntityType.of("PatternRow", PatternRow.class, row -> Long.toString(row.index()));
        static final Attr<PatternRow, Long> INDEX = TYPE.attr("index", Prim.INT, PatternRow::index);
        static final Attr<PatternRow, RequestPattern> PATTERN = TYPE.attr("pattern", RequestPattern.TYPE, PatternRow::pattern);
    }

    static final RelationDef<PatternRow> LEFT = RelationDef.of("leftPattern", PatternRow.TYPE);
    static final RelationDef<PatternRow> RIGHT = RelationDef.of("rightPattern", PatternRow.TYPE);
    static final AtomicInteger KEYED_CALLS = new AtomicInteger();
    static final AtomicInteger PLAIN_CALLS = new AtomicInteger();

    /** The same three functions twice: keyed as spring.web's are, and plain; both count their calls. */
    static final class Probe implements SchemaProvider {
        @Override
        public void contribute(Schema.Builder schema) {
            Schema.Area area = schema.domain("webtest");
            area.relation(LEFT).relation(RIGHT).strategy(FactStrategy.of("webtest.patterns", Applicability.ALWAYS, List.of(LEFT, RIGHT), extraction -> {
                List<RequestPattern> corpus = corpus();
                for (int i = 0; i < corpus.size(); i++) {
                    extraction.add(LEFT, Fact.of(new PatternRow(i, corpus.get(i))));
                    extraction.add(RIGHT, Fact.of(new PatternRow(i, corpus.get(i))));
                }
            }));
            List<String> names = List.of("covers", "overlaps", "moreSpecific");
            for (int i = 0; i < names.size(); i++) {
                BiFunction<RequestPattern, RequestPattern, Fact<Tri>> body = FUNCTIONS.get(i);
                area.function(Fn2.of(names.get(i) + "Keyed", Prim.BOOL, "a", RequestPattern.TYPE, "b", RequestPattern.TYPE, (a, b, context) -> {
                    KEYED_CALLS.incrementAndGet();
                    return body.apply(a, b);
                }).keyed(WebFunctions.KEY, WebFunctions.KEY));
                area.function(Fn2.of(names.get(i) + "Plain", Prim.BOOL, "a", RequestPattern.TYPE, "b", RequestPattern.TYPE, (a, b, context) -> {
                    PLAIN_CALLS.incrementAndGet();
                    return body.apply(a, b);
                }));
            }
        }
    }

    /** Through the evaluator: each join gives the same rows, labels included, bucketed and not, with fewer calls bucketed. */
    @Test
    void bucketedAndUnbucketedJoinsAgree() {
        List<SchemaProvider> providers = new ArrayList<>();
        ServiceLoader.load(SchemaProvider.class, Schema.class.getClassLoader()).forEach(providers::add);
        providers.add(new Probe());
        Schema schema = Schema.of(providers);
        try (FixtureScan scan = FixtureScan.of(Fixtures.named("boot-3.5"), false)) {
            Evaluator evaluator = Evaluator.of(scan.scan(), schema);
            for (String function : List.of("covers", "overlaps", "moreSpecific")) {
                KEYED_CALLS.set(0);
                PLAIN_CALLS.set(0);
                String keyed = run(evaluator, schema, scan, function + "Keyed").replace(function + "Keyed", function);
                int keyedCalls = KEYED_CALLS.get();
                String plain = run(evaluator, schema, scan, function + "Plain").replace(function + "Plain", function);
                assertThat(keyed).as(function).isEqualTo(plain);
                assertThat(keyedCalls).as(function).isLessThan(PLAIN_CALLS.get());
                assertThat(keyed).contains("TRUE");
            }
        }
    }

    /** The join, with the answer selected through the same function (so a skipped FALSE would show as a missing row). */
    private static String run(Evaluator evaluator, Schema schema, FixtureScan scan, String function) {
        String text = """
                with domain [spring, webtest] {
                    from leftPattern a, rightPattern b
                    where %1$s(a.pattern, b.pattern) or not %1$s(a.pattern, b.pattern)
                    select a.index, b.index, %1$s(a.pattern, b.pattern)
                    from leftPattern a, rightPattern b
                    where %1$s(a.pattern, b.pattern)
                    select a.index, b.index
                }
                """.formatted(function);
        Parsed parsed = Queries.parse("keyed", text);
        assertThat(parsed.problems()).isEmpty();
        Checker.Checked checked = Queries.check(parsed, schema, Optional.of(scan.scan()));
        assertThat(checked.problems()).isEmpty();
        return String.join("\n", checked.statements().stream().map(evaluator::run).map(Result::render).toList());
    }
}
