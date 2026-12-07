package dev.crain.bjteprobe.spring.environment;

import dev.crain.bjteprobe.query.syntax.Problem;
import dev.crain.bjteprobe.query.syntax.SourceText;
import dev.crain.bjteprobe.query.syntax.Span;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * Spring's profile expressions ({@code Profiles.of}): profile names, {@code !}, {@code &}, {@code |} and parentheses,
 * read as {@code ProfilesParser} reads them in the scanned Framework ({@link ProfileExpressionSyntax}). Spring splits
 * the text at the five operator characters, trims each piece and skips empty ones; the two readings then differ in
 * what they accept and how they group it.
 *
 * <p>A malformed expression throws {@link IllegalArgumentException} with a {@code MALFORMED_PROFILE_EXPRESSION}
 * problem rendered with a caret under the token where Spring gives up.
 */
public final class ProfileExpression {
    private ProfileExpression() {
    }

    /** True if any of {@code expressions} matches the active profiles, read the newest way. */
    public static boolean anyMatches(List<String> expressions, Set<String> active) {
        return anyMatches(expressions, active, ProfileExpressionSyntax.LATEST);
    }

    /** True if any of {@code expressions} matches the active profiles, read with {@code syntax}. */
    public static boolean anyMatches(List<String> expressions, Set<String> active, ProfileExpressionSyntax syntax) {
        boolean any = false;
        // Spring parses every expression before matching any, so a malformed one fails even after a match.
        for (String expression : expressions) {
            any |= matches(expression, active, syntax);
        }
        return any;
    }

    /** Whether {@code expression} matches, read the newest way. */
    public static boolean matches(String expression, Set<String> active) {
        return matches(expression, active, ProfileExpressionSyntax.LATEST);
    }

    /** Whether {@code expression} matches, read with {@code syntax}; throws when Spring would refuse it. */
    public static boolean matches(String expression, Set<String> active, ProfileExpressionSyntax syntax) {
        return parse(expression, syntax).matches(active);
    }

    /** The expression as Spring groups it; throws {@link IllegalArgumentException} when Spring would refuse it. */
    static Node parse(String expression, ProfileExpressionSyntax syntax) {
        Parser parser = new Parser(new SourceText("profile expression", expression), tokens(expression));
        if (expression.isBlank()) {
            throw parser.error("A profile expression must contain text", Span.at(0));
        }
        return syntax == ProfileExpressionSyntax.LENIENT ? parser.lenient(Context.NONE) : parser.strict(Context.NONE);
    }

    /** A grouped expression. */
    sealed interface Node {
        boolean matches(Set<String> active);
    }

    record Name(String name) implements Node {
        @Override
        public boolean matches(Set<String> active) {
            return active.contains(name);
        }
    }

    record Not(Node operand) implements Node {
        @Override
        public boolean matches(Set<String> active) {
            return !operand.matches(active);
        }
    }

    record All(List<Node> operands) implements Node {
        @Override
        public boolean matches(Set<String> active) {
            return operands.stream().allMatch(operand -> operand.matches(active));
        }
    }

    record Any(List<Node> operands) implements Node {
        @Override
        public boolean matches(Set<String> active) {
            return operands.stream().anyMatch(operand -> operand.matches(active));
        }
    }

    private record Token(String text, int start) {
        Span span() {
            return new Span(start, start + Math.max(1, text.length()));
        }
    }

    /** Spring's {@code StringTokenizer(expression, "()&|!", true)}, each piece trimmed, empty ones skipped. */
    private static List<Token> tokens(String expression) {
        List<Token> tokens = new ArrayList<>();
        int start = 0;
        for (int i = 0; i <= expression.length(); i++) {
            if (i == expression.length() || "()&|!".indexOf(expression.charAt(i)) >= 0) {
                String piece = expression.substring(start, i);
                String trimmed = piece.trim();
                if (!trimmed.isEmpty()) {
                    tokens.add(new Token(trimmed, start + piece.indexOf(trimmed)));
                }
                if (i < expression.length()) {
                    tokens.add(new Token(String.valueOf(expression.charAt(i)), i));
                }
                start = i + 1;
            }
        }
        return tokens;
    }

    private enum Context { NONE, NEGATE, PARENTHESIS }

    private enum Operator { AND, OR }

