package dev.crain.bjteprobe.query;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.crain.bjteprobe.query.syntax.Problem;
import dev.crain.bjteprobe.query.syntax.SourceText;
import dev.crain.bjteprobe.query.syntax.Span;
import dev.crain.bjteprobe.query.text.Parsed;
import dev.crain.bjteprobe.query.text.Parser;
import dev.crain.bjteprobe.query.text.Printer;
import dev.crain.bjteprobe.query.tree.Document;
import dev.crain.bjteprobe.query.tree.Expr;
import dev.crain.bjteprobe.query.tree.QueryNode;
import dev.crain.bjteprobe.query.tree.Statement;
import dev.crain.bjteprobe.testkit.Golden;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.junit.jupiter.api.Test;

class ParserTest {
    static String resource(String path) {
        try (InputStream in = ParserTest.class.getResourceAsStream("/" + path)) {
            if (in == null) {
                throw new IllegalArgumentException("No test resource " + path);
            }
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
    }

    /** Problems, then the tree, then the canonical text: what the parser made of each sample. */
    @ParameterizedTest
    @ValueSource(strings = {"examples", "precedence", "references", "errors", "lexical"})
    void parsesSamplesAsTheGoldensSay(String sample) {
        Parsed parsed = Parser.parse(new SourceText(sample + ".query", resource("parse/" + sample + ".query")));
        StringBuilder out = new StringBuilder();
        out.append("== problems\n");
        parsed.problems().forEach(problem -> out.append(problem.render(parsed.source())).append('\n'));
        out.append("== tree\n").append(TreeDump.dump(parsed.document()));
        out.append("== text\n").append(Printer.print(parsed.document()));
        Golden.assertMatches("parse/" + sample + ".txt", out.toString());
    }

    /** Printing gives text that parses back to an equal tree, and printing that tree gives the same text. */
    @ParameterizedTest
    @ValueSource(strings = {"examples", "precedence", "references", "errors", "lexical"})
    void printedTextParsesToTheSameTree(String sample) {
        Document original = Parser.parse(new SourceText(sample, resource("parse/" + sample + ".query"))).document();
        String printed = Printer.print(original);
        Parsed reparsed = Parser.parse(new SourceText("printed", printed));
        assertThat(reparsed.problems()).as(printed).isEmpty();
        assertThat(reparsed.document()).isEqualTo(original);
        assertThat(Printer.print(reparsed.document())).isEqualTo(printed);
    }

    @Test
    void theDesignDocsExampleBuildsTheTreeItDescribes() {
        Document document = Queries.parse("exists bean b where b.name == \"userService\"");
        QueryNode.From from = new QueryNode.From(List.of(new QueryNode.Binding("b", new QueryNode.Relation("bean"))),
                Optional.of(new Expr.Binary(Expr.Op.EQ, new Expr.Get(new Expr.Name("b"), "name"), new Expr.Str("userService"))));
        assertThat(document).isEqualTo(new Document(List.of(), List.of(new Statement.Run(new QueryNode.Exists(from, List.of())))));
    }

    @Test
    void spansPointAtTheTextEachNodeCameFrom() {
        String text = "from bean b\nwhere b.name == \"x\"\nselect b.name";
        Parsed parsed = Parser.parse(new SourceText("t", text));
        QueryNode.Select select = (QueryNode.Select) ((Statement.Run) parsed.document().statements().getFirst()).query();
        Expr where = select.from().where().orElseThrow();
        assertThat(parsed.source().slice(parsed.span(where))).isEqualTo("b.name == \"x\"");
        assertThat(parsed.source().slice(parsed.span(select.columns().getFirst()))).isEqualTo("b.name");
        assertThat(parsed.source().line(parsed.span(where).start())).isEqualTo(2);
        assertThat(parsed.span(select)).isEqualTo(new Span(0, text.length()));
    }

    @Test
    void problemsRenderWithACaretUnderTheSpan() {
        Parsed parsed = Parser.parse(new SourceText("q.query", "exists bean b where b.name == == 1"));
        Problem problem = parsed.problems().getFirst();
        assertThat(problem.render(parsed.source())).isEqualTo("""
                q.query:1:31: error EXPECTED_EXPRESSION: Expected an expression, found '=='
                  exists bean b where b.name == == 1
                                                ^^""");
    }

    /** {@code list *= value} is {@code value in list}: one tree, printed with {@code in}. */
    @Test
    void membershipHasAWordAndASymbol() {
        Document word = Queries.parse("from trace s where \"/admin/**\" in s.patterns select s");
        Document symbol = Queries.parse("from trace s where s.patterns *= \"/admin/**\" select s");
        assertThat(symbol).isEqualTo(word);
        Expr where = ((QueryNode.Select) ((Statement.Run) word.statements().getFirst()).query()).from().where().orElseThrow();
        assertThat(where).isEqualTo(new Expr.Binary(Expr.Op.IN, new Expr.Str("/admin/**"), new Expr.Get(new Expr.Name("s"), "patterns")));
        assertThat(Printer.print(symbol)).isEqualTo("from trace s\nwhere \"/admin/**\" in s.patterns\nselect s\n");
        assertThat(Parser.isName("in")).isFalse();
    }

    @Test
    void anEmptyDocumentIsFine() {
        assertThat(Queries.parse("  // nothing here\n")).isEqualTo(new Document(List.of(), List.of()));
    }

    @Test
    void parseWithErrorsThrowsWithEveryProblemRendered() {
        assertThatThrownBy(() -> Queries.parse("from bean select\nexists"))
                .isInstanceOf(Queries.QueryException.class)
                .hasMessageContaining("<query>:1:11: error RESERVED_WORD")
                .hasMessageContaining("<query>:2:7: error EXPECTED_NAME");
    }

    @Test
    void namesAreIdentifiersThatArentReserved() {
        assertThat(Parser.isName("userService")).isTrue();
        assertThat(Parser.isName("Map$Entry")).isTrue();
        assertThat(Parser.isName("_x1")).isTrue();
        assertThat(Parser.isName("source")).isTrue();
        assertThat(Parser.isName("from")).isFalse();
        assertThat(Parser.isName("1x")).isFalse();
        assertThat(Parser.isName("a.b")).isFalse();
        assertThat(Parser.isName("")).isFalse();
    }
}
