package dev.crain.bjteprobe.testkit;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.TreeMap;

/** The fixture matrix handed to a module's tests by the {@code bjteprobe.fixture-consumer} plugin. */
public final class Fixtures {
    /** The system property that lists the fixture manifests, separated by the path separator. */
    public static final String PROPERTY = "bjteprobe.fixtures";

    private static volatile List<Fixture> all;

    private Fixtures() {
    }

    /** Every fixture, oldest Boot generation first. */
    public static List<Fixture> all() {
        List<Fixture> fixtures = all;
        if (fixtures == null) {
            String property = System.getProperty(PROPERTY);
            if (property == null || property.isBlank()) {
                throw new IllegalStateException("-D" + PROPERTY + " is not set. Apply the bjteprobe.fixture-consumer "
                        + "plugin to this module, and run tests through Gradle (or with Gradle as the IDE's test runner).");
            }
            fixtures = Arrays.stream(property.split(java.io.File.pathSeparator))
                    .map(Path::of)
                    .map(Fixtures::read)
                    .sorted(Comparator.comparing(Fixture::bootMajor).thenComparing(Fixture::name))
                    .toList();
            all = fixtures;
        }
        return fixtures;
    }

    /** The fixture {@code name}; a {@link NoSuchElementException} if there is none. */
    public static Fixture named(String name) {
        return all().stream()
                .filter(fixture -> fixture.name().equals(name))
                .findFirst()
                .orElseThrow(() -> new NoSuchElementException("No fixture " + name + "; there are " + all()));
    }

    static Fixture read(Path manifest) {
        Map<String, String> entries = new TreeMap<>();
        try {
            for (String line : Files.readAllLines(manifest)) {
                if (line.isBlank() || line.startsWith("#")) {
                    continue;
                }
                int equals = line.indexOf('=');
                entries.put(line.substring(0, equals), line.substring(equals + 1));
            }
        } catch (IOException e) {
            throw new UncheckedIOException("Cannot read fixture manifest " + manifest, e);
        }
        Map<String, Fixture.SourceSet> sourceSets = new LinkedHashMap<>();
        for (String name : entries.get("sourceSets").split(",")) {
            String prefix = "sourceSet." + name + ".";
            List<Path> classes = Arrays.stream(entries.get(prefix + "classes").split(",")).map(Path::of).toList();
            List<Fixture.Library> libraries = new ArrayList<>();
            entries.forEach((key, value) -> {
                if (key.startsWith(prefix + "library.")) {
                    int tab = value.indexOf('\t');
                    libraries.add(new Fixture.Library(value.substring(0, tab), Path.of(value.substring(tab + 1))));
                }
            });
            sourceSets.put(name, new Fixture.SourceSet(name,
                    Integer.parseInt(entries.get(prefix + "release")),
                    Boolean.parseBoolean(entries.get(prefix + "parameters")),
                    classes,
                    Path.of(entries.get(prefix + "resources")),
                    libraries,
                    entries.get(prefix + "fingerprint")));
        }
        return new Fixture(entries.get("name"), entries.get("bootVersion"), sourceSets);
    }
}