    private static final class Parser {
        final SourceText source;
        final List<Token> tokens;
        int position;

        Parser(SourceText source, List<Token> tokens) {
            this.source = source;
            this.tokens = tokens;
        }

        /** Framework 5.3 to 7.0's {@code parseTokens}, step by step. */
        Node lenient(Context context) {
            List<Node> elements = new ArrayList<>();
            Operator operator = null;
            while (position < tokens.size()) {
                Token token = tokens.get(position++);
                switch (token.text()) {
                    case "(" -> {
                        Node contents = lenient(Context.PARENTHESIS);
                        if (context == Context.NEGATE) {
                            return contents;
                        }
                        elements.add(contents);
                    }
                    case "&", "|" -> {
                        Operator next = token.text().equals("&") ? Operator.AND : Operator.OR;
                        wellFormed(operator == null || operator == next, "Mixed & and | without parentheses", token.span());
                        operator = next;
                    }
                    case "!" -> elements.add(new Not(lenient(Context.NEGATE)));
                    case ")" -> {
                        Node merged = merge(elements, operator, token.span());
                        if (context == Context.PARENTHESIS) {
                            return merged;
                        }
                        elements.clear();
                        elements.add(merged);
                        operator = null;
                    }
                    default -> {
                        Node value = new Name(token.text());
                        if (context == Context.NEGATE) {
                            return value;
                        }
                        elements.add(value);
                    }
                }
            }
            return merge(elements, operator, Span.at(source.text().length()));
        }

        /** Framework 7.1's {@code parseTokens}, which refuses what the lenient reading guessed at. */
        Node strict(Context context) {
            List<Node> elements = new ArrayList<>();
            Operator operator = null;
            boolean operandExpected = true;
            while (position < tokens.size()) {
                Token token = tokens.get(position++);
                switch (token.text()) {
                    case "(" -> {
                        wellFormed(operandExpected, "Unexpected (", token.span());
                        Node contents = strict(Context.PARENTHESIS);
                        if (context == Context.NEGATE) {
                            return contents;
                        }
                        elements.add(contents);
                        operandExpected = false;
                    }
                    case "&", "|" -> {
                        Operator next = token.text().equals("&") ? Operator.AND : Operator.OR;
                        wellFormed(operator == next || operator == null && !operandExpected,
                                operator != null && operator != next ? "Mixed & and | without parentheses" : "Unexpected " + token.text(),
                                token.span());
                        operator = next;
                        operandExpected = true;
                    }
                    case "!" -> {
                        wellFormed(operandExpected, "Unexpected !", token.span());
                        Node negated = new Not(strict(Context.NEGATE));
                        if (context == Context.NEGATE) {
                            return negated;
                        }
                        elements.add(negated);
                        operandExpected = false;
                    }
                    case ")" -> {
                        wellFormed(context == Context.PARENTHESIS, "Unexpected )", token.span());
                        wellFormed(!operandExpected, "Unexpected )", token.span());
                        return merge(elements, operator, token.span());
                    }
                    default -> {
                        wellFormed(operandExpected, "Unexpected '" + token.text() + "'", token.span());
                        wellFormed(token.text().chars().noneMatch(Character::isWhitespace), "A profile name with whitespace in it",
                                token.span());
                        Node value = new Name(token.text());
                        if (context == Context.NEGATE) {
                            return value;
                        }
                        elements.add(value);
                        operandExpected = false;
                    }
                }
            }
            Span end = Span.at(source.text().length());
            wellFormed(context != Context.PARENTHESIS, "Missing )", end);
            wellFormed(!operandExpected, "The expression ends early", end);
            return merge(elements, operator, end);
        }

        private Node merge(List<Node> elements, Operator operator, Span at) {
            wellFormed(!elements.isEmpty(), "Nothing to match here", at);
            if (elements.size() == 1) {
                return elements.getFirst();
            }
            return operator == Operator.AND ? new All(List.copyOf(elements)) : new Any(List.copyOf(elements));
        }

        private void wellFormed(boolean wellFormed, String message, Span at) {
            if (!wellFormed) {
                throw error(message, at);
            }
        }

        IllegalArgumentException error(String message, Span span) {
            return new IllegalArgumentException(Problem.error("MALFORMED_PROFILE_EXPRESSION", message, span).render(source));
        }
    }
}
