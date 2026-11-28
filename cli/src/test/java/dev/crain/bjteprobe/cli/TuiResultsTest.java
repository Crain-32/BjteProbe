package dev.crain.bjteprobe.cli;

import static org.assertj.core.api.Assertions.assertThat;

import com.googlecode.lanterna.TerminalSize;
import com.googlecode.lanterna.input.KeyStroke;
import com.googlecode.lanterna.input.KeyType;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * The results pane's table view (docs/cli.md, "The results"): a table per statement, its cells as the text format
 * writes them, a cursor that moves by row and column, a cell view, copying, and F4 to the raw output and back.
 */
class TuiResultsTest {
    @TempDir
    static Path shared;
    static Path boot42;
    static Path boot35;

    @BeforeAll
    static void classpaths() {
        boot42 = Cli.classpath(TuiTest.BOOT_42, "main", shared);
        boot35 = Cli.classpath(TuiTest.BOOT_35, "main", shared);
    }

    @TempDir
    Path dir;

    private final List<String> copied = new CopyOnWriteArrayList<>();

    private TuiDriver start(TerminalSize size, String... args) {
        return TuiDriver.start(size, tui -> tui.clipboard(new TuiClipboard(sequence
                -> copied.add(new String(java.util.Base64.getDecoder()
                .decode(sequence.substring("\u001b]52;c;".length(), sequence.length() - 1)),
                java.nio.charset.StandardCharsets.UTF_8)), Optional.empty())),
                dir, args);
    }

    /** Each set's rows, as the text format prints them: the cells joined by {@code |}, then the note. */
    private static List<String> asText(TuiTable.Set set) {
        List<String> lines = new ArrayList<>();
        for (TuiTable.Row row : set.rows()) {
            lines.add(String.join(" | ", row.cells()) + (row.note().isEmpty() ? "" : "  " + row.note()));
        }
        return lines;
    }

    @Test
    void eachStatementIsATableOfItsOwnWhoseCellsReadAsTheTextFormatWritesThem() {
        Cli.write(dir.resolve("q.query"), TuiTest.QUERY);
        try (TuiDriver tui = start(new TerminalSize(110, 34), "--sources", boot42.toString(), "--query-file",
                "q.query")) {
            tui.key(KeyType.F5);
            TuiRunner.Outcome outcome = tui.awaitOutcome(1);
            Tui.Snapshot shown = tui.settle();
            assertThat(shown.view()).isEqualTo(Tui.View.TABLE);
            assertThat(outcome.sets()).extracting(TuiTable.Set::label).containsExactly("#1", "#2", "#3");
            assertThat(outcome.sets()).extracting(TuiTable.Set::columns)
                    .containsExactly(List.of("c.name"), List.of("truth"), List.of("m.name", "c.target", "targets(c)"));
            // The text output holds each set's summary and rows, in order.
            String text = outcome.out();
            for (TuiTable.Set set : outcome.sets()) {
                assertThat(text).contains("-- " + set.summary());
                if (set.columns().size() > 1 || !set.columns().getFirst().equals("truth")) {
                    for (String row : asText(set)) {
                        assertThat(text).contains("\n" + row + "\n");
                    }
                }
                for (TuiTable.Row row : set.rows()) {
                    for (String because : row.evidence()) {
                        assertThat(text).contains("    " + because + "\n");
                    }
                }
            }
            assertThat(outcome.sets().get(1).rows().getFirst().cells()).containsExactly("TRUE");
            // Every statement has its tab, so a large one doesn't hide the others.
            String screen = tui.screen();
            assertThat(screen).contains(" #1 " + TuiTable.shortSummary(outcome.sets().get(0)) + " ")
                    .contains(" #2 TRUE ").contains(" #3 ")
                    .contains("results: F5 on boot-4.2 · exit 0 · ")
                    .contains(" · #1 (1 of 3) · row 1/" + outcome.sets().getFirst().rows().size());
            assertThat(screen).contains("#  │ c.name")
                    .contains(" 1 │ " + outcome.sets().getFirst().rows().getFirst().cells().getFirst());

            // ] and [ (or a digit) choose the statement; arrows the cell; Enter shows it whole.
            tui.key(KeyType.Tab).type("]");
            assertThat(tui.settle().set()).isEqualTo(1);
            tui.type("3");
            assertThat(tui.settle().set()).isEqualTo(2);
            tui.key(KeyType.ArrowRight).key(KeyType.ArrowRight).key(KeyType.ArrowDown);
            Tui.Snapshot at = tui.settle();
            assertThat(at.tableRow()).isEqualTo(Math.min(1, outcome.sets().get(2).rows().size() - 1));
            assertThat(at.tableColumn()).isEqualTo(2);
            String cell = outcome.sets().get(2).rows().get(at.tableRow()).cells().get(2);
            tui.key(KeyType.Enter);
            Tui.Snapshot view = tui.await("cell view", s -> s.overlay().isPresent());
            assertThat(view.overlay()).contains("cell");
            assertThat(view.overlayLines().getFirst()).isEqualTo("targets(c), row " + (at.tableRow() + 1) + " of "
                    + outcome.sets().get(2).rows().size() + ", in");
            assertThat(view.overlayLines()).contains(cell);
            tui.key(KeyType.Escape);
            assertThat(tui.await("closed", s -> s.overlay().isEmpty()).busy()).isFalse();
            // c copies the cell, r the row, t the table as tab-separated values.
            tui.type("c");
            tui.await("cell copied", s -> copied.size() == 1);
            assertThat(copied.getFirst()).isEqualTo(cell);
            tui.type("r").type("t");
            tui.await("row and table copied", s -> copied.size() == 3);
            assertThat(copied.get(1)).isEqualTo(String.join("\t", outcome.sets().get(2).rows().get(at.tableRow())
                    .cells()));
            assertThat(copied.get(2)).startsWith("m.name\tc.target\ttargets(c)\n").endsWith("\n");

            // F4: the raw output, as the one-shot command prints it; and back.
            tui.key(KeyType.F4);
            Tui.Snapshot raw = tui.await("raw", s -> s.view() == Tui.View.RAW);
            assertThat(raw.resultsHeader()).endsWith(" lines");
            assertThat(tui.screen()).contains("from controllers() c")
                    .contains("-- " + outcome.sets().getFirst().summary() + ": c.name");
            tui.type("v");
            assertThat(tui.await("table", s -> s.view() == Tui.View.TABLE).view()).isEqualTo(Tui.View.TABLE);
            // A rerun keeps the statement in view, its cursor back on the first cell.
            tui.key(KeyType.F5);
            tui.awaitOutcome(2);
            Tui.Snapshot rerun = tui.settle();
            assertThat(rerun.set()).isEqualTo(2);
            assertThat(rerun.tableRow()).isZero();
        }
    }

