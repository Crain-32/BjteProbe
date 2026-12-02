package dev.crain.bjteprobe.spring;

import static org.assertj.core.api.Assertions.assertThat;

import dev.crain.bjteprobe.code.MethodRef;
import dev.crain.bjteprobe.codequery.CodeFacts;
import dev.crain.bjteprobe.codequery.CodeTypes;
import dev.crain.bjteprobe.core.Rendering;
import dev.crain.bjteprobe.query.Queries;
import dev.crain.bjteprobe.query.dsl.Dsl;
import dev.crain.bjteprobe.query.dsl.Query;
import dev.crain.bjteprobe.query.dsl.Settings;
import dev.crain.bjteprobe.query.dsl.Var;
import dev.crain.bjteprobe.query.eval.Result;
import dev.crain.bjteprobe.testkit.Fixture;
import dev.crain.bjteprobe.testkit.FixtureSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.params.ParameterizedTest;

/**
 * The {@code verbosity} setting: a call site and the places evidence names print short by default and in full under
 * {@code with verbosity full}; Java's {@code Settings.verbosity} is text's setting; a front end's override changes how
 * a result shows and nothing else.
 */
class VerbosityTest {
    private static final String CALLS = "from method m, m.calls c where m.owner.package == \"fixture.proxies\" and m.name == \"announce\" select c";

    private FixtureScan scan;

    @AfterEach
    void close() {
        if (scan != null) {
            Queries.release(scan.scan());
            scan.close();
        }
    }

    @ParameterizedTest
    @FixtureSource
    void aCallSitePrintsShortByDefaultAndInFullWhenAsked(Fixture fixture) {
        scan = FixtureScan.of(fixture, true);
        Result shortly = Queries.run("t", CALLS, scan.scan()).results().getFirst();
        Result fully = Queries.run("t", "with verbosity full { " + CALLS + " }", scan.scan()).results().getFirst();

        assertThat(shortly.verbosity()).isEqualTo(Rendering.Verbosity.SHORT);
        assertThat(shortly.render()).contains("f.p.OrderService#announce:").contains(" -> f.p.Channel#send(String)");
        assertThat(fully.render()).contains("fixture.proxies.OrderService#announce(Ljava/lang/String;)V:")
                .contains(" -> fixture.proxies.Channel#send(java.lang.String)");
        // Display only: the same rows, and an override shows one as the other.
        assertThat(shortly.withVerbosity(Rendering.Verbosity.FULL).render()).isEqualTo(fully.render());
        assertThat(fully.render(Rendering.Verbosity.SHORT)).isEqualTo(shortly.render());
    }

    /** Java's {@code Settings.verbosity} is text's {@code with verbosity}: it prints to text that parses to its tree. */
    @ParameterizedTest
    @FixtureSource
    void javaSetsItAsTextDoes(Fixture fixture) {
        scan = FixtureScan.of(fixture, true);
        Var<MethodRef> m = CodeFacts.METHOD.as("m");
        Query<?> query = Settings.inheritAndOverride().verbosity(Rendering.Verbosity.FULL).call(() -> Dsl.from(m)
                .where(m.get(CodeTypes.METHOD_NAME).eq("announce")).select(m));

        assertThat(query.toText()).contains("with verbosity full {");
        assertThat(Queries.parse(query.toText())).isEqualTo(query.document());
        assertThat(query.evaluate(scan.scan()).verbosity()).isEqualTo(Rendering.Verbosity.FULL);
    }
}
