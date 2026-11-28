package dev.crain.bjteprobe.spring.security;

import static org.assertj.core.api.Assertions.assertThat;

import dev.crain.bjteprobe.query.Queries;
import dev.crain.bjteprobe.query.eval.Result;
import dev.crain.bjteprobe.spring.FixtureScan;
import dev.crain.bjteprobe.testkit.Fixture;
import dev.crain.bjteprobe.testkit.FixtureSource;
import java.util.List;
import org.junit.jupiter.params.ParameterizedTest;

/**
 * A security matcher's {@code request} against a handler's, through spring.web's {@code covers} and
 * {@code overlaps}: the rule-against-mapping link the security findings are built on.
 */
class MatcherHandlerLinksTest {
    private static final String LINKS = """
            with domain spring {
                // anyRequest() covers every handler's request.
                from handler h, trace a
                where a.grammar == "httpSecurity" and a.kind == "AnyRequest"
                select covers(a.request, h.request), count()
                groupedBy covers(a.request, h.request)

                // The handlers a chain's securityMatcher("/api/**") reaches.
                from handler h, trace c
                where c.grammar == "httpSecurity" and c.kind == "SecurityMatcher" and "/api/**" in c.patterns
                    and overlaps(c.request, h.request)
                select c.request, h.method, covers(c.request, h.request)
                orderedBy h.method

                // The handlers a rule's /public/** reaches.
                from handler h, trace r
                where r.grammar == "httpSecurity" and r.kind == "Match" and "/public/**" in r.patterns and r.request.exact
                    and overlaps(r.request, h.request)
                select r.request, h.method, covers(r.request, h.request)
                orderedBy h.method

                // An earlier rule against a later one: /accounts/signup/** overlaps /accounts/{username}/** without
                // covering it.
                from trace a, trace b
                where a.grammar == "httpSecurity" and b.grammar == "httpSecurity" and a.kind == "Match" and b.kind == "Match"
                    and b.root == a.root and a.index < b.index and "/accounts/signup/**" in a.patterns
                    and "/accounts/{username}/**" in b.patterns
                select a.request, b.request, covers(a.request, b.request), overlaps(a.request, b.request)
            }
            """;

    @ParameterizedTest
    @FixtureSource
    void matchersLinkToHandlersAndToEachOther(Fixture fixture) {
        try (FixtureScan scan = FixtureScan.of(fixture, true)) {
            List<String> out = Queries.run("links", LINKS, scan.scan()).results().stream().map(Result::render).toList();
            // anyRequest() covers every handler: one group, TRUE.
            assertThat(out.get(0)).contains("-- 1 row").containsPattern("\nTRUE \\| \\d+");
            // securityMatcher("/api/**") covers /api/status (2.7, 3.5; in 4.2 the mapping is /status, as Spring 7
            // ignores @ApiRoute's convention-based path), and a mapping whose path is a placeholder only as UNKNOWN.
            if (fixture.name().equals("boot-4.2")) {
                assertThat(out.get(1)).doesNotContain("ConventionController#status()");
            } else {
                assertThat(out.get(1)).containsPattern("/api/\\*\\* \\(.*\\) \\| fixture.annotations.ConventionController#status\\(\\) \\| TRUE");
            }
            assertThat(out.get(1)).contains("fixture.handlers.PlaceholderController#items() | UNKNOWN");
            // /public/** covers /public/info, the one exact mapping it reaches; GreetingController's aren't reached.
            assertThat(out.get(2)).contains("fixture.handlers.SecuredPathsController#info() | TRUE")
                    .doesNotContain("GreetingController").doesNotContain("| FALSE");
            // An earlier rule overlapping a later one without covering it (3.5, 4.2; 2.7 has no such pair).
            if (!fixture.name().equals("boot-2.7")) {
                // 3.5's are MVC matchers, with their AntPathMatcher reading for an unmapped request after "else unmapped".
                assertThat(out.get(3)).containsPattern("\n/accounts/signup/\\*\\* \\(PATH_PATTERN\\)( else unmapped [^|]+)? \\| "
                        + "/accounts/\\{username}/\\*\\* \\(PATH_PATTERN\\)( else unmapped [^|]+)? \\| FALSE \\| TRUE");
            }
        }
    }
}
