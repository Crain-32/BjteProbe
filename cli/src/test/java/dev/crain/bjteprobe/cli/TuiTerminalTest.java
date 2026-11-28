package dev.crain.bjteprobe.cli;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;

/**
 * The built {@code bprobe --tui} on a real pseudo-terminal (util-linux {@code script}), with the bytes a terminal sends:
 * the terminal driver settings ({@code stty -ixon -iexten -isig}) let Ctrl-S, Ctrl-Q, Ctrl-V, Ctrl-Z and Ctrl-Y
 * through as keys, a bracketed paste is decoded as text, and Alt-Backspace (ESC DEL) is one key. The headless tests
 * ({@link TuiDriver}) can't see any of this: they hand Lanterna decoded keys.
 */
class TuiTerminalTest {
    @TempDir
    Path dir;

    @Test
    @EnabledOnOs(OS.LINUX)
    void theEditKeysAndABracketedPasteReachTheTuiThroughARealTerminal() throws IOException, InterruptedException {
        Path script = Path.of("/usr/bin/script");
        assumeTrue(Files.isExecutable(script), "util-linux script, for a pseudo-terminal");
        Path screen = dir.resolve("screen");
        ProcessBuilder builder = new ProcessBuilder(script.toString(), "-q", "-e", "-c",
                "stty rows 30 cols 100; exec '" + ExecutableTest.EXECUTABLE.toAbsolutePath() + "' --tui", "/dev/null")
                .directory(dir.toFile());
        builder.environment().put("JAVA_HOME", ExecutableTest.JAVA_HOME);
        builder.environment().put("TERM", "xterm-256color");
        builder.environment().remove("BPROBE_OPTS");
        builder.redirectOutput(screen.toFile()).redirectErrorStream(true);
        Process process = builder.start();
        try (OutputStream keys = process.getOutputStream()) {
            // Started: it has asked the terminal for bracketed paste.
            long deadline = System.nanoTime() + TimeUnit.MINUTES.toNanos(2);
            while (!Files.readString(screen, StandardCharsets.ISO_8859_1).contains(TuiInput.PASTE_ON)) {
                assertThat(System.nanoTime()).as("the TUI starts").isLessThan(deadline);
                assertThat(process.isAlive()).as("the TUI runs").isTrue();
                Thread.sleep(100);
            }
            String[] sent = {
                "\u001b[200~ab\nx\u001b[201~", // a paste: text, its line break too
                "\u001b\u007f",                // Alt-Backspace: deletes "x" (not Esc, then Backspace)
                "\u0001", "\u0018",            // Ctrl-A, Ctrl-X: cut it all
                "\u001a", "\u0019", "\u001a",  // Ctrl-Z, Ctrl-Y, Ctrl-Z: undo, redo, undo (no suspend)
                "\u0016",                      // Ctrl-V: paste the cut text after it (not "literal next")
                "\u0013", "t.query\r",         // Ctrl-S, a name: save
                "\u0011",                      // Ctrl-Q: quit
            };
            for (String key : sent) {
                keys.write(key.getBytes(StandardCharsets.UTF_8));
                keys.flush();
                Thread.sleep(400);
            }
            assertThat(process.waitFor(1, TimeUnit.MINUTES)).as("Ctrl-Q quits").isTrue();
        } finally {
            process.destroyForcibly();
        }
        assertThat(process.exitValue()).isZero();
        assertThat(Files.readString(dir.resolve("t.query"), StandardCharsets.UTF_8)).isEqualTo("ab\nab\n");
        // The terminal was told to stop bracketing pastes on the way out.
        assertThat(Files.readString(screen, StandardCharsets.ISO_8859_1)).contains(TuiInput.PASTE_OFF);
    }
}
