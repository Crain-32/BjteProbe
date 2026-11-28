package dev.crain.bjteprobe.spring.web;

import static org.assertj.core.api.Assertions.assertThat;

import dev.crain.bjteprobe.core.Evidence;
import dev.crain.bjteprobe.core.Fact;
import dev.crain.bjteprobe.core.Location;
import dev.crain.bjteprobe.core.Tri;
import dev.crain.bjteprobe.spring.web.RequestPattern.DispatcherType;
import dev.crain.bjteprobe.spring.web.RequestPattern.Hole;
import dev.crain.bjteprobe.spring.web.RequestPattern.Part;
import dev.crain.bjteprobe.spring.web.RequestPattern.Text;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * {@code covers}, {@code overlaps} and {@code moreSpecific} on request patterns: sound three-valued over holes and
 * readings, the dialects read as Spring reads them. The cases that read paths were checked against Spring's own matchers
 * (PathPatternParser and AntPathMatcher of spring-web and spring-core 5.3.31, 6.2.19 and 7.1.0).
 */
class RequestRelationsTest {
    private static final PathDialect MVC_53 = PathDialect.PATH_PATTERN.withTrailingSlash(true);
    private static final Location HERE = Location.member("com.acme.SecurityConfig", "chain");

    private static RequestPattern ant(String text) {
        return RequestPattern.of(text, PathDialect.ANT);
    }

    private static RequestPattern pp(String text) {
        return RequestPattern.of(text, PathDialect.PATH_PATTERN);
    }

    private static RequestPattern mvc53(String text) {
        return RequestPattern.of(text, MVC_53);
    }

    private static RequestPattern regex(String text) {
        return RequestPattern.of(text, PathDialect.REGEX);
    }

    /** {@code before}, a hole, then {@code after}. */
    private static RequestPattern holed(String before, String after) {
        List<Part> parts = List.of(new Text(before), Hole.of("p1(id)", HERE), new Text(after));
        return RequestPattern.of(parts, PathDialect.PATH_PATTERN);
    }

    private static Tri covers(RequestPattern a, RequestPattern b) {
        return RequestRelations.covers(a, b).value();
    }

    private static Tri overlaps(RequestPattern a, RequestPattern b) {
        return RequestRelations.overlaps(a, b).value();
    }

    private static Tri moreSpecific(RequestPattern a, RequestPattern b) {
        return RequestRelations.moreSpecific(a, b).value();
    }

    /** The bypass mvcMatchers exist for: an Ant rule takes no trailing slash, a 5.3 MVC mapping does. */
    @Test
    void theDialectOnEachSideDecidesTheTrailingSlash() {
        assertThat(covers(ant("/admin"), mvc53("/admin"))).isEqualTo(Tri.FALSE);
        assertThat(overlaps(ant("/admin"), mvc53("/admin"))).isEqualTo(Tri.TRUE);
        assertThat(covers(mvc53("/admin"), mvc53("/admin"))).isEqualTo(Tri.TRUE);
        // 6.x: no trailing slash on either side.
        assertThat(covers(ant("/admin"), pp("/admin"))).isEqualTo(Tri.TRUE);
        assertThat(covers(ant("/admin/**"), mvc53("/admin"))).isEqualTo(Tri.TRUE);
        assertThat(covers(pp("/admin/**"), mvc53("/admin/{id}"))).isEqualTo(Tri.TRUE);
    }

