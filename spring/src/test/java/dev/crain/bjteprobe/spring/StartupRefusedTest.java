package dev.crain.bjteprobe.spring;

import dev.crain.bjteprobe.testkit.Fixture;
import dev.crain.bjteprobe.testkit.FixtureSource;
import dev.crain.bjteprobe.testkit.Golden;
import org.junit.jupiter.params.ParameterizedTest;

/**
 * The startup application (fixture.startup): shapes Spring refuses to start, each answered as the code is written
 * with a {@code STARTUP_REFUSED} diagnostic (startup.query); the main application, which starts, has none.
 */
class StartupRefusedTest {
    /** The main application, which Spring starts: none of the shapes, and no {@code STARTUP_REFUSED}. */
    @ParameterizedTest
    @FixtureSource
    void mainApplicationMatchesGolden(Fixture fixture) {
        try (FixtureScan scan = FixtureScan.of(fixture, true)) {
            Golden.assertMatches("queries/startup/" + fixture.name() + ".txt", QueryFile.run(scan, "startup.query"));
        }
    }

    @ParameterizedTest
    @FixtureSource
    void startupRefusalsMatchGolden(Fixture fixture) {
        try (FixtureScan scan = FixtureScan.of(fixture, "startup")) {
            Golden.assertMatches("queries/startup/" + fixture.name() + "-startup.txt", QueryFile.run(scan, "startup.query"));
        }
    }
}
