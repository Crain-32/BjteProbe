package dev.crain.bjteprobe.spring.beans;

import static org.assertj.core.api.Assertions.assertThat;

import dev.crain.bjteprobe.core.Completeness;
import dev.crain.bjteprobe.core.Diagnostic;
import dev.crain.bjteprobe.core.Fact;
import dev.crain.bjteprobe.core.Tri;
import dev.crain.bjteprobe.query.Queries;
import dev.crain.bjteprobe.query.eval.Result;
import dev.crain.bjteprobe.query.schema.Rows;
import dev.crain.bjteprobe.spring.FixtureScan;
import dev.crain.bjteprobe.testkit.Fixture;
import dev.crain.bjteprobe.testkit.FixtureSource;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import org.junit.jupiter.params.ParameterizedTest;

/**
 * A scan of a fixture's classes without its libraries (a class directory): {@code @SpringBootApplication}'s class isn't
 * in it, so whether it declares a component scan, and whether any annotation the scan can't read makes a component or a
 * condition, is unknown. The bean model says so, UNKNOWN and partial, never a confident "no bean" (issue #1).
 */
class ClassesOnlyBeansTest {
    private static final String APPLICATION_ANNOTATION = "@org.springframework.boot.autoconfigure.SpringBootApplication on fixture.FixtureApplication";

    @ParameterizedTest
    @FixtureSource
    void beansBehindAnUnreadableAnnotationAreUnknownNotAbsent(Fixture fixture) {
        Set<String> full;
        try (FixtureScan scan = FixtureScan.of(fixture, true)) {
            Rows<Bean> rows = scan.relation(BeanFacts.BEAN);
            assertThat(rows.completeness()).isEqualTo(Completeness.COMPLETE);
            full = rows.values().stream().map(Bean::name).collect(Collectors.toSet());
        }
        try (FixtureScan scan = FixtureScan.of(fixture, false)) {
            Rows<Bean> rows = scan.relation(BeanFacts.BEAN);
            assertThat(rows.completeness()).isEqualTo(Completeness.PARTIAL);
            assertThat(rows.diagnostics()).filteredOn(diagnostic -> diagnostic.code().equals("UNREADABLE_ANNOTATIONS"))
                    .singleElement().satisfies(diagnostic -> assertThat(diagnostic.message()).contains(APPLICATION_ANNOTATION));
            // Every bean the whole classpath has is still a row: none is answered absent.
            assertThat(rows.values().stream().map(Bean::name).collect(Collectors.toSet())).containsAll(full);
            Fact<Bean> application = rows.facts().stream().filter(fact -> fact.value().name().equals("fixtureApplication")).findFirst().orElseThrow();
            assertThat(application.truth()).isEqualTo(Tri.UNKNOWN);
            assertThat(application.evidence()).anySatisfy(evidence -> assertThat(evidence.fact()).contains(APPLICATION_ANNOTATION));

            List<Result> results = Queries.run("t", """
                    with domain spring {
                        exists bean b where b.name == "fixtureApplication"
                        from bean b where b.name == "fixtureApplication" select b.name, enabled(b)
                    }""", scan.scan()).results();
            Result.Truth exists = (Result.Truth) results.getFirst();
            assertThat(exists.answer().value()).isEqualTo(Tri.UNKNOWN);
            assertThat(exists.completeness()).isEqualTo(Completeness.PARTIAL);
            assertThat(exists.diagnostics()).extracting(Diagnostic::code).contains("UNREADABLE_ANNOTATIONS");
            Result.Table enabled = (Result.Table) results.getLast();
            assertThat(enabled.completeness()).isEqualTo(Completeness.PARTIAL);
            assertThat(enabled.rows()).singleElement().satisfies(row -> assertThat(row.value()).containsExactly("fixtureApplication", Tri.UNKNOWN));

            // The controllers are beans UNKNOWN too, so their handlers are rows, not an empty answer.
            Result.Table handlers = (Result.Table) Queries.run("t", "with domain spring { from handler h select h.method }", scan.scan())
                    .results().getLast();
            assertThat(handlers.completeness()).isEqualTo(Completeness.PARTIAL);
            assertThat(handlers.rows()).isNotEmpty().allSatisfy(row -> assertThat(row.truth()).isEqualTo(Tri.UNKNOWN));
        }
    }
}
