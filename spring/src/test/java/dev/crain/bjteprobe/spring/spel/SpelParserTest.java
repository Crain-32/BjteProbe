package dev.crain.bjteprobe.spring.spel;

import static org.assertj.core.api.Assertions.assertThat;

import dev.crain.bjteprobe.query.syntax.Problem;
import dev.crain.bjteprobe.spring.spel.SpelNode.Binary;
import dev.crain.bjteprobe.spring.spel.SpelNode.BinaryOp;
import dev.crain.bjteprobe.spring.spel.SpelNode.StringLiteral;
import dev.crain.bjteprobe.testkit.Golden;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class SpelParserTest {
    private static SpelNode tree(String text) {
        SpelParser.Parsed parsed = SpelParser.parse("t", text);
        assertThat(parsed.problems()).as("problems in %s", text).filteredOn(Problem::isError).isEmpty();
        return parsed.root().orElseThrow();
    }

    /** Every expression of the corpus: its tree with spans, how it prints, and any warning. */
    @Test
    void parsesTheWholeGrammar() {
        StringBuilder out = new StringBuilder();
        for (String expression : SpelTrees.corpus("expressions.txt")) {
            SpelNode root = tree(expression);
            out.append("== ").append(expression).append('\n')
                    .append(SpelTrees.dump(root, true))
                    .append("printed: ").append(SpelPrinter.print(root)).append('\n');
            SpelParser.parse("t", expression).rendered().forEach(warning -> out.append(warning).append('\n'));
            out.append('\n');
        }
        Golden.assertMatches("spel/parse.txt", out.toString());
    }

    /** Spring drops a '++' and the product after it where it follows a power or a postfix; only a warning says so. */
    @Test
    void whatSpringIgnoresIsAWarning() {
        SpelParser.Parsed parsed = SpelParser.parse("t", "2^3 ++ 4 * 5 + 1");
        assertThat(SpelPrinter.print(parsed.root().orElseThrow())).isEqualTo("2 ^ 3 + 1");
        assertThat(parsed.rendered()).containsExactly("""
                t:1:5: warning IGNORED_SPEL: Spring reads '++ 4 * 5' here and ignores it
                  2^3 ++ 4 * 5 + 1
                      ^^^^^^^^""");
        assertThat(SpelEvaluator.evaluate(parsed.root().orElseThrow())).isEqualTo(new SpelEvaluator.Known(9));
    }

    /** Parse, print, parse: the same tree, and printing it again gives the same text. */
    @Test
    void printedTreesParseBackToTheSameTree() {
        for (String expression : SpelTrees.corpus("expressions.txt")) {
            SpelNode root = tree(expression);
            String printed = SpelPrinter.print(root);
            SpelNode again = tree(printed);
            assertThat(SpelTrees.dump(again, false)).as("round trip of %s via %s", expression, printed).isEqualTo(SpelTrees.dump(root, false));
            assertThat(SpelPrinter.print(again)).isEqualTo(printed);
        }
    }

    /** Where Framework versions accept different SpEL, each version's rules decide; one case per rule. */
    @Test
    void acceptanceFollowsTheFrameworkVersion() {
        Map<String, SpelSyntax> versions = new LinkedHashMap<>();
        versions.put("NO_LENGTH_LIMIT (5.3.0-5.3.26, 6.0.0-6.0.7)", SpelSyntax.NO_LENGTH_LIMIT);
        versions.put("LENGTH_LIMIT (5.3.27-5.3.x, 6.0.8-6.0.x)", SpelSyntax.LENGTH_LIMIT);
        versions.put("UNICODE_NAMES (6.1.0-6.1.14)", SpelSyntax.UNICODE_NAMES);
        versions.put("PARSE_EXCEPTIONS (6.1.15-6.1.x)", SpelSyntax.PARSE_EXCEPTIONS);
        versions.put("DOTTED_INDEX (6.2.0-)", SpelSyntax.DOTTED_INDEX);
        StringBuilder out = new StringBuilder();
        for (String expression : SpelTrees.corpus("versions.txt")) {
            out.append("== ").append(expression.length() > 80 ? expression.substring(0, 20) + "... (" + expression.length() + " characters)"
                    : expression).append('\n');
            versions.forEach((name, syntax) -> {
                SpelParser.Parsed parsed = SpelParser.parse("t", expression, syntax);
                out.append(name).append(": ").append(parsed.malformed() ? parsed.problems().getFirst().message() : "accepted").append('\n');
                // A template measures its trimmed expression, as Spring does.
                assertThat(SpelTemplate.parse("t", "#{ " + expression + " }", syntax).malformed()).isEqualTo(parsed.malformed());
            });
            out.append('\n');
        }
        Golden.assertMatches("spel/versions.txt", out.toString());
    }

    @Test
    void reportsMalformedSpelWithACaret() {
        StringBuilder out = new StringBuilder();
        for (String expression : SpelTrees.corpus("malformed.txt")) {
            SpelParser.Parsed parsed = SpelParser.parse("t", expression);
            assertThat(parsed.malformed()).as("malformed: %s", expression).isTrue();
            assertThat(parsed.problems()).extracting(Problem::code).containsOnly(SpelParser.MALFORMED);
            out.append("== ").append(expression).append('\n');
            parsed.rendered().forEach(problem -> out.append(problem).append('\n'));
            out.append('\n');
        }
        Golden.assertMatches("spel/malformed.txt", out.toString());
    }

    @Test
    void stringsMayRunOverLinesAndDoubleTheirQuote() {
        SpelNode root = tree("'it''s\nfine' + \"a \"\"b\"\"\"");
        assertThat(root).isInstanceOfSatisfying(Binary.class, binary -> {
            assertThat(binary.op()).isEqualTo(BinaryOp.ADD);
            assertThat(((StringLiteral) binary.left()).value()).isEqualTo("it's\nfine");
            assertThat(((StringLiteral) binary.right()).value()).isEqualTo("a \"b\"");
        });
        // A backslash is plain text inside a string.
        assertThat(((StringLiteral) tree("'a\\b'")).value()).isEqualTo("a\\b");
    }

    /** Unicode letters in names: Framework 6.1 and later, so the newest rules take them. */
    @Test
    void namesTakeAnyLetter() {
        assertThat(SpelPrinter.print(tree("größe > 1 and _x$1 == $y"))).isEqualTo("größe > 1 and _x$1 == $y");
    }

    @Test
    void deepNestingIsReportedRatherThanOverflowingTheStack() {
        String deep = "(".repeat(2000) + "1" + ")".repeat(2000);
        SpelParser.Parsed parsed = SpelParser.parse("t", deep);
        assertThat(parsed.malformed()).isTrue();
        assertThat(parsed.problems()).singleElement().satisfies(problem -> assertThat(problem.message()).contains("nests more than"));
        assertThat(SpelParser.parse("t", "-".repeat(1000) + "1").malformed()).isTrue();
    }

    @Test
    void lexingReportsEveryBadToken() {
        SpelParser.Parsed parsed = SpelParser.parse("t", "a ~ b | c");
        assertThat(parsed.rendered()).containsExactly("""
                t:1:3: error MALFORMED_SPEL: Unsupported character '~'
                  a ~ b | c
                    ^""", """
                t:1:7: error MALFORMED_SPEL: '|' on its own is not an operator; write '||' or 'or'
                  a ~ b | c
                        ^""");
    }

    @Test
    void templatesMixTextAndExpressions() {
        StringBuilder out = new StringBuilder();
        for (String template : List.of("#{1 + 2}", "Hello #{name}!", "#{a} and #{b}", "no expression here", "#{'}'}", "#{ {1, 2} }",
                "#{map['k']}x", "a } b # c", "#{}", "#{   }", "#{1 + ", "#{(1}", "#{1)}", "#{'unterminated}", "#{a}#{", "#{1 +}")) {
            SpelTemplate.Parsed parsed = SpelTemplate.parse("t", template);
            out.append("== ").append(template).append('\n');
            for (SpelTemplate.Part part : parsed.parts()) {
                switch (part) {
                    case SpelTemplate.Literal literal -> out.append("text \"").append(literal.text()).append("\" @")
                            .append(literal.span().start()).append("..").append(literal.span().end()).append('\n');
                    case SpelTemplate.Expression expression -> out.append("#{").append(SpelPrinter.print(expression.root())).append("} @")
                            .append(expression.span().start()).append("..").append(expression.span().end()).append('\n');
                }
            }
            parsed.rendered().forEach(problem -> out.append(problem).append('\n'));
            out.append(parsed.single().isPresent() ? "single expression\n" : "").append('\n');
        }
        Golden.assertMatches("spel/templates.txt", out.toString());
    }
}
