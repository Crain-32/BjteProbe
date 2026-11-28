package dev.crain.bjteprobe.spring.web;

import static org.assertj.core.api.Assertions.assertThat;

import dev.crain.bjteprobe.classfile.Inputs;
import dev.crain.bjteprobe.core.Applicability;
import dev.crain.bjteprobe.core.Completeness;
import dev.crain.bjteprobe.core.Component;
import dev.crain.bjteprobe.core.Diagnostic;
import dev.crain.bjteprobe.core.Fact;
import dev.crain.bjteprobe.core.Tri;
import dev.crain.bjteprobe.core.Version;
import dev.crain.bjteprobe.core.VersionRange;
import dev.crain.bjteprobe.query.Queries;
import dev.crain.bjteprobe.query.eval.Result;
import dev.crain.bjteprobe.query.schema.RelationDef;
import dev.crain.bjteprobe.spring.FixtureScan;
import dev.crain.bjteprobe.spring.QueryFile;
import dev.crain.bjteprobe.spring.platform.SpringComponents;
import dev.crain.bjteprobe.spring.web.PathMatching.AntPathMatching;
import dev.crain.bjteprobe.spring.web.PathMatching.MatchingBasis;
import dev.crain.bjteprobe.spring.web.PathMatching.MvcPathMatching;
import dev.crain.bjteprobe.spring.web.PathMatching.WebFluxPathMatching;
import dev.crain.bjteprobe.testkit.Fixture;
import dev.crain.bjteprobe.testkit.FixtureSource;
import dev.crain.bjteprobe.testkit.Fixtures;
import dev.crain.bjteprobe.testkit.Golden;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;

/**
 * spring.web's version facts at the fixtures' versions (Framework 5.3.31 with Boot 2.7.18, 6.2.19 with 3.5.16, 7.1.0
 * with 4.2.0), and the declarations that override them, read from config files beside the fixtures' libraries. The
 * ranges between them are javap-checked (PathMatching).
 */
class PathMatchingTest {
    private FixtureScan scan;

    @AfterEach
    void close() {
        if (scan != null) {
            scan.close();
        }
    }

    @ParameterizedTest
    @FixtureSource
    void webMatchesGolden(Fixture fixture) {
        scan = FixtureScan.of(fixture, true);
        Golden.assertMatches("queries/web/" + fixture.name() + ".txt", QueryFile.run(scan, "web.query"));
    }

    /**
     * Each relation's bodies cover every version from the first supported one, without gaps or overlaps, up to an open
     * newest range: Framework 5.3 on, and for MVC also Boot 2.7 on, where Boot configures it.
     */
    @Test
    void theBodiesCoverEveryVersionFromTheFirstSupported() {
        for (RelationDef<?> relation : PathMatching.relations()) {
            List<Applicability.InRange> covered = PathMatching.strategies().stream().filter(strategy -> strategy.produces().contains(relation))
                    .flatMap(strategy -> strategy.covers().stream()).toList();
            assertContiguous(relation, covered, SpringComponents.SPRING_FRAMEWORK, "5.3");
            if (relation == PathMatching.MVC_PATH_MATCHING) {
                assertContiguous(relation, covered, SpringComponents.SPRING_BOOT, "2.7");
            } else {
                assertThat(covered).extracting(Applicability.InRange::component).containsOnly(SpringComponents.SPRING_FRAMEWORK);
            }
        }
        assertThat(PathMatching.strategies()).allSatisfy(strategy -> assertThat(strategy.applicability().requirements())
                .containsAll(strategy.covers()));
    }

    private static void assertContiguous(RelationDef<?> relation, List<Applicability.InRange> covered, Component component, String first) {
        List<VersionRange> ranges = covered.stream().filter(range -> range.component().equals(component)).map(Applicability.InRange::range)
                .sorted(Comparator.comparing(range -> range.lower().orElseThrow())).toList();
        assertThat(ranges).as(relation.name() + " " + component).isNotEmpty();
        assertThat(ranges.getFirst().lower()).as(relation.name()).contains(Version.parse(first));
        Optional<Version> end = ranges.getFirst().lower();
        for (VersionRange range : ranges) {
            assertThat(range.lower()).as(relation.name() + " " + range).isEqualTo(end);
            end = range.upper();
        }
        assertThat(end).as(relation.name() + ": the newest range is open").isEmpty();
    }

