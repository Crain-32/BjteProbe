package dev.crain.bjteprobe.spring.platform;

import static org.assertj.core.api.Assertions.assertThat;

import dev.crain.bjteprobe.classfile.Inputs;
import dev.crain.bjteprobe.core.Applicability;
import dev.crain.bjteprobe.core.Completeness;
import dev.crain.bjteprobe.core.Diagnostic;
import dev.crain.bjteprobe.core.Evidence;
import dev.crain.bjteprobe.core.Fact;
import dev.crain.bjteprobe.core.Tri;
import dev.crain.bjteprobe.core.Version;
import dev.crain.bjteprobe.core.VersionRange;
import dev.crain.bjteprobe.query.Queries;
import dev.crain.bjteprobe.query.eval.Result;
import dev.crain.bjteprobe.spring.FixtureScan;
import dev.crain.bjteprobe.spring.beans.Bean;
import dev.crain.bjteprobe.spring.beans.BeanFacts;
import dev.crain.bjteprobe.spring.beans.Enabled;
import dev.crain.bjteprobe.spring.platform.WebApplication.WebApplicationType;
import dev.crain.bjteprobe.testkit.Fixture;
import dev.crain.bjteprobe.testkit.FixtureSource;
import dev.crain.bjteprobe.testkit.Fixtures;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Predicate;
import java.util.stream.Collectors;
import javax.tools.ToolProvider;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;

/**
 * Boot's web application type ({@code webApplicationType}) and {@code @ConditionalOnWebApplication}, which it decides,
 * with {@code spring.main.web-application-type} overriding it.
 */
class WebApplicationTypeTest {
    /** Three configurations, one per type the condition asks for, each with one bean. */
    private static final String PROBE = """
            package probe;

            import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
            import org.springframework.context.annotation.Bean;
            import org.springframework.context.annotation.ComponentScan;
            import org.springframework.context.annotation.Configuration;

            @ComponentScan
            public class Probe {
                @Configuration
                @ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.REACTIVE)
                public static class OnReactive {
                    @Bean
                    String reactiveOnly() {
                        return "reactive";
                    }
                }

                @Configuration
                @ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
                public static class OnServlet {
                    @Bean
                    String servletOnly() {
                        return "servlet";
                    }
                }

                @Configuration
                @ConditionalOnWebApplication
                public static class OnAny {
                    @Bean
                    String anyWeb() {
                        return "any";
                    }
                }
            }
            """;

    /** The bodies cover Boot 2.7 on, without gaps or overlaps, up to an open newest range. */
    @Test
    void theBodiesCoverEveryBootVersionFromTwoSeven() {
        List<Applicability.InRange> covered = WebApplicationTypes.strategies().stream().flatMap(strategy -> strategy.covers().stream()).toList();
        assertThat(covered).extracting(Applicability.InRange::component).containsOnly(SpringComponents.SPRING_BOOT);
        List<VersionRange> ranges = covered.stream().map(Applicability.InRange::range)
                .sorted(Comparator.comparing(range -> range.lower().orElseThrow())).toList();
        assertThat(ranges.getFirst().lower()).contains(Version.parse("2.7"));
        Optional<Version> end = ranges.getFirst().lower();
        for (VersionRange range : ranges) {
            assertThat(range.lower()).as(range.toString()).isEqualTo(end);
            end = range.upper();
        }
        assertThat(end).as("the newest range is open").isEmpty();
    }

    /** Below Boot 2.7 nothing was checked: no rows, incomplete, saying so. */
    @Test
    void belowTwoSevenThereIsNoBody() {
        try (FixtureScan scan = FixtureScan.of(Fixtures.named("boot-3.5"), true)) {
            String query = "with domain spring {\n    from webApplicationType w select w%s\n}";
            Result.Table old = (Result.Table) Queries.run("t", query.formatted(" assuming version(\"spring-boot\", \"2.6.0\")"), scan.scan())
                    .results().getFirst();
            assertThat(old.rows()).isEmpty();
            assertThat(old.completeness()).isEqualTo(Completeness.PARTIAL);
            assertThat(old.diagnostics()).extracting(Diagnostic::render)
                    .contains("WARNING NO_BODY: spring.platform.webApplicationType has no body for spring-boot 2.6.0 @ -");
            Result.Table current = (Result.Table) Queries.run("t", query.formatted(""), scan.scan()).results().getFirst();
            assertThat(current.completeness()).isEqualTo(Completeness.COMPLETE);
        }
    }

