package dev.crain.bjteprobe.spring.security;

import static org.assertj.core.api.Assertions.assertThat;

import dev.crain.bjteprobe.core.Applicability;
import dev.crain.bjteprobe.core.Completeness;
import dev.crain.bjteprobe.core.Diagnostic;
import dev.crain.bjteprobe.core.Tri;
import dev.crain.bjteprobe.core.Version;
import dev.crain.bjteprobe.core.VersionRange;
import dev.crain.bjteprobe.query.Queries;
import dev.crain.bjteprobe.query.eval.Result;
import dev.crain.bjteprobe.query.schema.RelationDef;
import dev.crain.bjteprobe.spring.FixtureScan;
import dev.crain.bjteprobe.spring.platform.SpringComponents;
import dev.crain.bjteprobe.spring.security.AuthorityDefaultRows.JwtAuthorityDefault;
import dev.crain.bjteprobe.spring.security.AuthorityDefaultRows.ResourceServerProperty;
import dev.crain.bjteprobe.testkit.Fixture;
import dev.crain.bjteprobe.testkit.FixtureSource;
import dev.crain.bjteprobe.testkit.Fixtures;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;

/**
 * The authority version facts at the fixtures' versions: Security 5.7.11, 6.5.11 and 7.2.0, Boot 2.7.18, 3.5 and 4.2.
 * The ranges between are javap-checked (AuthorityDefaults).
 */
class AuthorityDefaultsTest {
    private FixtureScan scan;

    @AfterEach
    void close() {
        if (scan != null) {
            scan.close();
        }
    }

    /**
     * Each relation's bodies cover every version from the first supported one, without gaps or overlaps, up to an open
     * newest range: Security 5.7 on for {@code jwtAuthorityDefault}, Boot 2.7 on for {@code resourceServerProperty}.
     */
    @Test
    void theBodiesCoverEveryVersionFromTheFirstSupported() {
        for (RelationDef<?> relation : AuthorityDefaults.relations()) {
            List<Applicability.InRange> covered = AuthorityDefaults.strategies().stream().filter(strategy -> strategy.produces().contains(relation))
                    .flatMap(strategy -> strategy.covers().stream()).toList();
            assertThat(covered).as(relation.name()).isNotEmpty();
            boolean boot = relation == AuthorityDefaults.RESOURCE_SERVER_PROPERTY;
            assertThat(covered).extracting(Applicability.InRange::component)
                    .containsOnly(boot ? SpringComponents.SPRING_BOOT : SpringComponents.SPRING_SECURITY);
            List<VersionRange> ranges = covered.stream().map(Applicability.InRange::range)
                    .sorted(Comparator.comparing(range -> range.lower().orElseThrow())).toList();
            assertThat(ranges.getFirst().lower()).as(relation.name()).contains(Version.parse(boot ? "2.7" : "5.7"));
            Optional<Version> end = ranges.getFirst().lower();
            for (VersionRange range : ranges) {
                assertThat(range.lower()).as(relation.name() + " " + range).isEqualTo(end);
                end = range.upper();
            }
            assertThat(end).as(relation.name() + ": the newest range is open").isEmpty();
        }
        assertThat(AuthorityDefaults.strategies()).allSatisfy(strategy -> assertThat(strategy.applicability().requirements())
                .containsExactlyElementsOf(strategy.covers()));
    }

