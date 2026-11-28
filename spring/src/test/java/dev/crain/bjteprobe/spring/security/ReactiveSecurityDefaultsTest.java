package dev.crain.bjteprobe.spring.security;

import static org.assertj.core.api.Assertions.assertThat;

import dev.crain.bjteprobe.core.Applicability;
import dev.crain.bjteprobe.core.Completeness;
import dev.crain.bjteprobe.core.Diagnostic;
import dev.crain.bjteprobe.core.Fact;
import dev.crain.bjteprobe.core.Tri;
import dev.crain.bjteprobe.core.Version;
import dev.crain.bjteprobe.core.VersionRange;
import dev.crain.bjteprobe.query.Queries;
import dev.crain.bjteprobe.query.eval.Result;
import dev.crain.bjteprobe.spring.FixtureScan;
import dev.crain.bjteprobe.spring.platform.SpringComponents;
import dev.crain.bjteprobe.spring.security.ReactiveSecurityDefaults.ReactiveMethodSecurityDefault;
import dev.crain.bjteprobe.spring.security.SecurityDefaultRows.Basis;
import dev.crain.bjteprobe.testkit.Fixture;
import dev.crain.bjteprobe.testkit.FixtureSource;
import dev.crain.bjteprobe.testkit.Fixtures;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;

/**
 * {@code reactiveMethodSecurityDefault} at the fixtures' versions: Security 5.7.11 (Boot 2.7) has only the legacy
 * configuration, 6.5.11 (Boot 3.5) and 7.2.0 (Boot 4.2) use the AuthorizationManager one by default.
 */
class ReactiveSecurityDefaultsTest {
    /** The bodies cover Security 5.7 on, without gaps or overlaps, up to an open newest range. */
    @Test
    void theBodiesCoverEveryVersionFromFiveSeven() {
        List<Applicability.InRange> covered = ReactiveSecurityDefaults.strategies().stream().flatMap(strategy -> strategy.covers().stream()).toList();
        assertThat(covered).extracting(Applicability.InRange::component).containsOnly(SpringComponents.SPRING_SECURITY);
        List<VersionRange> ranges = covered.stream().map(Applicability.InRange::range)
                .sorted(Comparator.comparing(range -> range.lower().orElseThrow())).toList();
        assertThat(ranges.getFirst().lower()).contains(Version.parse("5.7"));
        Optional<Version> end = ranges.getFirst().lower();
        for (VersionRange range : ranges) {
            assertThat(range.lower()).as(range.toString()).isEqualTo(end);
            end = range.upper();
        }
        assertThat(end).as("the newest range is open").isEmpty();
        assertThat(ReactiveSecurityDefaults.strategies()).allSatisfy(strategy -> assertThat(strategy.applicability().requirements())
                .containsExactlyElementsOf(strategy.covers()));
    }

    /** Below Security 5.7 nothing was checked: no rows, incomplete, saying so. */
    @Test
    void belowFiveSevenThereIsNoBody() {
        try (FixtureScan scan = FixtureScan.of(Fixtures.named("boot-3.5"), true)) {
            String query = "with domain spring {\n    from reactiveMethodSecurityDefault r select r%s\n}";
            Result.Table old = (Result.Table) Queries.run("t", query.formatted(" assuming version(\"spring-security\", \"5.6.0\")"), scan.scan())
                    .results().getFirst();
            assertThat(old.rows()).isEmpty();
            assertThat(old.completeness()).isEqualTo(Completeness.PARTIAL);
            assertThat(old.diagnostics()).extracting(Diagnostic::render)
                    .contains("WARNING NO_BODY: spring.security.reactiveMethodSecurityDefault has no body for spring-security 5.6.0 @ -");
            Result.Table current = (Result.Table) Queries.run("t", query.formatted(""), scan.scan()).results().getFirst();
            assertThat(current.completeness()).isEqualTo(Completeness.COMPLETE);
        }
    }

    /**
     * 5.7 has no {@code useAuthorizationManager}, so the legacy configuration is the version's only one (FALSE, by
     * VERSION); from 6.0.2 the attribute defaults to true.
     */
    @ParameterizedTest
    @FixtureSource
    void theDefaultFollowsTheSecurityVersion(Fixture fixture) {
        try (FixtureScan scan = FixtureScan.of(fixture, true)) {
            List<Fact<ReactiveMethodSecurityDefault>> rows = scan.rows(ReactiveSecurityDefaults.REACTIVE_METHOD_SECURITY_DEFAULT);
            boolean legacy = fixture.bootMajor() == 2;
            assertThat(rows).singleElement().satisfies(row -> {
                assertThat(row.truth()).isEqualTo(Tri.TRUE);
                assertThat(row.value().useAuthorizationManager()).isEqualTo(!legacy);
                assertThat(row.value().basis()).isEqualTo(legacy ? Basis.VERSION : Basis.DEFAULT);
                assertThat(row.value().configuration().binaryName()).isEqualTo(legacy
                        ? "org.springframework.security.config.annotation.method.configuration.ReactiveMethodSecurityConfiguration"
                        : "org.springframework.security.config.annotation.method.configuration.ReactiveAuthorizationManagerMethodSecurityConfiguration");
                assertThat(row.value().source().render())
                        .contains("org.springframework.security.config.annotation.method.configuration.ReactiveMethodSecuritySelector");
            });
        }
    }
}
