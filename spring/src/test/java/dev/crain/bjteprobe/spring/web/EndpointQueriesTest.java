package dev.crain.bjteprobe.spring.web;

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
}
