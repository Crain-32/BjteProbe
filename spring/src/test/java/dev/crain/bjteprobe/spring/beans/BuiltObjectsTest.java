package dev.crain.bjteprobe.spring.beans;

import static org.assertj.core.api.Assertions.assertThat;

import dev.crain.bjteprobe.core.Applicability;
import dev.crain.bjteprobe.core.Completeness;
import dev.crain.bjteprobe.core.Version;
import dev.crain.bjteprobe.query.Queries;
import dev.crain.bjteprobe.query.eval.Result;
import dev.crain.bjteprobe.spring.FixtureScan;
import dev.crain.bjteprobe.spring.platform.SpringComponents;
import dev.crain.bjteprobe.testkit.Fixture;
import dev.crain.bjteprobe.testkit.FixtureSource;
import dev.crain.bjteprobe.testkit.Fixtures;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;

/**
 * The builtObject version fact: ServerHttpSecurity#build() makes a MatcherSecurityWebFilterChain,
 * which isn't PriorityOrdered, so a reactive chain bean's object class is known and its @Order orders it.
 */
class BuiltObjectsTest {
    private FixtureScan scan;

    @AfterEach
    void close() {
        if (scan != null) {
            scan.close();
        }
    }

    /** One body, Security 5.7 on, the newest range open. */
    @Test
    void theBodyCoversEverySupportedSecurityVersion() {
        List<Applicability.InRange> covered = BuiltObjects.strategies().stream().flatMap(strategy -> strategy.covers().stream()).toList();
        assertThat(covered).singleElement().satisfies(range -> {
            assertThat(range.component()).isEqualTo(SpringComponents.SPRING_SECURITY);
            assertThat(range.range().lower()).isEqualTo(Optional.of(Version.parse("5.7")));
            assertThat(range.range().upper()).isEmpty();
        });
    }

    @ParameterizedTest
    @FixtureSource
    void serverHttpSecurityBuildMakesAMatcherSecurityWebFilterChain(Fixture fixture) {
        scan = FixtureScan.of(fixture, "reactive");
        assertThat(scan.relation(BeanFacts.BUILT_OBJECT).values()).singleElement().satisfies(row -> {
            assertThat(row.owner().binaryName()).isEqualTo("org.springframework.security.config.web.server.ServerHttpSecurity");
            assertThat(row.method()).isEqualTo("build");
            assertThat(row.objectClass().binaryName()).isEqualTo("org.springframework.security.web.server.MatcherSecurityWebFilterChain");
            assertThat(row.source().render()).isEqualTo("org.springframework.security.config.web.server.ServerHttpSecurity#build");
        });
    }

    /**
     * On the reactive application, both chains' objects are MatcherSecurityWebFilterChains, so neither is
     * PriorityOrdered (no value), and @Order decides: greetingsChain (1) before applicationChain (2). Without the
     * builtObject fact, both would be UNKNOWN.
     */
    @ParameterizedTest
    @FixtureSource
    void reactiveChainsAreOrderedByTheirOrder(Fixture fixture) {
        scan = FixtureScan.of(fixture, "reactive");
        Result.Table table = (Result.Table) Queries.run("t", """
                with domain spring {
                    from bean b where b.name == "greetingsChain" or b.name == "applicationChain"
                    select b.name, objectClass(b), order(b)
                    orderedBy priorityOrdered(b) then order(b)
                }
                """, scan.scan()).results().getFirst();
        assertThat(table.completeness()).isEqualTo(Completeness.COMPLETE);
        String rendered = table.render();
        assertThat(rendered.lines().filter(line -> line.startsWith("\"")).toList()).containsExactly(
                "\"greetingsChain\" | org.springframework.security.web.server.MatcherSecurityWebFilterChain | 1",
                "\"applicationChain\" | org.springframework.security.web.server.MatcherSecurityWebFilterChain | 2");
        assertThat(rendered).contains("which makes a org.springframework.security.web.server.MatcherSecurityWebFilterChain (builtObject)")
                .doesNotContain("[UNKNOWN]");
        // Not PriorityOrdered: priorityOrdered(b) has no value, a FALSE fact, so the row drops, and the answer is complete.
        Result.Table priority = (Result.Table) Queries.run("t", """
                with domain spring {
                    from bean b where b.name == "greetingsChain" or b.name == "applicationChain" select b.name, priorityOrdered(b)
                }
                """, scan.scan()).results().getFirst();
        assertThat(priority.rows()).isEmpty();
        assertThat(priority.completeness()).isEqualTo(Completeness.COMPLETE);
    }

    /**
     * Below Security 5.7 there is no body: the object class is undetermined, as without the fact. (The relation is
     * incomplete there; objectClass reads it as "no row", so it stays UNKNOWN, without the relation's NO_BODY warning.)
     */
    @Test
    void belowFiveSevenTheObjectClassIsUnknown() {
        scan = FixtureScan.of(Fixtures.named("boot-2.7"), "reactive");
        Result.Table table = (Result.Table) Queries.run("t", """
                with domain spring {
                    from bean b where b.name == "greetingsChain" select objectClass(b) assuming version("spring-security", "5.6.0")
                }
                """, scan.scan()).results().getFirst();
        assertThat(table.render()).contains("UNKNOWN  [UNKNOWN]")
                .contains("declared as org.springframework.security.web.server.SecurityWebFilterChain, an interface").doesNotContain("(builtObject)");
    }
}
