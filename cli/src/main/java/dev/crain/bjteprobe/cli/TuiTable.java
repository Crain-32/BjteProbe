package dev.crain.bjteprobe.cli;

import dev.crain.bjteprobe.core.Completeness;
import dev.crain.bjteprobe.core.Fact;
import dev.crain.bjteprobe.core.Rendering;
import dev.crain.bjteprobe.core.Tri;
import dev.crain.bjteprobe.query.Queries;
import dev.crain.bjteprobe.query.eval.Result;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;

/**
 * The results pane's table view: one result set per statement (per scan, when a run covers several), each a table whose
 * columns are the statement's, with a cursor on one cell. The cells read as the text format writes them; a row's
 * truth, ambiguity, partiality and assumptions are its {@code note}, and its evidence is kept for the cell view. What
 * the run wrote to standard error is a last set of its own, so a failed run shows its errors here too.
 *
 * <p>Built from the run's results while their scan is in use ({@link #sets}), so it holds only text and never a scan.
 * The UI thread owns the cursor.
 */
final class TuiTable {
    /** The widest a column is drawn; a longer cell ends in {@code …}, and the cell view (Enter) shows it whole. */
    static final int MOST = 40;

    /** One row: its cells, its note (empty when it is TRUE and has nothing to add), and its evidence. */
    record Row(List<String> cells, String note, List<String> evidence) {
        Row {
            cells = List.copyOf(cells);
            evidence = List.copyOf(evidence);
        }
    }

    /**
     * One statement's results on one scan: {@code label} names it on its tab, {@code query} is its text,
     * {@code summary} what the text format's {@code --} line says before the columns.
     */
    record Set(String label, String scan, String query, String summary, List<String> columns, List<Row> rows,
            List<String> diagnostics) {
        Set {
            columns = List.copyOf(columns);
            rows = List.copyOf(rows);
            diagnostics = List.copyOf(diagnostics);
        }

        /** Whether any row has a note: the table shows a {@code note} column only then. */
        boolean noted() {
            return rows.stream().anyMatch(row -> !row.note().isEmpty());
        }

        /** The columns as drawn: the statement's, then {@code note} when a row has one. */
        List<String> shownColumns() {
            List<String> shown = new ArrayList<>(columns);
            if (noted()) {
                shown.add("note");
            }
            return shown;
        }

        /** The cells of {@code row} as drawn. */
        List<String> shownCells(Row row) {
            List<String> shown = new ArrayList<>(row.cells());
            if (noted()) {
                shown.add(row.note());
            }
            return shown;
        }
    }

    /** Collects the sets of a run, scan by scan, as {@link ScanRun} prints them. */
    static final class Collector implements ScanRun.Listener {
        private final List<Set> sets = new ArrayList<>();
        private final List<String> scans = new ArrayList<>();

        @Override
        public synchronized void printed(String target, dev.crain.bjteprobe.core.Scan scan, Queries.Ran ran,
                List<String> warnings) {
            scans.add(target);
            if (!warnings.isEmpty()) {
                sets.add(new Set("warnings", target, "", warnings.size()
                        + (warnings.size() == 1 ? " warning" : " warnings"), List.of("warning"),
                        warnings.stream().map(line -> new Row(List.of(line), "", List.of())).toList(), List.of()));
            }
            List<Result> results = ran.results();
            for (int i = 0; i < results.size(); i++) {
                sets.add(set(target, i, results.get(i)));
            }
        }

        /** The sets so far; with several scans each label names its scan. */
        synchronized List<Set> sets() {
            if (scans.size() <= 1) {
                return List.copyOf(sets);
            }
            return sets.stream().map(set -> new Set(set.scan() + " " + set.label(), set.scan(), set.query(),
                    set.summary(), set.columns(),
                    set.rows(), set.diagnostics())).toList();
        }
    }