    /** Below Security 5.7 (Boot 2.7) no body was checked: no rows, incomplete, saying so; complete at the scanned version. */
    @Test
    void belowTheCheckedVersionsThereIsNoBody() {
        scan = FixtureScan.of(Fixtures.named("boot-3.5"), true);
        for (RelationDef<?> relation : AuthorityDefaults.relations()) {
            boolean boot = relation == AuthorityDefaults.RESOURCE_SERVER_PROPERTY;
            String library = boot ? "spring-boot" : "spring-security";
            String version = boot ? "2.6.0" : "5.6.0";
            String query = "with domain spring {\n    from " + relation.name() + " r select r%s\n}";
            Result.Table old = (Result.Table) Queries.run("t", query.formatted(" assuming version(\"" + library + "\", \"" + version + "\")"),
                    scan.scan()).results().getFirst();
            assertThat(old.rows()).as(relation.name()).isEmpty();
            assertThat(old.completeness()).as(relation.name()).isEqualTo(Completeness.PARTIAL);
            assertThat(old.diagnostics()).as(relation.name()).extracting(Diagnostic::render)
                    .contains("WARNING NO_BODY: spring.security." + relation.name() + " has no body for " + library + " " + version + " @ -");
            Result.Table current = (Result.Table) Queries.run("t", query.formatted(""), scan.scan()).results().getFirst();
            assertThat(current.rows()).as(relation.name()).isNotEmpty();
            assertThat(current.completeness()).as(relation.name()).isEqualTo(Completeness.COMPLETE);
        }
    }

    /**
     * The delimiter is settable from 6.1; the other defaults are the same in every one. From 7.1 the principal claim's
     * default is a principal converter, which setJwtPrincipalConverter replaces as setPrincipalClaimName does: one row.
     */
    @ParameterizedTest
    @FixtureSource
    void theJwtDefaultsFollowTheSecurityVersion(Fixture fixture) {
        scan = FixtureScan.of(fixture, true);
        List<JwtAuthorityDefault> rows = scan.relation(AuthorityDefaults.JWT_AUTHORITY_DEFAULT).values();
        assertThat(rows).extracting(JwtAuthorityDefault::setter).containsExactly("setAuthoritiesClaimName", "setAuthorityPrefix",
                "setAuthoritiesClaimDelimiter", "setPrincipalClaimName", "setJwtGrantedAuthoritiesConverter");
        assertThat(rows).filteredOn(row -> row.setter().equals("setAuthorityPrefix")).singleElement()
                .satisfies(row -> assertThat(row.value()).isEqualTo("SCOPE_"));
        assertThat(rows).filteredOn(row -> row.setter().equals("setAuthoritiesClaimDelimiter")).singleElement()
                .satisfies(row -> assertThat(row.settable()).isEqualTo(fixture.bootMajor() > 2));
    }

    /**
     * Boot 3.3 on reads the converter's properties; the 3.5 fixture sets three, but its JwtAuthenticationConverter bean
     * makes Boot back off, so none applies. No fixture declares a JwtDecoder bean, so the decoder's keys apply.
     */
    @ParameterizedTest
    @FixtureSource
    void bootsPropertiesBackOffForTheApplicationsBeans(Fixture fixture) {
        scan = FixtureScan.of(fixture, true);
        List<ResourceServerProperty> rows = scan.relation(AuthorityDefaults.RESOURCE_SERVER_PROPERTY).values();
        assertThat(rows).filteredOn(row -> row.target().equals("JwtDecoder")).extracting(ResourceServerProperty::key)
                .containsExactly("spring.security.oauth2.resourceserver.jwt.jwk-set-uri", "spring.security.oauth2.resourceserver.jwt.issuer-uri");
        assertThat(rows).filteredOn(row -> row.target().equals("JwtDecoder")).extracting(ResourceServerProperty::applies).containsOnly(Tri.TRUE);
        List<ResourceServerProperty> converter = rows.stream().filter(row -> row.target().equals("JwtAuthenticationConverter")).toList();
        switch (fixture.bootMajor()) {
            case 2 -> assertThat(converter).isEmpty();
            case 3 -> assertThat(converter).extracting(row -> row.key().substring(row.key().lastIndexOf('.') + 1) + " " + row.triggers())
                    .containsExactly("authority-prefix true", "authorities-claim-name true", "authorities-claim-delimiter false",
                            "principal-claim-name true");
            default -> assertThat(converter).extracting(row -> row.key().substring(row.key().lastIndexOf('.') + 1) + " " + row.triggers())
                    .containsExactly("authority-prefix true", "authorities-claim-name true", "authorities-claim-delimiter true",
                            "principal-claim-name true", "authorities-claim-expressions true");
        }
        assertThat(converter).allSatisfy(row -> assertThat(row.applies()).isEqualTo(Tri.FALSE));
    }
}
