package dev.crain.bjteprobe.spring.security;

import dev.crain.bjteprobe.spring.FixtureScan;
import dev.crain.bjteprobe.spring.QueryFile;
import dev.crain.bjteprobe.testkit.Fixture;
import dev.crain.bjteprobe.testkit.FixtureSource;
import dev.crain.bjteprobe.testkit.Golden;
import org.junit.jupiter.params.ParameterizedTest;

/**
 * Where authorities come from, per generation, as queries over {@code trace} and the version facts
 * (security-authority.query): mechanisms per chain, the JWT converters and their defaults, Boot's properties, and roles
 * ordered by the role hierarchy.
 */
class SecurityAuthorityQueriesTest {
    @ParameterizedTest
    @FixtureSource
    void securityAuthorityMatchesGolden(Fixture fixture) {
        try (FixtureScan scan = FixtureScan.of(fixture, true)) {
            Golden.assertMatches("queries/security-authority/" + fixture.name() + ".txt", QueryFile.run(scan, "security-authority.query"));
        }
    }
}