    /** Pattern against pattern, not against a sample path. */
    @Test
    void patternsCompareAsSets() {
        assertThat(covers(pp("/admin/**"), pp("/admin/{id}"))).isEqualTo(Tri.TRUE);
        assertThat(covers(pp("/admin/x"), pp("/admin/{id}"))).isEqualTo(Tri.FALSE);
        assertThat(overlaps(pp("/admin/x"), pp("/admin/{id}"))).isEqualTo(Tri.TRUE);
        assertThat(covers(ant("/reports/public-*"), pp("/reports/{type}"))).isEqualTo(Tri.FALSE);
        assertThat(overlaps(ant("/reports/public-*"), pp("/reports/{type}"))).isEqualTo(Tri.TRUE);
        assertThat(covers(pp("/accounts/{username}/**"), pp("/accounts/signup/**"))).isEqualTo(Tri.TRUE);
        assertThat(covers(pp("/accounts/signup/**"), pp("/accounts/{username}/**"))).isEqualTo(Tri.FALSE);
        assertThat(overlaps(pp("/accounts/{username}/**"), pp("/accounts/signup/**"))).isEqualTo(Tri.TRUE);
        assertThat(overlaps(pp("/public/**"), pp("/admin/**"))).isEqualTo(Tri.FALSE);
        assertThat(covers(pp("/**"), mvc53("/greetings/{name}"))).isEqualTo(Tri.TRUE);
        // {id:\d+} isn't any segment: it covers a number, not a name.
        assertThat(covers(pp("/a/{id:\\d+}"), pp("/a/42"))).isEqualTo(Tri.TRUE);
        assertThat(covers(pp("/a/{id:\\d+}"), pp("/a/{name}"))).isEqualTo(Tri.FALSE);
        assertThat(overlaps(pp("/a/{id:\\d+}"), pp("/a/x"))).isEqualTo(Tri.FALSE);
        assertThat(covers(pp("/a/*.json"), pp("/a/{x}.json"))).isEqualTo(Tri.UNKNOWN);
        assertThat(overlaps(pp("/a/*.json"), pp("/a/{x}.json"))).isEqualTo(Tri.TRUE);
    }

    /** TRUE whatever the hole holds, FALSE for no reading, otherwise UNKNOWN citing the hole. */
    @Test
    void holesAreUnknownOnlyWhereTheyDecide() {
        assertThat(covers(pp("/admin/**"), holed("/admin/", ""))).isEqualTo(Tri.TRUE);
        assertThat(overlaps(pp("/admin/**"), holed("/admin/", ""))).isEqualTo(Tri.TRUE);
        assertThat(overlaps(pp("/public/**"), holed("/admin/", ""))).isEqualTo(Tri.FALSE);
        assertThat(covers(pp("/public/**"), holed("/admin/", ""))).isEqualTo(Tri.FALSE);
        assertThat(covers(holed("/api/", ""), pp("/web/users"))).isEqualTo(Tri.FALSE);
        Fact<Tri> unknown = RequestRelations.covers(pp("/admin/**"), holed("", "/x"));
        assertThat(unknown.value()).isEqualTo(Tri.UNKNOWN);
        assertThat(unknown.evidence()).extracting(Evidence::fact).singleElement().asString().startsWith("p1(id) isn't known, so whether");
        assertThat(unknown.evidence()).extracting(Evidence::at).containsExactly(HERE);
        assertThat(covers(holed("/api/", ""), pp("/api/users"))).isEqualTo(Tri.UNKNOWN);
        // A hole covers nothing for sure: whatever it holds, the other side may hold a path it doesn't.
        assertThat(covers(holed("/api/", ""), holed("/api/", ""))).isEqualTo(Tri.UNKNOWN);
        // An unknown prefix (a servlet path nothing traced) before a pattern: only the end is known.
        RequestPattern prefixed = pp("/reports/**").prefixed(List.of(Hole.of("servletPath(..)", HERE)));
        assertThat(covers(pp("/app/**"), prefixed)).isEqualTo(Tri.UNKNOWN);
        assertThat(overlaps(pp("/app/**"), prefixed)).isEqualTo(Tri.UNKNOWN);
        // Whatever the prefix holds, the path has a reports segment.
        assertThat(overlaps(pp("/app/x.html"), prefixed)).isEqualTo(Tri.FALSE);
    }

    /** TRUE and FALSE carry nothing, so a keyed join may skip a FALSE. */
    @Test
    void onlyUnknownCarriesEvidence() {
        assertThat(RequestRelations.covers(pp("/a"), pp("/b")).evidence()).isEmpty();
        assertThat(RequestRelations.covers(pp("/a/**"), pp("/a/b")).evidence()).isEmpty();
        assertThat(RequestRelations.overlaps(holed("/a/", ""), pp("/b/**")).evidence()).isEmpty();
        // /a/?* and /a/*? are one set, which neither the proof nor a witness settles: imprecise, never wrong.
        assertThat(RequestRelations.covers(pp("/a/?*"), pp("/a/*?")).evidence()).extracting(Evidence::fact)
                .containsExactly("no request was found that settles it, so whether every request /a/*? (PATH_PATTERN) matches, "
                        + "/a/?* (PATH_PATTERN) matches too isn't known");
        assertThat(covers(pp("/a/*x"), pp("/a/y*"))).isEqualTo(Tri.FALSE);
    }

