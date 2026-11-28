package dev.crain.bjteprobe.query.syntax;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalLong;
import org.junit.jupiter.api.Test;

class ScannersTest {
    /** The query language's strings: double-quoted, one line, backslash escapes. */
    private static final Quoting QUERY = Quoting.backslash('"', true, "\"\\ntr", "\"\\\n\t\r");
    /** SpEL's strings: single-quoted, a doubled quote is one quote, any number of lines, backslash not special. */
    private static final Quoting SPEL = Quoting.doubled('\'', false);
    /** SpEL also takes double-quoted strings, where "" is one double quote. */
    private static final Quoting SPEL_DOUBLE = Quoting.doubled('"', false);

    private record Scanned(Optional<String> value, int end, List<String> problems) {
    }

    private static Scanned quoted(String text, Quoting quoting) {
        Problems problems = new Problems();
        Cursor cursor = new Cursor(text);
        Optional<String> value = Scanners.quoted(cursor, quoting, problems);
        SourceText source = new SourceText("t", text);
        return new Scanned(value, cursor.position(), problems.list().stream().map(problem -> problem.render(source)).toList());
    }

    @Test
    void identifiersTakeAStartCharacterThenParts() {
        CharClass start = CharClass.LETTER.or(CharClass.anyOf("_$"));
        CharClass part = start.or(CharClass.ASCII_DIGIT);
        Cursor cursor = new Cursor("_x1$ rest");
        assertThat(Scanners.identifier(cursor, start, part)).isTrue();
        assertThat(cursor.slice(0)).isEqualTo("_x1$");

        Cursor digit = new Cursor("1x");
        assertThat(Scanners.identifier(digit, start, part)).isFalse();
        assertThat(digit.position()).isZero();
        assertThat(Scanners.identifier(new Cursor(""), start, part)).isFalse();
    }

    @Test
    void decimalsStopAtTheFirstNonDigitAndReportOverflow() {
        Problems problems = new Problems();
        Cursor cursor = new Cursor("123abc");
        assertThat(Scanners.decimal(cursor, problems)).isEqualTo(OptionalLong.of(123));
        assertThat(cursor.position()).isEqualTo(3);
        assertThat(Scanners.decimal(new Cursor("x"), problems)).isEmpty();
        assertThat(Scanners.decimal(new Cursor("9223372036854775807"), problems)).isEqualTo(OptionalLong.of(Long.MAX_VALUE));
        assertThat(problems.list()).isEmpty();

        Cursor tooLarge = new Cursor("9223372036854775808 ");
        assertThat(Scanners.decimal(tooLarge, problems)).isEqualTo(OptionalLong.of(0));
        assertThat(tooLarge.position()).isEqualTo(19);
        assertThat(problems.list()).singleElement().satisfies(problem -> {
            assertThat(problem.code()).isEqualTo("NUMBER_TOO_LARGE");
            assertThat(problem.span()).isEqualTo(new Span(0, 19));
        });
    }

    @Test
    void backslashEscapesDecodeOnOneLine() {
        assertThat(quoted("\"a\\\"b\\\\c\\nd\\te\\rf\" tail", QUERY))
                .isEqualTo(new Scanned(Optional.of("a\"b\\c\nd\te\rf"), 18, List.of()));
        assertThat(quoted("x", QUERY)).isEqualTo(new Scanned(Optional.empty(), 0, List.of()));
        assertThat(quoted("\"it''s\"", QUERY).value()).contains("it''s");
    }

    @Test
    void anUnknownBackslashEscapeIsReportedAndDropped() {
        Scanned scanned = quoted("\"tab\\q\"", QUERY);
        assertThat(scanned.value()).contains("tab");
        assertThat(scanned.problems()).containsExactly("""
                t:1:5: error BAD_ESCAPE: Unknown escape '\\q'; use \\", \\\\, \\n, \\t or \\r
                  "tab\\q"
                      ^^""");
    }

