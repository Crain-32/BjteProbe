package dev.crain.bjteprobe.spring.web;

import static org.assertj.core.api.Assumptions.assumeThat;

import dev.crain.bjteprobe.spring.FixtureScan;
import dev.crain.bjteprobe.spring.QueryFile;
import dev.crain.bjteprobe.testkit.Fixture;
import dev.crain.bjteprobe.testkit.FixtureSource;
import dev.crain.bjteprobe.testkit.Golden;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.params.ParameterizedTest;

/**
 * The endpoint query files, per generation, on the main application, the WebFlux-only {@code reactive} one and the
 * {@code findings} one (the chain configurations Security refuses): endpoints.query (what each endpoint is) and
 * security-endpoints.query (which chain and rule govern each endpoint).
 */
class EndpointQueriesTest {
    private FixtureScan scan;

    @AfterEach
    void close() {
        if (scan != null) {
            scan.close();
        }
    }

    @ParameterizedTest
    @FixtureSource
    void endpointsMatchGolden(Fixture fixture) {
        scan = FixtureScan.of(fixture, true);
        Golden.assertMatches("queries/endpoints/" + fixture.name() + ".txt", QueryFile.run(scan, "endpoints.query"));
    }

    @ParameterizedTest
    @FixtureSource
    void reactiveEndpointsMatchGolden(Fixture fixture) {
        scan = FixtureScan.of(fixture, "reactive");
        Golden.assertMatches("queries/endpoints/" + fixture.name() + "-reactive.txt", QueryFile.run(scan, "endpoints.query"));
    }

    @ParameterizedTest
    @FixtureSource
    void securityEndpointsMatchGolden(Fixture fixture) {
        scan = FixtureScan.of(fixture, true);
        Golden.assertMatches("queries/security-endpoints/" + fixture.name() + ".txt", QueryFile.run(scan, "security-endpoints.query"));
    }

    @ParameterizedTest
    @FixtureSource
    void reactiveSecurityEndpointsMatchGolden(Fixture fixture) {
        scan = FixtureScan.of(fixture, "reactive");
        Golden.assertMatches("queries/security-endpoints/" + fixture.name() + "-reactive.txt",
                QueryFile.run(scan, "security-endpoints.query"));
    }

    /** The findings application: a catch-all chain first, so every endpoint goes to it. */
    @ParameterizedTest
    @FixtureSource
    void findingsSecurityEndpointsMatchGolden(Fixture fixture) {
        scan = FixtureScan.of(fixture, "findings");
        Golden.assertMatches("queries/security-endpoints/" + fixture.name() + "-findings.txt",
                QueryFile.run(scan, "security-endpoints.query"));
    }

    /**
     * The adapters application (Boot 2.7): an adapter that overrides only configure(WebSecurity) builds the adapter's own
     * any-request chain, ahead of a permitAll one, so every endpoint is authenticated.
     */
    @ParameterizedTest
    @FixtureSource
    void adaptersSecurityEndpointsMatchGolden(Fixture fixture) {
        assumeThat(fixture.sourceSets()).as("WebSecurityConfigurerAdapter is gone from Security 6").containsKey("adapters");
        scan = FixtureScan.of(fixture, "adapters");
        Golden.assertMatches("queries/security-endpoints/" + fixture.name() + "-adapters.txt",
                QueryFile.run(scan, "security-endpoints.query"));
    }

    /**
     * The chains application: a chain bean built without HttpSecurity (new DefaultSecurityFilterChain(matcher)), first,
     * which takes its requests from the chains after it.
     */
    @ParameterizedTest
    @FixtureSource
    void chainsSecurityEndpointsMatchGolden(Fixture fixture) {
        scan = FixtureScan.of(fixture, "chains");
        Golden.assertMatches("queries/security-endpoints/" + fixture.name() + "-chains.txt", QueryFile.run(scan, "security-endpoints.query"));
    }

    /**
     * The overrides application: chain beans (and, on Security 7, a Customizer<HttpSecurity> bean) whose @Bean methods
     * are overridden without @Bean. Spring runs the overrides, so the chains are theirs: raw matches /open/**, api
     * authenticates /api/**, and /custom/** is denied; the inherited methods' /base/** and permitAll are no chain's.
     */
    @ParameterizedTest
    @FixtureSource
    void overridesSecurityEndpointsMatchGolden(Fixture fixture) {
        scan = FixtureScan.of(fixture, "overrides");
        Golden.assertMatches("queries/security-endpoints/" + fixture.name() + "-overrides.txt",
                QueryFile.run(scan, "security-endpoints.query"));
    }
}
