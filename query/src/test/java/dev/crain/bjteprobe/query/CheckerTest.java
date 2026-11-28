package dev.crain.bjteprobe.query;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.crain.bjteprobe.core.Symbol;
import dev.crain.bjteprobe.query.eval.Checker;
import dev.crain.bjteprobe.query.eval.Plan;
import dev.crain.bjteprobe.query.schema.AttrSym;
import dev.crain.bjteprobe.query.schema.Prim;
import dev.crain.bjteprobe.query.schema.Schema;
import dev.crain.bjteprobe.query.schema.SchemaProvider;
import dev.crain.bjteprobe.query.syntax.Problem;
import dev.crain.bjteprobe.query.text.Parsed;
import dev.crain.bjteprobe.testkit.Golden;
import java.util.List;
import java.util.Optional;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;

class CheckerTest {
    private static Checker.Checked check(String name, String text) {
        Parsed parsed = Queries.parse(name, text);
        assertThat(parsed.problems()).as("syntax problems").isEmpty();
        return Queries.check(parsed, Schema.installed(), Optional.of(TestSchema.scan()));
    }

    /** Every statement of the sample has one mistake, and each is reported once, pointing at it. */
    @Test
    void reportsEveryTypeErrorWithItsSpan() {
        Parsed parsed = Queries.parse("errors.query", ParserTest.resource("check/errors.query"));
        assertThat(parsed.problems()).as("syntax problems").isEmpty();
        Checker.Checked checked = Queries.check(parsed, Schema.installed(), Optional.of(TestSchema.scan()));
        Golden.assertMatches("check/errors.txt", checked.problems().stream().map(problem -> problem.render(parsed.source()))
                .collect(Collectors.joining("\n")));
        long statements = parsed.source().text().lines().filter(line -> !line.isBlank() && !line.startsWith("//")).count();
        assertThat(checked.problems()).hasSize((int) statements - 1); // def truth(...) is fine; the next line misuses it
    }

    /**
     * An assumption configuration is checked where a {@code with} switches it on, with that block's domains; a name no
     * configuration has, a configuration declared twice, and two assumptions with one key are errors.
     */
    @Test
    void assumptionConfigurationsAreCheckedWhereSwitchedOn() {
        String declared = "assumptions shut = closed()\nassumptions twice = closed(), closed()\nassumptions tidyOnly = tidy()\n";
        // Declared, never switched on: never checked, so `twice` isn't DUPLICATE_ASSUMPTION; but each is an
        // UNUSED_ASSUMPTIONS warning.
        assertThat(check("t", declared).problems()).extracting(Problem::code, Problem::isError).containsExactly(
                org.assertj.core.groups.Tuple.tuple("UNUSED_ASSUMPTIONS", false), org.assertj.core.groups.Tuple.tuple("UNUSED_ASSUMPTIONS", false),
                org.assertj.core.groups.Tuple.tuple("UNUSED_ASSUMPTIONS", false));
        assertThat(check("t", "assumptions shut = closed()\n").problems()).extracting(Problem::message).containsExactly(
                "The assumption configuration shut is declared but no 'with' switches it on, so it is never checked or used: "
                        + "with assumptions shut { ... }");
        assertThat(check("t", "assumptions shut = closed()\nwith assumptions shut { exists item i }").problems()).isEmpty();
        assertThat(errors(declared + "with assumptions nope { exists item i }")).extracting(Problem::code, Problem::message)
                .containsExactly(org.assertj.core.groups.Tuple.tuple("UNKNOWN_ASSUMPTIONS",
                        "There is no assumption configuration named nope; the configurations are shut, twice, tidyOnly"));
        assertThat(check("t", "with assumptions nope { exists item i }").problems()).extracting(Problem::message)
                .containsExactly("There is no assumption configuration named nope; declare one before the block: assumptions nope = ...");
        assertThat(errors(declared + "assumptions shut = tags(\"x\")")).extracting(Problem::code).containsExactly("DUPLICATE_ASSUMPTIONS");
        assertThat(errors(declared + "with assumptions twice { exists item i }")).extracting(Problem::code)
                .containsExactly("DUPLICATE_ASSUMPTION");
        assertThat(errors(declared + "with assumptions [shut, tidyOnly] { exists item i }")).extracting(Problem::code)
                .containsExactly("UNKNOWN_ASSUMPTION");
        assertThat(errors(declared + "with domain test.alpha, assumptions [shut, tidyOnly] { exists item i }")).isEmpty();
        assertThat(errors(declared + "with assumptions \"shut\" { exists item i }")).extracting(Problem::code)
                .containsExactly("SETTING_VALUE");
        assertThat(check("t", "with assumptions [nope], assumptions [nope] { exists item i }").problems()).extracting(Problem::code)
                .contains("DUPLICATE_SETTING");
        // A list reads its configurations in turn, as nested blocks: a later one replaces an earlier one's same key.
        Checker.Checked inTurn = check("t", "assumptions a = tags(\"a\")\nassumptions b = tags(\"b\"), closed()\n"
                + "with assumptions [a, b] { exists item i }\nwith assumptions b { with assumptions a { exists item i } }");
        assertThat(inTurn.problems()).isEmpty();
        assertThat(inTurn.statements()).extracting(statement -> statement.assumptions().stream().map(a -> a.render()).toList())
                .containsExactly(List.of("tags[b]", "closed"), List.of("tags[a]", "closed"));
        // Which configuration each came from, for the result's header: a wholly replaced one is left out.
        assertThat(inTurn.statements()).extracting(statement -> statement.configurations().stream().map(Plan.Configured::render).toList())
                .containsExactly(List.of("b = tags[b], closed"), List.of("b = closed", "a = tags[a]"));
        // In the order declared, though an earlier configuration had a key first (`closed` doesn't keep c's slot).
        assertThat(check("t", "assumptions c = closed()\nassumptions a = tags(\"x\"), closed()\nwith assumptions [c, a] { exists item i }")
                .statements()).extracting(statement -> statement.configurations().stream().map(Plan.Configured::render).toList())
                .containsExactly(List.of("a = tags[x], closed"));
        // A later declaration isn't seen: configurations, like definitions, are visible after them.
        assertThat(errors("with assumptions late { exists item i }\nassumptions late = closed()")).extracting(Problem::code)
                .containsExactly("UNKNOWN_ASSUMPTIONS");
    }

