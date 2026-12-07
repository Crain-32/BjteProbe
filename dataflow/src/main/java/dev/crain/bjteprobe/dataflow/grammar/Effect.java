package dev.crain.bjteprobe.dataflow.grammar;

import dev.crain.bjteprobe.dataflow.Val;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.stream.Collectors;

/**
 * What a recognised call configures. Each grammar declares its effects as a sealed interface of records, so consumers
 * switch over them exhaustively. What differs between versions (an API, which overload was called) is a field of the
 * record, not something a normalisation erases.
 */
public interface Effect {
    /** The effect's kind: the record's simple name, such as {@code Match} or {@code Access}. */
    default String kind() {
        return getClass().getSimpleName();
    }

    /** {@code Kind(field, ...)}, for goldens and a domain's relations. */
    String render();

    /**
     * {@code kind(part, ...)}: a value as dataflow renders it, an effect as it renders itself, a list in brackets, an
     * enum by name, anything else as text. An empty Optional or list is left out, and a kind with no parts is written
     * alone.
     */
    static String format(String kind, Object... parts) {
        List<String> shown = new ArrayList<>();
        for (Object part : parts) {
            switch (part) {
                case Optional<?> optional -> optional.ifPresent(value -> shown.add(text(value)));
                case Collection<?> values when values.isEmpty() -> {
                }
                default -> shown.add(text(part));
            }
        }
        return shown.isEmpty() ? kind : kind + shown.stream().collect(Collectors.joining(", ", "(", ")"));
    }

    private static String text(Object part) {
        return switch (part) {
            case Val value -> value.render();
            case Effect effect -> effect.render();
            case Enum<?> constant -> constant.name();
            case Collection<?> values -> values.stream().map(Effect::text).collect(Collectors.joining(", ", "[", "]"));
            default -> String.valueOf(part);
        };
    }
}