    /** A request denotation includes the HTTP method: a GET rule overlaps an any-method mapping but doesn't cover it. */
    @Test
    void methodsAreADimension() {
        RequestPattern getRule = pp("/orders/**").methods(List.of("GET"));
        RequestPattern anyMapping = mvc53("/orders/{id}");
        RequestPattern getMapping = mvc53("/orders/{id}").handlerMethods(List.of("GET"));
        assertThat(overlaps(getRule, anyMapping)).isEqualTo(Tri.TRUE);
        assertThat(covers(getRule, anyMapping)).isEqualTo(Tri.FALSE);
        // A GET mapping answers HEAD too, which a GET-only rule doesn't match.
        assertThat(getMapping.alternatives().getFirst().methods()).containsExactly("GET", "HEAD");
        assertThat(covers(getRule, getMapping)).isEqualTo(Tri.FALSE);
        assertThat(covers(pp("/orders/**").methods(List.of("GET", "HEAD")), getMapping)).isEqualTo(Tri.TRUE);
        assertThat(overlaps(pp("/orders/**").methods(List.of("POST")), getMapping)).isEqualTo(Tri.FALSE);
        // Any method covers a list; a list never covers any method, even every method it can name.
        assertThat(covers(pp("/orders/**"), getMapping)).isEqualTo(Tri.TRUE);
        RequestPattern named = pp("/orders/**").methods(RequestRelations.METHODS);
        assertThat(covers(named, anyMapping)).isEqualTo(Tri.FALSE);
        // A method a hole can't change decides alone: no POST reaches the GET rule, whatever the path holds.
        assertThat(covers(getRule, holed("/orders/", ""))).isEqualTo(Tri.FALSE);
        // Methods split across alternatives still cover.
        RequestPattern split = RequestPattern.union(List.of(pp("/orders/**").methods(List.of("GET")), pp("/orders/**").methods(List.of("HEAD"))));
        assertThat(covers(split, getMapping)).isEqualTo(Tri.TRUE);
    }

