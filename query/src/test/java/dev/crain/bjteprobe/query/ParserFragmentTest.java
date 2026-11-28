package dev.crain.bjteprobe.query;

import static org.assertj.core.api.Assertions.assertThat;

import dev.crain.bjteprobe.query.syntax.Problem;
import dev.crain.bjteprobe.query.syntax.SourceText;
import dev.crain.bjteprobe.query.text.Parser;
import dev.crain.bjteprobe.query.tree.Expr;
import dev.crain.bjteprobe.query.tree.QueryNode;
import dev.crain.bjteprobe.query.tree.Statement;
import java.util.List;
import org.junit.jupiter.api.Test;

/** The settings and assumption lists parsed on their own, as the CLI's --with and --assume give them. */
class ParserFragmentTest {
    @Test
    void settingsParseAsAWithBlockWritesThem() {
        Parser.Fragment<List<Statement.Setting>> parsed = Parser.settings(new SourceText("<--with>", "domain spring, ignoreDeadCode, callDepth 10"));
        assertThat(parsed.problems()).isEmpty();
        assertThat(parsed.value()).containsExactly(
                new Statement.Setting("domain", new Statement.Word("spring")),
                new Statement.Setting("ignoreDeadCode", new Statement.Bare()),
                new Statement.Setting("callDepth", new Expr.Int(10)));
        // Spans are offsets into the flag's own text.
        assertThat(parsed.spans().get(parsed.value().get(2)).start()).isEqualTo("domain spring, ignoreDeadCode, ".length());
    }

    @Test
    void aBareSettingMayEndTheList() {
        assertThat(Parser.settings(new SourceText("<--with>", "ignoreDeadCode")).value())
                .containsExactly(new Statement.Setting("ignoreDeadCode", new Statement.Bare()));
    }

    @Test
    void textThatWouldCloseTheBlockOrAddAStatementIsAnError() {
        Parser.Fragment<List<Statement.Setting>> parsed = Parser.settings(new SourceText("<--with>", "domain spring } from b in bean select b"));
        assertThat(parsed.hasErrors()).isTrue();
        assertThat(parsed.value()).isNull();
        assertThat(parsed.problems()).extracting(Problem::code).containsExactly("EXPECTED_EOF");
        assertThat(parsed.problems().getFirst().render(parsed.source()).lines().findFirst().orElseThrow())
                .isEqualTo("<--with>:1:15: error EXPECTED_EOF: Expected the end of the input after the settings, found '}'");
        assertThat(Parser.settings(new SourceText("<--with>", "domain spring { from bean b select b")).problems())
                .extracting(Problem::code).containsExactly("EXPECTED_EOF");
        assertThat(Parser.settings(new SourceText("<--with>", "")).problems()).extracting(Problem::code).containsExactly("EXPECTED_NAME");
    }

    @Test
    void assumptionsParseAsADeclarationListsThem() {
        Parser.Fragment<List<QueryNode.Assume>> parsed = Parser.assumptions(new SourceText("<--assume>", "profiles(\"prod\"), config closed"));
        assertThat(parsed.problems()).isEmpty();
        assertThat(parsed.value()).hasSize(2).last().isInstanceOf(QueryNode.ConfigClosed.class);
        assertThat(Parser.assumptions(new SourceText("<--assume>", "config closed { from bean b select b }")).problems())
                .extracting(Problem::code).containsExactly("EXPECTED_EOF");
        assertThat(Parser.assumptions(new SourceText("<--assume>", "config closed from bean b select b")).problems())
                .extracting(Problem::code).containsExactly("EXPECTED_EOF");
    }
}
