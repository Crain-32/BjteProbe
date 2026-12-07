package dev.crain.bjteprobe.testkit;

import java.io.IOException;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.stream.Stream;
import java.util.zip.CRC32;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * Builds Spring Boot jars and wars from a fixture's compiled classes and libraries, with the layouts Boot's build
 * plugins produce, without running them; also plain wars and zips. No loader classes are written: the engine never
 * runs an archive.
 */
public final class SyntheticArchives {
    private static final long FIXED_TIME = 315532800000L; // 1980-01-01, as reproducible builds use

    private SyntheticArchives() {
    }

    /** The layout of a Boot archive {@link #bootArchive} writes: its launcher and its root directory. */
    public enum Layout {
        /** Boot 2.x to 3.1: {@code org.springframework.boot.loader.JarLauncher}. */
        CLASSIC_JAR("org.springframework.boot.loader.JarLauncher", "BOOT-INF/"),
        /** Boot 3.2 and later: the launcher is in {@code org.springframework.boot.loader.launch}. */
        LAUNCH_JAR("org.springframework.boot.loader.launch.JarLauncher", "BOOT-INF/"),
        /**
         * An executable war with the Boot 3.2 launcher; the servlet container's jars ({@code tomcat-embed*}) go to
         * {@code WEB-INF/lib-provided}.
         */
        WAR("org.springframework.boot.loader.launch.WarLauncher", "WEB-INF/");

        final String launcher;
        final String root;

        Layout(String launcher, String root) {
            this.launcher = launcher;
            this.root = root;
        }
    }

    /** A variation on a Boot archive's usual contents, for {@link #bootArchive}. */
    public enum Option {
        /** Leave out {@code classpath.idx}, as archives built before Boot 2.3 do. */
        NO_INDEX,
        /** Add a library jar that also contains one of the application's classes, listed first in the index. */
        DUPLICATE_CLASS
    }