    /**
     * A router predicate the scanner can't read may narrow the HTTP methods, so a route's methods are an upper bound,
     * marked as holes mark a path. The relations are UNKNOWN wherever the methods decide: read as exact,
     * {@code covers(GET /api/**, path("/api/items").and(unread))} would be FALSE (a POST witness the route may not
     * have) and {@code overlaps(GET rule, GET,POST? route)} TRUE (the route may be POST only), both wrong.
     */
    @Test
    void inexactMethodsAreUnknownWhereTheyDecide() {
        RequestPattern getRule = pp("/api/**").methods(List.of("GET"));
        RequestPattern asBefore = holed("/api/items/", "");
        RequestPattern route = asBefore.inexactMethods("the predicate p1(predicate)");
        assertThat(covers(getRule, asBefore)).isEqualTo(Tri.FALSE);
        assertThat(covers(getRule, route)).isEqualTo(Tri.UNKNOWN);
        assertThat(RequestRelations.covers(getRule, route).evidence()).extracting(Evidence::fact)
                .anySatisfy(fact -> assertThat(fact).startsWith("the predicate p1(predicate) may narrow the HTTP methods, so whether every request"));
        assertThat(route.render()).isEqualTo("ANY? /api/items/<?> (PATH_PATTERN)");
        assertThat(RequestPattern.METHODS_EXACT.get(route)).isEqualTo(Tri.FALSE);
        assertThat(route.exact()).isFalse();
        // The path still decides, and an any-method rule over the upper bound still covers it.
        assertThat(covers(pp("/other/**"), route)).isEqualTo(Tri.FALSE);
        assertThat(overlaps(pp("/other/**"), route)).isEqualTo(Tri.FALSE);
        assertThat(covers(pp("/api/**"), route)).isEqualTo(Tri.TRUE);

        RequestPattern getOrPost = pp("/api/items").methods(List.of("GET", "POST")).inexactMethods("a custom predicate");
        assertThat(getOrPost.render()).isEqualTo("GET,POST? /api/items (PATH_PATTERN)");
        // No method of the upper bound is the rule's: FALSE whichever it has.
        assertThat(covers(pp("/api/**").methods(List.of("DELETE")), getOrPost)).isEqualTo(Tri.FALSE);
        assertThat(overlaps(pp("/api/**").methods(List.of("DELETE")), getOrPost)).isEqualTo(Tri.FALSE);
        // Every method of the upper bound is the rule's: TRUE whichever it has.
        assertThat(overlaps(pp("/api/**").methods(List.of("GET", "POST")), getOrPost)).isEqualTo(Tri.TRUE);
        assertThat(covers(pp("/api/**").methods(List.of("GET", "POST")), getOrPost)).isEqualTo(Tri.TRUE);
        // Some are: it may be POST only (overlaps), or GET only (covers).
        assertThat(overlaps(getRule, getOrPost)).isEqualTo(Tri.UNKNOWN);
        assertThat(overlaps(getRule, getOrPost.inexactMethods("x").methods(List.of("GET", "POST")))).isEqualTo(Tri.UNKNOWN);
        assertThat(overlaps(getRule, pp("/api/items").methods(List.of("GET", "POST")))).isEqualTo(Tri.TRUE);
        assertThat(covers(getRule, getOrPost)).isEqualTo(Tri.UNKNOWN);
        // On the covering side, inexact methods prove nothing: they may not accept the method.
        assertThat(covers(getOrPost, pp("/api/items").methods(List.of("GET")))).isEqualTo(Tri.UNKNOWN);
        assertThat(covers(getOrPost, pp("/api/items").methods(List.of("DELETE")))).isEqualTo(Tri.FALSE);
        // GET("/api/items").or(POST("/api/items")).and(unread): the predicate may reject the POST alternative whole, so no
        // FALSE rests on it alone (reading a single method there as exact would give a wrong FALSE).
        RequestPattern either = RequestPattern.union(List.of(pp("/api/items").methods(List.of("GET")), pp("/api/items").methods(List.of("POST"))))
                .inexactMethods("the predicate p1(predicate)");
        assertThat(either.render()).isEqualTo("GET? /api/items (PATH_PATTERN); POST? /api/items (PATH_PATTERN)");
        assertThat(covers(getRule, either)).isEqualTo(Tri.UNKNOWN);
        assertThat(overlaps(pp("/api/**").methods(List.of("POST")), either)).isEqualTo(Tri.UNKNOWN);
        assertThat(covers(pp("/other/**"), either)).isEqualTo(Tri.FALSE);
        // Alone, an inexact alternative matches something: a single method then settles it.
        RequestPattern post = pp("/api/items").methods(List.of("POST")).inexactMethods("x");
        assertThat(covers(getRule, post)).isEqualTo(Tri.FALSE);
        assertThat(overlaps(pp("/api/**").methods(List.of("POST")), post)).isEqualTo(Tri.TRUE);
    }

    /** A dispatcher-type matcher matches every path, on its dispatches only. */
    @Test
    void dispatcherTypesAreADimension() {
        RequestPattern forwards = pp("/**").dispatcherTypes(List.of(DispatcherType.FORWARD, DispatcherType.ERROR));
        assertThat(overlaps(forwards, pp("/dispatch/**"))).isEqualTo(Tri.TRUE);
        assertThat(covers(forwards, pp("/dispatch/**"))).isEqualTo(Tri.FALSE);
        assertThat(covers(forwards, pp("/dispatch/**").dispatcherTypes(List.of(DispatcherType.ERROR)))).isEqualTo(Tri.TRUE);
        assertThat(overlaps(forwards, pp("/x").dispatcherTypes(List.of(DispatcherType.REQUEST)))).isEqualTo(Tri.FALSE);
    }

