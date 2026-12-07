package dev.crain.bjteprobe.spring.spel;

import dev.crain.bjteprobe.query.syntax.Problem;
import dev.crain.bjteprobe.query.syntax.Problems;
import dev.crain.bjteprobe.query.syntax.SourceText;
import dev.crain.bjteprobe.query.syntax.Span;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Optional;

/**
 * A SpEL template, as {@code @Value} and {@code @ConditionalOnExpression} are read: literal text with
 * {@code #{expression}} parts, following Framework's {@code TemplateAwareExpressionParser} (unchanged from v5.3.39
 * to v7.0.9 but for style). Spring resolves {@code ${...}} placeholders in the text first and reads the template from
 * the result, so this layer sees no placeholders.
 *
 * <ul>
 *   <li><code>#{</code> opens an expression, which runs to the <code>}</code> that balances it:
 *       <code>( [ {</code> must pair up inside, and a quoted string ({@code '...'} or {@code "..."}) may hold any
 *       of them.</li>
 *   <li>An unbalanced bracket, a string with no closing quote, a <code>#{</code> with no end, and an empty or blank
 *       {@code #{}} make the whole template malformed, as they make Spring's parse fail.</li>
 *   <li>Everything outside is literal text, including a lone <code>}</code> or {@code #}.</li>
 * </ul>
 *
 * A template that is a single {@code #{...}} evaluates to that expression's value; any other is the concatenation
 * of its parts as strings.
 */
public final class SpelTemplate {
    private static final String OPEN = "#{";

    private SpelTemplate() {
    }

    /** A piece of a template: literal text or a {@code #{...}} expression. */
    public sealed interface Part permits Literal, Expression {
        Span span();
    }

    /** Literal text, outside any {@code #{...}}. */
    public record Literal(String text, Span span) implements Part {
    }

    /** {@code #{root}}; {@code span} runs from <code>#{</code> to the closing brace. */
    public record Expression(SpelNode root, Span span) implements Part {
    }

    /** A template's parts, or none when it is malformed, and the problems. */
    public record Parsed(SourceText source, List<Part> parts, List<Problem> problems) {
        public Parsed {
            parts = List.copyOf(parts);
            problems = List.copyOf(problems);
        }

        public boolean malformed() {
            return problems.stream().anyMatch(Problem::isError);
        }

        /** Whether the template is one expression and nothing else, so its value is the expression's. */
        public Optional<SpelNode> single() {
            return parts.size() == 1 && parts.getFirst() instanceof Expression expression ? Optional.of(expression.root()) : Optional.empty();
        }

        public List<String> rendered() {
            return problems.stream().map(problem -> problem.render(source)).toList();
        }
    }

    /** {@code text} as a template, under the newest rules. */
    public static Parsed parse(String name, String text) {
        return parse(name, text, SpelSyntax.LATEST);
    }

    /** {@code text} as a template, as the Framework whose rules {@code syntax} gives reads it. */
    public static Parsed parse(String name, String text, SpelSyntax syntax) {
        SourceText source = new SourceText(name, text);
        Problems problems = new Problems();
        List<Part> parts = new ArrayList<>();
        int i = 0;
        while (i < text.length()) {
            int open = text.indexOf(OPEN, i);
            if (open < 0) {
                parts.add(new Literal(text.substring(i), new Span(i, text.length())));
                break;
            }
            if (open > i) {
                parts.add(new Literal(text.substring(i, open), new Span(i, open)));
            }
            int start = open + OPEN.length();
            int close = close(text, open, start, problems);
            if (close < 0) {
                return new Parsed(source, List.of(), problems.list());
            }
            Span span = new Span(open, close + 1);
            if (text.substring(start, close).isBlank()) {
                problems.add(Problem.error(SpelParser.MALFORMED, "'#{}' holds no expression", span));
                return new Parsed(source, List.of(), problems.list());
            }
            // Spring trims the expression before it parses it, and measures what is left.
            int from = start;
            int to = close;
            while (from < to && text.charAt(from) <= ' ') {
                from++;
            }
            while (to > from && text.charAt(to - 1) <= ' ') {
                to--;
            }
            Optional<SpelNode> root = SpelParser.parse(text, from, to, problems, syntax);
            if (root.isEmpty()) {
                return new Parsed(source, List.of(), problems.list());
            }
            parts.add(new Expression(root.get(), span));
            i = close + 1;
        }
        return new Parsed(source, parts, problems.list());
    }

    /**
     * The brace that closes the <code>#{</code> at {@code open}: the first <code>}</code> reached with every bracket
     * since {@code start} paired off, quoted strings skipped whole. -1 after reporting why there is none.
     */
    private static int close(String text, int open, int start, Problems problems) {
        Deque<Integer> brackets = new ArrayDeque<>();
        int i = start;
        while (i < text.length()) {
            char c = text.charAt(i);
            if (c == '}' && brackets.isEmpty()) {
                return i;
            }
            switch (c) {
                case '{', '[', '(' -> brackets.push(i);
                case '}', ']', ')' -> {
                    if (brackets.isEmpty()) {
                        problems.add(Problem.error(SpelParser.MALFORMED, "'" + c + "' closes nothing", new Span(i, i + 1)));
                        return -1;
                    }
                    int opener = brackets.pop();
                    if (closer(text.charAt(opener)) != c) {
                        problems.add(Problem.error(SpelParser.MALFORMED, "'" + c + "' can't close '" + text.charAt(opener) + "'",
                                new Span(i, i + 1)));
                        return -1;
                    }
                }
                case '\'', '"' -> {
                    int end = text.indexOf(c, i + 1);
                    if (end < 0) {
                        problems.add(Problem.error(SpelParser.MALFORMED, "This string has no closing " + c, new Span(i, text.length())));
                        return -1;
                    }
                    i = end;
                }
                default -> {
                }
            }
            i++;
        }
        if (!brackets.isEmpty()) {
            int opener = brackets.pop();
            problems.add(Problem.error(SpelParser.MALFORMED, "'" + text.charAt(opener) + "' is never closed", new Span(opener, opener + 1)));
        } else {
            problems.add(Problem.error(SpelParser.MALFORMED, "'#{' has no closing '}'", new Span(open, open + OPEN.length())));
        }
        return -1;
    }

    private static char closer(char opener) {
        return switch (opener) {
            case '{' -> '}';
            case '[' -> ']';
            default -> ')';
        };
    }
}
