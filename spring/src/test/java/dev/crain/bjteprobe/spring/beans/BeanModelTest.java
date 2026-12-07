package dev.crain.bjteprobe.spring.beans;

import static org.assertj.core.api.Assertions.assertThat;

import dev.crain.bjteprobe.code.GenericType;
import dev.crain.bjteprobe.code.TypeName;
import dev.crain.bjteprobe.core.Assumption;
import dev.crain.bjteprobe.core.Completeness;
import dev.crain.bjteprobe.core.Diagnostic;
import dev.crain.bjteprobe.core.Evidence;
import dev.crain.bjteprobe.core.Fact;
import dev.crain.bjteprobe.core.Platform;
import dev.crain.bjteprobe.core.Scan;
import dev.crain.bjteprobe.core.Tri;
import dev.crain.bjteprobe.query.Queries;
import dev.crain.bjteprobe.query.eval.Result;
import dev.crain.bjteprobe.spring.FixtureScan;
import dev.crain.bjteprobe.spring.QueryFile;
import dev.crain.bjteprobe.spring.beans.Bean.Kind;
import dev.crain.bjteprobe.spring.environment.ConfigAssumptions.ConfigClosed;
import dev.crain.bjteprobe.spring.environment.ConfigView;
import dev.crain.bjteprobe.testkit.Fixture;
import dev.crain.bjteprobe.testkit.FixtureSource;
import dev.crain.bjteprobe.testkit.Fixtures;
import dev.crain.bjteprobe.testkit.Golden;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;

class BeanModelTest {
    private static final List<Assumption> CLOSED = List.of(new ConfigClosed());

    private FixtureScan scan;

    @AfterEach
    void close() {
        if (scan != null) {
            scan.close();
        }
    }

    private List<Bean> beans(Fixture fixture) {
        scan = FixtureScan.of(fixture, true);
        return scan.relation(BeanFacts.BEAN).values();
    }

    private static Optional<Bean> named(List<Bean> beans, String name) {
        return beans.stream().filter(bean -> bean.name().equals(name)).findFirst();
    }

    private Fact<Tri> enabled(List<Bean> beans, String name, List<Assumption> assumptions) {
        return Enabled.of(named(beans, name).orElseThrow(), scan.facts(), assumptions);
    }

    /**
     * {@code defaultOrder} has a body for Framework 5.3 on. In a version context of 5.2 it has none: no row, and
     * incomplete, saying so. A scan without Framework needs none: no row, and complete.
     */
    @Test
    void defaultOrderHasNoBodyBeforeFramework53() {
        scan = FixtureScan.of(Fixtures.named("boot-3.5"), true);
        String query = "with domain spring {\n    from defaultOrder d select d.value%s\n}";
        Result.Table old = (Result.Table) Queries.run("t", query.formatted(" assuming version(\"spring-framework\", \"5.2.0\")"), scan.scan())
                .results().getFirst();
        assertThat(old.rows()).isEmpty();
        assertThat(old.completeness()).isEqualTo(Completeness.PARTIAL);
        assertThat(old.diagnostics()).extracting(Diagnostic::render)
                .contains("WARNING NO_BODY: spring.beans.defaultOrder has no body for spring-framework 5.2.0 @ -");
        Result.Table current = (Result.Table) Queries.run("t", query.formatted(""), scan.scan()).results().getFirst();
        assertThat(current.rows()).hasSize(1);
        assertThat(current.completeness()).isEqualTo(Completeness.COMPLETE);

        Scan withoutFramework = Scan.of("without-framework", new Platform(List.of(), name -> Tri.FALSE, true, List.of()),
                scan.scan().vocabulary(), Map.of());
        Result.Table none = (Result.Table) Queries.run("t", query.formatted(""), withoutFramework).results().getFirst();
        assertThat(none.rows()).isEmpty();
        assertThat(none.completeness()).isEqualTo(Completeness.COMPLETE);
        assertThat(none.diagnostics()).extracting(Diagnostic::code).doesNotContain("NO_BODY");
    }

