package dev.crain.bjteprobe.cli;

import dev.crain.bjteprobe.classfile.Inputs;
import dev.crain.bjteprobe.code.input.Input;
import java.io.File;
import java.io.IOException;
import java.nio.charset.MalformedInputException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * A {@code .classpath} file: one scan's application classes and libraries, one {@code key=path} per line.
 *
 * <pre>
 * # comments and blank lines are skipped
 * classes=build/classes/java/main          a class directory or jar of application code; several may be joined with ':'
 * resources=build/resources/main           application resources (read as application code, as Boot does)
 * lib=/home/me/.m2/.../spring-web-6.2.jar  a library jar or class directory, in classpath order
 * </pre>
 *
 * A relative path is relative to the {@code .classpath} file's directory. With at least one {@code lib=} line the
 * libraries are complete ({@code librariesComplete(true)}): they are all the application runs with, as for the test
 * fixtures and the performance harness's projects; with none, the scan is classes-only and what depends on libraries is
 * UNKNOWN. A {@code classes=} or {@code resources=} path that doesn't exist is skipped, as the engine skips it
 * ({@code MISSING_INPUT}); a missing {@code lib=} is an error, since the libraries would be claimed complete without
 * it. Any other key is an error.
 */
public record ClasspathFile(Path file, List<Path> application, List<Path> libraries) {
    public ClasspathFile {
        application = List.copyOf(application);
        libraries = List.copyOf(libraries);
    }

    /** Reads {@code file}; a mistake in it, or a file that can't be read, is a {@link UsageException}. */
    public static ClasspathFile read(Path file) {
        List<String> lines;
        try {
            lines = Files.readAllLines(file, StandardCharsets.UTF_8);
        } catch (MalformedInputException e) {
            throw new UsageException(file + " is not UTF-8 text");
        } catch (IOException e) {
            throw new UsageException("cannot read " + file + ": " + Main.reason(e));
        }
        Path dir = file.toAbsolutePath().getParent();
        List<Path> application = new ArrayList<>();
        List<Path> libraries = new ArrayList<>();
        for (int n = 0; n < lines.size(); n++) {
            String line = lines.get(n).strip();
            if (n == 0 && line.startsWith("\uFEFF")) {
                line = line.substring(1).strip();
            }
            if (line.isEmpty() || line.startsWith("#")) {
                continue;
            }
            String where = file + ":" + (n + 1);
            int equals = line.indexOf('=');
            if (equals < 0) {
                throw new UsageException(where + ": expected key=path (classes=, resources= or lib=), found '" + line + "'");
            }
            String key = line.substring(0, equals).strip();
            String value = line.substring(equals + 1).strip();
            if (value.isEmpty()) {
                throw new UsageException(where + ": " + key + "= has no path");
            }
            switch (key) {
                case "classes" -> {
                    for (String part : value.split(File.pathSeparator)) {
                        if (!part.isBlank()) {
                            application.add(resolve(dir, part.strip(), where));
                        }
                    }
                }
                case "resources" -> application.add(resolve(dir, value, where));
                case "lib" -> {
                    Path library = resolve(dir, value, where);
                    if (!Files.exists(library)) {
                        throw new UsageException(where + ": no library at " + library);
                    }
                    libraries.add(library);
                }
                default -> throw new UsageException(where + ": unknown key '" + key + "'; a .classpath has classes=, resources= and lib= lines");
            }
        }
        return new ClasspathFile(file, application, libraries);
    }

    private static Path resolve(Path dir, String path, String where) {
        try {
            return dir.resolve(path).normalize();
        } catch (InvalidPathException e) {
            throw new UsageException(where + ": not a path: '" + path + "'");
        }
    }

    /**
     * Adds an application entry named as {@link Inputs.Builder#application(Path)} names it (its last three segments),
     * except a path with no segments ({@code /}), which that method can't name, and which is named {@code /}.
     */
    static Inputs.Builder application(Inputs.Builder builder, Path path) {
        return path.getNameCount() == 0 ? builder.application(path, path.toString()) : builder.application(path);
    }

    /** The scan's input: application entries first, then libraries, each in file order. */
    public Input open() {
        Inputs.Builder builder = Inputs.builder();
        application.forEach(path -> application(builder, path));
        libraries.forEach(builder::library);
        builder.librariesComplete(!libraries.isEmpty());
        return builder.build();
    }
}
