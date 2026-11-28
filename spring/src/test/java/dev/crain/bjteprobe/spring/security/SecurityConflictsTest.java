package dev.crain.bjteprobe.spring.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import dev.crain.bjteprobe.core.Applicability;
import dev.crain.bjteprobe.core.Completeness;
import dev.crain.bjteprobe.core.Diagnostic;
import dev.crain.bjteprobe.core.Version;
import dev.crain.bjteprobe.core.VersionRange;
import dev.crain.bjteprobe.query.Queries;
import dev.crain.bjteprobe.query.eval.Result;
import dev.crain.bjteprobe.spring.FixtureScan;
import dev.crain.bjteprobe.spring.platform.SpringComponents;
import dev.crain.bjteprobe.query.schema.FactStrategy;
import dev.crain.bjteprobe.query.schema.RelationDef;
import dev.crain.bjteprobe.spring.security.SecurityConflicts.AdapterChainConflict;
import dev.crain.bjteprobe.spring.security.SecurityConflicts.ChainValidation;
import dev.crain.bjteprobe.testkit.Fixture;
import dev.crain.bjteprobe.testkit.FixtureSource;
import dev.crain.bjteprobe.testkit.Fixtures;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;

/**
 * What Security refuses to start with (SecurityConflicts): 5.x refuses adapters beside chain beans, and 6.0 on doesn't
 * check; 6.4 refuses a chain after an any-request one, and 6.5 on also two neighbouring chains with equal matchers.
 */
class SecurityConflictsTest {
    private FixtureScan scan;

    @AfterEach
    void close() {
        if (scan != null) {
            scan.close();
        }
    }

    /** Two bodies, Security [5.7,6.0) and [6.0,), contiguous from the first supported version to an open newest range. */
    @Test
    void theBodiesCoverEveryVersionFromTheFirstSupported() {
        assertContiguous(SecurityConflicts.ADAPTER_CHAIN_CONFLICT, "5.7", "6.0");
    }

    /** chainValidation: three bodies, Security [5.7,6.4), [6.4,6.5) and [6.5,), as javap found the checks. */
    @Test
    void theChainValidationBodiesCoverEveryVersionFromTheFirstSupported() {
        assertContiguous(SecurityConflicts.CHAIN_VALIDATION, "5.7", "6.4", "6.5");
    }

    private static void assertContiguous(RelationDef<?> relation, String... lowers) {
        List<FactStrategy> strategies = SecurityConflicts.strategies().stream().filter(strategy -> strategy.produces().contains(relation)).toList();
        List<Applicability.InRange> covered = strategies.stream().flatMap(strategy -> strategy.covers().stream()).toList();
        assertThat(covered).extracting(Applicability.InRange::component).containsOnly(SpringComponents.SPRING_SECURITY);
        List<VersionRange> ranges = covered.stream().map(Applicability.InRange::range).sorted(Comparator.comparing(range -> range.lower().orElseThrow()))
                .toList();
        assertThat(ranges).extracting(VersionRange::lower)
                .containsExactlyElementsOf(Arrays.stream(lowers).map(lower -> Optional.of(Version.parse(lower))).toList());
        for (int i = 0; i + 1 < ranges.size(); i++) {
            assertThat(ranges.get(i).upper()).isEqualTo(ranges.get(i + 1).lower());
        }
        assertThat(ranges.getLast().upper()).as("the newest range is open").isEmpty();
        assertThat(strategies).allSatisfy(strategy -> assertThat(strategy.applicability().requirements())
                .containsExactlyElementsOf(strategy.covers()));
    }

    /**
     * chainValidation per generation: 5.7.11 (Boot 2.7) has no check, a complete, empty relation; 6.5.11 and 7.2.0 have
     * WebSecurityFilterChainValidator's two, which throw UnreachableFilterChainException.
     */
    @ParameterizedTest
    @FixtureSource
    void securitySixFiveOnValidatesTheChains(Fixture fixture) {
        scan = FixtureScan.of(fixture, true);
        Result.Table table = (Result.Table) Queries.run("t", """
                with domain spring {
                    from chainValidation v select v.check, v.stack, v.compares, v.exception, v.failure, v.source
                }
                """, scan.scan()).results().getFirst();
        assertThat(table.completeness()).isEqualTo(Completeness.COMPLETE);
        List<ChainValidation> rows = scan.relation(SecurityConflicts.CHAIN_VALIDATION).values();
        if (fixture.bootMajor() == 2) {
            assertThat(rows).isEmpty();
            return;
        }
        String validator = "org.springframework.security.config.annotation.web.builders.WebSecurityFilterChainValidator";
        assertThat(rows).extracting(ChainValidation::check, ChainValidation::stack, ChainValidation::compares, row -> row.source().render())
                .containsExactlyInAnyOrder(
                        tuple("ANY_REQUEST_LAST", "SERVLET", "LATER", validator + "#checkForAnyRequestRequestMatcher"),
                        tuple("DUPLICATE_MATCHERS", "SERVLET", "NEXT", validator + "#checkForDuplicateMatchers"));
        assertThat(rows).allSatisfy(row -> assertThat(row.exception().binaryName())
                .isEqualTo("org.springframework.security.web.UnreachableFilterChainException"));
        assertThat(rows).filteredOn(row -> row.check().equals("DUPLICATE_MATCHERS")).singleElement()
                .satisfies(row -> assertThat(row.failure()).isEqualTo("The FilterChainProxy contains two filter chains using the matcher <matcher>"));
        assertThat(rows).filteredOn(row -> row.check().equals("ANY_REQUEST_LAST")).singleElement()
                .satisfies(row -> assertThat(row.failure()).startsWith("A filter chain that matches any request [<chain>] has already been configured"));
    }

