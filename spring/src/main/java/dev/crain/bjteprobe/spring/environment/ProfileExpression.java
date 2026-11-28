package dev.crain.bjteprobe.spring.environment;

import dev.crain.bjteprobe.query.syntax.CharClass;
import dev.crain.bjteprobe.query.syntax.Cursor;
import dev.crain.bjteprobe.query.syntax.Problem;
import dev.crain.bjteprobe.query.syntax.Punctuation;
import dev.crain.bjteprobe.query.syntax.Scanners;
import dev.crain.bjteprobe.query.syntax.SourceText;
import dev.crain.bjteprobe.query.syntax.Span;
import dev.crain.bjteprobe.query.syntax.Token;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Spring's profile expressions ({@code Profiles.of}): a profile name, {@code !a}, {@code a & b}, {@code a | b},
 * and parentheses. Mixing {@code &} and {@code |} without parentheses is invalid. Lexed with the
 * {@code query.syntax} toolkit, so a malformed expression's message points at the offending character.
 */
public final class ProfileExpression {
    private enum Kind { NAME, NOT, AND, OR, LPAREN, RPAREN }

    private static final Punctuation<Kind> OPERATORS = Punctuation.of(Map.of(
            "!", Kind.NOT, "&", Kind.AND, "|", Kind.OR, "(", Kind.LPAREN, ")", Kind.RPAREN));
    /** A profile name is anything up to an operator or whitespace. */
    private static final CharClass NAME = CharClass.anyOf("!&|()").or(CharClass.WHITESPACE).negate();

    private ProfileExpression() {
    }

    /** True if any of {@code expressions} matches the active profiles. */
    public static boolean anyMatches(List<String> expressions, Set<String> active) {
        return expressions.stream().anyMatch(expression -> matches(expression, active));
    }

    /** Whether {@code expression} matches; throws {@link IllegalArgumentException} with the rendered problem when malformed. */
    public static boolean matches(String expression, Set<String> active) {
        SourceText source = new SourceText("profile expression", expression);
        Parser parser = new Parser(source, tokens(expression), active);
        boolean result = parser.expression();
        if (parser.position < parser.tokens.size()) {
            throw parser.error("Unexpected '" + parser.tokens.get(parser.position).text() + "'", parser.tokens.get(parser.position).span());
        }
        return result;
    }

    private static List<Token<Kind>> tokens(String expression) {
        List<Token<Kind>> tokens = new ArrayList<>();
        Cursor cursor = new Cursor(expression);
        while (!cursor.atEnd()) {
            int start = cursor.position();
            if (CharClass.WHITESPACE.contains(cursor.peek())) {
                cursor.next();
                continue;
            }
            Optional<Kind> operator = OPERATORS.match(cursor);
            if (operator.isPresent()) {
                tokens.add(Token.from(cursor, start, operator.get(), null));
                continue;
            }
            Scanners.identifier(cursor, NAME, NAME); // always a name here: not whitespace, not an operator
            tokens.add(Token.from(cursor, start, Kind.NAME, null));
        }
        return tokens;
    }

    private static final class Parser {
        final SourceText source;
        final List<Token<Kind>> tokens;
        final Set<String> active;
        int position;

        Parser(SourceText source, List<Token<Kind>> tokens, Set<String> active) {
            this.source = source;
            this.tokens = tokens;
            this.active = active;
        }

        boolean expression() {
            boolean value = term();
            Kind operator = null;
            while (position < tokens.size() && (tokens.get(position).is(Kind.AND) || tokens.get(position).is(Kind.OR))) {
                Token<Kind> next = tokens.get(position++);
                if (operator != null && operator != next.kind()) {
                    throw error("Mixed & and | without parentheses", next.span());
                }
                operator = next.kind();
                boolean right = term();
                value = operator == Kind.AND ? value && right : value || right;
            }
            return value;
        }

        boolean term() {
            if (position >= tokens.size()) {
                throw error("The expression ends early", Span.at(source.text().length()));
            }
            Token<Kind> token = tokens.get(position++);
            return switch (token.kind()) {
                case NOT -> !term();
                case LPAREN -> {
                    boolean inner = expression();
                    if (position >= tokens.size() || !tokens.get(position++).is(Kind.RPAREN)) {
                        throw error("Missing )", position <= tokens.size() && position > 0 ? tokens.get(position - 1).span() : token.span());
                    }
                    yield inner;
                }
                case AND, OR, RPAREN -> throw error("Unexpected " + token.text(), token.span());
                case NAME -> active.contains(token.text());
            };
        }

        IllegalArgumentException error(String message, Span span) {
            return new IllegalArgumentException(Problem.error("MALFORMED_PROFILE_EXPRESSION", message, span).render(source));
        }
    }
}
