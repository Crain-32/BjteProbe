package dev.crain.bjteprobe.spring.environment;

import dev.crain.bjteprobe.query.syntax.Problem;
import dev.crain.bjteprobe.query.syntax.Problems;
import dev.crain.bjteprobe.query.syntax.SourceText;
import dev.crain.bjteprobe.query.syntax.Span;
import dev.crain.bjteprobe.spring.environment.PlaceholderSyntax.Unclosed;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * Spring's property placeholders, parsed with the {@code query.syntax} toolkit: {@code ${key}} and
 * {@code ${key:default}}, nested in keys and defaults ({@code ${a:${b:c}}}). {@link Environment} resolves them.
 *
 * <ul>
 *   <li><code>${</code> opens a placeholder. Its closing brace is found by counting braces, a bare
 *       <code>{</code> included, as every supported Framework does: in {@code ${a:{b}}} the default is
 *       {@code {b}}.</li>
 *   <li>The first {@code :} outside nested placeholders ends the key; the default runs to the closing brace, and
 *       its own colons are text.</li>
 *   <li>A <code>${</code> with no closing brace is reported as {@code UNCLOSED_PLACEHOLDER}, a warning at the
 *       <code>${</code> (the text may not be meant as a placeholder at all), and is text. How much of the text
 *       that makes depends on the Framework version ({@link PlaceholderSyntax.Unclosed}).</li>
 *   <li>With an escape character (Framework 6.2 and later), {@code \${...}} is the text {@code ${...}}, whose
 *       contents are still read for placeholders, and {@code \:} in a key is a colon. A {@code \} before an
 *       unclosed <code>${</code> stays, as Spring leaves it.</li>
 *   <li>Everything else, a lone <code>}</code> or {@code :} included, is text.</li>
 * </ul>
 *
 * <p>Spring resolves these before it evaluates a SpEL template ({@code #{...}}), and the template is read from the
 * resolved text, so the SpEL engine ({@code spring.spel}) is a separate layer run on what this one produces.
 */
public final class Placeholders {
    /** Deeper nesting than this is reported and kept as text, so that hostile text can't exhaust the stack. */
    static final int MAX_NESTING = 64;

    private Placeholders() {
    }

    /** A run of text and placeholders: a whole value, or a placeholder's key or default. */
    public record Template(List<Part> parts, Span span) {
        public Template {
            parts = List.copyOf(parts);
        }
    }

    /** A piece of a {@link Template}: text or a placeholder. */
    public sealed interface Part permits Text, Placeholder {
        Span span();
    }

    /** Text, with escapes removed: {@code text} can be shorter than its span. */
    public record Text(String text, Span span) implements Part {
    }

    /** {@code ${key}} or {@code ${key:fallback}}; {@code span} runs from <code>${</code> to the closing brace. */
    public record Placeholder(Template key, Optional<Template> fallback, Span span) implements Part {
    }

    /** A text's placeholders, and what is wrong with them. */
    public record Parsed(SourceText source, Template template, List<Problem> problems) {
        public Parsed {
            problems = List.copyOf(problems);
        }

        /** A template's text as written. */
        public String text(Template part) {
            return source.slice(part.span());
        }
    }

    /** {@code text}'s placeholders under the newest rules; {@code name} says where the text came from, for problems. */
    public static Parsed parse(String name, String text) {
        return parse(name, text, PlaceholderSyntax.LATEST);
    }

    public static Parsed parse(String name, String text, PlaceholderSyntax syntax) {
        SourceText source = new SourceText(name, text);
        Problems problems = new Problems();
        Template template = new Parser(text, syntax, problems).value();
        return new Parsed(source, template, problems.list());
    }

    /**
     * Reads by index rather than with a cursor, as Spring does: whether a <code>${</code> is a placeholder depends on
     * finding its closing brace further on, and an escaped one is read again as text.
     */
    private static final class Parser {
        private static final String OPEN = "${";

        private final String text;
        private final PlaceholderSyntax syntax;
        private final Problems problems;

        Parser(String text, PlaceholderSyntax syntax, Problems problems) {
            this.text = text;
            this.syntax = syntax;
            this.problems = problems;
        }

        Template value() {
            return new Template(parts(0, text.length(), text.length(), 0, false), new Span(0, text.length()));
        }

        /**
         * The text and placeholders of {@code text[from, to)}, a key, a default or the whole text, whose enclosing
         * placeholder ends at {@code limit}. Only at the top level can a <code>${</code> be unclosed: inside a
         * placeholder the braces balance. An escaped <code>${</code> is closed or not within the whole enclosing
         * placeholder, as Spring escapes before it splits the key from the default. In a key, {@code unescapeColons}
         * turns {@code \:} into {@code :}.
         */
        private List<Part> parts(int from, int to, int limit, int depth, boolean unescapeColons) {
            List<Part> parts = new ArrayList<>();
            StringBuilder pending = new StringBuilder();
            int pendingStart = from;
            int i = from;
            while (i < to) {
                if (!startsAt(OPEN, i, to)) {
                    char c = text.charAt(i);
                    if (c == ':' && unescapeColons && escaped(i, from)) {
                        pending.setLength(pending.length() - 1);
                    }
                    pending.append(c);
                    i++;
                    continue;
                }
                int close = close(i);
                if (close < 0 || close >= limit) {
                    if (syntax.unclosed() == Unclosed.REST_AS_TEXT) {
                        problems.warning("UNCLOSED_PLACEHOLDER", "'${' has no closing '}', so the rest of the text is kept as written",
                                new Span(i, i + OPEN.length()));
                        pending.append(text, i, to);
                        i = to;
                    } else {
                        problems.warning("UNCLOSED_PLACEHOLDER", "'${' has no closing '}', so it is kept as written", new Span(i, i + OPEN.length()));
                        pending.append(OPEN);
                        i += OPEN.length();
                    }
                    continue;
                }
                if (escaped(i, from)) {
                    pending.setLength(pending.length() - 1);
                    pending.append(OPEN);
                    i += OPEN.length();
                    continue;
                }
                if (!pending.isEmpty()) {
                    parts.add(new Text(pending.toString(), new Span(pendingStart, i)));
                    pending.setLength(0);
                }
                parts.add(placeholder(i, close, depth + 1));
                i = close + 1;
                pendingStart = i;
            }
            if (!pending.isEmpty()) {
                parts.add(new Text(pending.toString(), new Span(pendingStart, to)));
            }
            return parts;
        }

        /** The placeholder from the <code>${</code> at {@code open} to the brace at {@code close}. */
        private Placeholder placeholder(int open, int close, int depth) {
            int start = open + OPEN.length();
            Span span = new Span(open, close + 1);
            if (depth > MAX_NESTING) {
                problems.warning("PLACEHOLDER_TOO_DEEP", "Placeholders nest more than " + MAX_NESTING + " deep here; this one is read as a plain key",
                        span);
                Template key = new Template(List.of(new Text(text.substring(start, close), new Span(start, close))), new Span(start, close));
                return new Placeholder(key, Optional.empty(), span);
            }
            int separator = separator(start, close);
            int keyEnd = separator < 0 ? close : separator;
            Template key = new Template(parts(start, keyEnd, close, depth, true), new Span(start, keyEnd));
            Optional<Template> fallback = separator < 0
                    ? Optional.empty()
                    : Optional.of(new Template(parts(separator + 1, close, close, depth, false), new Span(separator + 1, close)));
            return new Placeholder(key, fallback, span);
        }

        /**
         * The first {@code :} of {@code text[from, to)} outside nested placeholders and not escaped, or -1. An
         * escaped {@code \${...}} is text, so a colon inside it counts.
         */
        private int separator(int from, int to) {
            int i = from;
            while (i < to) {
                if (startsAt(OPEN, i, to)) {
                    int close = close(i);
                    i = close >= 0 && close < to && !escaped(i, from) ? close + 1 : i + OPEN.length();
                    continue;
                }
                if (text.charAt(i) == ':' && !escaped(i, from)) {
                    return i;
                }
                i++;
            }
            return -1;
        }

        /**
         * The brace closing the <code>${</code> at {@code open}, counting bare <code>{</code> as Spring does, or -1.
         */
        private int close(int open) {
            int depth = 0;
            for (int i = open + OPEN.length(); i < text.length(); i++) {
                char c = text.charAt(i);
                if (c == '}') {
                    if (depth == 0) {
                        return i;
                    }
                    depth--;
                } else if (c == '{') {
                    depth++;
                }
            }
            return -1;
        }

        /** Whether the escape character comes just before {@code i}, within the text being read from {@code from}. */
        private boolean escaped(int i, int from) {
            return i > from && syntax.escapes(text.charAt(i - 1));
        }

        private boolean startsAt(String expected, int i, int to) {
            return i + expected.length() <= to && text.startsWith(expected, i);
        }
    }
}
