package dev.crain.bjteprobe.query;

import static dev.crain.bjteprobe.query.TestSchema.ITEM;
import static dev.crain.bjteprobe.query.dsl.Dsl.from;
import static org.assertj.core.api.Assertions.assertThat;

import dev.crain.bjteprobe.core.Scan;
import dev.crain.bjteprobe.query.TestSchema.Item;
import dev.crain.bjteprobe.query.dsl.Query;
import dev.crain.bjteprobe.query.dsl.Row2;
import dev.crain.bjteprobe.query.dsl.Settings;
import dev.crain.bjteprobe.query.dsl.Var;
import dev.crain.bjteprobe.query.eval.Checker;
import dev.crain.bjteprobe.query.schema.Schema;
import dev.crain.bjteprobe.query.syntax.Problem;
import dev.crain.bjteprobe.query.text.Parsed;
import dev.crain.bjteprobe.query.text.Printer;
import dev.crain.bjteprobe.query.tree.Statement;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/**
 * The engine setting {@code ignoreDeadCode}, a {@code Bool} off by default, which text switches on bare
 * ({@code with ignoreDeadCode { ... }}, the grammar's bare setting {@code setting = name settingOr}) and off inside with
 * {@code false}, and Java with {@code Settings.inheritAndOverride().ignoreDeadCode(true)} or
 * {@code .with(Schema.IGNORE_DEAD_CODE, true)}. The two DSLs build one tree. A result read under it says
 * {@code under ignoreDeadCode}; off, it says nothing of it.
 */
class IgnoreDeadCodeSettingTest {
    private static final String QUERY = "from item i where i.size < 3 select i.name, live(i)";

    private final Scan scan = TestSchema.scan();

    private static Checker.Checked check(String text) {
        Parsed parsed = Queries.parse("t", text);
        assertThat(parsed.problems()).as("syntax problems").isEmpty();
        return Queries.check(parsed, Schema.installed(), Optional.of(TestSchema.scan()));
    }

    private String run(String text) {
        return Queries.run("t", text, scan).results().getLast().render();
    }

    @Test
    void aBareSettingIsAFlagSwitchedOn() {
        Parsed parsed = Queries.parse("t", "with ignoreDeadCode { " + QUERY + " }");
        assertThat(parsed.problems()).isEmpty();
        Statement.With with = (Statement.With) parsed.document().statements().getFirst();
        assertThat(with.settings()).containsExactly(new Statement.Setting("ignoreDeadCode", new Statement.Bare()));
        assertThat(Printer.print(with.settings().getFirst())).isEqualTo("ignoreDeadCode");
        // Bare beside another setting, either side.
        assertThat(Queries.parse("t", "with ignoreDeadCode, callDepth 3 { " + QUERY + " }").problems()).isEmpty();
        assertThat(Queries.parse("t", "with callDepth 3, ignoreDeadCode { " + QUERY + " }").problems()).isEmpty();

        assertThat(check("with ignoreDeadCode { " + QUERY + " }").statements().getFirst().settings()).containsEntry("ignoreDeadCode", true);
        assertThat(check("with ignoreDeadCode true { " + QUERY + " }").statements().getFirst().settings()).containsEntry("ignoreDeadCode", true);
        assertThat(check("with ignoreDeadCode false { " + QUERY + " }").statements().getFirst().settings()).containsEntry("ignoreDeadCode", false);
        assertThat(check(QUERY).statements().getFirst().settings()).isEmpty();
    }

