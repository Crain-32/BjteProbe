package dev.crain.bjteprobe.query.eval;

import dev.crain.bjteprobe.core.Completeness;
import dev.crain.bjteprobe.core.Diagnostic;
import dev.crain.bjteprobe.core.Evidence;
import dev.crain.bjteprobe.core.Fact;
import dev.crain.bjteprobe.core.Tri;
import dev.crain.bjteprobe.query.schema.QType;
import dev.crain.bjteprobe.query.schema.Rows;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.SortedMap;
import java.util.TreeMap;
import java.util.stream.Collectors;

/** What one statement returned, with the statement's canonical text. */
public sealed interface Result permits Result.Table, Result.Truth {
    String query();

    /** Whether something the statement read is known to be missing, so an absent row may be hidden rather than absent. */
    Completeness completeness();

    List<Diagnostic> diagnostics();

    /**
     * The settings the answer depends on, by name, as text writes their values: those the relations and functions it
     * read looked at ({@code scope App}, {@code flowDepth 16}), so an absence under one scope doesn't read as an
     * absence everywhere.
     */
    SortedMap<String, String> settings();

    /**
     * The assumption configurations in force, as {@code with} switched them on, with what of each still holds: the
     * header names them, as the statement's text names its own {@code assuming}.
     */
    List<Plan.Configured> configurations();

    /**
     * Deterministic text for goldens and the CLI: the query, a summary line, the rows. A value the engine can't
     * determine ({@link Fact#undetermined()}) prints as {@code UNKNOWN}, unquoted, whatever the column's type.
     */
    String render();

    /** A {@code select}'s rows, in the order the relations hold them. */
    record Table(String query, List<String> columns, List<QType<?>> types, List<Fact<List<Object>>> rows, Completeness completeness,
            List<Diagnostic> diagnostics, SortedMap<String, String> settings, List<Plan.Configured> configurations) implements Result {
        public Table {
            columns = List.copyOf(columns);
            types = List.copyOf(types);
            rows = List.copyOf(rows);
            diagnostics = Rows.distinctSorted(diagnostics);
            settings = Collections.unmodifiableSortedMap(new TreeMap<>(settings));
            configurations = List.copyOf(configurations);
        }

        public Table(String query, List<String> columns, List<QType<?>> types, List<Fact<List<Object>>> rows, Completeness completeness,
                List<Diagnostic> diagnostics, Map<String, String> settings, List<Plan.Configured> configurations) {
            this(query, columns, types, rows, completeness, diagnostics, new TreeMap<>(settings), configurations);
        }

        public Table(String query, List<String> columns, List<QType<?>> types, List<Fact<List<Object>>> rows, Completeness completeness,
                List<Diagnostic> diagnostics, Map<String, String> settings) {
            this(query, columns, types, rows, completeness, diagnostics, new TreeMap<>(settings), List.of());
        }

        @Override
        public String render() {
            StringBuilder out = new StringBuilder(query).append('\n');
            out.append("-- ").append(rows.size()).append(rows.size() == 1 ? " row" : " rows").append(", ").append(describe(completeness))
                    .append(under(settings)).append(assuming(configurations)).append(": ").append(String.join(" | ", columns)).append('\n');
            for (Fact<List<Object>> row : rows) {
                StringBuilder line = new StringBuilder();
                for (int i = 0; i < row.value().size(); i++) {
                    Object value = row.value().get(i);
                    line.append(i == 0 ? "" : " | ").append(value == null ? Tri.UNKNOWN.name() : types.get(i).renderObject(value));
                }
                out.append(line).append(label(row, true)).append('\n');
                explain(row, out);
            }
            diagnostics.forEach(diagnostic -> out.append("diagnostic ").append(diagnostic.render()).append('\n'));
            return out.toString();
        }
    }