    /** Below the checked versions there is no body: no rows, incomplete, saying so. */
    @Test
    void belowTheCheckedVersionsThereIsNoBody() {
        scan = FixtureScan.of(Fixtures.named("boot-3.5"), true);
        String query = "with domain spring {\n    from %s r select r.dialect%s\n}";
        for (Map.Entry<String, String> old : Map.of("spring-framework", "5.2.0", "spring-boot", "2.6.0").entrySet()) {
            String assuming = " assuming version(\"" + old.getKey() + "\", \"" + old.getValue() + "\")";
            Result.Table table = (Result.Table) Queries.run("t", query.formatted("mvcPathMatching", assuming), scan.scan()).results().getFirst();
            assertThat(table.completeness()).as(old.getKey()).isEqualTo(Completeness.PARTIAL);
            assertThat(table.diagnostics()).extracting(Diagnostic::render)
                    .contains("WARNING NO_BODY: spring.web.mvcPathMatching has no body for " + old.getKey() + " " + old.getValue() + " @ -");
        }
        Result.Table current = (Result.Table) Queries.run("t", query.formatted("mvcPathMatching", ""), scan.scan()).results().getFirst();
        assertThat(current.completeness()).isEqualTo(Completeness.COMPLETE);
    }

    /** 5.3 matches a trailing slash, 6.x doesn't, 7 has no such option; Boot sets a PathPatternParser in every generation. */
    @ParameterizedTest
    @FixtureSource
    void theFixturesReadPathsAsTheirVersionsDo(Fixture fixture) {
        scan = FixtureScan.of(fixture, true);
        boolean five = fixture.bootMajor() == 2;
        PathDialect pathPattern = PathDialect.PATH_PATTERN.withTrailingSlash(five);
        assertThat(scan.relation(PathMatching.MVC_PATH_MATCHING).values()).singleElement().satisfies(row -> {
            assertThat(row.dialect()).isEqualTo(pathPattern);
            assertThat(row.basis()).isEqualTo(MatchingBasis.DEFAULT);
            assertThat(row.key()).isEqualTo("spring.mvc.pathmatch.matching-strategy");
            assertThat(row.declaration()).isNull();
        });
        assertThat(scan.relation(PathMatching.WEBFLUX_PATH_MATCHING).values()).singleElement().satisfies(row -> {
            assertThat(row.dialect()).isEqualTo(pathPattern);
            assertThat(row.basePath()).isEmpty();
        });
        assertThat(scan.relation(PathMatching.ANT_PATH_MATCHING).values()).extracting(AntPathMatching::dialect)
                .containsExactly(PathDialect.ANT.withLegacyDoubleWildcard(five));
        List<Fact<PathDialect>> mvc = PathMatching.mvcDialects(scan.facts());
        assertThat(mvc).singleElement().satisfies(dialect -> {
            assertThat(dialect.value()).isEqualTo(pathPattern);
            assertThat(dialect.truth()).isEqualTo(Tri.TRUE);
        });
        assertThat(PathMatching.webfluxDialects(scan.facts())).extracting(Fact::value).containsExactly(pathPattern);
        assertThat(PathMatching.antDialects(scan.facts())).extracting(Fact::value).containsExactly(PathDialect.ANT.withLegacyDoubleWildcard(five));
    }