    /**
     * Regex matchers: they overlap TRUE only through a path both match, and cover only where
     * they read exactly; a disjoint literal prefix, or a path one matches and the other doesn't, still settles FALSE.
     */
    @Test
    void regexReadsThroughWitnesses() {
        assertThat(overlaps(regex("/admin/.*"), pp("/admin/{id}"))).isEqualTo(Tri.TRUE);
        assertThat(covers(regex("/admin/[^/]+"), pp("/admin/{id}"))).isEqualTo(Tri.UNKNOWN);
        assertThat(covers(regex("/admin/.*"), pp("/admin"))).isEqualTo(Tri.FALSE);
        assertThat(overlaps(regex("/api/v[0-9]+/.*"), pp("/admin/**"))).isEqualTo(Tri.FALSE);
        // An alternation has no literal prefix to bound it.
        assertThat(overlaps(regex("/a|/b"), pp("/c"))).isEqualTo(Tri.UNKNOWN);
        assertThat(overlaps(regex(".*\\.json"), pp("/x/**"))).isEqualTo(Tri.UNKNOWN);
        // A regex inside a pattern that covers its whole literal prefix.
        assertThat(covers(pp("/api/**"), regex("/api/v[0-9]+/.*"))).isEqualTo(Tri.TRUE);
        assertThat(RequestRelations.covers(regex("/a/[^/]+"), pp("/a/{id}")).evidence()).extracting(Evidence::fact)
                .anySatisfy(fact -> assertThat(fact).startsWith("a regex is compared only through a path it matches"));
    }

    /**
     * {@code RegexRequestMatcher} matches {@code path + "?" + query}. On the covering side a regex covers a path
     * matcher only if it accepts any {@code ?..} suffix: otherwise UNKNOWN, or FALSE for a literal (the path with a
     * query is a request the path matcher matches and it doesn't). A regex with a literal {@code ?} is read through its
     * prefix before the {@code ?}. Reading the path alone would make the first two TRUE and the escaped {@code ?}
     * overlap FALSE, each wrong.
     */
    @Test
    void aRegexMatchesTheQueryStringToo() {
        assertThat(covers(regex("/legacy-api/health"), pp("/legacy-api/health"))).isEqualTo(Tri.FALSE);
        assertThat(covers(regex("^/admin$"), pp("/admin"))).isEqualTo(Tri.FALSE);
        assertThat(covers(regex("/admin/[^?]*"), pp("/admin/x"))).isEqualTo(Tri.FALSE);
        // A regex that is its literal start and .* accepts any query: it reads exactly, and covers.
        assertThat(covers(regex("/admin/.*"), pp("/admin/{id}"))).isEqualTo(Tri.TRUE);
        assertThat(covers(regex("^/api.*$"), pp("/api/**"))).isEqualTo(Tri.TRUE);
        assertThat(covers(regex("/admin/.*"), regex("/admin/x"))).isEqualTo(Tri.TRUE);
        assertThat(covers(regex("/admin/x"), regex("/admin/x"))).isEqualTo(Tri.TRUE);
        // A non-literal regex that may or may not accept the query: UNKNOWN, saying why.
        assertThat(covers(regex("/admin/abc(\\?x=1)?"), pp("/admin/abc"))).isEqualTo(Tri.UNKNOWN);
        // Covered, the regex is bounded by its literal start, a '?' cutting it: the path of /a?b=1 is /a.
        assertThat(overlaps(regex("/a\\?b=1"), pp("/a"))).isEqualTo(Tri.UNKNOWN);
        assertThat(overlaps(regex("/a/b\\?x=1"), pp("/a/b"))).isEqualTo(Tri.UNKNOWN);
        assertThat(covers(pp("/a/**"), regex("/a/b\\?x=1"))).isEqualTo(Tri.TRUE);
        assertThat(overlaps(regex("/a/b\\?x=1"), pp("/c/**"))).isEqualTo(Tri.FALSE);
        // A path matcher's side is unchanged: it never reads the query.
        assertThat(covers(pp("/legacy-api/**"), regex("/legacy-api/health"))).isEqualTo(Tri.TRUE);
    }

    /** Matchers no one can read are every request, as an upper bound: never FALSE, never TRUE, unless the other dimensions decide. */
    @Test
    void unknownMatchersAreEveryRequest() {
        RequestPattern custom = RequestPattern.unknown("a lambda", HERE);
        assertThat(overlaps(custom, pp("/x"))).isEqualTo(Tri.UNKNOWN);
        assertThat(covers(custom, pp("/x"))).isEqualTo(Tri.UNKNOWN);
        assertThat(covers(pp("/**"), custom)).isEqualTo(Tri.TRUE);
        assertThat(covers(pp("/x/**"), custom)).isEqualTo(Tri.UNKNOWN);
        assertThat(overlaps(custom.methods(List.of("GET")), pp("/x").methods(List.of("POST")))).isEqualTo(Tri.FALSE);
        assertThat(RequestRelations.covers(custom, pp("/x")).evidence()).extracting(Evidence::fact)
                .containsExactly("a lambda isn't known, so whether every request /x (PATH_PATTERN) matches, <?> (UNKNOWN) matches too isn't known");
    }

