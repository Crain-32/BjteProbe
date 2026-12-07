package dev.crain.bjteprobe.classfile;

import dev.crain.bjteprobe.code.input.ArtifactInfo;
import dev.crain.bjteprobe.code.input.ClassSource;
import dev.crain.bjteprobe.code.input.Origin;
import dev.crain.bjteprobe.code.input.PomCoordinates;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.Properties;
import java.util.SortedSet;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.jar.Attributes;
import java.util.jar.Manifest;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * The entries of a zip file under a prefix: a whole jar ({@code prefix} empty), or {@code BOOT-INF/classes/} of an
 * executable jar. Does not own the zip file; {@link Inputs} closes it.
 */
final class ZipSource implements ClassSource {
    private final ZipFile zip;
    private final String prefix;
    private final String name;
    private final Origin origin;
    private final Optional<ArtifactInfo> artifact;
    private final SortedSet<String> classNames = new TreeSet<>();
    private final SortedSet<String> resources = new TreeSet<>();

    ZipSource(ZipFile zip, String prefix, String name, Origin origin, boolean describeArtifact) {
        this.zip = zip;
        this.prefix = prefix;
        this.name = name;
        this.origin = origin;
        zip.stream().filter(entry -> !entry.isDirectory() && entry.getName().startsWith(prefix)).forEach(entry -> {
            String path = entry.getName().substring(prefix.length());
            if (isClass(path)) {
                classNames.add(path.substring(0, path.length() - ".class".length()));
            } else if (!path.startsWith("META-INF/versions/")) {
                resources.add(path);
            }
        });
        this.artifact = describeArtifact ? Optional.of(describe()) : Optional.empty();
    }

    /** Class files outside multi-release overlays. {@code module-info} is metadata, not a type. */
    static boolean isClass(String path) {
        return path.endsWith(".class") && !path.startsWith("META-INF/") && !path.endsWith("module-info.class");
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
        return artifact;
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
        ZipEntry entry = zip.getEntry(prefix + path);
        if (entry == null) {
            return Optional.empty();
        }
        try (InputStream in = zip.getInputStream(entry)) {
            return Optional.of(in.readAllBytes());
        } catch (IOException e) {
            return Optional.empty();
        }
    }

    private ArtifactInfo describe() {
        TreeMap<String, String> attributes = new TreeMap<>();
        TreeMap<String, java.util.SortedMap<String, String>> sections = new TreeMap<>();
        resource("META-INF/MANIFEST.MF").ifPresent(bytes -> {
            attributes.putAll(mainAttributes(bytes));
            sections.putAll(namedSections(bytes));
        });
        List<PomCoordinates> poms = new ArrayList<>();
        for (String path : resources) {
            if (path.startsWith("META-INF/maven/") && path.endsWith("/pom.properties")) {
                resource(path).ifPresent(bytes -> {
                    Properties properties = new Properties();
                    try {
                        properties.load(new ByteArrayInputStream(bytes));
                    } catch (IOException e) {
                        throw new UncheckedIOException(e);
                    }
                    poms.add(new PomCoordinates(properties.getProperty("groupId", ""), properties.getProperty("artifactId", ""),
                            properties.getProperty("version", ""), path));
                });
            }
        }
        String fileName = name.substring(name.lastIndexOf('/') + 1);
        return new ArtifactInfo(fileName, attributes, sections, poms);
    }

    static TreeMap<String, String> mainAttributes(byte[] manifestBytes) {
        TreeMap<String, String> attributes = new TreeMap<>();
        try {
            Manifest manifest = new Manifest(new ByteArrayInputStream(manifestBytes));
            for (var entry : manifest.getMainAttributes().entrySet()) {
                attributes.put(((Attributes.Name) entry.getKey()).toString(), String.valueOf(entry.getValue()).strip());
            }
        } catch (IOException malformed) {
            // A manifest that doesn't parse says nothing; the file name may still identify the artifact.
        }
        return attributes;
    }

    static TreeMap<String, java.util.SortedMap<String, String>> namedSections(byte[] manifestBytes) {
        TreeMap<String, java.util.SortedMap<String, String>> sections = new TreeMap<>();
        try {
            Manifest manifest = new Manifest(new ByteArrayInputStream(manifestBytes));
            manifest.getEntries().forEach((section, values) -> {
                TreeMap<String, String> attributes = new TreeMap<>();
                values.forEach((key, value) -> attributes.put(key.toString(), String.valueOf(value).strip()));
                sections.put(section, attributes);
            });
        } catch (IOException malformed) {
            // See mainAttributes.
        }
        return sections;
    }

    @Override
    public String toString() {
        return name;
    }
}
