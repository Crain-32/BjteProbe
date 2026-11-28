package dev.crain.bjteprobe.spring.security;

import static org.assertj.core.api.Assertions.assertThat;

import dev.crain.bjteprobe.spring.FixtureScan;
import dev.crain.bjteprobe.spring.QueryFile;
import dev.crain.bjteprobe.testkit.Fixture;
import dev.crain.bjteprobe.testkit.FixtureSource;
import dev.crain.bjteprobe.testkit.Golden;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.params.ParameterizedTest;

/**
 * Method security as attributes: each family's typed attributes, class and interface level through
 * {@code m.owner.annotation}, {@code m.overridden} and {@code t.supertype}, templated meta-annotations, and the
 * enabling annotations' switches. {@code fixture.methodsecurity.families} is in every generation,
 * {@code fixture.methodsecurity.templates} in boot-3.5 and boot-4.2 (Security 6.4 on).
 */
class MethodSecurityTest {
    private FixtureScan scan;

    @AfterEach
    void close() {
        if (scan != null) {
            scan.close();
        }
    }

    @ParameterizedTest
    @FixtureSource
    void methodSecurityMatchesGolden(Fixture fixture) {
        scan = FixtureScan.of(fixture, true);
        String result = QueryFile.run(scan, "method-security.query");
        Golden.assertMatches("queries/method-security/" + fixture.name() + ".txt", result);
        // String[] attributes read as lists; the interface's annotation reaches the implementation through m.overridden.
        assertThat(result).contains("[\"ROLE_ADMIN\", \"ROLE_OPS\"]", "[\"AUDITOR\"]",
                "fixture.methodsecurity.families.AccountService#account(java.lang.String) | fixture.methodsecurity.families.AccountApi#account(java.lang.String)");
    }
}
