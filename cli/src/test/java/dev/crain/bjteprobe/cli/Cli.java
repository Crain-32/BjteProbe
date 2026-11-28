package dev.crain.bjteprobe.cli;

import dev.crain.bjteprobe.testkit.Fixture;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/** Runs {@link Main#run} as a test would run the command, and writes fixtures' {@code .classpath} files. */
final class Cli {
    private Cli() {
    }

    /** What a run gave: its exit status, standard output and standard error, as UTF-8. */
    record Ran(int status, String out, String err) {
    }

    static Ran run(Path cwd, String stdin, String... args) {
        return run(new Main.Environment(cwd, false), stdin, args);
    }

    static Ran run(Main.Environment environment, String stdin, String... args) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ByteArrayOutputStream err = new ByteArrayOutputStream();
        int status = Main.run(args, new ByteArrayInputStream(stdin.getBytes(StandardCharsets.UTF_8)),
                new PrintStream(out, true, StandardCharsets.UTF_8), new PrintStream(err, true, StandardCharsets.UTF_8), environment);
        return new Ran(status, out.toString(StandardCharsets.UTF_8), err.toString(StandardCharsets.UTF_8));
    }

    /** The scan name a fixture's source set has in the goldens: {@code boot-4.2}, or {@code boot-4.2-reactive}. */
    static String scanName(Fixture fixture, String sourceSet) {
        return sourceSet.equals("main") ? fixture.name() : fixture.name() + "-" + sourceSet;
    }

    /**
     * Writes {@code <dir>/<scan name>.classpath} for one source set, as {@code FixtureScan.of} builds its scan: each
     * class directory, the resources, then every library in classpath order (so the libraries are complete).
     */
    static Path classpath(Fixture fixture, String sourceSet, Path dir) {
        Fixture.SourceSet set = fixture.sourceSet(sourceSet);
        List<String> lines = new ArrayList<>();
        lines.add("# " + fixture.name() + " " + sourceSet + ", from its fixture manifest");
        set.classes().forEach(classes -> lines.add("classes=" + classes));
        lines.add("resources=" + set.resources());
        set.libraries().forEach(library -> lines.add("lib=" + library.path()));
        Path file = dir.resolve(scanName(fixture, sourceSet) + ".classpath");
        try {
            Files.createDirectories(dir);
            Files.write(file, lines, StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return file;
    }

    static Path write(Path file, String text) {
        try {
            Files.createDirectories(file.toAbsolutePath().getParent());
            Files.writeString(file, text, StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return file;
    }

    static String read(Path file) {
        try {
            return Files.readString(file, StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
