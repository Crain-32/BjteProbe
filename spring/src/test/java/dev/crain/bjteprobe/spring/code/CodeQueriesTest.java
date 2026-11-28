package dev.crain.bjteprobe.spring.code;

import static dev.crain.bjteprobe.query.dsl.Dsl.from;
import static dev.crain.bjteprobe.spring.beans.BeanFacts.BEAN;
import static org.assertj.core.api.Assertions.assertThat;

import dev.crain.bjteprobe.code.MethodRef;
import dev.crain.bjteprobe.codequery.CodeFacts;
import dev.crain.bjteprobe.codequery.CodeScope;
import dev.crain.bjteprobe.codequery.CodeTypes;
import dev.crain.bjteprobe.query.Queries;
import dev.crain.bjteprobe.query.dsl.Query;
import dev.crain.bjteprobe.query.dsl.Row1;
import dev.crain.bjteprobe.query.dsl.Settings;
import dev.crain.bjteprobe.query.dsl.TypeRef;
import dev.crain.bjteprobe.query.dsl.Var;
import dev.crain.bjteprobe.spring.FixtureScan;
import dev.crain.bjteprobe.spring.QueryFile;
import dev.crain.bjteprobe.spring.beans.Bean;
import dev.crain.bjteprobe.spring.vocabulary.SpringFramework;
import dev.crain.bjteprobe.testkit.Fixture;
import dev.crain.bjteprobe.testkit.FixtureSource;
import dev.crain.bjteprobe.testkit.Golden;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.params.ParameterizedTest;

/** Type names, references and the code relations, as {@code queries/code.query} asks them of each fixture generation. */
class CodeQueriesTest {
    private FixtureScan scan;

    @AfterEach
    void close() {
        if (scan != null) {
            scan.close();
        }
    }

    @ParameterizedTest
    @FixtureSource
    void codeQueriesMatchGolden(Fixture fixture) {
        scan = FixtureScan.of(fixture, true);
        Golden.assertMatches("queries/code/" + fixture.name() + ".txt", QueryFile.run(scan, "code.query"));
    }

    /** Java's subtypeOf is text's ==, and eq on a symbol is ===; both build the tree the text does. */
    @ParameterizedTest
    @FixtureSource
    void javaComparesWithSymbolsAsTextDoes(Fixture fixture) {
        scan = FixtureScan.of(fixture, true);
        Var<Bean> b = BEAN.as("b");
        assertSame(from(b).where(b.get(Bean.CLASS).subtypeOf(SpringFramework.ONCE_PER_REQUEST_FILTER)).select(b.get(Bean.NAME)),
                "with domain spring { from bean b where b.class == OncePerRequestFilter select b.name }");
        assertSame(from(b).where(b.get(Bean.CLASS).eq(SpringFramework.ONCE_PER_REQUEST_FILTER)).select(b.get(Bean.NAME)),
                "with domain spring { from bean b where b.class === OncePerRequestFilter select b.name }");
        assertSame(from(b).where(b.get(Bean.CLASS).subtypeOf(TypeRef.named("fixture.web.GreetingApi").term())).select(b.get(Bean.NAME)),
                "with domain spring { from bean b where b.class == fixture.web.GreetingApi select b.name }");
    }

    /** The scope a Java statement is built under travels with it, as a with block; the code relations need no domain. */
    @ParameterizedTest
    @FixtureSource
    void javaStatementsKeepTheirScope(Fixture fixture) {
        scan = FixtureScan.of(fixture, true);
        Var<MethodRef> m = CodeFacts.METHOD.as("m");
        Query<Row1<MethodRef>> overrides = Settings.inheritAndOverride().with(CodeScope.SETTING, CodeScope.ALL).call(() -> from(m)
                .where(m.subtypeOf(TypeRef.of(SpringFramework.ONCE_PER_REQUEST_FILTER).method("doFilterInternal"))
                        .and(m.get(CodeTypes.METHOD_OWNER).get(CodeTypes.ORIGIN).eq("APPLICATION")))
                .select(m));
        assertSame(overrides, """
                with scope All {
                    from method m where m == OncePerRequestFilter#doFilterInternal(..) and m.owner.origin == "APPLICATION" select m
                }
                """);
        assertThat(overrides.rows(scan.scan())).extracting(row -> row.value().first().owner().binaryName()).containsExactly("fixture.web.AuditFilter");
        assertThat(overrides.evaluate(scan.scan()).settings()).containsExactly(java.util.Map.entry("scope", "All"));
    }

    private void assertSame(Query<?> query, String text) {
        assertThat(query.document()).isEqualTo(Queries.parse(text));
        assertThat(Queries.parse(query.toText())).isEqualTo(query.document());
        assertThat(query.evaluate(scan.scan()).render()).isEqualTo(Queries.run("t", text, scan.scan()).results().getLast().render());
    }
}
