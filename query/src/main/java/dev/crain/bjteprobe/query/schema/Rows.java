package dev.crain.bjteprobe.query.schema;

import dev.crain.bjteprobe.core.Completeness;
import dev.crain.bjteprobe.core.Diagnostic;
import dev.crain.bjteprobe.core.Fact;
import dev.crain.bjteprobe.core.Location;
import dev.crain.bjteprobe.core.Tri;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * What a relation holds for one scan and version context: its rows, whether rows may be missing, what went wrong,
 * and which strategies produced it. A missing row means "no such thing" only when {@code completeness} is
 * {@code COMPLETE}. For a {@link RelationDef#partitioned partitioned} relation, {@code partitions} says which
 * partitions may be missing rows, and {@code completeness} is the whole relation's: partial when any is.
 */
public record Rows<T>(List<Fact<T>> facts, Completeness completeness, List<Diagnostic> diagnostics, List<Ran> strategies,
        Optional<Partitions> partitions) {
    /** A strategy that ran: {@code applicability} is TRUE, or UNKNOWN when its facts assume what it needs. */
    public record Ran(String strategy, Tri applicability) {
        public String render() {
            return strategy + (applicability == Tri.TRUE ? "" : " (" + applicability + ")");
        }
    }

    /**
     * Completeness per partition: {@code rest} is what holds for every partition (a strategy that failed makes all of
     * them partial), and {@code incomplete} the key values of partitions a strategy marked partial besides. {@code complete}
     * says, for a partition marked partial in only some rows ({@link RelationDef#scopedBy}), the values of the scope
     * attribute whose rows are all there; a partition it has no entry for may be missing any row. {@code about} says,
     * for a diagnostic given only about some partitions ({@link Extraction#diagnose(RelationDef, Object, Diagnostic)}),
     * their keys; a diagnostic it has no entry for is about the relation as a whole.
     */
    public record Partitions(Completeness rest, Set<Object> incomplete, Map<Object, Set<Object>> complete, Map<Diagnostic, Set<Object>> about) {
        public Partitions {
            incomplete = Set.copyOf(incomplete);
            complete = Map.copyOf(complete);
            Map<Diagnostic, Set<Object>> copy = new LinkedHashMap<>();
            about.forEach((diagnostic, keys) -> copy.put(diagnostic, Set.copyOf(keys)));
            about = Collections.unmodifiableMap(copy);
        }

        public Partitions(Completeness rest, Set<Object> incomplete, Map<Object, Set<Object>> complete) {
            this(rest, incomplete, complete, Map.of());
        }

        public Partitions(Completeness rest, Set<Object> incomplete) {
            this(rest, incomplete, Map.of(), Map.of());
        }

        /** The partitions {@code diagnostic} is about, or empty where it is about the relation as a whole. */
        public Optional<Set<Object>> about(Diagnostic diagnostic) {
            return Optional.ofNullable(about.get(diagnostic));
        }

        /**
         * The same, for {@code shown}, the diagnostics {@link #distinctSorted} kept of {@code given}: one that stands for
         * several (one location, one message) is about a partition only if each of them is, and about all of theirs.
         */
        Partitions keeping(List<Diagnostic> given, List<Diagnostic> shown) {
            if (about.isEmpty()) {
                return this;
            }
            Map<Key, Set<Object>> keys = new HashMap<>();
            Set<Key> anywhere = new HashSet<>();
            for (Diagnostic diagnostic : given) {
                Key key = new Key(diagnostic.at(), diagnostic.message());
                Set<Object> partitions = about.get(diagnostic);
                if (partitions == null) {
                    anywhere.add(key);
                } else {
                    keys.computeIfAbsent(key, ignored -> new HashSet<>()).addAll(partitions);
                }
            }
            Map<Diagnostic, Set<Object>> kept = new LinkedHashMap<>();
            for (Diagnostic diagnostic : shown) {
                Key key = new Key(diagnostic.at(), diagnostic.message());
                if (!anywhere.contains(key) && keys.containsKey(key)) {
                    kept.put(diagnostic, keys.get(key));
                }
            }
            return new Partitions(rest, incomplete, complete, kept);
        }

        /** The values of the scope attribute whose rows partition {@code key} has all of; empty where it may miss any. */
        public Set<Object> completeIn(Object key) {
            return complete.getOrDefault(key, Set.of());
        }
    }

    public Rows {
        facts = List.copyOf(facts);
        List<Diagnostic> given = diagnostics;
        diagnostics = distinctSorted(diagnostics);
        List<Diagnostic> shown = diagnostics;
        partitions = partitions.map(each -> each.keeping(given, shown));
        strategies = List.copyOf(strategies);
    }

    /**
     * {@code diagnostics} distinct on their location and message, sorted. Where several share a location and a message,
     * one line shows, always, the one with the worst severity. The key is the location and the message only: two
     * diagnostics there with different codes are one line too, showing the worst one's code. Exact repeats, as each
     * read of a relation that derives its rows again appends again, are the simplest case.
     * <p>
     * Where the two have the same severity and different codes, the code first in sort order shows, whatever the order
     * met.
     * <p>
     * The location is compared as a value ({@link Location} equality), not as rendered ({@link Location#render()}): a
     * resource and a class whose names render alike stay two lines.
     * <p>
     * Each diagnostic is hashed once and only the survivors are sorted. No two survivors
     * share a location and a message, so the sort only meets ties where locations render alike; it is stable, and keeps
     * those in the order their location and message were first met.
     */
    public static List<Diagnostic> distinctSorted(List<Diagnostic> diagnostics) {
        if (diagnostics.size() < 2) {
            return diagnostics.stream().toList();
        }
        // In the order each location and message is first met, so the sort's ties (look-alike locations) don't depend on
        // hashing.
        Map<Key, Diagnostic> worst = new LinkedHashMap<>();
        for (Diagnostic diagnostic : diagnostics) {
            worst.merge(new Key(diagnostic.at(), diagnostic.message()), diagnostic, Rows::worse);
        }
        return worst.values().stream().sorted().toList();
    }

    private record Key(Location at, String message) {}

    /** The worse of two diagnostics at one location with one message: the higher severity, then the code first in order. */
    private static Diagnostic worse(Diagnostic a, Diagnostic b) {
        int severity = a.severity().compareTo(b.severity());
        if (severity != 0) {
            return severity > 0 ? a : b;
        }
        return b.code().compareTo(a.code()) < 0 ? b : a;
    }

    /** Rows with no partitions. */
    public Rows(List<Fact<T>> facts, Completeness completeness, List<Diagnostic> diagnostics, List<Ran> strategies) {
        this(facts, completeness, diagnostics, strategies, Optional.empty());
    }

    /**
     * Whether the rows whose partition key is {@code key} may be missing some: the partition's completeness, or the
     * whole relation's when it has no partitions or {@code key} is null (undetermined).
     */
    public Completeness completeness(Object key) {
        if (key == null || partitions.isEmpty()) {
            return completeness;
        }
        return partitions.get().incomplete().contains(key) ? Completeness.PARTIAL : partitions.get().rest();
    }

    public List<T> values() {
        return facts.stream().map(Fact::value).toList();
    }
}
