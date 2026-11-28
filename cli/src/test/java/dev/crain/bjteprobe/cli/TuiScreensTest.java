package dev.crain.bjteprobe.cli;

import static org.assertj.core.api.Assertions.assertThat;

import com.googlecode.lanterna.TerminalSize;
import com.googlecode.lanterna.input.KeyType;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.CountDownLatch;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * The screens of the TUI (see docs/cli.md), taken headless and written to {@code build/tui-screens/}; each is checked for
 * what it must show.
 */
class TuiScreensTest {
    static final Path OUT = Path.of("build/tui-screens");

    @TempDir
    Path dir;

    private static void write(String name, String screen) throws IOException {
        Files.createDirectories(OUT);
        Files.writeString(OUT.resolve(name + ".txt"), screen, StandardCharsets.UTF_8);
    }

    @Test
    void screens() throws IOException {
        Path boot42 = Cli.classpath(TuiTest.BOOT_42, "main", dir);
        Path boot35 = Cli.classpath(TuiTest.BOOT_35, "main", dir);
        Cli.write(dir.resolve("lib/shared.query"), "with domain spring {\ndef named(n: String) = from bean b where b.name == n select b\n}\n");
        Cli.write(dir.resolve("controllers.query"), """
                import def named from "shared.query"
                with domain spring {
                def controllers() = from bean b where b.class has @RestController select b

                from controllers() c select c.name

                exists bean b where b.name == "greetingController"

                from named("greetingController") b select b.name

                from method m, m.calls c where m.owner.name == "fixture.web.GreetingController" select m.name, c.target, targets(c)
                }
                """);
        CountDownLatch gate = new CountDownLatch(1);
        try (TuiDriver tui = TuiDriver.start(new TerminalSize(96, 26), started -> {
            started.scans().indexGate = gate;
            started.names();
        }, dir, "--sources", boot42.toString(), boot35.toString(), "gone.jar",
                "--query-file", "controllers.query", "--path", "lib")) {
            tui.await("loading", s -> s.scanStatuses().stream().anyMatch(status -> status.contains("indexing (0/?)")) && s.defs().size() == 2);
            String loading = tui.screen();
            write("1-start", loading);
            assertThat(loading).contains("indexing (0/?)").contains("error: --sources: no").contains("named(n: String)");
            gate.countDown();
            tui.awaitReadyOrFailed();

            tui.key(KeyType.F5);
            tui.awaitOutcome(1);
            String table = tui.screen();
            write("2-results-table", table);
            assertThat(table).contains("results: F5 on boot-4.2 · exit 0").contains("#1 (1 of 4)").contains(" #4 ");

            tui.key(KeyType.F4);
            tui.await("raw", s -> s.view() == Tui.View.RAW);
            String text = tui.screen();
            write("2-results-text", text);
            assertThat(text).contains("results: F5 on boot-4.2 · text · exit 0");

            tui.times(4, KeyType.ArrowDown).ctrl('e').key(KeyType.F3);
            tui.awaitOutcome(2);
            tui.key(KeyType.F5);
            tui.awaitOutcome(3);
            String jsonl = tui.screen();
            write("3-results-jsonl", jsonl);
            assertThat(jsonl).contains("{\"kind\":\"statement\",\"scan\":\"boot-4.2\"");

            // The table again: the flow statement's, a cell shown whole.
            tui.key(KeyType.F4).key(KeyType.F3).key(KeyType.F5);
            tui.awaitOutcome(4);
            tui.key(KeyType.Tab).type("4").key(KeyType.ArrowRight).key(KeyType.ArrowRight);
            tui.settle();
            write("5-results-table-flow", tui.screen());
            tui.key(KeyType.Enter);
            tui.await("cell", s -> s.overlay().isPresent());
            String cell = tui.screen();
            write("6-cell-view", cell);
            assertThat(cell).contains("targets(c), row 1 of");
            tui.key(KeyType.Escape);

            // The defs pane: Ctrl-O shows the imported def.
            tui.key(KeyType.Tab).key(KeyType.Tab).ctrl('o');
            tui.await("def", s -> s.overlay().isPresent());
            String def = tui.screen();
            write("7-def-view", def);
            assertThat(def).contains("def named(n: String) · lib/shared.query:2");
            tui.key(KeyType.Escape);

            // The names browser, filtered.
            tui.key(KeyType.F6).type("bean decl");
            tui.await("names", s -> s.overlay().equals(java.util.Optional.of("names: bean decl")));
            String names = tui.screen();
            write("8-names-browser", names);
            assertThat(names).contains("Bean.declaredBy: Type");
            tui.key(KeyType.Escape);

            // Completion after b., and a selection.
            tui.key(KeyType.Tab).key(new com.googlecode.lanterna.input.KeyStroke(KeyType.End, true, false))
                    .key(KeyType.ArrowUp).key(KeyType.End)
                    .type("\nfrom bean b where b.");
            tui.await("completion", s -> !s.completions().isEmpty());
            String completion = tui.screen();
            write("9-completion", completion);
            assertThat(completion).contains("declaredBy: Type");
            tui.key(KeyType.Escape).key(KeyType.Home).shift(KeyType.End).shift(KeyType.ArrowUp);
            tui.await("selected", s -> !s.selected().isEmpty());
            write("10-selection", tui.screen());

            tui.key(KeyType.F5);
            tui.awaitOutcome(5);
            String broken = tui.screen();
            write("4-broken-buffer", broken);
            assertThat(broken).contains("standard error");
        }
    }
}
