package dev.crain.bjteprobe.query.syntax;

import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * A language's punctuation, as a table from spellings to token kinds, matched longest first: with {@code =} and
 * {@code ==} in the table, {@code ==} reads as one token and {@code ===} as {@code ==} then {@code =}.
 */
public final class Punctuation<K extends Enum<K>> {
    private final List<Map.Entry<String, K>> longestFirst;

    private Punctuation(Map<String, K> table) {
        if (table.containsKey("")) {
            throw new IllegalArgumentException("Punctuation can't be spelled with no characters");
        }
        this.longestFirst = table.entrySet().stream()
                .sorted(Comparator.comparingInt((Map.Entry<String, K> entry) -> entry.getKey().length()).reversed()
                        .thenComparing(Map.Entry::getKey))
                .map(entry -> Map.entry(entry.getKey(), entry.getValue()))
                .toList();
    }

    public static <K extends Enum<K>> Punctuation<K> of(Map<String, K> table) {
        return new Punctuation<>(table);
    }

    /** Consumes the longest spelling in the table that comes next and returns its kind. */
    public Optional<K> match(Cursor cursor) {
        for (Map.Entry<String, K> entry : longestFirst) {
            if (cursor.match(entry.getKey())) {
                return Optional.of(entry.getValue());
            }
        }
        return Optional.empty();
    }
}