    /** {@code result}, the {@code index}th statement's on {@code scan}, as a set. */
    static Set set(String scan, int index, Result result) {
        String label = "#" + (index + 1);
        Rendering rendering = result.rendering(result.verbosity());
        String rendered = result.render(rendering);
        String summary = rendered.substring(Math.min(rendered.length(), result.query().length() + 1)).lines()
                .findFirst().orElse("");
        summary = summary.startsWith("-- ") ? summary.substring(3) : summary;
        List<String> diagnostics = result.diagnostics().stream().map(diagnostic -> "diagnostic " + diagnostic.render(rendering))
                .toList();
        return switch (result) {
            case Result.Table table -> {
                String columns = ": " + String.join(" | ", table.columns());
                if (summary.endsWith(columns)) {
                    summary = summary.substring(0, summary.length() - columns.length());
                }
                List<Row> rows = new ArrayList<>();
                for (Fact<List<Object>> row : table.rows()) {
                    List<String> cells = new ArrayList<>();
                    for (int i = 0; i < row.value().size(); i++) {
                        Object value = row.value().get(i);
                        cells.add(value == null ? Tri.UNKNOWN.name() : table.types().get(i).display(value, rendering));
                    }
                    rows.add(new Row(cells, note(row, true), evidence(row, rendering)));
                }
                yield new Set(label, scan, table.query(), summary, table.columns(), rows, diagnostics);
            }
            case Result.Truth truth -> new Set(label, scan, truth.query(), summary, List.of("truth"),
                    List.of(new Row(List.of(String.valueOf(truth.answer().value())), note(truth.answer(), false),
                            evidence(truth.answer(), rendering))),
                    diagnostics);
        };
    }

    /** Standard error, as a set of its own: one column, a row per line. */
    static Set errors(List<String> lines) {
        return new Set("standard error", "", "", lines.size() + (lines.size() == 1 ? " line" : " lines"),
                List.of("standard error"),
                lines.stream().map(line -> new Row(List.of(line), "", List.of())).toList(), List.of());
    }

    /**
     * What the text format writes after a row, without its leading spaces: {@code [UNKNOWN]  [partial]  assuming …}.
     */
    private static String note(Fact<?> fact, boolean showPartial) {
        List<String> parts = new ArrayList<>();
        if (fact.truth() != Tri.TRUE) {
            parts.add("[" + fact.truth() + "]");
        }
        if (fact.ambiguous()) {
            parts.add("[AMBIGUOUS]");
        }
        if (showPartial && fact.completeness() == Completeness.PARTIAL) {
            parts.add("[partial]");
        }
        if (!fact.assumptions().isEmpty()) {
            parts.add("assuming " + fact.assumptions().stream().map(a -> a.render()).collect(Collectors.joining(", ")));
        }
        return String.join("  ", parts);
    }

    private static List<String> evidence(Fact<?> fact, Rendering rendering) {
        return fact.evidence().stream().map(evidence -> "because " + evidence.render(rendering)).toList();
    }

    // ---- the view ----

    private List<Set> sets = List.of();
    private int set;
    private int row;
    private int column;
    /** The first row and the first column drawn. */
    private int top;
    private int left;

    /**
     * Shows {@code shown}, the cursor on the first cell of the set at the index the view was on (a rerun keeps the
     * statement in view), or of the first set when there are fewer now.
     */
    void show(List<Set> shown) {
        sets = List.copyOf(shown);
        set = set < sets.size() ? set : 0;
        row = 0;
        column = 0;
        top = 0;
        left = 0;
    }

    List<Set> sets() {
        return sets;
    }

    int setIndex() {
        return set;
    }

    int row() {
        return row;
    }

    int column() {
        return column;
    }

    /** The set the cursor is in, if there is one. */
    java.util.Optional<Set> current() {
        return sets.isEmpty() ? java.util.Optional.empty() : java.util.Optional.of(sets.get(set));
    }

    /** Moves to the set {@code by} away, wrapping; the cursor goes to its first cell. */
    void nextSet(int by) {
        if (sets.isEmpty()) {
            return;
        }
        set = Math.floorMod(set + by, sets.size());
        row = 0;
        column = 0;
        top = 0;
        left = 0;
    }

    /** Moves to the set at {@code index} (0-based), if there is one. */
    void toSet(int index) {
        if (index >= 0 && index < sets.size()) {
            set = index;
            row = 0;
            column = 0;
            top = 0;
            left = 0;
        }
    }

    void moveRow(int by) {
        current().ifPresent(now -> row = clamp(row + by, 0, now.rows().size() - 1));
    }

    void moveColumn(int by) {
        current().ifPresent(now -> column = clamp(column + by, 0, now.shownColumns().size() - 1));
    }

    void firstRow() {
        row = 0;
    }

    void lastRow() {
        current().ifPresent(now -> row = Math.max(0, now.rows().size() - 1));
    }

    void firstColumn() {
        column = 0;
    }

    void lastColumn() {
        current().ifPresent(now -> column = Math.max(0, now.shownColumns().size() - 1));
    }

    /** The cell under the cursor, whole; empty when the set has no rows. */
    java.util.Optional<String> cell() {
        return current().filter(now -> !now.rows().isEmpty())
                .map(now -> now.shownCells(now.rows().get(row)).get(column));
    }

