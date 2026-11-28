package dev.crain.bjteprobe.query.syntax;

/**
 * Reads text one character at a time, for hand-written lexers. Past the end, {@link #peek()} returns
 * {@link #END}, which no lexer treats as part of a token.
 */
public final class Cursor {
    public static final char END = '\0';

    private final String text;
    private int position;

    public Cursor(String text) {
        this.text = text;
    }

    public boolean atEnd() {
        return position >= text.length();
    }

    public int position() {
        return position;
    }

    public char peek() {
        return peek(0);
    }

    public char peek(int ahead) {
        int at = position + ahead;
        return at < text.length() ? text.charAt(at) : END;
    }

    public char next() {
        return atEnd() ? END : text.charAt(position++);
    }

    /** Consumes {@code expected} if it is next. */
    public boolean match(char expected) {
        if (!atEnd() && text.charAt(position) == expected) {
            position++;
            return true;
        }
        return false;
    }

    /** Whether {@code expected} comes next. */
    public boolean lookingAt(String expected) {
        return text.startsWith(expected, position);
    }

    /** Consumes {@code expected} if it comes next. */
    public boolean match(String expected) {
        if (lookingAt(expected)) {
            position += expected.length();
            return true;
        }
        return false;
    }

    public String slice(int start) {
        return text.substring(start, position);
    }

    public Span spanFrom(int start) {
        return new Span(start, position);
    }
}