    @Test
    void aOneLineStringStopsAtTheLineBreak() {
        Scanned scanned = quoted("\"never closed\nnext", QUERY);
        assertThat(scanned.value()).contains("never closed");
        assertThat(scanned.end()).isEqualTo(13);
        assertThat(scanned.problems()).containsExactly("""
                t:1:1: error UNTERMINATED_STRING: This string has no closing quote
                  "never closed
                  ^^^^^^^^^^^^^""");
    }

    @Test
    void aBackslashAtTheEndIsABadEscapeAndTheStringIsUnterminated() {
        Scanned scanned = quoted("\"a\\", QUERY);
        assertThat(scanned.value()).contains("a");
        assertThat(scanned.problems()).extracting(problem -> problem.lines().findFirst().orElseThrow()).containsExactly(
                "t:1:1: error UNTERMINATED_STRING: This string has no closing quote",
                "t:1:3: error BAD_ESCAPE: Unknown escape '\\end of input'; use \\\", \\\\, \\n, \\t or \\r");
    }

    @Test
    void aDoubledQuoteIsOneQuote() {
        assertThat(quoted("'it''s' + x", SPEL)).isEqualTo(new Scanned(Optional.of("it's"), 7, List.of()));
        assertThat(quoted("''", SPEL).value()).contains("");
        assertThat(quoted("''''", SPEL).value()).contains("'");
        assertThat(quoted("'a'''", SPEL).value()).contains("a'");
        assertThat(quoted("\"say \"\"hi\"\"\"", SPEL_DOUBLE).value()).contains("say \"hi\"");
    }

    @Test
    void underTheDoubledRuleABackslashIsJustACharacterAndLinesMayBreak() {
        assertThat(quoted("'a\\nb'", SPEL)).isEqualTo(new Scanned(Optional.of("a\\nb"), 6, List.of()));
        assertThat(quoted("'line one\nline two'", SPEL)).isEqualTo(new Scanned(Optional.of("line one\nline two"), 19, List.of()));
    }

    @Test
    void anUnterminatedDoubledQuoteStringRunsToTheEnd() {
        Scanned scanned = quoted("'it''s", SPEL);
        assertThat(scanned.value()).contains("it's");
        assertThat(scanned.end()).isEqualTo(6);
        assertThat(scanned.problems()).singleElement().asString().startsWith("t:1:1: error UNTERMINATED_STRING");
        assertThat(quoted("'''", SPEL).value()).contains("'");
    }

    private enum Op { ASSIGN, EQ, NE, LT, LE, ARROW }

    @Test
    void punctuationMatchesTheLongestSpelling() {
        Punctuation<Op> table = Punctuation.of(Map.of("=", Op.ASSIGN, "==", Op.EQ, "!=", Op.NE, "<", Op.LT, "<=", Op.LE, "<=>", Op.ARROW));
        Cursor cursor = new Cursor("===<=><=!x");
        assertThat(table.match(cursor)).contains(Op.EQ);
        assertThat(table.match(cursor)).contains(Op.ASSIGN);
        assertThat(table.match(cursor)).contains(Op.ARROW);
        assertThat(table.match(cursor)).contains(Op.LE);
        assertThat(table.match(cursor)).isEmpty();
        assertThat(cursor.peek()).isEqualTo('!');
    }

    private enum Kind { NAME }

    @Test
    void aTokenKeepsItsTextValueAndSpan() {
        Cursor cursor = new Cursor("  where");
        cursor.next();
        cursor.next();
        int start = cursor.position();
        Scanners.identifier(cursor, CharClass.LETTER, CharClass.LETTER);
        Token<Kind> token = Token.from(cursor, start, Kind.NAME, null);
        assertThat(token).isEqualTo(new Token<>(Kind.NAME, "where", null, new Span(2, 7)));
        assertThat(token.is(Kind.NAME, "where")).isTrue();
        assertThat(token.is(Kind.NAME, "from")).isFalse();
    }

    @Test
    void charClassesNeverHoldTheEndOfInput() {
        assertThat(CharClass.anyOf("ab").negate().contains(Cursor.END)).isFalse();
        assertThat(CharClass.anyOf("ab").contains(Cursor.END)).isFalse();
        assertThat(CharClass.anyOf("ab").negate().contains('c')).isTrue();
    }
}
