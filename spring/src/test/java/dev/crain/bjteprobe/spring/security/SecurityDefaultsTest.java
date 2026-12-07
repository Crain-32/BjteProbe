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
import dev.crain.bjteprobe.spring.platform.SpringComponents;
import dev.crain.bjteprobe.spring.FixtureScan;
import dev.crain.bjteprobe.spring.QueryFile;
import dev.crain.bjteprobe.spring.security.SecurityDefaultRows.Basis;
import dev.crain.bjteprobe.spring.security.SecurityDefaultRows.BootDefaultChain;
import dev.crain.bjteprobe.spring.security.SecurityDefaultRows.DefaultMatcher;
import dev.crain.bjteprobe.spring.security.SecurityDefaultRows.DispatcherTypeDefault;
import dev.crain.bjteprobe.spring.security.SecurityDefaultRows.RequestMatcherDefault;
import dev.crain.bjteprobe.spring.security.SecurityDefaultRows.RolePrefix;
import dev.crain.bjteprobe.spring.security.SecurityDefaultRows.TemplateDefaults;
import dev.crain.bjteprobe.testkit.Fixture;
import dev.crain.bjteprobe.testkit.FixtureSource;
import dev.crain.bjteprobe.testkit.Fixtures;
import dev.crain.bjteprobe.testkit.Golden;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;

/**
 * The security version facts at the fixtures' versions: Security 5.7.11 (Boot 2.7), 6.5.11 (Boot 3.5) and 7.2.0
 * (Boot 4.2). The ranges between them are javap-checked (SecurityDefaults); the fixtures show one per generation.
 */
class SecurityDefaultsTest {
    private FixtureScan scan;

    @AfterEach
    void close() {
        if (scan != null) {
            scan.close();
        }
    }

