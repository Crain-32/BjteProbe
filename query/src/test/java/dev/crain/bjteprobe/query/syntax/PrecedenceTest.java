package dev.crain.bjteprobe.query.syntax;

import static org.assertj.core.api.Assertions.assertThat;

import dev.crain.bjteprobe.query.syntax.Precedence.Associativity;
import dev.crain.bjteprobe.query.syntax.Precedence.Infix;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class PrecedenceTest {
    /** A tiny language: single-letter operands, and one-character operators of every associativity. */
    private static final Map<Character, Infix<Character>> OPERATORS = Map.of(
            '&', new Infix<>('&', 2, Associativity.LEFT),
            '<', new Infix<>('<', 3, Associativity.NONE),
            '+', new Infix<>('+', 4, Associativity.LEFT),
            '-', new Infix<>('-', 4, Associativity.LEFT),
            '*', new Infix<>('*', 5, Associativity.LEFT),
            '^', new Infix<>('^', 6, Associativity.RIGHT));

    /** Parses {@code text} and writes it back with every binary node in parentheses, then what was left unread. */
    private static String parse(String text) {
        Cursor cursor = new Cursor(text);
        String tree = Precedence.parse(new Precedence.Grammar<Character, String>() {
            @Override
            public Optional<Infix<Character>> peekInfix() {
                return Optional.ofNullable(OPERATORS.get(cursor.peek()));
            }

            @Override
            public Span consumeInfix() {
                int start = cursor.position();
                cursor.next();
                return cursor.spanFrom(start);
            }

            @Override
            public String operand() {
                return String.valueOf(cursor.next());
            }

            @Override
            public String binary(Character operator, Span at, String left, String right) {
                return "(" + left + operator + right + ")";
            }
        });
        return cursor.atEnd() ? tree : tree + " | " + text.substring(cursor.position());
    }

    @Test
    void tighterOperatorsBindFirst() {
        assertThat(parse("a+b*c-d")).isEqualTo("((a+(b*c))-d)");
        assertThat(parse("a*b+c*d")).isEqualTo("((a*b)+(c*d))");
        assertThat(parse("a&b<c+d")).isEqualTo("(a&(b<(c+d)))");
    }

    @Test
    void associativityDecidesBetweenEqualPowers() {
        assertThat(parse("a-b-c")).isEqualTo("((a-b)-c)");
        assertThat(parse("a^b^c")).isEqualTo("(a^(b^c))");
        assertThat(parse("a^b*c")).isEqualTo("((a^b)*c)");
    }

    /** A non-associative operator takes one operator of its power; the rest is left for the caller to report. */
    @Test
    void aNonAssociativeOperatorStopsAtTheSecond() {
        assertThat(parse("a<b<c")).isEqualTo("(a<b) | <c");
        assertThat(parse("a<b&c<d")).isEqualTo("((a<b)&(c<d))");
        assertThat(parse("a<b&c<d<e")).isEqualTo("((a<b)&(c<d)) | <e");
        assertThat(parse("a<b+c<d")).isEqualTo("(a<(b+c)) | <d");
    }
}
