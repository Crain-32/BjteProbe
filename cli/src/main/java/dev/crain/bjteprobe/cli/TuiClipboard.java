package dev.crain.bjteprobe.cli;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

/**
 * Where the TUI's copy and cut go. Every copy is kept for Ctrl-V in the session, and sent to the system clipboard two
 * ways: as an OSC 52 sequence to the terminal (which works over ssh and in most terminals that allow it), and, in a
 * local session, through the platform's clipboard command when one is installed ({@code pbcopy} on macOS,
 * {@code wl-copy} under Wayland, {@code xclip} or {@code xsel} under X). {@link #copy} says which happened.
 */
final class TuiClipboard {
    /** xterm's limit on an OSC 52 sequence; terminals refuse longer ones. */
    static final int OSC52_LIMIT = 100_000;

    /** A clipboard command: its name, as the status line says it, and its command line. */
    record Tool(String name, List<String> command) {
    }

    private final Consumer<String> terminal;
    private final Optional<Tool> tool;
    private String copied = "";

    /** Copies to {@code terminal} (OSC 52) and to {@code tool} when there is one. */
    TuiClipboard(Consumer<String> terminal, Optional<Tool> tool) {
        this.terminal = terminal;
        this.tool = tool;
    }

    /** The system's clipboard: OSC 52 to {@code terminal}, and the platform's command when the session is local. */
    static TuiClipboard system(Consumer<String> terminal) {
        return new TuiClipboard(terminal, tool(System.getenv(), System.getProperty("os.name", ""),
                TuiClipboard::onPath));
    }

    /**
     * The clipboard command for a session with environment {@code env} on {@code os}, of those {@code installed} finds;
     * none over ssh, where it would fill the remote machine's clipboard rather than the user's.
     */
    static Optional<Tool> tool(Map<String, String> env, String os, java.util.function.Predicate<String> installed) {
        if (env.containsKey("SSH_CONNECTION") || env.containsKey("SSH_TTY") || env.containsKey("SSH_CLIENT")) {
            return Optional.empty();
        }
        List<Tool> candidates = new ArrayList<>();
        if (os.toLowerCase(Locale.ROOT).contains("mac")) {
            candidates.add(new Tool("pbcopy", List.of("pbcopy")));
        }
        if (env.containsKey("WAYLAND_DISPLAY")) {
            candidates.add(new Tool("wl-copy", List.of("wl-copy")));
        }
        if (env.containsKey("DISPLAY")) {
            candidates.add(new Tool("xclip", List.of("xclip", "-selection", "clipboard")));
            candidates.add(new Tool("xsel", List.of("xsel", "--clipboard", "--input")));
        }
        return candidates.stream().filter(candidate -> installed.test(candidate.command().getFirst())).findFirst();
    }

    private static boolean onPath(String command) {
        String path = System.getenv("PATH");
        if (path == null) {
            return false;
        }
        for (String dir : path.split(java.io.File.pathSeparator)) {
            if (!dir.isEmpty() && Files.isExecutable(Path.of(dir, command))) {
                return true;
            }
        }
        return false;
    }

    /** What was copied or cut last in this session; empty if nothing. */
    String copied() {
        return copied;
    }

    /**
     * Copies {@code text}; returns what happened, for the status line ({@code copied 3 lines (57 characters): ...}).
     */
    String copy(String text) {
        copied = text;
        List<String> ways = new ArrayList<>();
        String problem = "";
        if (tool.isPresent()) {
            Optional<String> failed = run(tool.get(), text);
            if (failed.isEmpty()) {
                ways.add(tool.get().name());
            } else {
                problem = "; " + tool.get().name() + " failed: " + failed.get();
            }
        }
        byte[] bytes = text.getBytes(StandardCharsets.UTF_8);
        String encoded = Base64.getEncoder().encodeToString(bytes);
        if (encoded.length() <= OSC52_LIMIT) {
            terminal.accept(osc52(encoded));
            ways.add(ways.isEmpty() ? "OSC 52 to the terminal (if nothing arrives, the terminal doesn't allow OSC 52)"
                    : "OSC 52 to the terminal");
        } else {
            problem += "; too long for OSC 52";
        }
        String what = describe(text);
        if (ways.isEmpty()) {
            return "copied " + what + " for Ctrl-V here only" + problem;
        }
        return "copied " + what + ": " + String.join(", and ", ways) + problem;
    }

    /** {@code 3 lines (57 characters)}, or {@code 57 characters}. */
    static String describe(String text) {
        long lines = text.chars().filter(c -> c == '\n').count() + (text.endsWith("\n") || text.isEmpty() ? 0 : 1);
        String characters = text.length() + (text.length() == 1 ? " character" : " characters");
        return lines > 1 ? lines + " lines (" + characters + ")" : characters;
    }

    /** The OSC 52 sequence that sets the clipboard to {@code base64}. */
    static String osc52(String base64) {
        return "\u001b]52;c;" + base64 + "\u0007";
    }

    /**
     * Gives {@code text} to {@code tool} on its standard input, from a thread of its own, and waits at most two seconds
     * for it, so a tool that hangs never holds the screen.
     */
    private static Optional<String> run(Tool tool, String text) {
        try {
            Process process = new ProcessBuilder(tool.command()).redirectErrorStream(true)
                    .redirectOutput(ProcessBuilder.Redirect.DISCARD).start();
            Thread writer = new Thread(() -> {
                try (OutputStream in = process.getOutputStream()) {
                    in.write(text.getBytes(StandardCharsets.UTF_8));
                } catch (IOException e) {
                    // the exit status says what went wrong
                }
            }, "bprobe clipboard");
            writer.setDaemon(true);
            writer.start();
            if (!process.waitFor(2, TimeUnit.SECONDS)) {
                if (writer.isAlive()) {
                    process.destroyForcibly();
                    return Optional.of("it didn't take the text within 2 s");
                }
                // wl-copy and xclip may stay to serve the clipboard; they have the text.
                return Optional.empty();
            }
            return process.exitValue() == 0 ? Optional.empty() : Optional.of("exit " + process.exitValue());
        } catch (IOException e) {
            return Optional.of(Main.reason(e));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return Optional.of("interrupted");
        }
    }
}