    /** An {@code exists}: TRUE if a row is TRUE, FALSE only with no rows and nothing missing, UNKNOWN otherwise. */
    record Truth(String query, Fact<Tri> answer, Completeness completeness, List<Diagnostic> diagnostics, SortedMap<String, String> settings,
            List<Plan.Configured> configurations) implements Result {
        public Truth {
            diagnostics = Rows.distinctSorted(diagnostics);
            settings = Collections.unmodifiableSortedMap(new TreeMap<>(settings));
            configurations = List.copyOf(configurations);
        }

        public Truth(String query, Fact<Tri> answer, Completeness completeness, List<Diagnostic> diagnostics, Map<String, String> settings,
                List<Plan.Configured> configurations) {
            this(query, answer, completeness, diagnostics, new TreeMap<>(settings), configurations);
        }

        public Truth(String query, Fact<Tri> answer, Completeness completeness, List<Diagnostic> diagnostics, Map<String, String> settings) {
            this(query, answer, completeness, diagnostics, new TreeMap<>(settings), List.of());
        }

        @Override
        public String render() {
            StringBuilder out = new StringBuilder(query).append('\n');
            out.append("-- ").append(answer.value()).append(", ").append(describe(completeness)).append(under(settings))
                    .append(assuming(configurations))
                    .append(label(answer, false)).append('\n');
            explain(answer, out);
            diagnostics.forEach(diagnostic -> out.append("diagnostic ").append(diagnostic.render()).append('\n'));
            return out.toString();
        }
    }

    private static String describe(Completeness completeness) {
        return completeness == Completeness.COMPLETE ? "complete" : "partial";
    }

    /** {@code , under flowDepth 16, scope App}, a flag on by its name alone ({@code ignoreDeadCode}): nothing when no setting was read. */
    private static String under(SortedMap<String, String> settings) {
        return settings.isEmpty() ? "" : settings.entrySet().stream()
                .map(entry -> entry.getValue().isEmpty() ? entry.getKey() : entry.getKey() + " " + entry.getValue())
                .collect(Collectors.joining(", ", ", under ", ""));
    }

    /**
     * {@code , assumptions noTx = notAutoconfigured("TransactionAutoConfiguration")}: each configuration in force, with
     * what of it holds, {@code ; } between two; nothing when none is. The header names the assumptions in force, a
     * {@code with} configuration's name and what it holds; rows keep their own labels.
     */
    private static String assuming(List<Plan.Configured> configurations) {
        return configurations.isEmpty() ? "" : configurations.stream().map(configured -> "assumptions " + configured.render())
                .collect(Collectors.joining("; ", ", ", ""));
    }

    /**
     * After a row: its truth when not TRUE, whether it rests on an ambiguous choice ({@code [AMBIGUOUS]}: TRUE then
     * reads "may", one branch of several), each recursion cycle it goes round once ({@code [RECURSIVE: a ↔ b]}),
     * whether it is partial (unless the summary said so), and what it assumes.
     */
    private static String label(Fact<?> fact, boolean showPartial) {
        StringBuilder out = new StringBuilder();
        if (fact.truth() != Tri.TRUE) {
            out.append("  [").append(fact.truth()).append(']');
        }
        if (fact.ambiguous()) {
            out.append("  [AMBIGUOUS]");
        }
        fact.recursions().stream().map(Evidence::cycle).distinct().forEach(cycle -> out.append("  [RECURSIVE: ").append(cycle).append(']'));
        if (showPartial && fact.completeness() == Completeness.PARTIAL) {
            out.append("  [partial]");
        }
        if (!fact.assumptions().isEmpty()) {
            out.append("  assuming ").append(fact.assumptions().stream().map(a -> a.render()).collect(Collectors.joining(", ")));
        }
        return out.toString();
    }

    private static void explain(Fact<?> fact, StringBuilder out) {
        for (Evidence evidence : fact.evidence()) {
            out.append("    because ").append(evidence.render()).append('\n');
        }
    }
}
