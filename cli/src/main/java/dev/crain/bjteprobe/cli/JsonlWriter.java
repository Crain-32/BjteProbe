package dev.crain.bjteprobe.cli;

import dev.crain.bjteprobe.core.Assumption;
import dev.crain.bjteprobe.core.Diagnostic;
import dev.crain.bjteprobe.core.Evidence;
import dev.crain.bjteprobe.core.Fact;
import dev.crain.bjteprobe.core.Scan;
import dev.crain.bjteprobe.core.StableId;
import dev.crain.bjteprobe.core.Tri;
import dev.crain.bjteprobe.query.eval.Plan;
import dev.crain.bjteprobe.query.eval.Result;
import dev.crain.bjteprobe.query.schema.EntityType;
import dev.crain.bjteprobe.query.schema.EnumType;
import dev.crain.bjteprobe.query.schema.ListType;
import dev.crain.bjteprobe.query.schema.Prim;
import dev.crain.bjteprobe.query.schema.QType;
import dev.crain.bjteprobe.query.schema.UnionType;
import dev.crain.bjteprobe.query.syntax.Problem;
import java.lang.reflect.RecordComponent;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;

/**
 * The {@code jsonl} format: one JSON object per line, each with its {@code "kind"} and {@code "scan"}. Per scan, in
 * order: the run's warnings, then for each statement its {@code statement} line, its {@code row} lines and its
 * {@code summary}; or, when the query has errors, an {@code error} line per error and a {@code warning} line per
 * warning. The schema is in docs/cli.md.
 */
public final class JsonlWriter {
    private JsonlWriter() {
    }

    /** A warning or error of the query text: {@code location} is {@code file:line:column}. */
    public static String problem(String kind, Optional<String> scan, Problem problem, Function<Problem, String> location) {
        Map<String, Object> line = new LinkedHashMap<>();
        line.put("kind", kind);
        line.put("scan", scan.orElse(null));
        line.put("severity", problem.severity().name().toLowerCase(Locale.ROOT));
        line.put("code", problem.code());
        line.put("location", location.apply(problem));
        line.put("message", problem.message());
        return Json.write(line);
    }

    /** A statement's lines: the statement, its rows (a truth is one row), and its summary. */
    public static List<String> result(String scanName, Scan scan, int index, Result result) {
        List<String> lines = new ArrayList<>();
        Map<String, Object> statement = new LinkedHashMap<>();
        statement.put("kind", "statement");
        statement.put("scan", scanName);
        statement.put("index", index);
        statement.put("query", result.query());
        switch (result) {
            case Result.Table table -> {
                statement.put("columns", table.columns());
                statement.put("types", table.types().stream().map(QType::name).toList());
            }
            case Result.Truth truth -> {
                statement.put("columns", List.of("truth"));
                statement.put("types", List.of("Truth"));
            }
        }
        statement.put("settings", new LinkedHashMap<>(result.settings()));
        Map<String, Object> configurations = new LinkedHashMap<>();
        for (Plan.Configured configured : result.configurations()) {
            configurations.put(configured.name(), configured.assumptions().stream().map(Assumption::render).toList());
        }
        statement.put("configurations", configurations);
        lines.add(Json.write(statement));
        int rows = 0;
        switch (result) {
            case Result.Table table -> {
                for (Fact<List<Object>> row : table.rows()) {
                    List<Object> values = new ArrayList<>();
                    for (int i = 0; i < row.value().size(); i++) {
                        values.add(value(scan, table.types().get(i), row.value().get(i)));
                    }
                    lines.add(row(scanName, index, values, row));
                    rows++;
                }
            }
            case Result.Truth truth -> {
                lines.add(row(scanName, index, List.of(truth.answer().value().name()), truth.answer()));
                rows++;
            }
        }
        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("kind", "summary");
        summary.put("scan", scanName);
        summary.put("index", index);
        summary.put("rows", rows);
        summary.put("completeness", completeness(result.completeness()));
        List<Object> diagnostics = new ArrayList<>();
        for (Diagnostic diagnostic : result.diagnostics()) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("severity", diagnostic.severity().name().toLowerCase(Locale.ROOT));
            item.put("code", diagnostic.code());
            item.put("location", diagnostic.at().render());
            item.put("message", diagnostic.message());
            diagnostics.add(item);
        }
        summary.put("diagnostics", diagnostics);
        lines.add(Json.write(summary));
        return lines;
    }

    private static String row(String scan, int index, List<Object> values, Fact<?> fact) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("kind", "row");
        row.put("scan", scan);
        row.put("index", index);
        row.put("values", values);
        row.put("truth", fact.truth().name());
        row.put("completeness", completeness(fact.completeness()));
        row.put("ambiguous", fact.ambiguous());
        row.put("evidence", fact.evidence().stream().map(Evidence::render).toList());
        row.put("assumptions", fact.assumptions().stream().map(Assumption::render).toList());
        return Json.write(row);
    }

    private static String completeness(dev.crain.bjteprobe.core.Completeness completeness) {
        return completeness.name().toLowerCase(Locale.ROOT);
    }

    /**
     * A value as JSON: an entity is {@code {"id": ..., "text": ...}}, where {@code text} is what the text format prints;
     * a string, number or Bool is native ({@code TRUE} true, {@code FALSE} false); a constant is its name; a list is an
     * array; a value the engine can't determine (and a Bool that is UNKNOWN) is null.
     */
    static Object value(Scan scan, QType<?> type, Object value) {
        if (value == null) {
            return null;
        }
        QType<?> actual = UnionType.memberOf(type, value);
        return switch (actual) {
            case Prim<?> prim when value instanceof Tri tri -> tri == Tri.UNKNOWN ? null : tri == Tri.TRUE;
            case Prim<?> prim when value instanceof String || value instanceof Long -> value;
            case ListType<?> list -> ((List<?>) value).stream().map(element -> value(scan, list.element(), element)).toList();
            case EnumType<?> constants -> ((Enum<?>) value).name();
            case EntityType<?> entity -> {
                Map<String, Object> object = new LinkedHashMap<>();
                String text = entity.renderObject(value);
                object.put("id", id(scan, entity, value, text).value());
                object.put("text", text);
                yield object;
            }
            default -> actual.renderObject(value);
        };
    }

    /**
     * An entity's id: its own {@link StableId} where it has one (a record component {@code id}: a bean, a property, a
     * trace step); otherwise one made from the scan, the entity type and the text it prints, which is the same for the
     * same thing in the same scan and differs between scans.
     */
    static StableId id(Scan scan, EntityType<?> type, Object value, String text) {
        if (value.getClass().isRecord()) {
            for (RecordComponent component : value.getClass().getRecordComponents()) {
                if (component.getName().equals("id") && component.getType() == StableId.class) {
                    try {
                        Object id = component.getAccessor().invoke(value);
                        if (id != null) {
                            return (StableId) id;
                        }
                    } catch (ReflectiveOperationException | RuntimeException e) {
                        break;
                    }
                }
            }
        }
        return StableId.of(scan, type.name().toLowerCase(Locale.ROOT), text);
    }
}