    /**
     * Every fixture has Spring MVC beside WebFlux (WebClient), so Boot deduces SERVLET: before 4.0.1 because
     * DispatcherServlet is there, from 4.0.1 because spring-boot-webmvc's deducer answers first.
     */
    @ParameterizedTest
    @FixtureSource
    void bothStacksAreAServletApplication(Fixture fixture) {
        try (FixtureScan scan = FixtureScan.of(fixture, true)) {
            List<Fact<WebApplication>> rows = scan.rows(WebApplicationTypes.WEB_APPLICATION_TYPE);
            assertThat(rows).singleElement().satisfies(row -> {
                assertThat(row.truth()).isEqualTo(Tri.TRUE);
                assertThat(row.value().type()).isEqualTo(WebApplicationType.SERVLET);
                assertThat(row.value().overrideKey()).isEqualTo("spring.main.web-application-type");
                assertThat(row.value().reason()).contains("DispatcherHandler present", "DispatcherServlet present");
                assertThat(row.value().source().render()).contains("org.springframework.boot.WebApplicationType")
                        .contains(fixture.bootMajor() == 4 ? "deduce()" : "deduceFromClasspath()");
            });
        }
    }

    /**
     * The fixtures' WebFlux-only source set ({@code reactive}): no servlet API and no DispatcherServlet on its
     * classpath, so Boot deduces REACTIVE, as a real application's classpath decides it.
     */
    @ParameterizedTest
    @FixtureSource
    void theReactiveSourceSetIsAReactiveApplication(Fixture fixture) {
        try (FixtureScan scan = FixtureScan.of(fixture, "reactive")) {
            assertThat(scan.rows(WebApplicationTypes.WEB_APPLICATION_TYPE)).singleElement().satisfies(row -> {
                assertThat(row.truth()).isEqualTo(Tri.TRUE);
                assertThat(row.value().type()).isEqualTo(WebApplicationType.REACTIVE);
                assertThat(row.value().reason()).contains("DispatcherHandler present", "DispatcherServlet absent");
            });
        }
    }

    /**
     * The condition reads the type: on a servlet application a REACTIVE configuration is disabled, with the deduction
     * as its evidence, and SERVLET and ANY ones are enabled.
     */
    @ParameterizedTest
    @FixtureSource
    void theConditionFollowsTheDeduction(Fixture fixture, @TempDir Path dir) throws IOException {
        try (FixtureScan scan = probe(fixture, dir, library -> true, Map.of())) {
            Fact<Tri> reactive = enabled(scan, "reactiveOnly");
            assertThat(reactive.value()).isEqualTo(Tri.FALSE);
            assertThat(reactive.truth()).isEqualTo(Tri.TRUE);
            assertThat(reactive.evidence()).extracting(Evidence::fact).anySatisfy(fact -> assertThat(fact)
                    .isEqualTo("@ConditionalOnWebApplication(type=REACTIVE): spring.main.web-application-type is not set in the config files, "
                            + "so Boot's deduction decides: SERVLET"));
            assertThat(reactive.evidence()).extracting(Evidence::fact).anySatisfy(fact -> assertThat(fact).startsWith("Boot deduces SERVLET from the classpath ("));
            assertThat(enabled(scan, "servletOnly").value()).isEqualTo(Tri.TRUE);
            assertThat(enabled(scan, "anyWeb").value()).isEqualTo(Tri.TRUE);
        }
    }

