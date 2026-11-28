package dev.crain.bjteprobe.spring.environment;

import dev.crain.bjteprobe.code.CodeIndex;
import dev.crain.bjteprobe.code.ResourceRef;
import dev.crain.bjteprobe.code.input.Origin;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;

/**
 * What the libraries say about their properties, from {@code META-INF/spring-configuration-metadata.json} and
 * {@code additional-spring-configuration-metadata.json}: here, which are deprecated and what replaced them. This is
 * how renames such as {@code spring.redis.*} → {@code spring.data.redis.*} are known without hand-written tables.
 */
public final class PropertyMetadata {
    private static final List<String> FILES = List.of("META-INF/spring-configuration-metadata.json",
            "META-INF/additional-spring-configuration-metadata.json");

    /** {@code level} is {@code warning} (still bound) or {@code error} (no longer bound). */
    public record Deprecation(String property, String level, Optional<String> replacement, Optional<String> since, String source) {
    }

    private final Map<String, Deprecation> deprecations;

    private PropertyMetadata(Map<String, Deprecation> deprecations) {
        this.deprecations = deprecations;
    }

    public static PropertyMetadata read(CodeIndex index) {
        TreeMap<String, Deprecation> deprecations = new TreeMap<>();
        Yaml json = new Yaml(new SafeConstructor(new LoaderOptions()));
        for (String file : FILES) {
            for (ResourceRef resource : index.resources(file)) {
                if (resource.origin() != Origin.LIBRARY) {
                    continue;
                }
                Object document;
                try {
                    document = json.load(new String(index.read(resource).orElse(new byte[0]), StandardCharsets.UTF_8));
                } catch (RuntimeException malformed) {
                    continue;
                }
                if (!(document instanceof Map<?, ?> root) || !(root.get("properties") instanceof List<?> properties)) {
                    continue;
                }
                for (Object item : properties) {
                    if (item instanceof Map<?, ?> property && property.get("name") instanceof String name
                            && property.get("deprecation") instanceof Map<?, ?> deprecation) {
                        deprecations.putIfAbsent(PropertyKey.canonical(name), new Deprecation(name,
                                String.valueOf(deprecation.containsKey("level") ? deprecation.get("level") : "warning"),
                                Optional.ofNullable(deprecation.get("replacement")).map(String::valueOf),
                                Optional.ofNullable(deprecation.get("since")).map(String::valueOf),
                                resource.source()));
                    }
                }
            }
        }
        return new PropertyMetadata(deprecations);
    }

    public Optional<Deprecation> deprecation(String key) {
        return Optional.ofNullable(deprecations.get(PropertyKey.canonical(key)));
    }
}
