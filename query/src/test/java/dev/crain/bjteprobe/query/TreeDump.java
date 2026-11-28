package dev.crain.bjteprobe.query;

import java.lang.reflect.RecordComponent;
import java.util.List;
import java.util.Optional;

/**
 * An indented dump of any tree of records, for golden files: a record's simple values go on its line, its records,
 * lists and optionals nest below it, labelled with the component name.
 */
final class TreeDump {
    private TreeDump() {
    }

    static String dump(Object root) {
        StringBuilder out = new StringBuilder();
        dump(root, "", 0, out);
        return out.toString();
    }

    private static void dump(Object value, String label, int depth, StringBuilder out) {
        String indent = "  ".repeat(depth) + (label.isEmpty() ? "" : label + ": ");
        if (value instanceof Record record) {
            StringBuilder line = new StringBuilder(indent).append(record.getClass().getSimpleName());
            RecordComponent[] components = record.getClass().getRecordComponents();
            for (RecordComponent component : components) {
                Object child = read(component, record);
                if (isSimple(child)) {
                    line.append(' ').append(component.getName()).append('=').append(simple(child));
                }
            }
            out.append(line).append('\n');
            for (RecordComponent component : components) {
                Object child = read(component, record);
                if (!isSimple(child)) {
                    dump(child, component.getName(), depth + 1, out);
                }
            }
        } else if (value instanceof List<?> list) {
            if (list.isEmpty()) {
                return;
            }
            for (int i = 0; i < list.size(); i++) {
                dump(list.get(i), label + "[" + i + "]", depth, out);
            }
        } else if (value instanceof Optional<?> optional) {
            optional.ifPresent(inner -> dump(inner, label, depth, out));
        } else {
            out.append(indent).append(simple(value)).append('\n');
        }
    }

    private static Object read(RecordComponent component, Record record) {
        try {
            return component.getAccessor().invoke(record);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Shown on its parent's line: scalars, lists of strings, and an optional holding one of those. */
    private static boolean isSimple(Object value) {
        return value == null || value instanceof String || value instanceof Number || value instanceof Boolean || value instanceof Enum<?>
                || (value instanceof List<?> list && list.stream().allMatch(item -> item instanceof String))
                || (value instanceof Optional<?> optional && optional.isPresent() && isSimple(optional.get()));
    }

    private static String simple(Object value) {
        if (value instanceof Optional<?> optional) {
            return simple(optional.get());
        }
        return value instanceof String string ? '"' + string.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n").replace("\t", "\\t") + '"'
                : String.valueOf(value);
    }
}