    /** spring.main.web-application-type overrides the deduction, in any case Boot binds. */
    @ParameterizedTest
    @FixtureSource
    void thePropertyOverridesTheDeduction(Fixture fixture, @TempDir Path dir) throws IOException {
        try (FixtureScan scan = probe(fixture, dir, library -> true, Map.of("spring.main.web-application-type", "reactive"))) {
            Fact<Tri> reactive = enabled(scan, "reactiveOnly");
            assertThat(reactive.value()).isEqualTo(Tri.TRUE);
            assertThat(reactive.evidence()).extracting(Evidence::fact)
                    .contains("@ConditionalOnWebApplication(type=REACTIVE): spring.main.web-application-type=reactive");
            assertThat(enabled(scan, "servletOnly").value()).isEqualTo(Tri.FALSE);
            assertThat(enabled(scan, "anyWeb").value()).isEqualTo(Tri.TRUE);
        }
        try (FixtureScan scan = probe(fixture, dir.resolve("none"), library -> true, Map.of("spring.main.web-application-type", "NONE"))) {
            assertThat(enabled(scan, "anyWeb").value()).isEqualTo(Tri.FALSE);
        }
    }

    /**
     * Without Spring MVC, WebFlux is REACTIVE before Boot 4.0.1. From 4.0.1 REACTIVE needs spring-boot-webflux's deducer,
     * which no fixture has (4.2's WebFlux comes with WebClient), so the Servlet API and spring-web left there make it
     * SERVLET.
     */
    @ParameterizedTest
    @FixtureSource
    void webFluxAloneIsReactiveUntilBootsModulesDecide(Fixture fixture, @TempDir Path dir) throws IOException {
        Set<String> mvc = Set.of("spring-webmvc", "spring-boot-webmvc");
        try (FixtureScan scan = probe(fixture, dir, library -> !mvc.contains(library.artifact()), Map.of())) {
            List<Fact<WebApplication>> rows = scan.rows(WebApplicationTypes.WEB_APPLICATION_TYPE);
            WebApplicationType expected = fixture.bootMajor() < 4 ? WebApplicationType.REACTIVE : WebApplicationType.SERVLET;
            assertThat(rows).singleElement().satisfies(row -> {
                assertThat(row.value().type()).isEqualTo(expected);
                assertThat(row.value().reason()).contains("DispatcherServlet absent");
            });
            assertThat(enabled(scan, "reactiveOnly").value()).isEqualTo(Tri.of(expected == WebApplicationType.REACTIVE));
        }
    }

    private static Fact<Tri> enabled(FixtureScan scan, String bean) {
        Bean found = scan.relation(BeanFacts.BEAN).values().stream().filter(each -> each.name().equals(bean)).findFirst().orElseThrow();
        return Enabled.of(found, scan.facts(), List.of());
    }

    /**
     * A scan of {@link #PROBE} compiled against the fixture's libraries, with the libraries {@code keep} accepts and an
     * {@code application.properties} of {@code properties}.
     */
    private static FixtureScan probe(Fixture fixture, Path dir, Predicate<Fixture.Library> keep, Map<String, String> properties) throws IOException {
        Fixture.SourceSet main = fixture.main();
        Path file = Files.createDirectories(dir.resolve("src/probe")).resolve("Probe.java");
        Files.writeString(file, PROBE);
        Path classes = Files.createDirectories(dir.resolve("classes"));
        String classpath = main.libraries().stream().map(library -> library.path().toString()).collect(Collectors.joining(File.pathSeparator));
        ByteArrayOutputStream errors = new ByteArrayOutputStream();
        int status = ToolProvider.getSystemJavaCompiler().run(null, null, errors, "-d", classes.toString(), "-classpath", classpath, "--release",
                Integer.toString(main.release()), "-g", "-parameters", "-proc:none", "-nowarn", file.toString());
        assertThat(status).as(errors.toString(StandardCharsets.UTF_8)).isZero();
        Path resources = Files.createDirectories(dir.resolve("resources"));
        Files.writeString(resources.resolve("application.properties"), properties.entrySet().stream()
                .map(entry -> entry.getKey() + "=" + entry.getValue() + "\n").collect(Collectors.joining()));
        Inputs.Builder input = Inputs.builder().application(classes).application(resources);
        main.libraries().stream().filter(keep).forEach(library -> input.library(library.path()));
        return FixtureScan.of("web-" + fixture.name(), input.librariesComplete(true).build());
    }
}