    /**
     * {@code spring.mvc.pathmatch.matching-strategy=ant-path-matcher} gives MVC an AntPathMatcher until Boot 4.2, which no
     * longer reads it; in 2.7, {@code use-suffix-pattern} adds suffix patterns. A base path is listed, as a context path.
     */
    @ParameterizedTest
    @FixtureSource
    void aDeclaredStrategyOverridesTheDefault(Fixture fixture, @TempDir Path dir) throws IOException {
        scan = probe(fixture, dir, Map.of("application.properties", """
                spring.mvc.pathmatch.matching-strategy=ant-path-matcher
                spring.mvc.pathmatch.use-suffix-pattern=true
                spring.webflux.base-path=/api
                """));
        List<MvcPathMatching> rows = scan.relation(PathMatching.MVC_PATH_MATCHING).values();
        List<Fact<PathDialect>> dialects = PathMatching.mvcDialects(scan.facts());
        PathDialect ant = switch (fixture.bootMajor()) {
            case 2 -> PathDialect.ANT.withTrailingSlash(true).withSuffixPatterns(true).withLegacyDoubleWildcard(true);
            default -> PathDialect.ANT;
        };
        if (fixture.bootMajor() == 4) {
            assertThat(rows).singleElement().satisfies(row -> assertThat(row.basis()).isEqualTo(MatchingBasis.DEFAULT));
            assertThat(dialects).extracting(Fact::value).containsExactly(PathDialect.PATH_PATTERN);
        } else {
            assertThat(rows).extracting(MvcPathMatching::basis).containsExactly(MatchingBasis.DEFAULT, MatchingBasis.DECLARED);
            assertThat(rows.get(1).dialect()).isEqualTo(ant);
            assertThat(rows.get(1).value()).isEqualTo("ant-path-matcher");
            assertThat(rows.get(1).declaration().key()).isEqualTo("spring.mvc.pathmatch.matching-strategy");
            assertThat(dialects).singleElement().satisfies(dialect -> {
                assertThat(dialect.value()).isEqualTo(ant);
                assertThat(dialect.truth()).isEqualTo(Tri.TRUE);
            });
        }
        WebFluxPathMatching webflux = scan.relation(PathMatching.WEBFLUX_PATH_MATCHING).values().getFirst();
        assertThat(webflux.basePathKey()).isEqualTo("spring.webflux.base-path");
        assertThat(webflux.basePath()).isEqualTo("/api");
    }

    /** Declared only in a profile's document, the matcher depends on the profile: each candidate is UNKNOWN, saying when. */
    @Test
    void aProfilesDeclarationMakesTheDialectUnknown(@TempDir Path dir) throws IOException {
        scan = probe(Fixtures.named("boot-3.5"), dir, Map.of("application.properties", "fixture.x=1\n",
                "application-legacy.properties", "spring.mvc.pathmatch.matching-strategy=ANT_PATH_MATCHER\n"));
        List<Fact<PathDialect>> dialects = PathMatching.mvcDialects(scan.facts());
        assertThat(dialects).extracting(Fact::value).containsExactly(PathDialect.PATH_PATTERN, PathDialect.ANT);
        assertThat(dialects).extracting(Fact::truth).containsOnly(Tri.UNKNOWN);
        assertThat(dialects.get(1).evidence()).anySatisfy(evidence -> assertThat(evidence.fact())
                .isEqualTo("MVC reads paths as ANT when application-legacy.properties#0 applies"));
    }

    /** A value the files don't make a strategy (a placeholder) is either matcher, each UNKNOWN. */
    @Test
    void anUnreadableValueIsEitherMatcher(@TempDir Path dir) throws IOException {
        scan = probe(Fixtures.named("boot-3.5"), dir, Map.of("application.properties", "spring.mvc.pathmatch.matching-strategy=${strategy}\n"));
        List<Fact<MvcPathMatching>> rows = scan.rows(PathMatching.MVC_PATH_MATCHING);
        assertThat(rows).extracting(row -> row.value().basis() + " " + row.value().dialect().kind() + " " + row.truth())
                .containsExactly("DEFAULT PATH_PATTERN TRUE", "DECLARED PATH_PATTERN UNKNOWN", "DECLARED ANT UNKNOWN");
    }

    /** The fixture's libraries, with config files of {@code files} and no application classes. */
    private static FixtureScan probe(Fixture fixture, Path dir, Map<String, String> files) throws IOException {
        Path resources = Files.createDirectories(dir.resolve("resources"));
        for (Map.Entry<String, String> file : files.entrySet()) {
            Files.writeString(resources.resolve(file.getKey()), file.getValue());
        }
        Inputs.Builder input = Inputs.builder().application(resources);
        fixture.main().libraries().forEach(library -> input.library(library.path()));
        return FixtureScan.of("web-" + fixture.name(), input.librariesComplete(true).build());
    }
}
