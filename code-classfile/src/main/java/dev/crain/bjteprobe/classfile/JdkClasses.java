package dev.crain.bjteprobe.classfile;

import java.io.IOException;
import java.net.URI;
import java.nio.file.FileSystem;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Stream;

/**
 * Class files of the JDK the engine runs on, read through the {@code jrt:} file system. Unlike a class loader, this
 * never sees the engine's own classpath, so a library the engine happens to use can't stand in for a missing one.
 */
final class JdkClasses {
    private static final FileSystem JRT = FileSystems.getFileSystem(URI.create("jrt:/"));

    /** Package (with dots) → the modules that contain it. */
    private final Map<String, List<String>> modules = new ConcurrentHashMap<>();

    Optional<byte[]> read(String internalName) {
        int slash = internalName.lastIndexOf('/');
        if (slash < 0) {
            return Optional.empty();
        }
        String packageName = internalName.substring(0, slash).replace('/', '.');
        for (String module : modules.computeIfAbsent(packageName, JdkClasses::modulesOf)) {
            Path file = JRT.getPath("/modules", module, internalName + ".class");
            if (Files.isRegularFile(file)) {
                try {
                    return Optional.of(Interrupts.readAllBytes(file));
                } catch (IOException e) {
                    return Optional.empty();
                }
            }
        }
        return Optional.empty();
    }

    private static List<String> modulesOf(String packageName) {
        Path packages = JRT.getPath("/packages", packageName);
        if (!Files.isDirectory(packages)) {
            return List.of();
        }
        try (Stream<Path> links = Files.list(packages)) {
            return links.map(link -> link.getFileName().toString()).sorted().toList();
        } catch (IOException e) {
            return List.of();
        }
    }
}