    /** The row under the cursor, its cells joined by tabs. */
    java.util.Optional<String> rowText() {
        return current().filter(now -> !now.rows().isEmpty())
                .map(now -> String.join("\t", now.shownCells(now.rows().get(row))));
    }

    /** The set under the cursor as tab-separated values, its column names first. */
    java.util.Optional<String> setText() {
        return current().map(now -> {
            StringBuilder text = new StringBuilder(String.join("\t", now.shownColumns())).append('\n');
            now.rows().forEach(each -> text.append(String.join("\t", now.shownCells(each))).append('\n'));
            return text.toString();
        });
    }

    /**
     * What the cell view shows for the cell under the cursor: its column, the value whole, then the row's note and
     * evidence.
     */
    java.util.Optional<List<String>> cellView() {
        return current().filter(now -> !now.rows().isEmpty()).map(now -> {
            Row at = now.rows().get(row);
            List<String> lines = new ArrayList<>();
            lines.add(now.shownColumns().get(column) + ", row " + (row + 1) + " of " + now.rows().size()
                    + (now.query().isEmpty() ? "" : ", in"));
            now.query().lines().forEach(line -> lines.add("  " + line));
            lines.add("");
            lines.addAll(now.shownCells(at).get(column).lines().toList());
            if (!at.note().isEmpty() && column < now.columns().size()) {
                lines.add("");
                lines.add("note: " + at.note());
            }
            if (!at.evidence().isEmpty()) {
                lines.add("");
                lines.addAll(at.evidence());
            }
            return lines;
        });
    }

    /** A line of the table as drawn: its text, and the cells [from, to) to show reversed (the cursor) and bold. */
    record Line(String text, int reverseFrom, int reverseTo, int boldFrom, int boldTo) {
        static Line plain(String text) {
            return new Line(text, 0, 0, 0, 0);
        }
    }

    /**
     * The view in {@code width} by {@code height} cells: the tabs (one per set, the current one reversed), the current
     * set's statement and summary, its column names, then the rows in view, the cursor's cell reversed when
     * {@code focused}. Columns scroll so the cursor's is in view; the rows, so its row is.
     */
    List<Line> draw(int width, int height, boolean focused) {
        List<Line> lines = new ArrayList<>();
        if (sets.isEmpty()) {
            lines.add(Line.plain("(no results)"));
            return lines;
        }
        lines.add(tabs(width));
        Set now = sets.get(set);
        String first = now.query().lines().findFirst().orElse("");
        boolean more = now.query().lines().count() > 1;
        // A pane under four lines keeps the tabs, the column names and a row, and drops the summary.
        boolean summary = height >= 4;
        if (summary) {
            lines.add(Line.plain(Tui.visible(first + (more ? " …" : "") + (first.isEmpty() ? "" : " — ")
                + now.summary()
                + (now.diagnostics().isEmpty() ? "" : " · " + now.diagnostics().size()
                + (now.diagnostics().size() == 1 ? " diagnostic" : " diagnostics")))));
        }
        int bodyRows = Math.max(1, height - (summary ? 3 : 2));
        List<String> columns = now.shownColumns();
        int[] widths = new int[columns.size()];
        for (int c = 0; c < columns.size(); c++) {
            widths[c] = Math.min(MOST, Math.max(1, Tui.columns(Tui.visible(columns.get(c)))));
        }
        for (Row each : now.rows()) {
            List<String> cells = now.shownCells(each);
            for (int c = 0; c < cells.size(); c++) {
                widths[c] = Math.min(MOST, Math.max(widths[c], Tui.columns(Tui.visible(cells.get(c)))));
            }
        }
        String numberHeader = "#";
        int numberWidth = Math.max(numberHeader.length(), String.valueOf(now.rows().size()).length());
        int prefix = numberWidth + 3;
        // The columns from left on that fit; left moves so the cursor's column is among them.
        if (column < left) {
            left = column;
        }
        while (left < column && fits(widths, left, column,
                width - prefix - (column < columns.size() - 1 ? 4 : 0)) < column) {
            left++;
        }
        int last = fits(widths, left, columns.size() - 1, width - prefix);
        if (last < columns.size() - 1) {
            // Room for the " │ …" that says more columns follow.
            last = Math.max(left, fits(widths, left, columns.size() - 1, width - prefix - 4));
        }
        if (row < top) {
            top = row;
        }
        if (row >= top + bodyRows) {
            top = row - bodyRows + 1;
        }
        top = clamp(top, 0, Math.max(0, now.rows().size() - bodyRows));
        lines.add(headerLine(columns, widths, left, last, numberHeader, numberWidth, last < columns.size() - 1));
        for (int r = top; r < Math.min(now.rows().size(), top + bodyRows); r++) {
            lines.add(rowLine(now.shownCells(now.rows().get(r)), widths, left, last, r, numberWidth, focused && r == row
                    ? column : -1));
        }
        if (now.rows().isEmpty()) {
            lines.add(Line.plain("(no rows)"));
        }
        return lines;
    }

