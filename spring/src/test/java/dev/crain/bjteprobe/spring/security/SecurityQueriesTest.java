package dev.crain.bjteprobe.spring.security;

import dev.crain.bjteprobe.spring.FixtureScan;
import dev.crain.bjteprobe.spring.QueryFile;
import dev.crain.bjteprobe.testkit.Fixture;
import dev.crain.bjteprobe.testkit.FixtureSource;
import dev.crain.bjteprobe.testkit.Golden;
import java.util.Set;
import org.junit.jupiter.params.ParameterizedTest;

/**
 * Security configuration composed from the primitives, per generation, as text definitions over {@code trace},
 * {@code bean}, the method annotations and the version facts: rules, filters and method security per chain and per
 * method (security-rules.query), and the findings that need no endpoints (security-findings.query, which imports the
 * rules' definitions), the matcher findings among them, also on the WebFlux-only reactive application and on the
 * findings application, which holds the chain configurations Security refuses at startup.
 */
class SecurityQueriesTest {
    @ParameterizedTest
    @FixtureSource
    void securityRulesMatchGolden(Fixture fixture) {
        try (FixtureScan scan = FixtureScan.of(fixture, true)) {
            Golden.assertMatches("queries/security-rules/" + fixture.name() + ".txt", QueryFile.run(scan, "security-rules.query"));
        }
    }

    @ParameterizedTest
    @FixtureSource
    void securityFindingsMatchGolden(Fixture fixture) {
        try (FixtureScan scan = FixtureScan.of(fixture, true)) {
            Golden.assertMatches("queries/security-findings/" + fixture.name() + ".txt", QueryFile.run(scan, "security-findings.query"));
        }
    }

    /** The findings on the WebFlux-only reactive application (the matcher findings on its chains). */
    @ParameterizedTest
    @FixtureSource
    void reactiveSecurityFindingsMatchGolden(Fixture fixture) {
        try (FixtureScan scan = FixtureScan.of(fixture, "reactive")) {
            Golden.assertMatches("queries/security-findings/" + fixture.name() + "-reactive.txt",
                    QueryFile.run(scan, "security-findings.query"));
        }
    }

    /**
     * The findings application: a catch-all chain first, equal securityMatchers next to each other and apart, and a rule
     * after anyRequest(), each "refused at startup" or "builds, later chains dead" by the Security version.
     */
    @ParameterizedTest
    @FixtureSource
    void findingsSecurityFindingsMatchGolden(Fixture fixture) {
        try (FixtureScan scan = FixtureScan.of(fixture, "findings")) {
            // A servlet application without Reactor: the reactive statement's Publisher is absent, which it lists.
            Golden.assertMatches("queries/security-findings/" + fixture.name() + "-findings.txt",
                    QueryFile.run(scan, "security-findings.query", Set.of("LITERAL_CLASS_ABSENT")));
        }
    }
}
