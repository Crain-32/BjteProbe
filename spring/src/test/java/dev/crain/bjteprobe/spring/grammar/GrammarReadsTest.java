package dev.crain.bjteprobe.spring.grammar;

import static dev.crain.bjteprobe.query.dsl.Def1.param;
import static dev.crain.bjteprobe.query.dsl.Dsl.from;
import static dev.crain.bjteprobe.query.dsl.Dsl.gt;
import static org.assertj.core.api.Assertions.assertThat;

import dev.crain.bjteprobe.code.MethodRef;
import dev.crain.bjteprobe.codequery.CodeTypes;
import dev.crain.bjteprobe.core.Tri;
import dev.crain.bjteprobe.query.Queries;
import dev.crain.bjteprobe.query.dsl.Def;
import dev.crain.bjteprobe.query.dsl.Exists1;
import dev.crain.bjteprobe.query.dsl.Query;
import dev.crain.bjteprobe.query.dsl.Row2;
import dev.crain.bjteprobe.query.dsl.Term;
import dev.crain.bjteprobe.query.dsl.Var;
import dev.crain.bjteprobe.query.eval.Result;
import dev.crain.bjteprobe.query.schema.Prim;
import dev.crain.bjteprobe.spring.FixtureScan;
import dev.crain.bjteprobe.spring.security.Roles;
import dev.crain.bjteprobe.spring.web.Handler;
import dev.crain.bjteprobe.spring.web.Handlers;
import dev.crain.bjteprobe.testkit.Fixture;
import dev.crain.bjteprobe.testkit.FixtureSource;
import java.util.List;
import java.util.stream.Collectors;
import org.junit.jupiter.params.ParameterizedTest;

/**
 * A relation or function declares the grammars it reads, and a statement shows their problems too. Filtering by the
 * grammars a statement's own {@code trace} reads alone would hide, where an UNKNOWN comes from a chain read through
 * {@code role(..)} or {@code handler}, the problem that explains it. On {@code fixture.grammarreads}, an application of
 * its own in every generation:
 * <ul>
 * <li>{@code roles.HandedHierarchyConfig}: a role hierarchy whose {@code authority} chain is handed to {@code List#add},
 * and a chain that checks {@code hasRole}. {@code role("ADMIN") > role("USER")} is UNKNOWN; a statement over
 * {@code httpSecurity} that compares roles shows {@code TRACE_HANDED: authority: ...}.</li>
 * <li>{@code routes.HandedRouterConfig}: a router builder handed to {@code List#add} between two routes, so
 * {@code handler} is partial; a statement over {@code httpSecurity} that reads {@code handler} through a definition
 * shows {@code TRACE_HANDED: webMvcFn: ...}, and so does one that reads no {@code trace} at all.</li>
 * </ul>
 * The rows are the same as when a statement shows only its own {@code trace}'s problems; only the problems listed differ.
 */
class GrammarReadsTest {
    private static final String ROLES_COLUMN = """
            with domain spring {
            from trace r where r.grammar == "httpSecurity" and r.kind == "Access" select r.rule, r.ruleArgs, role("ADMIN") > role("USER")
            }
            """;
    private static final String ROLES_WHERE = """
            with domain spring {
            from trace r where r.grammar == "httpSecurity" and r.kind == "Access" and role("ADMIN") > role("USER") select r.rule
            }
            """;
    private static final String HANDLER_ABSENT = """
            with domain spring {
            def noHandler(p: String) = exists handler h where h.method.name == p
            from trace c where c.grammar == "httpSecurity" and c.outcome == "ROOT" select c.method, noHandler("nope")
            }
            """;
    private static final String HANDLER_JOIN = """
            with domain spring {
            from handler h, trace c where c.grammar == "httpSecurity" and c.outcome == "ROOT" select h.request, c.method
            }
            """;
    private static final String HANDLER_ALONE = """
            with domain spring {
            exists handler h where h.method.name == "nope"
            }
            """;
    /** A read of the authority chains itself, which shows the warning through its own {@code trace}. */
    private static final String AUTHORITY = """
            with domain spring {
            from trace s where s.grammar == "authority" and s.outcome == "ROOT" select s.method, role("ADMIN") > role("USER")
            }
            """;
    /** Neither: a security statement that reads no role and no handler shows neither chain's problems. */
    private static final String SECURITY = """
            with domain spring {
            from trace c where c.grammar == "httpSecurity" and c.outcome == "ROOT" select c.method
            }
            """;

    private static final String AUTHORITY_HANDED = "WARNING TRACE_HANDED: authority: ";
    private static final String ROUTER_HANDED = "WARNING TRACE_HANDED: webMvcFn: ";

