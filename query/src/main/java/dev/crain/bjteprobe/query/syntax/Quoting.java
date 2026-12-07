package dev.crain.bjteprobe.query.syntax;

/**
 * How a language writes string literals: the quote that opens and closes one, how a string spells a character it
 * can't hold as written, and whether it may run over several lines. {@link Scanners#quoted} reads one.
 *
 * <ul>
 *   <li>The query language: {@code "..."} on one line, with the escapes {@code \" \\ \n \t \r}.</li>
 *   <li>An expression language a domain reads: {@code '...'} (or {@code "..."}), where the quote written twice is
 *       one quote, over any number of lines.</li>
 * </ul>
 */
public record Quoting(char quote, Escapes escapes, boolean oneLine) {
    /** A backslash rule ({@code \n}), or a doubled quote ({@code ''}). */
    public sealed interface Escapes permits Backslash, DoubledQuote {
    }

    /**
     * A backslash followed by a character of {@code written} stands for the character at the same index of
     * {@code meant}. A backslash followed by anything else is {@code BAD_ESCAPE}, and both characters are dropped.
     */
    public record Backslash(String written, String meant) implements Escapes {
        public Backslash {
            if (written.length() != meant.length() || written.isEmpty()) {
                throw new IllegalArgumentException("Each escape needs one meaning: " + written + " / " + meant);
            }
        }

        /** What {@code \c} stands for, or -1 when it isn't an escape. */
        int meaning(char c) {
            int index = c == Cursor.END ? -1 : written.indexOf(c);
            return index < 0 ? -1 : meant.charAt(index);
        }

        /** The escapes a message can offer: {@code \", \\, \n, \t or \r}. */
        String choices() {
            StringBuilder out = new StringBuilder();
            for (int i = 0; i < written.length(); i++) {
                if (i > 0) {
                    out.append(i == written.length() - 1 ? " or " : ", ");
                }
                out.append('\\').append(written.charAt(i));
            }
            return out.toString();
        }
    }

    /** The quote written twice stands for one quote, as in SQL. Nothing else is special. */
    public record DoubledQuote() implements Escapes {
    }

    /** Backslash escapes: {@code \} and {@code written.charAt(i)} mean {@code meant.charAt(i)}. */
    public static Quoting backslash(char quote, boolean oneLine, String written, String meant) {
        return new Quoting(quote, new Backslash(written, meant), oneLine);
    }

    /** The quote, doubled, is one quote. */
    public static Quoting doubled(char quote, boolean oneLine) {
        return new Quoting(quote, new DoubledQuote(), oneLine);
    }
}
