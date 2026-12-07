package dev.crain.bjteprobe.testkit;

import java.util.Collection;
import java.util.function.BiConsumer;

/**
 * A deterministic indented text writer for golden output. Callers sort what they write; this class only indents.
 *
 * <pre>
 * TreeText out = new TreeText();
 * out.nest("platform", () -> out.line("spring-boot 2.7.18"));
 * </pre>
 */
public final class TreeText {
    private final StringBuilder out = new StringBuilder();
    private int depth;

    /** Writes {@code text} as one line at the current depth. */
    public TreeText line(String text) {
        out.append("  ".repeat(depth)).append(text).append('\n');
        return this;
    }

    /** Writes {@code format} formatted with {@code args} (in the root locale) as one line. */
    public TreeText line(String format, Object... args) {
        return line(String.format(java.util.Locale.ROOT, format, args));
    }

    /** Writes {@code header}, then whatever {@code body} writes, indented one level. */
    public TreeText nest(String header, Runnable body) {
        line(header);
        depth++;
        try {
            body.run();
        } finally {
            depth--;
        }
        return this;
    }

    /** Writes {@code header} and one nested block per item; writes {@code header (none)} when empty. */
    public <T> TreeText each(String header, Collection<T> items, BiConsumer<TreeText, T> writer) {
        if (items.isEmpty()) {
            return line(header + " (none)");
        }
        return nest(header, () -> items.forEach(item -> writer.accept(this, item)));
    }

    @Override
    public String toString() {
        return out.toString();
    }
}