    private static List<Problem> errors(String text) {
        return check("t", text).problems().stream().filter(Problem::isError).toList();
    }

    /** A string literal passed to an enum-typed parameter is read as the constant; one that names none is UNKNOWN_CONSTANT. */
    @Test
    void aStringArgumentOfAnEnumParameterIsTheConstant() {
        String def = "with domain test.beta { def tuned(c: Channels) = from signal s where s.band == \"fm\" and s.channels == c select s\n";
        assertThat(check("t", def + "from tuned(\"MONO\") s select s }").problems()).isEmpty();
        assertThat(check("t", def + "from tuned(\"QUAD\") s select s }").problems()).extracting(Problem::code).containsExactly("UNKNOWN_CONSTANT");
        assertThat(check("t", def + "from tuned(1) s select s }").problems()).extracting(Problem::code).containsExactly("TYPE_MISMATCH");
    }

    @Test
    void anImportSettlesAnAmbiguousName() {
        assertThat(check("t", "from klass k where k has @Dup select k").problems()).extracting(Problem::code).containsExactly("AMBIGUOUS_NAME");
        assertThat(check("t", "import a.Dup\nfrom klass k where k has @Dup select k").problems()).isEmpty();
        assertThat(check("t", "import b.*\nfrom klass k where k has @Dup select k").problems()).isEmpty();
        assertThat(check("t", "import a.Dup\nimport b.Dup\nfrom klass k where k has @Dup select k").problems())
                .extracting(Problem::code).containsExactly("AMBIGUOUS_NAME");
        assertThat(check("t", "import c.Dup\nfrom klass k where k has @a.Dup select k").problems())
                .extracting(Problem::code).containsExactly("UNKNOWN_SYMBOL");
    }

    @Test
    void definitionsAreVisibleOnlyAfterTheirDeclaration() {
        assertThat(check("t", "from later() x select x\ndef later() = from item i select i").problems())
                .extracting(Problem::code).containsExactly("UNKNOWN_FUNCTION");
    }

    @Test
    void aStatementCarriesTheSettingsOfEveryEnclosingWith() {
        Checker.Checked checked = check("t", "with callDepth 3 { exists item i }\nexists item i");
        assertThat(checked.statements().get(0).settings()).containsEntry("callDepth", 3L);
        assertThat(checked.statements().get(1).settings()).isEmpty();
    }

    /** Without a schema that says what flow means, a flow is an error, not a crash. */
    @Test
    void aFlowNeedsASchemaThatDefinesIt() {
        Parsed parsed = Queries.parse("t", "flow com.acme.Orders#total sink com.acme.Client#send(..)");
        assertThat(Queries.check(parsed, Schema.of(java.util.List.of()), Optional.empty()).problems())
                .extracting(Problem::code).containsExactly("NO_FLOW");
    }

    /** A narrowed row reads its own attributes and its symbol's by one name, so a typed attribute can't take a row attribute's. */
    @Test
    void aTypedAttributeCantTakeTheNameOfARowAttribute() {
        AttrSym<String> klass = AttrSym.of(new Symbol.MethodSym("test.Marker.klass", TestSchema.MARKER, TestSchema.MARKER.candidates()), "klass",
                Prim.STRING, String.class, value -> value);
        assertThatThrownBy(() -> Schema.of(java.util.List.<SchemaProvider>of(schema -> schema.matcher(TestSchema.MARK_MATCHER)
                .attributes(java.util.List.of(klass))))).isInstanceOf(IllegalStateException.class).hasMessageContaining("Mark's own attribute klass");
    }

    /** type() and str() are built in: no schema function may take their names, while a relation may (a call and a relation never meet). */
    @Test
    void builtInFunctionNamesAreTaken() {
        assertThatThrownBy(() -> Schema.of(java.util.List.<SchemaProvider>of(schema -> schema.function(dev.crain.bjteprobe.query.schema.Fn1.of("str",
                Prim.STRING, "x", Prim.INT, (x, context) -> dev.crain.bjteprobe.core.Fact.of("x"))))))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("str is a built-in function");
        Schema withTypeRelation = Schema.of(java.util.List.<SchemaProvider>of(schema -> schema.relation(
                dev.crain.bjteprobe.query.schema.RelationDef.of("type", TestSchema.Item.TYPE))));
        assertThat(Queries.check(Queries.parse("t", "from type t select type(t.size), str(t)"), withTypeRelation, Optional.empty()).problems()).isEmpty();
    }

    /** A definition and a subquery can hold a flow, and give its rows. */
    @Test
    void aFlowIsRowsWhereverRowsGo() {
        assertThat(check("t", """
                def steps() = flow Base#name sink Base#save(..)
                from steps() s, (flow Base sink (from klass k select k)) t where s.text == t.text select s
                """).problems()).isEmpty();
    }
}
