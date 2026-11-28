package dev.crain.bjteprobe.spring.autoconfig;

import static org.assertj.core.api.Assertions.assertThat;

import dev.crain.bjteprobe.code.input.Input;
import dev.crain.bjteprobe.code.input.Origin;
import dev.crain.bjteprobe.core.Completeness;
import dev.crain.bjteprobe.core.Diagnostic;
import dev.crain.bjteprobe.core.Fact;
import dev.crain.bjteprobe.core.Tri;
import dev.crain.bjteprobe.classfile.Inputs;
import dev.crain.bjteprobe.query.schema.Rows;
import dev.crain.bjteprobe.spring.FixtureScan;
import dev.crain.bjteprobe.spring.QueryFile;
import dev.crain.bjteprobe.testkit.Fixture;
import dev.crain.bjteprobe.testkit.FixtureSource;
import dev.crain.bjteprobe.testkit.Fixtures;
import dev.crain.bjteprobe.testkit.Golden;
import dev.crain.bjteprobe.testkit.TreeText;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;

class AutoConfigRegistrationsTest {
    @ParameterizedTest
    @FixtureSource
    void eachGenerationReadsTheFilesItsBootReads(Fixture fixture) {
        try (FixtureScan scan = FixtureScan.of(fixture, true)) {
            Rows<Registration> rows = scan.relation(AutoConfigFacts.REGISTRATION);
            Golden.assertMatches("queries/autoconfig/" + fixture.name() + ".txt", QueryFile.run(scan, "autoconfig.query") + "\n" + libraries(rows));

            List<String> application = rows.values().stream().filter(registration -> registration.origin() == Origin.APPLICATION)
                    .map(registration -> registration.className() + " " + registration.mechanism()).toList();
            if (fixture.bootMajor() == 2) {
                assertThat(rows.strategies()).extracting(Rows.Ran::render).containsExactly("auto-config.imports-file", "auto-config.spring-factories");
                assertThat(application).containsExactly("fixture.autoconfig.FixtureAutoConfiguration IMPORTS_FILE",
                        "fixture.autoconfig.LegacyAutoConfiguration SPRING_FACTORIES");
                assertThat(rows.diagnostics()).isEmpty();
            } else {
                assertThat(rows.strategies()).extracting(Rows.Ran::render)
                        .containsExactly("auto-config.imports-file", "auto-config.spring-factories-ignored");
                assertThat(application).containsExactly("fixture.autoconfig.FixtureAutoConfiguration IMPORTS_FILE");
                assertThat(rows.diagnostics()).singleElement().satisfies(diagnostic -> {
                    assertThat(diagnostic.code()).isEqualTo("IGNORED_REGISTRATION");
                    assertThat(diagnostic.message()).startsWith("fixture.autoconfig.LegacyAutoConfiguration is registered in spring.factories");
                });
            }
            assertThat(rows.completeness()).isEqualTo(Completeness.COMPLETE);
        }
    }

    /**
     * With no version information at all, every strategy that might apply runs, and each registration is UNKNOWN,
     * assuming the Boot versions that read its file: "true under 2.x" rather than one answer merged across versions.
     */
    @Test
    void unknownBootVersionLabelsEachRegistration() {
        Fixture fixture = Fixtures.named("boot-3.5");
        try (Input input = Inputs.builder().application(fixture.main().resources()).build();
                FixtureScan scan = FixtureScan.of("resources-only", input)) {
            Rows<Registration> rows = scan.relation(AutoConfigFacts.REGISTRATION);
            assertThat(rows.strategies()).extracting(Rows.Ran::render).containsExactly("auto-config.imports-file (UNKNOWN)",
                    "auto-config.spring-factories (UNKNOWN)", "auto-config.spring-factories-ignored (UNKNOWN)");
            assertThat(rows.completeness()).isEqualTo(Completeness.COMPLETE);
            assertThat(rows.facts()).extracting(fact -> fact.value().className() + " " + fact.truth() + " " + fact.assumptions().stream()
                    .map(assumption -> assumption.render()).toList()).containsExactly(
                    "fixture.autoconfig.FixtureAutoConfiguration UNKNOWN [version(\"spring-boot\", \"[2.7,)\")]",
                    "fixture.autoconfig.LegacyAutoConfiguration UNKNOWN [version(\"spring-boot\", \"(,3.0)\")]");
            assertThat(rows.diagnostics()).extracting(Diagnostic::code).contains("UNVERIFIED_VERSION", "IGNORED_REGISTRATION");
            assertThat(rows.facts()).allMatch(fact -> fact.truth() == Tri.UNKNOWN);
        }
    }

    /** Library registrations, counted per file: the language has no aggregation yet. */
    private static String libraries(Rows<Registration> rows) {
        Map<String, Integer> counts = new TreeMap<>();
        for (Fact<Registration> fact : rows.facts()) {
            if (fact.value().origin() == Origin.LIBRARY) {
                counts.merge(fact.value().mechanism() + " " + fact.value().source().render(), 1, Integer::sum);
            }
        }
        TreeText out = new TreeText();
        out.line("strategies " + rows.strategies().stream().map(Rows.Ran::render).toList());
        out.each("library registrations", counts.entrySet(), (text, entry) -> text.line(entry.getValue() + " " + entry.getKey()));
        return out.toString();
    }
}