    /**
     * An MVC matcher that falls back to Ant (and {@code MVC_OR_ANT}) reads each request one way: MVC where a handler
     * maps it, Ant otherwise. So a FALSE for {@code covers}, and a TRUE for {@code overlaps}, rests on one request that
     * settles it under whichever reading applies to it. A Security 6.x example: {@code a} is MVC {@code /p/*}{@code /}
     * and {@code /q/{*r}}, {@code b} is Ant {@code /p/} and {@code /q/x/y}. MVC misses {@code /p/} and Ant misses
     * {@code /q/x/y}, so each reading alone says covers FALSE; but if {@code /q/x/y} is mapped and {@code /p/} isn't,
     * {@code a} covers {@code b}. So UNKNOWN.
     */
    @Test
    void aMixedReadingIsSettledByOneRequest() {
        RequestPattern mvc = RequestPattern.union(List.of(pp("/p/*/"), pp("/q/{*r}")));
        RequestPattern fallback = RequestPattern.union(List.of(ant("/p/*/"), ant("/q/{*r}")));
        RequestPattern a = mvc.unmappedAs(fallback);
        RequestPattern b = RequestPattern.union(List.of(ant("/p/"), ant("/q/x/y")));
        // The premise: each reading alone says FALSE, on a different request.
        assertThat(covers(mvc, b)).isEqualTo(Tri.FALSE);
        assertThat(covers(fallback, b)).isEqualTo(Tri.FALSE);
        assertThat(covers(mvc, ant("/p/"))).isEqualTo(Tri.FALSE);
        assertThat(covers(fallback, ant("/q/x/y"))).isEqualTo(Tri.FALSE);
        // Not FALSE: no one request settles it.
        assertThat(covers(a, b)).isEqualTo(Tri.UNKNOWN);
        assertThat(RequestRelations.covers(a, b).evidence()).extracting(Evidence::fact)
                .anySatisfy(fact -> assertThat(fact).contains("no one request settles it under whichever reading applies to it"));
        // overlaps: each reading meets b, on a different request, so not TRUE: UNKNOWN.
        assertThat(overlaps(mvc, b)).isEqualTo(Tri.TRUE);
        assertThat(overlaps(fallback, b)).isEqualTo(Tri.TRUE);
        assertThat(overlaps(a, b)).isEqualTo(Tri.UNKNOWN);
        // One request that both readings miss still settles it: /z/ is neither's.
        assertThat(covers(a, RequestPattern.union(List.of(ant("/q/x/y"), ant("/z"))))).isEqualTo(Tri.FALSE);
        // ... and one both match: /q/x is MVC's /q/{*r} and Ant's (a variable).
        assertThat(overlaps(a, ant("/q/x"))).isEqualTo(Tri.TRUE);
        // Disjoint under both readings: FALSE.
        assertThat(overlaps(a, ant("/other/**"))).isEqualTo(Tri.FALSE);
        assertThat(covers(a, ant("/other/**"))).isEqualTo(Tri.FALSE);
        // Covered under both readings: TRUE.
        assertThat(covers(a, ant("/q/x"))).isEqualTo(Tri.TRUE);
        // A handler's request is mapped: MVC alone.
        assertThat(covers(a, RequestPattern.union(List.of(pp("/q/x/y"))).asMapped())).isEqualTo(Tri.TRUE);
        assertThat(covers(a, pp("/p/").asMapped())).isEqualTo(Tri.FALSE);
    }

    /** One of several values: TRUE or FALSE only when every reading agrees. */
    @Test
    void readingsMustAgree() {
        RequestPattern either = RequestPattern.oneOf(List.of(pp("/a/x"), pp("/a/y")));
        assertThat(covers(pp("/a/**"), either)).isEqualTo(Tri.TRUE);
        assertThat(overlaps(pp("/b/**"), either)).isEqualTo(Tri.FALSE);
        assertThat(overlaps(pp("/a/x"), either)).isEqualTo(Tri.UNKNOWN);
        assertThat(covers(either, pp("/a/x"))).isEqualTo(Tri.UNKNOWN);
        // A union is every alternative at once: it covers what either does.
        RequestPattern both = RequestPattern.union(List.of(pp("/a/x"), pp("/a/y")));
        assertThat(covers(both, pp("/a/x"))).isEqualTo(Tri.TRUE);
        assertThat(overlaps(pp("/a/x"), both)).isEqualTo(Tri.TRUE);
        assertThat(covers(pp("/a/x"), both)).isEqualTo(Tri.FALSE);
    }

