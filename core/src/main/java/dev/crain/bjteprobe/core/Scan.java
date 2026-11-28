package dev.crain.bjteprobe.core;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

/**
 * One scanned service: its name, its platform and vocabulary, and the program models other modules add (the code
 * index, ...), looked up by type so this module needs no knowledge of them. Facts about it are extracted and queried
 * by the {@code query} module.
 *
 * <p>The name is the scan's identity, chosen by whoever creates it (the service's name; a test's fixture). Fact ids
 * include it ({@link StableId#of(Scan, String, String...)}), so ids from two scans never collide and a later
 * workspace of scans can link them.
 */
public interface Scan {
    String name();

    Platform platform();

    Vocabulary vocabulary();

    <T> Optional<T> facet(Class<T> type);

    default <T> T require(Class<T> type) {
        return facet(type).orElseThrow(() -> new IllegalStateException("This scan has no " + type.getSimpleName()));
    }

    static Scan of(String name, Platform platform, Vocabulary vocabulary, Map<Class<?>, Object> facets) {
        if (name.isBlank()) {
            throw new IllegalArgumentException("A scan needs a name");
        }
        Map<Class<?>, Object> copy = new LinkedHashMap<>(facets);
        return new Scan() {
            @Override
            public String name() {
                return name;
            }

            @Override
            public Platform platform() {
                return platform;
            }

            @Override
            public Vocabulary vocabulary() {
                return vocabulary;
            }

            @Override
            public <T> Optional<T> facet(Class<T> type) {
                return Optional.ofNullable(copy.get(type)).map(type::cast);
            }

            @Override
            public String toString() {
                return "Scan[" + name + "]";
            }
        };
    }
}
