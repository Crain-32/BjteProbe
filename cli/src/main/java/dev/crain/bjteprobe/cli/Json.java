package dev.crain.bjteprobe.cli;

import java.util.List;
import java.util.Map;

/**
 * A hand-written JSON writer: strings, numbers, booleans, null, arrays and objects, on one line. Strings are escaped in
 * full: quote, backslash, every control character ({@code \n}, {@code \t}, ... and U+0000 to U+001F,
 * U+007F), the line and paragraph separators U+2028 and U+2029, and a lone surrogate as a
 * backslash-u escape. A surrogate pair (a character outside the BMP) is written as itself, which UTF-8 encodes as
 * four bytes.
 *
 * <p>Values are {@code null}, {@link String}, {@link Boolean}, {@link Long} or {@link Integer}, {@link List} (an array)
 * and {@link Map} with string keys (an object, in the map's order).
 */
public final class Json {
    private Json() {
    }

    /** {@code value} as JSON. */
    public static String write(Object value) {
        StringBuilder out = new StringBuilder();
        write(value, out);
        return out.toString();
    }

    /** Appends {@code value} as JSON to {@code out}; a value of another type is an {@link IllegalArgumentException}. */
    public static void write(Object value, StringBuilder out) {
        switch (value) {
            case null -> out.append("null");
            case String text -> string(text, out);
            case Boolean bool -> out.append(bool.booleanValue());
            case Long number -> out.append(number.longValue());
            case Integer number -> out.append(number.intValue());
            case List<?> list -> {
                out.append('[');
                for (int i = 0; i < list.size(); i++) {
                    if (i > 0) {
                        out.append(',');
                    }
                    write(list.get(i), out);
                }
                out.append(']');
            }
            case Map<?, ?> map -> {
                out.append('{');
                boolean first = true;
                for (Map.Entry<?, ?> entry : map.entrySet()) {
                    if (!first) {
                        out.append(',');
                    }
                    first = false;
                    if (!(entry.getKey() instanceof String key)) {
                        throw new IllegalArgumentException("A JSON object's keys are strings, not " + entry.getKey());
                    }
                    string(key, out);
                    out.append(':');
                    write(entry.getValue(), out);
                }
                out.append('}');
            }
            default -> throw new IllegalArgumentException("No JSON form for " + value.getClass().getName());
        }
    }

    /** Appends {@code text} as a JSON string, quoted and escaped, to {@code out}. */
    public static void string(String text, StringBuilder out) {
        out.append('"');
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            switch (c) {
                case '"' -> out.append("\\\"");
                case '\\' -> out.append("\\\\");
                case '\n' -> out.append("\\n");
                case '\r' -> out.append("\\r");
                case '\t' -> out.append("\\t");
                case '\b' -> out.append("\\b");
                case '\f' -> out.append("\\f");
                default -> {
                    if (c < 0x20 || c == 0x7f || c == '\u2028' || c == '\u2029') {
                        unicode(c, out);
                    } else if (Character.isHighSurrogate(c) && i + 1 < text.length() && Character.isLowSurrogate(text.charAt(i + 1))) {
                        out.append(c).append(text.charAt(++i));
                    } else if (Character.isSurrogate(c)) {
                        unicode(c, out);
                    } else {
                        out.append(c);
                    }
                }
            }
        }
        out.append('"');
    }

    private static void unicode(char c, StringBuilder out) {
        out.append("\\u");
        String hex = Integer.toHexString(c);
        out.append("0".repeat(4 - hex.length())).append(hex);
    }
}