    @ParameterizedTest
    @FixtureSource
    void beanModelMatchesGolden(Fixture fixture) {
        scan = FixtureScan.of(fixture, true);
        Golden.assertMatches("queries/beans/" + fixture.name() + ".txt", QueryFile.run(scan, "beans.query"));
    }

    /** injection.query: the shapes of fixture.injection, whose answers depend on how Spring creates and wires beans. */
    @ParameterizedTest
    @FixtureSource
    void injectionShapesMatchGolden(Fixture fixture) {
        scan = FixtureScan.of(fixture, true);
        Golden.assertMatches("queries/injection/" + fixture.name() + ".txt", QueryFile.run(scan, "injection.query"));
    }

    /** Security 5's @EnableWebSecurity is a @Configuration, so a class with only that is scanned; from 6.0 it isn't. */
    @ParameterizedTest
    @FixtureSource
    void enableWebSecurityAloneMakesABeanOnlyInSecurity5(Fixture fixture) {
        List<Bean> beans = beans(fixture);
        boolean security5 = fixture.bootMajor() == 2;
        assertThat(named(beans, "enableOnlyConfig").isPresent()).isEqualTo(security5);
        assertThat(named(beans, "securityMarker").isPresent()).isEqualTo(security5);
    }

    /**
     * Registered only in spring.factories: an auto-configuration in Boot 2.7 (and excluded from scanning); in Boot 3
     * an ordinary configuration that component scanning picks up, because Boot no longer knows it's auto-configuration.
     */
    @ParameterizedTest
    @FixtureSource
    void aSpringFactoriesRegistrationBecomesAComponentInBoot3(Fixture fixture) {
        List<Bean> beans = beans(fixture);
        TypeName legacy = TypeName.of("fixture.autoconfig.LegacyAutoConfiguration");
        Bean bean = beans.stream().filter(candidate -> candidate.beanClass().equals(legacy)).findFirst().orElseThrow();
        if (fixture.bootMajor() == 2) {
            assertThat(bean.kind()).isEqualTo(Kind.AUTO_CONFIGURATION);
            assertThat(bean.name()).isEqualTo("fixture.autoconfig.LegacyAutoConfiguration");
        } else {
            assertThat(bean.kind()).isEqualTo(Kind.COMPONENT);
            assertThat(bean.name()).isEqualTo("legacyAutoConfiguration");
        }
        assertThat(named(beans, "fixture.autoconfig.FixtureAutoConfiguration").orElseThrow().kind()).isEqualTo(Kind.AUTO_CONFIGURATION);
        assertThat(enabled(beans, "fixtureClock", CLOSED).value()).isEqualTo(Tri.UNKNOWN);
    }

    /**
     * The files decide what they say; the rest is the runtime's. No file activates a profile, so @Profile beans are
     * UNKNOWN until config closed makes default the active profile. No file sets fixture.audit.enabled, so
     * auditTrail's matchIfMissing (false) decides it, with or without config closed. fixture.feature=off decides
     * featureGreeting, except in Boot 2.7, where the legacy profile's document could turn it on.
     */
    @ParameterizedTest
    @FixtureSource
    void conditionsHoldAsTheConfigurationDecides(Fixture fixture) {
        List<Bean> beans = beans(fixture);
        assertThat(enabled(beans, "stagingOnlyConfig", List.of()).value()).isEqualTo(Tri.UNKNOWN);
        assertThat(enabled(beans, "stagingBanner", CLOSED).value()).isEqualTo(Tri.FALSE);
        for (List<Assumption> assumptions : List.of(List.<Assumption>of(), CLOSED)) {
            Fact<Tri> audit = enabled(beans, "auditTrail", assumptions);
            assertThat(audit.value()).isEqualTo(Tri.FALSE);
            assertThat(audit.assumptions()).isEmpty();
            assertThat(audit.evidence()).extracting(Evidence::fact)
                    .containsExactly("fixture.audit.enabled is not set in the config files, and matchIfMissing is false");
        }

        Fact<Tri> feature = enabled(beans, "featureGreeting", List.of());
        assertThat(feature.value()).isEqualTo(fixture.bootMajor() == 2 ? Tri.UNKNOWN : Tri.FALSE);
        if (fixture.bootMajor() > 2) {
            assertThat(feature.evidence()).extracting(Evidence::fact).containsExactly("fixture.feature=off, not on");
        }
        Bean greeting = named(beans, "featureGreeting").orElseThrow();
        assertThat(greeting.type()).map(GenericType::render).contains("fixture.web.Greeting");
        assertThat(scan.relation(BeanFacts.INJECTION).values()).filteredOn(point -> point.bean().equals(greeting))
                .singleElement().satisfies(point -> assertThat(point.type().render()).isEqualTo("fixture.config.UsersSettings"));
    }

