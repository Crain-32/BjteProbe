package dev.crain.bjteprobe.spring.grammar;

import static org.assertj.core.api.Assertions.assertThat;

import static dev.crain.bjteprobe.query.dsl.Dsl.from;

import dev.crain.bjteprobe.code.MethodRef;
import dev.crain.bjteprobe.query.Queries;
import dev.crain.bjteprobe.query.dsl.Query;
import dev.crain.bjteprobe.query.dsl.Row1;
import dev.crain.bjteprobe.query.dsl.Var;
import dev.crain.bjteprobe.query.eval.Result;
import dev.crain.bjteprobe.spring.FixtureScan;
import dev.crain.bjteprobe.testkit.Fixture;
import dev.crain.bjteprobe.testkit.FixtureSource;
import java.util.List;
import java.util.stream.Collectors;
import org.junit.jupiter.params.ParameterizedTest;

/**
 * A statement shows only the problems of the grammars it reads. On every generation's main fixture,
 * {@code fixture.client.Clients}' constructor writes its clients into its fields: {@code HANDED} {@code httpClient}
 * steps, each with a {@code TRACE_HANDED} warning, and {@code Clients#account} a {@code TRACE_UNFIXED} one. A read
 * narrowed to some grammars ({@code s.grammar == "httpSecurity"}) shows only those grammars' chains' problems, so a
 * security statement over {@code httpSecurity} alone doesn't list them; a read of every grammar, or one whose grammars
 * can't be told, shows them all. The filter moves no row.
 */
class GrammarProblemsTest {
    private static final String SECURITY = """
            with domain spring {
            from trace c where c.grammar == "httpSecurity" and c.outcome == "ROOT" select c.method
            }
            """;
    private static final String EVERY = """
            with domain spring {
            from trace c where c.outcome == "ROOT" and matches(c.grammar, "^httpSecurity$") select c.method
            }
            """;
    private static final String HANDED = """
            with domain spring {
            from trace s where s.outcome == "HANDED" select s.grammar, s.method, s.call
            }
            """;
    private static final String CLIENTS = """
            with domain spring {
            from trace s where s.grammar == "httpClient" and s.outcome == "ROOT" select s.method
            }
            """;

    @ParameterizedTest
    @FixtureSource
    void aStatementShowsOnlyTheProblemsOfTheGrammarsItReads(Fixture fixture) {
        try (FixtureScan scan = FixtureScan.of(fixture, true)) {
            Result security = run(SECURITY, scan);
            // None of the client warnings (two or three TRACE_HANDED and a TRACE_UNFIXED) on this security statement.
            assertThat(problems(security)).noneMatch(line -> line.contains("httpClient"));
            assertThat(problems(security)).isNotEmpty().allMatch(line -> line.contains(": httpSecurity: "));
            // The same rows as a statement whose grammars can't be told (a function of the grammar narrows nothing), which
            // shows every problem.
            Result every = run(EVERY, scan);
            assertThat(rows(security)).isEqualTo(rows(every));
            assertThat(problems(every)).anyMatch(line -> line.startsWith("WARNING TRACE_HANDED: httpClient: ")
                    && line.contains("is written into Clients.webClient of this"));
            // A read of every grammar keeps the client warnings.
            Result handed = run(HANDED, scan);
            assertThat(problems(handed).stream().filter(line -> line.startsWith("WARNING TRACE_HANDED: httpClient: ")).count())
                    .isEqualTo(fixture.bootMajor() == 2 ? 2 : 3);
            assertThat(problems(handed)).anyMatch(line -> line.startsWith("WARNING TRACE_UNFIXED: httpClient: "));
            // A read of httpClient alone keeps them, and drops the security chains' (DispatcherSecurityConfig's read-past).
            Result clients = run(CLIENTS, scan);
            assertThat(problems(clients)).isNotEmpty().allMatch(line -> line.contains(": httpClient: "));
        }
    }

    /** The Java DSL shows the same problems: {@code TRACE.of(HttpSecurityGrammar.GRAMMAR)} is {@code c.grammar == "httpSecurity"}. */
    @ParameterizedTest
    @FixtureSource
    void javaShowsTheProblemsTextDoes(Fixture fixture) {
        try (FixtureScan scan = FixtureScan.of(fixture, true)) {
            Var<TraceStep<SecurityEffect>> c = GrammarFacts.TRACE.of(HttpSecurityGrammar.GRAMMAR).as("c");
            Query<Row1<MethodRef>> chains = from(c).where(c.get(TraceStep.OUTCOME).eq("ROOT")).select(c.get(TraceStep.METHOD));
            assertThat(Queries.parse(chains.toText())).isEqualTo(Queries.parse(SECURITY));
            Result java = chains.evaluate(scan.scan());
            Result text = run(SECURITY, scan);
            assertThat(java.diagnostics()).isEqualTo(text.diagnostics());
            assertThat(java.render()).isEqualTo(text.render());
            assertThat(problems(java)).noneMatch(line -> line.contains("httpClient"));
        }
    }

    private static Result run(String text, FixtureScan scan) {
        return Queries.run("t", text, scan.scan()).results().getFirst();
    }

    private static List<String> problems(Result result) {
        return result.diagnostics().stream().map(diagnostic -> diagnostic.severity() + " " + diagnostic.code() + ": " + diagnostic.message()).toList();
    }

    /** The rows and the summary's count and completeness, without the query or problems. */
    private static String rows(Result result) {
        return result.render().lines().filter(line -> !line.startsWith("diagnostic ") && !line.startsWith("from ") && !line.startsWith("with ")
                        && !line.startsWith("}") && !line.startsWith("where ") && !line.startsWith("select "))
                .collect(Collectors.joining("\n"));
    }
}
