package dev.crain.bjteprobe.cli;

import java.io.BufferedOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;

/**
 * Where results go: {@code --output-file}, or standard output. Text is written as UTF-8 whatever the platform's
 * encoding. A file that can't be created or written is an I/O error (exit 2), reported when it happens.
 */
public final class Output implements AutoCloseable {
    private final OutputStream stream;
    private final String name;
    private final boolean owned;

    private Output(OutputStream stream, String name, boolean owned) {
        this.stream = stream;
        this.name = name;
        this.owned = owned;
    }

    /** Opens (creating or truncating) {@code file} relative to {@code cwd}, or wraps {@code stdout}. */
    public static Output open(Optional<String> file, Path cwd, PrintStream stdout) {
        if (file.isEmpty()) {
            return new Output(stdout, "standard output", false);
        }
        Path path = Main.resolve(cwd, file.get(), "--output-file");
        if (Files.isDirectory(path)) {
            throw new UsageException("--output-file: " + file.get() + " is a directory");
        }
        try {
            return new Output(new BufferedOutputStream(Files.newOutputStream(path)), file.get(), true);
        } catch (IOException e) {
            throw new UsageException("--output-file: cannot write " + file.get() + ": " + Main.reason(e));
        }
    }

    /** Writes to {@code stream}, which the caller owns (the TUI's results pane), named {@code name} in errors. */
    public static Output to(OutputStream stream, String name) {
        return new Output(stream, name, false);
    }

    /** {@code text} as it is. */
    public void text(String text) {
        try {
            stream.write(text.getBytes(StandardCharsets.UTF_8));
        } catch (IOException e) {
            throw failed(e);
        }
        if (stream instanceof PrintStream print && print.checkError()) {
            throw new UsageException("cannot write to " + name);
        }
    }

    /** One line, and its line break. */
    public void line(String line) {
        text(line + "\n");
    }

    private UsageException failed(IOException e) {
        return new UsageException("cannot write to " + name + ": " + Main.reason(e), e);
    }

    @Override
    public void close() {
        try {
            if (owned) {
                stream.close();
            } else {
                stream.flush();
                if (stream instanceof PrintStream print && print.checkError()) {
                    throw new UsageException("cannot write to " + name);
                }
            }
        } catch (IOException e) {
            throw failed(e);
        }
    }
}