    @Test
    void aRunOnEveryScanHasASetPerStatementPerScanAndStandardErrorIsASetOfItsOwn() {
        Cli.write(dir.resolve("q.query"),
                "with domain spring {\nexists bean b where b.name == \"greetingController\"\n}\n");
        try (TuiDriver tui = start(new TerminalSize(100, 30), "--sources", boot42.toString(), boot35.toString(),
                "--query-file", "q.query")) {
            tui.shift(KeyType.F5);
            TuiRunner.Outcome outcome = tui.awaitOutcome(1);
            assertThat(outcome.sets()).extracting(TuiTable.Set::label).containsExactly("boot-4.2 #1", "boot-3.5 #1");
            // A broken buffer: its errors, as a set of their own.
            tui.key(new KeyStroke(KeyType.Home, true, false)).type("from oops ");
            tui.key(KeyType.F5);
            TuiRunner.Outcome broken = tui.awaitOutcome(2);
            assertThat(broken.sets()).isEmpty();
            Tui.Snapshot shown = tui.settle();
            assertThat(shown.resultsHeader()).contains(" · standard error (1 of 1)");
            assertThat(tui.screen()).contains("q.query:1:");
        }
    }

    @Test
    void wideTablesScrollByColumnAndLongCellsAreCutUntilShownWhole() {
        StringBuilder text = new StringBuilder("with domain spring {\nfrom bean b where b.name == "
                + "\"greetingController\" select b.name");
        for (int i = 0; i < 12; i++) {
            text.append(", b.class");
        }
        Cli.write(dir.resolve("wide.query"), text.append("\n}\n").toString());
        try (TuiDriver tui = start(new TerminalSize(80, 24), "--sources", boot42.toString(), "--query-file",
                "wide.query", "--no-index")) {
            tui.key(KeyType.F5);
            tui.awaitOutcome(1);
            String first = tui.screen();
            assertThat(first).contains("# │ b.name").contains("│ …");
            tui.key(KeyType.Tab).key(KeyType.End);
            Tui.Snapshot end = tui.settle();
            assertThat(end.tableColumn()).isEqualTo(12);
            String atEnd = tui.screen();
            assertThat(atEnd).doesNotContain("# │ b.name ");
            // Right past the last column moves no further.
            tui.times(2, KeyType.ArrowRight);
            tui.settle();
            assertThat(tui.screen()).isEqualTo(atEnd);
            tui.key(KeyType.Home);
            assertThat(tui.settle().tableColumn()).isZero();
        }
        // A cell longer than a column is cut with …, and the cell view shows it whole.
        TuiTable table = new TuiTable();
        String longCell = "x".repeat(TuiTable.MOST + 10);
        table.show(List.of(new TuiTable.Set("#1", "s", "q", "1 row, complete", List.of("v"),
                List.of(new TuiTable.Row(List.of(longCell), "", List.of("because e"))),
                List.of())));
        List<TuiTable.Line> lines = table.draw(80, 10, true);
        assertThat(lines.get(3).text()).isEqualTo("1 │ " + "x".repeat(TuiTable.MOST - 1) + "…");
        // A pane of three lines (a 40x10 screen) drops the summary, so a row still shows.
        assertThat(table.draw(80, 3, true)).extracting(TuiTable.Line::text).hasSize(3).last().asString()
                .startsWith("1 │ x");
        assertThat(table.cellView().orElseThrow()).containsExactly("v, row 1 of 1, in", "  q", "", longCell, "",
                "because e");
    }
}
