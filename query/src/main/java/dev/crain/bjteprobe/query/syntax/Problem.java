package dev.crain.bjteprobe.query.syntax;

import dev.crain.bjteprobe.core.Diagnostic.Severity;

/**
 * Something wrong with a piece of text in one of the little languages this package serves: a syntax error, a type
 * error, a name that resolves to two things. {@code code} is stable ({@code EXPECTED_EXPRESSION}); {@code message}
 * is for people.
 */
public record Problem(Severity severity, String code, String message, Span span) {
    public static Problem error(String code, String message, Span span) {
        return new Problem(Severity.ERROR, code, message, span);
    }

    public static Problem warning(String code, String message, Span span) {
        return new Problem(Severity.WARNING, code, message, span);
    }

    public boolean isError() {
        return severity == Severity.ERROR;
    }

    /**
     * {@code name:line:column: severity CODE: message}, then the line and a caret under the span. Without a span,
     * only the first line, with no position.
     */
    public String render(SourceText source) {
        String head = severity.name().toLowerCase(java.util.Locale.ROOT) + " " + code + ": " + message;
        if (span.isNone()) {
            return source.name() + ": " + head;
        }
        int line = source.line(span.start());
        int column = source.column(span.start());
        String text = source.lineText(line);
        int width = Math.max(1, Math.min(span.end(), source.text().length()) - span.start());
        width = Math.min(width, Math.max(1, text.length() - column + 1));
        return source.name() + ":" + line + ":" + column + ": " + head + "\n"
                + "  " + text + "\n"
                + "  " + " ".repeat(column - 1) + "^".repeat(width);
    }
}