    /** The last column from {@code from} on that fits in {@code room}, at least {@code from}, at most {@code to}. */
    private static int fits(int[] widths, int from, int to, int room) {
        int used = 0;
        int last = from;
        for (int c = from; c <= to && c < widths.length; c++) {
            used += widths[c] + (c == from ? 0 : 3);
            if (used > room && c > from) {
                break;
            }
            last = c;
        }
        return last;
    }

    private Line tabs(int width) {
        StringBuilder text = new StringBuilder();
        int from = 0;
        int to = 0;
        List<String> labels = new ArrayList<>();
        for (Set each : sets) {
            labels.add(" " + each.label() + " " + shortSummary(each) + " ");
        }
        // Start where the current tab still fits.
        int start = 0;
        int needed = 0;
        for (int i = set; i >= 0; i--) {
            needed += Tui.columns(Tui.visible(labels.get(i))) + 1;
            if (needed > width - 2 && i < set) {
                break;
            }
            start = i;
        }
        if (start > 0) {
            text.append("‹");
        }
        for (int i = start; i < labels.size(); i++) {
            if (i > start) {
                text.append("│");
            }
            if (i == set) {
                from = Tui.columns(text.toString());
            }
            text.append(Tui.visible(labels.get(i)));
            if (i == set) {
                to = Tui.columns(text.toString());
            }
        }
        return new Line(text.toString(), from, to, 0, 0);
    }

    /** {@code 2 rows}, {@code TRUE}, {@code 12 lines}: what a tab says of its set. */
    static String shortSummary(Set set) {
        String summary = set.summary();
        int comma = summary.indexOf(',');
        return comma < 0 ? summary : summary.substring(0, comma);
    }

    private static Line headerLine(List<String> columns, int[] widths, int left, int last, String numberHeader,
            int numberWidth, boolean more) {
        StringBuilder text = new StringBuilder(pad(numberHeader, numberWidth)).append(" │ ");
        for (int c = left; c <= last; c++) {
            if (c > left) {
                text.append(" │ ");
            }
            text.append(pad(cut(Tui.visible(columns.get(c)), widths[c]), widths[c]));
        }
        if (more) {
            text.append(" │ …");
        }
        return new Line(text.toString(), 0, 0, 0, Tui.columns(text.toString()));
    }

    /** Row {@code index}; {@code cursorColumn} is the cursor's column when the cursor is on it, else -1. */
    private static Line rowLine(List<String> cells, int[] widths, int left, int last, int index, int numberWidth,
            int cursorColumn) {
        boolean cursor = cursorColumn >= 0;
        StringBuilder text = new StringBuilder(padLeft(String.valueOf(index + 1), numberWidth)).append(" │ ");
        int from = 0;
        int to = 0;
        for (int c = left; c <= last; c++) {
            if (c > left) {
                text.append(" │ ");
            }
            if (cursor && c == cursorColumn) {
                from = Tui.columns(text.toString());
            }
            text.append(pad(cut(Tui.visible(cells.get(c)), widths[c]), widths[c]));
            if (cursor && c == cursorColumn) {
                to = Tui.columns(text.toString());
            }
        }
        return cursor ? new Line(text.toString(), from, to, 0, Tui.columns(text.toString()))
                : Line.plain(text.toString());
    }

    /** {@code shown} cut to {@code width} cells, its last one {@code …} when cut. */
    static String cut(String shown, int width) {
        if (Tui.columns(shown) <= width) {
            return shown;
        }
        StringBuilder out = new StringBuilder();
        int used = 0;
        for (int i = 0; i < shown.length(); i++) {
            int cells = Tui.columns(String.valueOf(shown.charAt(i)));
            if (used + cells > width - 1) {
                break;
            }
            out.append(shown.charAt(i));
            used += cells;
        }
        return out + "…";
    }

    private static String pad(String shown, int width) {
        int columns = Tui.columns(shown);
        return columns >= width ? shown : shown + " ".repeat(width - columns);
    }

    private static String padLeft(String shown, int width) {
        int columns = Tui.columns(shown);
        return columns >= width ? shown : " ".repeat(width - columns) + shown;
    }

    private static int clamp(int value, int low, int high) {
        return Math.max(low, Math.min(Math.max(low, high), value));
    }
}