    /** Writes {@code <dir>/<fixture>-<layout>.jar|war} for one source set and returns its path. */
    public static Path bootArchive(Fixture fixture, Fixture.SourceSet sourceSet, Layout layout, Path dir, Option... options) {
        Set<Option> chosen = options.length == 0 ? EnumSet.noneOf(Option.class) : EnumSet.of(options[0], options);
        String extension = layout == Layout.WAR ? "war" : "jar";
        Path archive = dir.resolve(fixture.name() + "-" + layout.name().toLowerCase(java.util.Locale.ROOT) + "." + extension);
        String classesDir = layout.root + "classes/";
        String libDir = layout.root + "lib/";
        String providedDir = layout.root + "lib-provided/";

        TreeMap<String, byte[]> entries = new TreeMap<>();
        for (Path classes : sourceSet.classes()) {
            addTree(classes, classesDir, entries);
        }
        addTree(sourceSet.resources(), classesDir, entries);

        List<String> indexed = new ArrayList<>();
        Map<String, byte[]> stored = new TreeMap<>();
        if (chosen.contains(Option.DUPLICATE_CLASS)) {
            String duplicate = libDir + "duplicate-classes-1.0.jar";
            stored.put(duplicate, jarOf(Map.of("fixture/FixtureApplication.class",
                    read(sourceSet.classes().getFirst().resolve("fixture/FixtureApplication.class")))));
            indexed.add(duplicate);
        }
        for (Fixture.Library library : sourceSet.jars()) {
            boolean provided = layout == Layout.WAR && library.artifact().startsWith("tomcat-embed");
            String path = (provided ? providedDir : libDir) + library.path().getFileName();
            stored.put(path, read(library.path()));
            indexed.add(path);
        }

        StringBuilder manifest = new StringBuilder()
                .append("Manifest-Version: 1.0\r\n")
                .append("Main-Class: ").append(layout.launcher).append("\r\n")
                .append("Start-Class: fixture.FixtureApplication\r\n")
                .append("Spring-Boot-Version: ").append(fixture.bootVersion()).append("\r\n")
                .append("Spring-Boot-Classes: ").append(classesDir).append("\r\n")
                .append("Spring-Boot-Lib: ").append(libDir).append("\r\n");
        if (!chosen.contains(Option.NO_INDEX)) {
            String index = layout.root + "classpath.idx";
            manifest.append("Spring-Boot-Classpath-Index: ").append(index).append("\r\n");
            StringBuilder lines = new StringBuilder();
            indexed.forEach(path -> lines.append("- \"").append(path).append("\"\n"));
            entries.put(index, lines.toString().getBytes(StandardCharsets.UTF_8));
        }
        manifest.append("\r\n");

        try (ZipOutputStream out = new ZipOutputStream(Files.newOutputStream(archive))) {
            write(out, "META-INF/MANIFEST.MF", manifest.toString().getBytes(StandardCharsets.UTF_8), false);
            for (var entry : entries.entrySet()) {
                write(out, entry.getKey(), entry.getValue(), false);
            }
            for (var entry : stored.entrySet()) {
                write(out, entry.getKey(), entry.getValue(), true);
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return archive;
    }

    /**
     * Writes {@code archive}: a war as a servlet container deploys it, with no Boot launcher and no
     * {@code classpath.idx}: {@code WEB-INF/web.xml}, the source set's classes and resources under
     * {@code WEB-INF/classes/}, and the libraries {@code keep} accepts under {@code WEB-INF/lib/} (the rest are the
     * container's).
     */
    public static Path plainWar(Fixture.SourceSet sourceSet, Path archive, java.util.function.Predicate<Fixture.Library> keep) {
        TreeMap<String, byte[]> entries = new TreeMap<>();
        entries.put("META-INF/MANIFEST.MF", "Manifest-Version: 1.0\r\n\r\n".getBytes(StandardCharsets.UTF_8));
        entries.put("WEB-INF/web.xml", "<web-app/>\n".getBytes(StandardCharsets.UTF_8));
        for (Path classes : sourceSet.classes()) {
            addTree(classes, "WEB-INF/classes/", entries);
        }
        addTree(sourceSet.resources(), "WEB-INF/classes/", entries);
        for (Fixture.Library library : sourceSet.jars()) {
            if (keep.test(library)) {
                entries.put("WEB-INF/lib/" + library.path().getFileName(), read(library.path()));
            }
        }
        return zip(archive, entries);
    }

    /** Writes {@code archive} holding {@code entries} in name order; a name ending in {@code /} is a directory entry. */
    public static Path zip(Path archive, Map<String, byte[]> entries) {
        try {
            Files.createDirectories(archive.toAbsolutePath().getParent());
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        try (ZipOutputStream out = new ZipOutputStream(Files.newOutputStream(archive))) {
            for (var entry : new TreeMap<>(entries).entrySet()) {
                write(out, entry.getKey(), entry.getValue(), entry.getKey().endsWith(".jar"));
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return archive;
    }

    private static void addTree(Path root, String prefix, Map<String, byte[]> entries) {
        if (!Files.isDirectory(root)) {
            return;
        }
        try (Stream<Path> files = Files.walk(root)) {
            files.filter(Files::isRegularFile).forEach(file ->
                    entries.put(prefix + root.relativize(file).toString().replace(java.io.File.separatorChar, '/'), read(file)));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static byte[] jarOf(Map<String, byte[]> contents) {
        java.io.ByteArrayOutputStream bytes = new java.io.ByteArrayOutputStream();
        try (ZipOutputStream out = new ZipOutputStream(bytes)) {
            for (var entry : new TreeMap<>(contents).entrySet()) {
                write(out, entry.getKey(), entry.getValue(), false);
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return bytes.toByteArray();
    }

    /** Boot stores nested jars uncompressed so they can be read in place. */
    private static void write(ZipOutputStream out, String name, byte[] content, boolean storeUncompressed) throws IOException {
        ZipEntry entry = new ZipEntry(name);
        entry.setTime(FIXED_TIME);
        if (storeUncompressed) {
            CRC32 crc = new CRC32();
            crc.update(content);
            entry.setMethod(ZipEntry.STORED);
            entry.setSize(content.length);
            entry.setCompressedSize(content.length);
            entry.setCrc(crc.getValue());
        }
        out.putNextEntry(entry);
        OutputStream stream = out;
        stream.write(content);
        out.closeEntry();
    }

    private static byte[] read(Path file) {
        try {
            return Files.readAllBytes(file);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