    @ParameterizedTest
    @FixtureSource
    void injectionPointsCarryTypesNamesAndValues(Fixture fixture) {
        List<Bean> beans = beans(fixture);
        Bean settings = named(beans, "usersSettings").orElseThrow();
        ConfigView closed = ConfigView.of(scan.facts(), CLOSED);
        assertThat(scan.relation(BeanFacts.INJECTION).values()).filteredOn(point -> point.bean().equals(settings))
                .extracting(point -> point.member() + "=" + closed.resolve(point.value().orElseThrow()).value())
                .containsExactly("endpoint=http://users-service/users", "maxAttempts=5");
        // The endpoint reads fixture.users-url, which the staging profile's file overrides.
        ConfigView open = ConfigView.of(scan.facts(), List.of());
        assertThat(open.resolve("${fixture.users-endpoint}").truth()).isEqualTo(Tri.UNKNOWN);
        assertThat(open.resolve("${fixture.retry.max-attempts:1}").truth()).isEqualTo(Tri.TRUE);

        String builder = fixture.bootMajor() >= 4 ? "org.springframework.boot.restclient.RestTemplateBuilder"
                : "org.springframework.boot.web.client.RestTemplateBuilder";
        Bean clients = named(beans, "clients").orElseThrow();
        assertThat(scan.relation(BeanFacts.INJECTION).values()).filteredOn(point -> point.bean().equals(clients))
                .first().satisfies(point -> assertThat(point.type().render()).isEqualTo(builder));
        assertThat(named(beans, "named").orElseThrow().beanClass()).isEqualTo(TypeName.of("fixture.web.NamedController"));
        assertThat(scan.relation(BeanFacts.BEAN).diagnostics()).extracting(Diagnostic::code).doesNotContain("BEAN_NAME_CONFLICT");
    }

    @ParameterizedTest
    @FixtureSource
    void beansAreFoundByType(Fixture fixture) {
        List<Bean> beans = beans(fixture);
        String repositories = beans.stream()
                .filter(bean -> scan.index().hierarchy().isSubtype(bean.beanClass(), TypeName.of("fixture.generics.Repository")).isTrue())
                .map(Bean::name).collect(Collectors.joining(","));
        assertThat(repositories).isEqualTo("greetingRepository");
    }

    /** Ids are stable for the same definition and carry the scan's name; values still join by equality. */
    @ParameterizedTest
    @FixtureSource("boot-4.2")
    void idsAreScopedToTheScan(Fixture fixture) {
        List<Bean> beans = beans(fixture);
        Bean greeting = named(beans, "featureGreeting").orElseThrow();
        assertThat(greeting.id()).isEqualTo(dev.crain.bjteprobe.core.StableId.of(scan.scan(), "bean", "BEAN_METHOD",
                "fixture.config.FeatureConfig", "featureGreeting(Lfixture/config/UsersSettings;)Lfixture/web/Greeting;"));
        assertThat(beans.stream().map(Bean::id).distinct().count()).isEqualTo(beans.size());
    }
}