    /**
     * Security 6.4 has the any-request check alone, in WebSecurity.performBuild(), which throws IllegalArgumentException;
     * 6.0 to 6.3 have none. Assumed on the 3.5 scan (Security 6.5.11), so the vocabulary still has the classes.
     */
    @Test
    void sixFourChecksOnlyTheAnyRequestChainAndSixThreeNothing() {
        scan = FixtureScan.of(Fixtures.named("boot-3.5"), true);
        Result.Table six4 = (Result.Table) Queries.run("t", """
                with domain spring {
                    from chainValidation v select v.check, v.compares, v.exception, v.source assuming version("spring-security", "6.4.13")
                }
                """, scan.scan()).results().getFirst();
        assertThat(six4.completeness()).isEqualTo(Completeness.COMPLETE);
        assertThat(six4.render()).contains("\"ANY_REQUEST_LAST\" | \"LATER\" | java.lang.IllegalArgumentException | "
                + "org.springframework.security.config.annotation.web.builders.WebSecurity#performBuild").doesNotContain("DUPLICATE_MATCHERS");
        Result.Table six3 = (Result.Table) Queries.run("t", """
                with domain spring {
                    from chainValidation v select v assuming version("spring-security", "6.3.10")
                }
                """, scan.scan()).results().getFirst();
        assertThat(six3.rows()).isEmpty();
        assertThat(six3.completeness()).isEqualTo(Completeness.COMPLETE);
    }

    /**
     * The findings read it: on the findings application (a catch-all chain first, equal securityMatchers next to each
     * other), 5.7 builds the chains and every later chain is dead, while 6.5 and 7.2 refuse them at startup.
     */
    @ParameterizedTest
    @FixtureSource
    void theFindingsSayWhetherSecurityRefusesTheChains(Fixture fixture) {
        scan = FixtureScan.of(fixture, "findings");
        String refused = Queries.run("t", """
                with domain spring {
                    from chainValidation v where v.check == "ANY_REQUEST_LAST" select v.exception
                    from chainValidation v where v.check == "DUPLICATE_MATCHERS" select v.exception
                }
                """, scan.scan()).results().stream().map(Result::render).reduce("", String::concat);
        if (fixture.bootMajor() == 2) {
            assertThat(refused).contains("-- 0 rows, complete").doesNotContain("UnreachableFilterChainException");
        } else {
            assertThat(refused).contains("org.springframework.security.web.UnreachableFilterChainException").doesNotContain("0 rows");
        }
    }

    /** 5.7.11 (Boot 2.7) has the check; 6.5.11 and 7.2.0 have none, and say so with a complete, empty relation. */
    @ParameterizedTest
    @FixtureSource
    void onlySecurityFiveRefusesAdaptersBesideChains(Fixture fixture) {
        scan = FixtureScan.of(fixture, true);
        Result.Table table = (Result.Table) Queries.run("t", """
                with domain spring {
                    from adapterChainConflict c select c.configurer, c.chain, c.failure, c.source
                }
                """, scan.scan()).results().getFirst();
        assertThat(table.completeness()).isEqualTo(Completeness.COMPLETE);
        List<AdapterChainConflict> rows = scan.relation(SecurityConflicts.ADAPTER_CHAIN_CONFLICT).values();
        if (fixture.bootMajor() == 2) {
            assertThat(rows).singleElement().satisfies(row -> {
                assertThat(row.configurer().binaryName()).isEqualTo("org.springframework.security.config.annotation.web.WebSecurityConfigurer");
                assertThat(row.chain().binaryName()).isEqualTo("org.springframework.security.web.SecurityFilterChain");
                assertThat(row.failure()).isEqualTo("Found WebSecurityConfigurerAdapter as well as SecurityFilterChain. Please select just one.");
                assertThat(row.source().render()).isEqualTo(
                        "org.springframework.security.config.annotation.web.configuration.WebSecurityConfiguration#springSecurityFilterChain");
            });
        } else {
            assertThat(rows).isEmpty();
        }
    }

    @Test
    void belowFiveSevenThereIsNoChainValidationBody() {
        scan = FixtureScan.of(Fixtures.named("boot-2.7"), true);
        Result.Table old = (Result.Table) Queries.run("t", """
                with domain spring {
                    from chainValidation v select v assuming version("spring-security", "5.6.0")
                }
                """, scan.scan()).results().getFirst();
        assertThat(old.rows()).isEmpty();
        assertThat(old.completeness()).isEqualTo(Completeness.PARTIAL);
        assertThat(old.diagnostics()).extracting(Diagnostic::render)
                .contains("WARNING NO_BODY: spring.security.chainValidation has no body for spring-security 5.6.0 @ -");
    }

    @Test
    void belowFiveSevenThereIsNoBody() {
        scan = FixtureScan.of(Fixtures.named("boot-2.7"), true);
        Result.Table old = (Result.Table) Queries.run("t", """
                with domain spring {
                    from adapterChainConflict c select c assuming version("spring-security", "5.6.0")
                }
                """, scan.scan()).results().getFirst();
        assertThat(old.rows()).isEmpty();
        assertThat(old.completeness()).isEqualTo(Completeness.PARTIAL);
        assertThat(old.diagnostics()).extracting(Diagnostic::render)
                .contains("WARNING NO_BODY: spring.security.adapterChainConflict has no body for spring-security 5.6.0 @ -");
    }
}
