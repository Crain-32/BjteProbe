package dev.crain.bjteprobe.cli;

import dev.crain.bjteprobe.classfile.Inputs;
import dev.crain.bjteprobe.code.input.Input;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipFile;

/**
 * One {@code --sources} path, which is one scan, named by the path's stem ({@code employee-service.jar} →
 * {@code employee-service}, {@code boot-4.2.classpath} → {@code boot-4.2}; a directory by its whole name). Its kind:
 *
 * <ul>
 *   <li>{@link Kind#BOOT_ARCHIVE}: a Spring Boot jar (it has {@code BOOT-INF/}) or war (it has {@code WEB-INF/lib/}
 *       and {@code WEB-INF/classpath.idx}), read by {@link Inputs#archive}, which brings its own libraries.</li>
 *   <li>{@link Kind#WAR}: any other war (named {@code .war}, or with {@code WEB-INF/classes/}, {@code WEB-INF/lib/}
 *       or {@code WEB-INF/web.xml}), as deployed to a servlet container, read by {@link Inputs#war}: {@code WEB-INF/classes} and {@code WEB-INF/lib/*.jar}, with the libraries incomplete, since
 *       the container brings its own jars, so answers they would decide are UNKNOWN.</li>
 *   <li>{@link Kind#CLASSPATH_FILE}: a {@code .classpath} file ({@link ClasspathFile}).</li>
 *   <li>{@link Kind#CLASSES}: a class directory or a plain jar, classes only: its libraries are unknown, so answers
 *       that depend on them are UNKNOWN ({@code librariesComplete(false)}).</li>
 * </ul>
 */
public record Source(Path path, String name, Kind kind, java.util.Optional<ClasspathFile> classpath) {
    /** What a source path is, and so how it is read: see the list above. */
    public enum Kind { BOOT_ARCHIVE, WAR, CLASSPATH_FILE, CLASSES }

    /** What {@code argument} names, resolved against {@code workingDirectory}; a missing or unreadable path is a usage error. */
    public static Source of(String argument, Path workingDirectory) {
        Path path;
        try {
            path = workingDirectory.resolve(argument).normalize();
        } catch (InvalidPathException e) {
            throw new UsageException("--sources: not a path: '" + argument + "'");
        }
        if (!Files.exists(path)) {
            throw new UsageException("--sources: no such file or directory: " + argument);
        }
        if (!Files.isReadable(path)) {
            throw new UsageException("--sources: cannot read " + argument);
        }
        String fileName = path.getFileName() == null ? path.toString() : path.getFileName().toString();
        if (Files.isDirectory(path)) {
            return new Source(path, fileName, Kind.CLASSES, java.util.Optional.empty());
        }
        String name = stem(fileName);
        if (fileName.endsWith(".classpath")) {
            // Read once, here: its mistakes are usage errors before any scan loads, and the scan is what it said then.
            return new Source(path, name, Kind.CLASSPATH_FILE, java.util.Optional.of(ClasspathFile.read(path)));
        }
        try (ZipFile zip = new ZipFile(path.toFile())) {
            boolean boot = zip.stream().anyMatch(entry -> entry.getName().startsWith("BOOT-INF/"));
            boolean webLib = zip.stream().anyMatch(entry -> entry.getName().startsWith("WEB-INF/lib/"));
            // A war: named so, or laid out as one (classes, libraries or a deployment descriptor under WEB-INF/). A jar that
            // merely holds something under WEB-INF/ (web resources, say) keeps its classes at its root: classes only.
            boolean webInf = fileName.toLowerCase(java.util.Locale.ROOT).endsWith(".war") || zip.getEntry("WEB-INF/web.xml") != null
                    || zip.stream().anyMatch(entry -> entry.getName().startsWith("WEB-INF/classes/") || entry.getName().startsWith("WEB-INF/lib/"));
            if (boot || (webLib && zip.getEntry("WEB-INF/classpath.idx") != null)) {
                return new Source(path, name, Kind.BOOT_ARCHIVE, java.util.Optional.empty());
            }
            if (webInf) {
                return new Source(path, name, Kind.WAR, java.util.Optional.empty());
            }
            return new Source(path, name, Kind.CLASSES, java.util.Optional.empty());
        } catch (IOException e) {
            throw new UsageException("--sources: " + argument + " is not a directory, a .classpath file or a jar (" + Main.reason(e) + ")");
        }
    }

    /** The file name without its last extension; a name that is all extension ({@code .classpath}) is kept whole. */
    static String stem(String fileName) {
        int dot = fileName.lastIndexOf('.');
        return dot > 0 ? fileName.substring(0, dot) : fileName;
    }

    /** {@code arguments} as sources, in order; two with the same name are a usage error. */
    public static List<Source> all(List<String> arguments, Path workingDirectory) {
        List<Source> sources = arguments.stream().map(argument -> of(argument, workingDirectory)).toList();
        Map<String, Source> byName = new HashMap<>();
        for (Source source : sources) {
            Source other = byName.putIfAbsent(source.name(), source);
            if (other != null) {
                throw new UsageException("--sources: " + other.path() + " and " + source.path() + " would both be the scan '" + source.name()
                        + "'; each scan is named by its file's stem, so rename one");
            }
        }
        return sources;
    }

    /** The files this source reads: the path, and a {@code .classpath} file's entries. */
    public List<Path> files() {
        List<Path> files = new java.util.ArrayList<>(List.of(path));
        classpath.ifPresent(file -> {
            files.addAll(file.application());
            files.addAll(file.libraries());
        });
        return files;
    }

    /** Opens the input: the caller closes it (through {@link LoadedScan#close}). */
    public Input open() {
        return switch (kind) {
            case BOOT_ARCHIVE -> Inputs.archive(path);
            case WAR -> Inputs.war(path);
            case CLASSPATH_FILE -> classpath.orElseThrow().open();
            case CLASSES -> ClasspathFile.application(Inputs.builder(), path).build();
        };
    }

    /** Opens and loads the scan. Reading failures are I/O errors (exit 2). */
    public LoadedScan load() {
        Input input;
        try {
            input = open();
        } catch (UncheckedIOException e) {
            throw new UsageException("cannot read " + path + ": " + Main.reason(e.getCause()), e);
        }
        return LoadedScan.of(name, input);
    }
}
