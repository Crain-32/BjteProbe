package dev.crain.bjteprobe.classfile;

import dev.crain.bjteprobe.code.input.ClassSource;
import dev.crain.bjteprobe.code.input.Input;
import dev.crain.bjteprobe.code.input.Origin;
import dev.crain.bjteprobe.core.Diagnostic;
import dev.crain.bjteprobe.core.Location;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.SequencedSet;
import java.util.SortedMap;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * Opens what a scan reads.
 *
 * <ul>
 *   <li>{@link #builder()}: class directories and jars given one by one, as a build tool sees them.</li>
 *   <li>{@link #archive(Path)}: a built artifact. An executable jar or war that nests its classes and libraries
 *       (under {@code BOOT-INF/} or {@code WEB-INF/}) is unpacked into its application classes and its libraries, in
 *       {@code classpath.idx} order; any other jar is application classes only.</li>
 *   <li>{@link #war(Path)}: a war for a web container (no {@code classpath.idx}): {@code WEB-INF/classes} and
 *       {@code WEB-INF/lib}, with the libraries incomplete, since the container brings its own.</li>
 * </ul>
 */
public final class Inputs {
    private static final Pattern INDEX_LINE = Pattern.compile("^-\\s+\"(.+)\"\\s*$");

    private Inputs() {
    }

    public static Builder builder() {
        return new Builder();
    }

    /** Opens an executable jar or war that nests its libraries, or a plain jar of application classes. */
    public static Input archive(Path path) {
        return archive(path, Path.of(System.getProperty("java.io.tmpdir")));
    }

    /** Like {@link #archive(Path)}, extracting nested jars under {@code tempParent}. */
    public static Input archive(Path path, Path tempParent) {
        ZipFile zip = open(path);
        Opened opened = new Opened();
        opened.tempParent = tempParent;
        opened.zips.add(zip);
        try {
            SortedMap<String, String> manifest = Optional.ofNullable(zip.getEntry("META-INF/MANIFEST.MF"))
                    .map(entry -> ZipSource.mainAttributes(readEntry(zip, entry)))
                    .orElseGet(java.util.TreeMap::new);
            Layout layout = Layout.of(zip, manifest);
            if (layout == null) {
                opened.sources.add(new ZipSource(zip, "", path.getFileName().toString(), Origin.APPLICATION, true));
                return new SimpleInput(opened, false, Optional.empty());
            }
            String classes = manifest.getOrDefault("Spring-Boot-Classes", layout.classes);
            opened.sources.add(new ZipSource(zip, classes, classes.replaceAll("/$", ""), Origin.APPLICATION, false));
            for (String nested : nestedJars(zip, manifest, layout, opened.diagnostics)) {
                nestedSource(zip, nested, opened).ifPresent(opened.sources::add);
            }
            return new SimpleInput(opened, true, Optional.of(manifest));
        } catch (RuntimeException e) {
            opened.close();
            throw e;
        }
    }

    /**
     * Opens a war deployed to a web container, which has no {@code WEB-INF/classpath.idx}: the application classes
     * and resources under {@code WEB-INF/classes/}, then each {@code WEB-INF/lib/*.jar}, in name order (the container's
     * specification gives no order). The libraries are <b>incomplete</b>: the container brings its own jars (the API
     * it implements, and whatever else it provides), which the war doesn't hold, so answers they would decide are
     * UNKNOWN.
     *
     * <p>Only entries directly under {@code WEB-INF/lib/} ending in {@code .jar} are libraries, as a container reads
     * them; anything else there (another file, a subdirectory) is skipped. A {@code WEB-INF/lib-provided/} (an
     * executable war's container jars, which a container ignores) is not read, and an {@code info} diagnostic
     * {@code PROVIDED_LIBRARIES_SKIPPED} says so: deployed, the container's own jars take their place, at versions the
     * war doesn't say ({@link #archive}, for an executable war with its index, reads them as libraries after
     * {@code WEB-INF/lib}). The outer manifest is kept as the launcher manifest when it has {@code Spring-Boot-}
     * attributes (an executable war from a launcher version that wrote no index).
     */
    public static Input war(Path path) {
        return war(path, Path.of(System.getProperty("java.io.tmpdir")));
    }

    /** Like {@link #war(Path)}, extracting nested jars under {@code tempParent}. */
    public static Input war(Path path, Path tempParent) {
        ZipFile zip = open(path);
        Opened opened = new Opened();
        opened.tempParent = tempParent;
        opened.zips.add(zip);
        try {
            SortedMap<String, String> manifest = Optional.ofNullable(zip.getEntry("META-INF/MANIFEST.MF"))
                    .map(entry -> ZipSource.mainAttributes(readEntry(zip, entry)))
                    .orElseGet(java.util.TreeMap::new);
            String classes = Layout.WAR.classes;
            opened.sources.add(new ZipSource(zip, classes, classes.replaceAll("/$", ""), Origin.APPLICATION, false));
            String lib = Layout.WAR.lib;
            List<String> jars = zip.stream()
                    .filter(entry -> !entry.isDirectory())
                    .map(ZipEntry::getName)
                    .filter(name -> name.startsWith(lib) && name.endsWith(".jar") && name.indexOf('/', lib.length()) < 0)
                    .sorted()
                    .toList();
            for (String nested : jars) {
                nestedSource(zip, nested, opened).ifPresent(opened.sources::add);
            }
            if (zip.stream().noneMatch(entry -> entry.getName().startsWith(classes) && entry.getName().endsWith(".class"))) {
                // Every answer about the application would be a confident FALSE: say why.
                boolean atRoot = zip.stream().anyMatch(entry -> entry.getName().endsWith(".class")
                        && !entry.getName().startsWith("WEB-INF/") && !entry.getName().startsWith("META-INF/"));
                opened.diagnostics.add(Diagnostic.warning("NO_APPLICATION_CLASSES", "The war has no classes under " + classes
                        + (atRoot ? ", but has classes outside WEB-INF/, which a container doesn't load" : ""), Location.NOWHERE));
            }
            String provided = Layout.WAR.providedLib;
            if (zip.stream().anyMatch(entry -> entry.getName().startsWith(provided) && entry.getName().length() > provided.length())) {
                opened.diagnostics.add(Diagnostic.info("PROVIDED_LIBRARIES_SKIPPED",
                        "The war's " + provided + " is not read: a container ignores it and brings its own jars, so what they decide is unknown",
                        Location.NOWHERE));
            }
            boolean boot = manifest.keySet().stream().anyMatch(key -> key.startsWith("Spring-Boot-"));
            return new SimpleInput(opened, false, boot ? Optional.of(manifest) : Optional.empty());
        } catch (RuntimeException e) {
            opened.close();
            throw e;
        }
    }

    /** The nested library jars of an executable archive, in classpath order. */
    private static List<String> nestedJars(ZipFile zip, SortedMap<String, String> manifest, Layout layout,
            List<Diagnostic> diagnostics) {
        List<String> directories = new ArrayList<>();
        directories.add(manifest.getOrDefault("Spring-Boot-Lib", layout.lib));
        if (layout.providedLib != null) {
            directories.add(layout.providedLib);
        }
        TreeSet<String> present = new TreeSet<>();
        zip.stream().map(ZipEntry::getName)
                .filter(name -> name.endsWith(".jar") && directories.stream().anyMatch(dir -> name.startsWith(dir) && name.indexOf('/', dir.length()) < 0))
                .forEach(present::add);

        SequencedSet<String> ordered = new LinkedHashSet<>();
        String indexPath = manifest.getOrDefault("Spring-Boot-Classpath-Index", layout.index);
        ZipEntry index = zip.getEntry(indexPath);
        if (index == null) {
            diagnostics.add(Diagnostic.info("NO_CLASSPATH_INDEX",
                    "No " + indexPath + "; libraries are read in name order, which may not be the order the app loads them in",
                    Location.NOWHERE));
        } else {
            for (String line : new String(readEntry(zip, index), StandardCharsets.UTF_8).split("\\R")) {
                Matcher matcher = INDEX_LINE.matcher(line);
                if (matcher.matches()) {
                    String entry = matcher.group(1);
                    // Older launchers' indexes list bare file names; later ones list the path in the archive.
                    String resolved = entry.contains("/") ? entry : manifest.getOrDefault("Spring-Boot-Lib", layout.lib) + entry;
                    if (present.contains(resolved)) {
                        ordered.add(resolved);
                    }
                }
            }
        }
        ordered.addAll(present);
        return List.copyOf(ordered);
    }

    private static Optional<ClassSource> nestedSource(ZipFile outer, String entryName, Opened opened) {
        try {
            if (opened.tempDir == null) {
                opened.tempDir = Files.createTempDirectory(opened.tempParent, "bjteprobe-");
            }
            Path target = opened.tempDir.resolve(String.format("%04d-%s", opened.zips.size(), entryName.substring(entryName.lastIndexOf('/') + 1)));
            try (InputStream in = outer.getInputStream(outer.getEntry(entryName))) {
                Files.copy(in, target, StandardCopyOption.REPLACE_EXISTING);
            }
            ZipFile nested = new ZipFile(target.toFile());
            opened.zips.add(nested);
            return Optional.of(new ZipSource(nested, "", entryName, Origin.LIBRARY, true));
        } catch (IOException e) {
            opened.diagnostics.add(Diagnostic.warning("UNREADABLE_ARCHIVE", "Cannot read nested jar: " + e.getMessage(),
                    Location.resource(outer.getName().substring(outer.getName().lastIndexOf('/') + 1), entryName)));
            return Optional.empty();
        }
    }

    private static ZipFile open(Path path) {
        try {
            return new ZipFile(path.toFile());
        } catch (IOException e) {
            throw new UncheckedIOException("Cannot open archive " + path, e);
        }
    }

    private static byte[] readEntry(ZipFile zip, ZipEntry entry) {
        try (InputStream in = zip.getInputStream(entry)) {
            return in.readAllBytes();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** Where an executable archive keeps its parts. */
    private enum Layout {
        JAR("BOOT-INF/classes/", "BOOT-INF/lib/", null, "BOOT-INF/classpath.idx"),
        WAR("WEB-INF/classes/", "WEB-INF/lib/", "WEB-INF/lib-provided/", "WEB-INF/classpath.idx");

        final String classes;
        final String lib;
        final String providedLib;
        final String index;

        Layout(String classes, String lib, String providedLib, String index) {
            this.classes = classes;
            this.lib = lib;
            this.providedLib = providedLib;
            this.index = index;
        }

        static Layout of(ZipFile zip, SortedMap<String, String> manifest) {
            String classes = manifest.get("Spring-Boot-Classes");
            if (classes != null) {
                return classes.startsWith("WEB-INF/") ? WAR : JAR;
            }
            if (hasEntriesUnder(zip, JAR.classes) || hasEntriesUnder(zip, JAR.lib)) {
                return JAR;
            }
            if (hasEntriesUnder(zip, WAR.classes) || hasEntriesUnder(zip, WAR.lib)) {
                return WAR;
            }
            return null;
        }

        private static boolean hasEntriesUnder(ZipFile zip, String prefix) {
            return zip.stream().anyMatch(entry -> entry.getName().startsWith(prefix));
        }
    }

    /** Class directories and jars given one by one. */
    public static final class Builder {
        private final List<Entry> entries = new ArrayList<>();
        private boolean librariesComplete;

        private Builder() {
        }

        private record Entry(Path path, String name, Origin origin) {
        }

        /** A class directory or jar of application code, named by its path's last three segments. */
        public Builder application(Path path) {
            return application(path, displayName(path));
        }

        public Builder application(Path path, String name) {
            entries.add(new Entry(path, name, Origin.APPLICATION));
            return this;
        }

        /** A library jar (named by its file name) or class directory. */
        public Builder library(Path path) {
            entries.add(new Entry(path, Files.isDirectory(path) ? displayName(path) : path.getFileName().toString(), Origin.LIBRARY));
            return this;
        }

        public Builder libraries(List<Path> paths) {
            paths.forEach(this::library);
            return this;
        }

        /** Declares that the libraries given are all the application runs with. */
        public Builder librariesComplete(boolean complete) {
            this.librariesComplete = complete;
            return this;
        }

        /** Application sources come first, then libraries, each in the order given. */
        public Input build() {
            Opened opened = new Opened();
            try {
                for (Origin origin : List.of(Origin.APPLICATION, Origin.LIBRARY)) {
                    for (Entry entry : entries) {
                        if (entry.origin() != origin) {
                            continue;
                        }
                        if (!Files.exists(entry.path())) {
                            opened.diagnostics.add(Diagnostic.info("MISSING_INPUT", "Nothing at " + entry.name() + "; skipped",
                                    Location.NOWHERE));
                            continue;
                        }
                        if (Files.isDirectory(entry.path())) {
                            opened.sources.add(new DirectorySource(entry.path(), entry.name(), origin));
                        } else {
                            ZipFile zip = open(entry.path());
                            opened.zips.add(zip);
                            opened.sources.add(new ZipSource(zip, "", entry.name(), origin, true));
                        }
                    }
                }
                return new SimpleInput(opened, librariesComplete, Optional.empty());
            } catch (RuntimeException e) {
                opened.close();
                throw e;
            }
        }

        private static String displayName(Path path) {
            int count = path.getNameCount();
            return path.subpath(Math.max(0, count - 3), count).toString().replace(java.io.File.separatorChar, '/');
        }
    }

    /** What an input holds open. */
    private static final class Opened {
        final List<ClassSource> sources = new ArrayList<>();
        final List<ZipFile> zips = new ArrayList<>();
        final List<Diagnostic> diagnostics = new ArrayList<>();
        Path tempParent = Path.of(System.getProperty("java.io.tmpdir"));
        Path tempDir;

        void close() {
            for (ZipFile zip : zips) {
                try {
                    zip.close();
                } catch (IOException ignored) {
                    // Closing is best effort.
                }
            }
            if (tempDir != null) {
                try (Stream<Path> files = Files.walk(tempDir)) {
                    files.sorted(Comparator.reverseOrder()).forEach(file -> file.toFile().delete());
                } catch (IOException ignored) {
                    // The OS cleans the temp directory eventually.
                }
            }
        }
    }

    private record SimpleInput(Opened opened, boolean librariesComplete, Optional<SortedMap<String, String>> launcherManifest)
            implements Input {
        @Override
        public List<ClassSource> sources() {
            return List.copyOf(opened.sources);
        }

        @Override
        public List<Diagnostic> diagnostics() {
            return opened.diagnostics.stream().sorted().toList();
        }

        @Override
        public void close() {
            opened.close();
        }
    }
}
