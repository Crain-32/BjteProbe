package dev.crain.bjteprobe.classfile;

import dev.crain.bjteprobe.code.input.ArtifactInfo;
import dev.crain.bjteprobe.code.input.ClassSource;
import dev.crain.bjteprobe.code.input.Origin;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collections;
import java.util.Optional;
import java.util.SortedSet;
import java.util.TreeSet;
import java.util.stream.Stream;

/** A directory of class files and resources, such as {@code build/classes/java/main}. */
final class DirectorySource implements ClassSource {
    private final Path root;
    private final String name;
    private final Origin origin;
    private final SortedSet<String> classNames = new TreeSet<>();
    private final SortedSet<String> resources = new TreeSet<>();

    DirectorySource(Path root, String name, Origin origin) {
        this.root = root;
        this.name = name;
        this.origin = origin;
        if (Files.isDirectory(root)) {
            try (Stream<Path> files = Files.walk(root)) {
                files.filter(Files::isRegularFile).forEach(file -> {
                    String path = root.relativize(file).toString().replace(java.io.File.separatorChar, '/');
                    if (ZipSource.isClass(path)) {
                        classNames.add(path.substring(0, path.length() - ".class".length()));
                    } else if (!path.startsWith("META-INF/versions/")) {
                        resources.add(path);
                    }
                });
            } catch (IOException e) {
                throw new UncheckedIOException("Cannot list " + root, e);
            }
        }
    }

    @Override
    public String name() {
        return name;
    }

    @Override
    public Origin origin() {
        return origin;
    }

    @Override
    public Optional<ArtifactInfo> artifact() {
        return Optional.empty();
    }

    @Override
    public SortedSet<String> classNames() {
        return Collections.unmodifiableSortedSet(classNames);
    }

    @Override
    public Optional<byte[]> classBytes(String internalName) {
        return classNames.contains(internalName) ? read(internalName + ".class") : Optional.empty();
    }

    @Override
    public SortedSet<String> resources() {
        return Collections.unmodifiableSortedSet(resources);
    }

    @Override
    public Optional<byte[]> resource(String path) {
        return resources.contains(path) ? read(path) : Optional.empty();
    }

    private Optional<byte[]> read(String path) {
        try {
            return Optional.of(Interrupts.readAllBytes(root.resolve(path)));
        } catch (IOException e) {
            return Optional.empty();
        }
    }

    @Override
    public String toString() {
        return name;
    }
}