    @Test
    void caseInsensitivePatternsCoverEveryCase() {
        RequestPattern insensitive = RequestPattern.of("/Admin/**", PathDialect.PATH_PATTERN.withCaseSensitive(false));
        assertThat(covers(insensitive, pp("/admin/x"))).isEqualTo(Tri.TRUE);
        assertThat(covers(insensitive, pp("/ADMIN/{id}"))).isEqualTo(Tri.TRUE);
        assertThat(covers(pp("/admin/**"), insensitive)).isEqualTo(Tri.FALSE);
        assertThat(overlaps(pp("/ADMIN/x"), insensitive)).isEqualTo(Tri.TRUE);
        assertThat(RequestRelations.covers(insensitive, pp("/x")).value()).isEqualTo(Tri.FALSE);
    }

    /** Framework 5.3's suffix pattern match: {@code /a} also matches {@code /a.json}, but not when the pattern has a dot. */
    @Test
    void suffixPatternsAddAnExtension() {
        RequestPattern suffixed = RequestPattern.of("/report", PathDialect.ANT.withTrailingSlash(true).withSuffixPatterns(true));
        assertThat(covers(suffixed, pp("/report.pdf"))).isEqualTo(Tri.TRUE);
        assertThat(covers(ant("/report"), suffixed)).isEqualTo(Tri.FALSE);
        assertThat(covers(ant("/report*"), suffixed)).isEqualTo(Tri.FALSE);
        assertThat(covers(ant("/report**"), suffixed)).isEqualTo(Tri.FALSE);
        assertThat(covers(RequestPattern.of("/report.pdf", PathDialect.ANT.withSuffixPatterns(true)), pp("/report.pdf.x"))).isEqualTo(Tri.FALSE);
    }

    /**
     * spring-core 5.3's AntPathMatcher ignores a trailing slash after {@code **} (gh-27506, fixed in 6.0.0): its
     * {@code /**}{@code /admin} also matches {@code /x/admin/}.
     */
    @Test
    void legacyAntDoubleWildcardIgnoresATrailingSlash() {
        RequestPattern legacy = RequestPattern.of("/**/admin", PathDialect.ANT.withLegacyDoubleWildcard(true));
        assertThat(covers(legacy, pp("/x/admin/"))).isEqualTo(Tri.TRUE);
        assertThat(covers(ant("/**/admin"), pp("/x/admin/"))).isEqualTo(Tri.FALSE);
        assertThat(covers(RequestPattern.of("/a/**", PathDialect.ANT.withLegacyDoubleWildcard(true)), pp("/a/b/"))).isEqualTo(Tri.TRUE);
    }

    /** Spring's dialect quirks, as its matchers answer them (checked with spring-web and spring-core 5.3.31, 6.2.19, 7.1.0). */
    @Test
    void pathsReadAsSpringReadsThem() {
        // A lone * matches an empty last segment, in both dialects, and an empty segment elsewhere in neither.
        assertThat(covers(pp("/a/*"), pp("/a/"))).isEqualTo(Tri.TRUE);
        assertThat(covers(ant("/a/*"), pp("/a/"))).isEqualTo(Tri.TRUE);
        assertThat(covers(pp("/a/*/b"), pp("/a//b"))).isEqualTo(Tri.FALSE);
        // A variable is a non-empty segment.
        assertThat(covers(pp("/a/{id}"), pp("/a/"))).isEqualTo(Tri.FALSE);
        assertThat(covers(ant("/a/{id}"), pp("/a/"))).isEqualTo(Tri.FALSE);
        // ** and {*rest} are zero or more segments.
        assertThat(covers(pp("/a/**"), pp("/a"))).isEqualTo(Tri.TRUE);
        assertThat(covers(pp("/a/{*rest}"), pp("/a/b/c"))).isEqualTo(Tri.TRUE);
        // Ant's * before a trailing slash also matches the path that stops where it would start.
        assertThat(covers(ant("/a/*/"), pp("/a/"))).isEqualTo(Tri.TRUE);
        assertThat(covers(ant("/a/*/"), pp("/a/x"))).isEqualTo(Tri.FALSE);
        // Ant ignores empty segments: a path with one may be matched; read across dialects, that is only UNKNOWN.
        assertThat(covers(ant("/a/{id}"), pp("/a//b"))).isEqualTo(Tri.UNKNOWN);
        // A pattern without a leading slash is read with one, as MVC reads a mapping.
        assertThat(covers(pp("admin"), pp("/admin"))).isEqualTo(Tri.TRUE);
    }