    /**
     * Each relation's bodies cover every version from the first supported one, without gaps or overlaps, up to an open
     * newest range: Security 5.7 on, and Boot 2.7 on for {@code bootDefaultChain}. A version outside is NO_BODY.
     */
    @Test
    void theBodiesCoverEveryVersionFromTheFirstSupported() {
        for (RelationDef<?> relation : SecurityDefaults.relations()) {
            List<Applicability.InRange> covered = SecurityDefaults.strategies().stream().filter(strategy -> strategy.produces().contains(relation))
                    .flatMap(strategy -> strategy.covers().stream()).toList();
            assertThat(covered).as(relation.name()).isNotEmpty();
            boolean boot = relation == SecurityDefaults.BOOT_DEFAULT_CHAIN;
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
        assertThat(SecurityDefaults.strategies()).allSatisfy(strategy -> assertThat(strategy.applicability().requirements())
                .containsExactlyElementsOf(strategy.covers()));
    }

    /**
     * Below Security 5.7 (Boot 2.7 for Boot's chain) no body was checked: each relation has no rows there and is
     * incomplete, saying so, and {@code trace} keeps its rows but is incomplete too; at the scanned version they are
     * complete.
     */
    @Test
    void belowTheCheckedVersionsThereIsNoBody() {
        scan = FixtureScan.of(Fixtures.named("boot-3.5"), true);
        for (RelationDef<?> relation : SecurityDefaults.relations()) {
            boolean boot = relation == SecurityDefaults.BOOT_DEFAULT_CHAIN;
            String library = boot ? "spring-boot" : "spring-security";
            String version = boot ? "2.6.0" : "5.6.0";
            String query = "with domain spring {\n    from " + relation.name() + " r select r%s\n}";
            Result.Table old = (Result.Table) Queries.run("t", query.formatted(" assuming version(\"" + library + "\", \"" + version + "\")"),
                    scan.scan()).results().getFirst();
            assertThat(old.completeness()).as(relation.name()).isEqualTo(Completeness.PARTIAL);
            assertThat(old.diagnostics()).as(relation.name()).extracting(Diagnostic::render)
                    .contains("WARNING NO_BODY: spring.security." + relation.name() + " has no body for " + library + " " + version + " @ -");
            Result.Table current = (Result.Table) Queries.run("t", query.formatted(""), scan.scan()).results().getFirst();
            assertThat(current.completeness()).as(relation.name()).isEqualTo(Completeness.COMPLETE);
        }
        String trace = "with domain spring {\n    from trace s where s.grammar == \"httpSecurity\" select s.effect%s\n}";
        Result.Table old = (Result.Table) Queries.run("t", trace.formatted(" assuming version(\"spring-security\", \"5.6.0\")"), scan.scan())
                .results().getFirst();
        assertThat(old.rows()).isNotEmpty();
        assertThat(old.completeness()).isEqualTo(Completeness.PARTIAL);
        assertThat(old.diagnostics()).extracting(Diagnostic::render)
                .contains("WARNING NO_BODY: spring.grammar.trace has no body for spring-security 5.6.0 @ -");
    }

    @ParameterizedTest
    @FixtureSource
    void securityDefaultsMatchGolden(Fixture fixture) {
        scan = FixtureScan.of(fixture, true);
        Golden.assertMatches("queries/security-defaults/" + fixture.name() + ".txt", QueryFile.run(scan, "security-defaults.query"));
    }

    /**
     * The conditional defaults application: a chain bean, a GrantedAuthorityDefaults bean and (6.5) a
     * PathPatternRequestMatcher.Builder bean whose conditions are off count for nothing: Boot's default chain applies,
     * the role prefix is ROLE_, and requestMatchers(String) builds Mvc matchers.
     */
    @ParameterizedTest
    @FixtureSource
    void conditionalDefaultsMatchGolden(Fixture fixture) {
        scan = FixtureScan.of(fixture, "conditionaldefaults");
        Golden.assertMatches("queries/security-defaults/" + fixture.name() + "-conditionaldefaults.txt",
                QueryFile.run(scan, "security-defaults.query"));
    }

    /**
     * The overrides application: the GrantedAuthorityDefaults bean's @Bean method is overridden without @Bean, and
     * Spring runs the override, so the role prefix is the override's PERM_, not the inherited method's ROLE_.
     */
    @ParameterizedTest
    @FixtureSource
    void overriddenBeanMethodsMatchGolden(Fixture fixture) {
        scan = FixtureScan.of(fixture, "overrides");
        Golden.assertMatches("queries/security-defaults/" + fixture.name() + "-overrides.txt",
                QueryFile.run(scan, "security-defaults.query"));
    }

    /** 5.7 builds no matcher from strings; 6.5 decides from the servlets (Mvc for Boot's single DispatcherServlet); 7 always PathPattern. */
    @ParameterizedTest
    @FixtureSource
    void theDefaultMatcherFollowsTheSecurityVersion(Fixture fixture) {
        scan = FixtureScan.of(fixture, true);
        List<RequestMatcherDefault> rows = scan.relation(SecurityDefaults.REQUEST_MATCHER_DEFAULT).values();
        switch (fixture.bootMajor()) {
            case 2 -> assertThat(rows).isEmpty();
            case 3 -> assertThat(rows).singleElement().satisfies(row -> {
                assertThat(row.kind()).isEqualTo(DefaultMatcher.MVC);
                assertThat(row.basis()).isEqualTo(Basis.ASSUMED);
                assertThat(row.servletPathKey()).isEqualTo("spring.mvc.servlet.path");
            });
            default -> assertThat(rows).singleElement().satisfies(row -> {
                assertThat(row.kind()).isEqualTo(DefaultMatcher.PATH_PATTERN);
                assertThat(row.basis()).isEqualTo(Basis.VERSION);
            });
        }
    }

    @ParameterizedTest
    @FixtureSource
    void securitySixAuthorizesEveryDispatch(Fixture fixture) {
        scan = FixtureScan.of(fixture, true);
        List<DispatcherTypeDefault> rows = scan.relation(SecurityDefaults.AUTHORIZATION_DISPATCHER_TYPES).values();
        assertThat(rows).extracting(DispatcherTypeDefault::dispatcherType).containsExactly("REQUEST", "FORWARD", "INCLUDE", "ERROR", "ASYNC");
        assertThat(rows).extracting(DispatcherTypeDefault::filtered)
                .containsExactly(true, fixture.bootMajor() > 2, fixture.bootMajor() > 2, fixture.bootMajor() > 2, fixture.bootMajor() > 2);
    }

    /** The fixtures declare new GrantedAuthorityDefaults(""), read through dataflow: a declared row beside the default. */
    @ParameterizedTest
    @FixtureSource
    void aGrantedAuthorityDefaultsBeanDeclaresThePrefix(Fixture fixture) {
        scan = FixtureScan.of(fixture, true);
        List<RolePrefix> rows = scan.relation(SecurityDefaults.ROLE_PREFIX).values();
        assertThat(rows).extracting(RolePrefix::basis).containsExactly(Basis.DEFAULT, Basis.DECLARED);
        assertThat(rows.getFirst().prefix()).isEqualTo("ROLE_");
        assertThat(rows.get(1).prefix()).isEmpty();
        assertThat(rows.get(1).bean()).isEqualTo("grantedAuthorityDefaults");
    }

    @ParameterizedTest
    @FixtureSource
    void templatesNeedSixThreeAndABean(Fixture fixture) {
        scan = FixtureScan.of(fixture, true);
        List<TemplateDefaults> rows = scan.relation(SecurityDefaults.METHOD_SECURITY_TEMPLATES).values();
        assertThat(rows.getFirst().expanded()).isFalse();
        assertThat(rows.getFirst().basis()).isEqualTo(fixture.bootMajor() == 2 ? Basis.VERSION : Basis.DEFAULT);
    }

    /** Every fixture app declares SecurityFilterChain beans, so Boot's default chain is there and doesn't apply. */
    @ParameterizedTest
    @FixtureSource
    void theApplicationsChainsReplaceBootsDefault(Fixture fixture) {
        scan = FixtureScan.of(fixture, true);
        List<BootDefaultChain> rows = scan.relation(SecurityDefaults.BOOT_DEFAULT_CHAIN).values();
        assertThat(rows).extracting(BootDefaultChain::effect).containsExactly(
                fixture.bootMajor() == 2 ? "Authorize(EXPRESSIONS)" : "Authorize(MANAGER)", "AnyRequest", "Access(authenticated)",
                "Authentication(FORM_LOGIN)", "Authentication(HTTP_BASIC)");
        assertThat(rows).extracting(BootDefaultChain::applies).containsOnly(Tri.FALSE);
    }
}
