package dev.crain.bjteprobe.spring.spel;

import dev.crain.bjteprobe.query.syntax.Span;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.lang.reflect.RecordComponent;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Optional;

/** Test helpers: an indented dump of a SpEL tree, with or without spans, and the corpus files under {@code spel/}. */
final class SpelTrees {
    private SpelTrees() {
    }

    /** One node per line: its kind, simple fields and span, then its children labelled by component. */
    static String dump(SpelNode node, boolean spans) {
        StringBuilder out = new StringBuilder();
        dump(node, "", 0, spans, out);
        return out.toString();
    }

    private static void dump(Object value, String label, int depth, boolean spans, StringBuilder out) {
        String indent = "  ".repeat(depth) + (label.isEmpty() ? "" : label + ": ");
        if (value instanceof Record record) {
            StringBuilder line = new StringBuilder(indent).append(record.getClass().getSimpleName());
            RecordComponent[] components = record.getClass().getRecordComponents();
            Span span = null;
            for (RecordComponent component : components) {
                Object child = read(component, record);
                if (child instanceof Span s) {
                    span = s;
                } else if (isSimple(child)) {
                    line.append(' ').append(component.getName()).append('=').append(simple(child));
                }
            }
            if (spans && span != null) {
                line.append(" @").append(span.start()).append("..").append(span.end());
            }
            out.append(line).append('\n');
            for (RecordComponent component : components) {
                Object child = read(component, record);
                if (!(child instanceof Span) && !isSimple(child)) {
                    dump(child, component.getName(), depth + 1, spans, out);
                }
            }
        } else if (value instanceof List<?> list) {
            for (int i = 0; i < list.size(); i++) {
                dump(list.get(i), label + "[" + i + "]", depth, spans, out);
            }
        } else if (value instanceof Optional<?> optional) {
            if (optional.isEmpty()) {
                out.append(indent).append("(none)\n");
            }
            optional.ifPresent(inner -> dump(inner, label, depth, spans, out));
        }
    }

    private static boolean isSimple(Object value) {
        return value == null || value instanceof String || value instanceof Number || value instanceof Boolean || value instanceof Enum<?>;
    }

    private static String simple(Object value) {
        if (value instanceof String string) {
            return '"' + string.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n") + '"';
        }
        if (value instanceof Number number) {
            return number + ":" + number.getClass().getSimpleName();
        }
        return String.valueOf(value);
    }

    private static Object read(RecordComponent component, Record record) {
        try {
            return component.getAccessor().invoke(record);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    /** The lines of {@code spel/name}, without blank lines and {@code //} comments. */
    static List<String> corpus(String name) {
        try (InputStream in = SpelTrees.class.getResourceAsStream("/spel/" + name)) {
            if (in == null) {
                throw new IllegalArgumentException("No corpus " + name);
            }
            return new String(in.readAllBytes(), StandardCharsets.UTF_8).lines()
                    .filter(line -> !line.isBlank() && !line.startsWith("//"))
                    .toList();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
