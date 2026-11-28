package dev.crain.bjteprobe.query.syntax;

/**
 * One token of a little language. {@code K} is the language's own enum of token kinds: each language keeps its kinds,
 * lexer and parser, and shares only this shape.
 *
 * @param text  the token as written
 * @param value the decoded value: a string without its quotes and escapes, or a number; {@code null} otherwise
 */
public record Token<K extends Enum<K>>(K kind, String text, Object value, Span span) {
    /** The token from {@code start} to the cursor's position. */
    public static <K extends Enum<K>> Token<K> from(Cursor cursor, int start, K kind, Object value) {
        return new Token<>(kind, cursor.slice(start), value, cursor.spanFrom(start));
    }

    public boolean is(K expected) {
        return kind == expected;
    }

    /** Of kind {@code expected} and spelled {@code spelled}: a keyword, for a lexer that leaves keywords as names. */
    public boolean is(K expected, String spelled) {
        return kind == expected && text.equals(spelled);
    }
}