    /**
     * moreSpecific is Spring's comparator for the dialect, for requests both match. Examples from PathPattern's and
     * AntPathMatcher's own orderings.
     */
    @Test
    void moreSpecificIsTheDialectsComparator() {
        assertThat(moreSpecific(pp("/a/b"), pp("/a/{id}"))).isEqualTo(Tri.TRUE);
        assertThat(moreSpecific(pp("/a/{id}"), pp("/a/b"))).isEqualTo(Tri.FALSE);
        assertThat(moreSpecific(pp("/a/{id}"), pp("/a/*"))).isEqualTo(Tri.TRUE);
        assertThat(moreSpecific(pp("/a/{id}"), pp("/a/**"))).isEqualTo(Tri.TRUE);
        assertThat(moreSpecific(pp("/a/**"), pp("/**"))).isEqualTo(Tri.TRUE);
        assertThat(moreSpecific(pp("/a/{x}/{y}"), pp("/a/{id}/b"))).isEqualTo(Tri.FALSE);
        assertThat(moreSpecific(pp("/a/{id}/b"), pp("/a/{x}/{y}"))).isEqualTo(Tri.TRUE);
        // A tie is FALSE both ways.
        assertThat(moreSpecific(pp("/a/{x}"), pp("/a/{y}"))).isEqualTo(Tri.FALSE);
        assertThat(moreSpecific(pp("/a/{y}"), pp("/a/{x}"))).isEqualTo(Tri.FALSE);
        // Ant: a prefix pattern after one without **; fewer wildcards first; longer first.
        assertThat(moreSpecific(ant("/hotels/{hotel}"), ant("/hotels/**"))).isEqualTo(Tri.TRUE);
        assertThat(moreSpecific(ant("/hotels/new"), ant("/hotels/{hotel}"))).isEqualTo(Tri.TRUE);
        assertThat(moreSpecific(ant("/hotels/{hotel}/bookings/**"), ant("/hotels/**"))).isEqualTo(Tri.TRUE);
        assertThat(moreSpecific(ant("/**"), ant("/x/**"))).isEqualTo(Tri.FALSE);
        assertThat(moreSpecific(ant("/x/**"), ant("/**"))).isEqualTo(Tri.TRUE);
        // No request matches both: Spring never compares them.
        assertThat(moreSpecific(pp("/a/b"), pp("/c/{id}"))).isEqualTo(Tri.FALSE);
        // Two dialects, a hole, a regex: Spring's ranking can't be read.
        assertThat(moreSpecific(ant("/a/b"), pp("/a/{id}"))).isEqualTo(Tri.UNKNOWN);
        assertThat(moreSpecific(holed("/a/", ""), pp("/a/{id}"))).isEqualTo(Tri.UNKNOWN);
        assertThat(moreSpecific(regex("/a/b"), pp("/a/{id}"))).isEqualTo(Tri.UNKNOWN);
    }

    @Test
    void pathPatternSpecificityFollowsSpringsScores() {
        // Catch-all last; two catch-alls longer first; then score (a * weighs 100, a variable 1); then longer first.
        assertThat(RequestRelations.Specificity.pathPattern("/a/{*rest}", "/a/b/**")).isPositive();
        assertThat(RequestRelations.Specificity.pathPattern("/a/*.json", "/a/{x}.json")).isPositive();
        assertThat(RequestRelations.Specificity.pathPattern("/a/{x}-{y}", "/a/*")).isNegative();
        assertThat(RequestRelations.Specificity.pathPattern("/a/b?", "/a/b")).isNegative();
        assertThat(RequestRelations.Specificity.pathPattern("/abc", "/ab")).isNegative();
    }
}