    @ParameterizedTest
    @FixtureSource
    void aRoleComparisonShowsTheAuthorityChainsProblems(Fixture fixture) {
        try (FixtureScan scan = FixtureScan.of(fixture, "grammarreads")) {
            Result column = run(ROLES_COLUMN, scan);
            assertThat(rows(column)).as("the rows").filteredOn(line -> line.startsWith("\"hasRole\""))
                    .hasSize(2).allMatch(line -> line.endsWith("| UNKNOWN"));
            assertThat(rows(column).getFirst()).startsWith("-- 2 rows, complete: ");
            // The row's reason names the hand-off, not a read past calls on the chain.
            assertThat(column.render()).contains("can't be read (the trace hands a value of its chain to code it doesn't follow, at "
                    + "fixture.grammarreads.roles.HandedHierarchyConfig#roleHierarchy()").doesNotContain("read past calls");
            assertThat(problems(column)).anyMatch(line -> line.startsWith(AUTHORITY_HANDED) && line.contains("java.util.List#add"));
            Result where = run(ROLES_WHERE, scan);
            assertThat(where.render()).contains("[UNKNOWN]");
            assertThat(problems(where)).anyMatch(line -> line.startsWith(AUTHORITY_HANDED));
            // The same warning a read of the authority chains shows, and nothing a read of httpSecurity alone doesn't.
            assertThat(problems(column)).containsAll(problems(run(AUTHORITY, scan)).stream().filter(line -> line.contains(": authority: ")).toList());
            assertThat(problems(run(SECURITY, scan))).noneMatch(line -> line.contains(": authority: ") || line.contains(": webMvcFn: "));
        }
    }

    @ParameterizedTest
    @FixtureSource
    void aReadOfHandlerShowsTheRouterChainsProblems(Fixture fixture) {
        try (FixtureScan scan = FixtureScan.of(fixture, "grammarreads")) {
            Result absent = run(HANDLER_ABSENT, scan);
            assertThat(rows(absent).getFirst()).as("the rows").startsWith("-- 1 row, partial: ");
            assertThat(absent.render()).contains("UNKNOWN  [partial]");
            assertThat(problems(absent)).anyMatch(line -> line.startsWith(ROUTER_HANDED) && line.contains("java.util.List#add"));
            assertThat(problems(run(HANDLER_JOIN, scan))).anyMatch(line -> line.startsWith(ROUTER_HANDED));
            // A statement that reads no trace: its UNKNOWN has a reason.
            Result alone = run(HANDLER_ALONE, scan);
            assertThat(((Result.Truth) alone).answer().value()).isEqualTo(Tri.UNKNOWN);
            assertThat(problems(alone)).anyMatch(line -> line.startsWith(ROUTER_HANDED));
            assertThat(problems(alone)).noneMatch(line -> line.contains(": authority: ") || line.contains(": httpSecurity: "));
        }
    }

    /** {@code noHandler(p)} in Java: the definition's {@code handler} read is in the plan, as text's is. */
    static final Exists1<String> NO_HANDLER = Def.exists("noHandler", param("p", Prim.STRING), p -> {
        Var<Handler> h = Handlers.HANDLER.as("h");
        return from(h).where(h.get(Handler.METHOD).get(CodeTypes.METHOD_NAME).eq(p));
    });

    /** The Java DSL shows the same problems: it builds the same plan. */
    @ParameterizedTest
    @FixtureSource
    void javaShowsTheProblemsTextDoes(Fixture fixture) {
        try (FixtureScan scan = FixtureScan.of(fixture, "grammarreads")) {
            Var<TraceStep<SecurityEffect>> r = GrammarFacts.TRACE.of(HttpSecurityGrammar.GRAMMAR).as("r");
            Query<Row2<String, Tri>> roles = from(r).where(r.get(TraceStep.KIND).eq("Access"))
                    .select(r.get(WebSecurityEffect.RULE), gt(Roles.ROLE.call(Term.string("ADMIN")), Roles.ROLE.call(Term.string("USER"))));
            same(roles, scan, AUTHORITY_HANDED);
            Var<TraceStep<SecurityEffect>> c = GrammarFacts.TRACE.of(HttpSecurityGrammar.GRAMMAR).as("c");
            Query<Row2<MethodRef, Tri>> absent = from(c).where(c.get(TraceStep.OUTCOME).eq("ROOT"))
                    .select(c.get(TraceStep.METHOD), NO_HANDLER.call("nope"));
            same(absent, scan, ROUTER_HANDED);
        }
    }

    private static void same(Query<?> java, FixtureScan scan, String expected) {
        Result fromJava = java.evaluate(scan.scan());
        Result fromText = run(java.toText(), scan);
        assertThat(fromJava.diagnostics()).isEqualTo(fromText.diagnostics());
        assertThat(fromJava.render()).isEqualTo(fromText.render());
        assertThat(problems(fromJava)).anyMatch(line -> line.startsWith(expected));
    }

    private static Result run(String text, FixtureScan scan) {
        Result result = Queries.run("t", text, scan.scan()).results().getLast();
        return result;
    }

    private static List<String> problems(Result result) {
        return result.diagnostics().stream().map(diagnostic -> diagnostic.severity() + " " + diagnostic.code() + ": " + diagnostic.message()).toList();
    }

    /** The rows and the summary's count and completeness, without the query or problems. */
    private static String rowsText(Result result) {
        return result.render().lines().filter(line -> !line.startsWith("diagnostic ") && !line.startsWith("from ") && !line.startsWith("with ")
                        && !line.startsWith("}") && !line.startsWith("where ") && !line.startsWith("select ") && !line.startsWith("def "))
                .collect(Collectors.joining("\n"));
    }

    private static List<String> rows(Result result) {
        return rowsText(result).lines().toList();
    }
}