    /** Off by default; on, the header says so; a nested false switches it off again. */
    @Test
    void itIsOffByDefaultAndTheHeaderSaysWhenItIsOn() {
        String off = run(QUERY);
        assertThat(off).contains("-- 2 rows, complete: i.name | live(i)").contains("\"b\" | TRUE").doesNotContain("ignoreDeadCode");

        String on = run("with ignoreDeadCode { " + QUERY + " }");
        assertThat(on).contains("-- 2 rows, complete, under ignoreDeadCode: i.name | live(i)").contains("\"b\" | FALSE");
        assertThat(run("with ignoreDeadCode true { " + QUERY + " }")).isEqualTo(on);

        String nested = run("with ignoreDeadCode { with ignoreDeadCode false { " + QUERY + " } }");
        assertThat(nested).isEqualTo(off);

        // Beside another setting, each named.
        assertThat(run("with ignoreDeadCode, callDepth 3 { from item i where within(i) and live(i) select i.name }"))
                .contains("under callDepth 3, ignoreDeadCode:");
    }

    /** Only a Bool setting is bare: another says what it lacks. A flag takes a Bool, not another literal. */
    @Test
    void aBareSettingOfAnotherTypeIsAnError() {
        assertThat(check("with callDepth { " + QUERY + " }").problems()).singleElement().satisfies(problem -> {
            assertThat(problem.code()).isEqualTo("SETTING_VALUE");
            assertThat(problem.message()).isEqualTo("callDepth needs a value, an Int: with callDepth 8 { ... }. Only a Bool setting, such as "
                    + "ignoreDeadCode, is written bare, which switches it on");
        });
        assertThat(check("with domain { " + QUERY + " }").problems()).extracting(Problem::code).containsExactly("SETTING_VALUE");
        assertThat(check("with domain { " + QUERY + " }").problems().getFirst().message()).startsWith("domain needs a value");
        assertThat(check("with ignoreDeadCode 1 { " + QUERY + " }").problems()).singleElement().satisfies(problem -> {
            assertThat(problem.code()).isEqualTo("TYPE_MISMATCH");
            assertThat(problem.message()).isEqualTo("ignoreDeadCode is a Bool, not an Int");
        });
        assertThat(check("with ignoreDeadCode { with ignoreDeadCode false { " + QUERY + " } }").problems()).isEmpty();
    }

    /** Java: ignoreDeadCode(true), ignoreDeadCode(), with(IGNORE_DEAD_CODE, true) build text's tree, and run alike. */
    @Test
    void javaSetsItAsTextDoes() {
        Var<Item> i = ITEM.as("i");
        java.util.function.Supplier<Query<Row2<String, dev.crain.bjteprobe.core.Tri>>> query = () -> from(i).where(dev.crain.bjteprobe.query.dsl.Dsl.lt(i.get(Item.SIZE), 3L))
                .select(i.get(Item.NAME), TestSchema.LIVE.call(i));
        String text = "with ignoreDeadCode {\n    " + QUERY + "\n}\n";
        for (Settings on : List.of(Settings.inheritAndOverride().ignoreDeadCode(true), Settings.inheritAndOverride().ignoreDeadCode(),
                Settings.inheritAndOverride().with(Schema.IGNORE_DEAD_CODE, true))) {
            Query<Row2<String, dev.crain.bjteprobe.core.Tri>> built = on.call(query::get);
            assertThat(built.document()).isEqualTo(Queries.parse(text));
            assertThat(built.toText()).startsWith("with ignoreDeadCode {");
            assertThat(built.evaluate(scan).render()).isEqualTo(run(text));
            assertThat(built.evaluate(scan).settings()).containsExactly(Map.entry("ignoreDeadCode", ""));
        }
        // Nested: off again inside, as text's with ignoreDeadCode false.
        Query<Row2<String, dev.crain.bjteprobe.core.Tri>> nested = Settings.inheritAndOverride().ignoreDeadCode(true)
                .call(() -> Settings.inheritAndOverride().ignoreDeadCode(false).call(query::get));
        assertThat(nested.toText()).startsWith("with ignoreDeadCode false {");
        assertThat(nested.evaluate(scan).settings()).isEmpty();
        assertThat(nested.evaluate(scan).render()).contains("\"b\" | TRUE");
        assertThat(query.get().evaluate(scan).render()).contains("\"b\" | TRUE");
    }
}
