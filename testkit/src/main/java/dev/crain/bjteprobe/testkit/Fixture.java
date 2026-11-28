package dev.crain.bjteprobe.testkit;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;

/**
 * One entry of the version matrix: a small Spring app compiled against one Spring Boot generation.
 * Read from the manifest that build-logic's {@code bjteprobe.fixture} plugin writes.
 */
public record Fixture(String name, String bootVersion, Map<String, SourceSet> sourceSets) {
    public Fixture {
        sourceSets = java.util.Collections.unmodifiableMap(new java.util.LinkedHashMap<>(sourceSets));
    }

    public SourceSet main() {
        return sourceSet("main");
    }

    public SourceSet sourceSet(String name) {
        SourceSet sourceSet = sourceSets.get(name);
        if (sourceSet == null) {
            throw new NoSuchElementException(this.name + " has no source set " + name + "; it has " + sourceSets.keySet());
        }
        return sourceSet;
    }

    /** The Boot major version: 2, 3 or 4. */
    public int bootMajor() {
        return Integer.parseInt(bootVersion.substring(0, bootVersion.indexOf('.')));
    }

    /** Shown as the parameterized test's name. */
    @Override
    public String toString() {
        return name;
    }

    /** A compiled source set and the libraries Gradle resolved for it, in classpath order. */
    public record SourceSet(String name, int release, boolean parameters, List<Path> classes, Path resources,
            List<Library> libraries, String fingerprint) {
        public SourceSet {
            classes = List.copyOf(classes);
            libraries = List.copyOf(libraries);
        }

        /** Library jars only, without other source sets' outputs. */
        public List<Library> jars() {
            return libraries.stream().filter(library -> !library.isLocal()).toList();
        }

        public Library library(String group, String artifact) {
            return jars().stream()
                    .filter(library -> library.group().equals(group) && library.artifact().equals(artifact))
                    .findFirst()
                    .orElseThrow(() -> new NoSuchElementException(group + ":" + artifact + " is not on " + name + "'s classpath"));
        }
    }

    /** {@code coordinates} is {@code group:artifact:version} for a module, {@code local:name} for another source set's output. */
    public record Library(String coordinates, Path path) {
        public boolean isLocal() {
            return coordinates.startsWith("local:") || coordinates.startsWith("project:");
        }

        public String group() {
            return part(0);
        }

        public String artifact() {
            return part(1);
        }

        public String version() {
            return part(2);
        }

        private String part(int index) {
            String[] parts = coordinates.split(":");
            return index < parts.length ? parts[index] : "";
        }
    }
}
