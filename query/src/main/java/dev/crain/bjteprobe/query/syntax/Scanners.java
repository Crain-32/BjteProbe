package dev.crain.bjteprobe.query.syntax;

import java.util.Optional;
import java.util.OptionalLong;

/**
 * Scanners for the tokens the little languages this package serves share: names, decimal integers and quoted strings.
 * Each one starts at the cursor and consumes what it reads; when nothing of its kind starts there it returns empty (or
 * false) and consumes nothing. What is wrong with a token is added to {@code problems} and lexing carries on, with the
 * same codes in every language: {@code UNTERMINATED_STRING}, {@code BAD_ESCAPE} and {@code NUMBER_TOO_LARGE}.
 */
public final class Scanners {
    private Scanners() {
    }

    /** A name: one character of {@code start}, then any number of {@code part}. */
    public static boolean identifier(Cursor cursor, CharClass start, CharClass part) {
        if (cursor.atEnd() || !start.contains(cursor.peek())) {
            return false;
        }
        cursor.next();
        while (!cursor.atEnd() && part.contains(cursor.peek())) {
            cursor.next();
        }
        return true;
    }

    /**
     * A decimal integer: every ASCII digit that follows. Past {@link Long#MAX_VALUE} it reports
     * {@code NUMBER_TOO_LARGE} over the digits, and its value is 0.
     */
    public static OptionalLong decimal(Cursor cursor, Problems problems) {
        int start = cursor.position();
        while (!cursor.atEnd() && CharClass.ASCII_DIGIT.contains(cursor.peek())) {
            cursor.next();
        }
        if (cursor.position() == start) {
            return OptionalLong.empty();
        }
        String digits = cursor.slice(start);
        long value = 0;
        for (int i = 0; i < digits.length(); i++) {
            int digit = digits.charAt(i) - '0';
            if (value > (Long.MAX_VALUE - digit) / 10) {
                problems.error("NUMBER_TOO_LARGE", "The number " + digits + " is too large", cursor.spanFrom(start));
                return OptionalLong.of(0);
            }
            value = value * 10 + digit;
        }
        return OptionalLong.of(value);
    }

    /**
     * A string between two of {@code quoting}'s quotes, returned with its escapes decoded.
     *
     * <ul>
     *   <li>No closing quote before the end of the text (or of the line, for a one-line string):
     *       {@code UNTERMINATED_STRING}, from the opening quote to where the string stops. The value is what was
     *       read.</li>
     *   <li>A backslash before a character that isn't an escape: {@code BAD_ESCAPE} over the two characters, which
     *       the value leaves out. The character after the backslash is consumed whatever it is, a line break
     *       included.</li>
     * </ul>
     */
    public static Optional<String> quoted(Cursor cursor, Quoting quoting, Problems problems) {
        if (cursor.atEnd() || cursor.peek() != quoting.quote()) {
            return Optional.empty();
        }
        int start = cursor.position();
        cursor.next();
        StringBuilder value = new StringBuilder();
        while (true) {
            if (cursor.atEnd() || (quoting.oneLine() && cursor.peek() == '\n')) {
                problems.error("UNTERMINATED_STRING", "This string has no closing quote", cursor.spanFrom(start));
                return Optional.of(value.toString());
            }
            char c = cursor.next();
            if (c == quoting.quote()) {
                if (quoting.escapes() instanceof Quoting.DoubledQuote && cursor.match(quoting.quote())) {
                    value.append(c);
                    continue;
                }
                return Optional.of(value.toString());
            }
            if (c == '\\' && quoting.escapes() instanceof Quoting.Backslash backslash) {
                int escape = cursor.position() - 1;
                char escaped = cursor.next();
                int meaning = backslash.meaning(escaped);
                if (meaning < 0) {
                    problems.error("BAD_ESCAPE", "Unknown escape '\\" + printable(escaped) + "'; use " + backslash.choices(),
                            new Span(escape, cursor.position()));
                } else {
                    value.append((char) meaning);
                }
                continue;
            }
            value.append(c);
        }
    }

    /** A character as a message shows it: control characters as {@code \u000a}, {@link Cursor#END} as "end of input". */
    public static String printable(char c) {
        return c == Cursor.END ? "end of input" : Character.isISOControl(c) ? String.format("\\u%04x", (int) c) : String.valueOf(c);
    }
}
