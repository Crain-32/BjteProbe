package dev.crain.bjteprobe.spring.environment;

import dev.crain.bjteprobe.code.CodeIndex;
import dev.crain.bjteprobe.code.ResourceRef;
import dev.crain.bjteprobe.code.input.Origin;
import dev.crain.bjteprobe.core.Location;
import dev.crain.bjteprobe.core.Scan;
import dev.crain.bjteprobe.core.StableId;
import dev.crain.bjteprobe.core.Tri;
import java.io.IOException;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Properties;
import java.util.SortedMap;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;
import org.yaml.snakeyaml.nodes.MappingNode;
import org.yaml.snakeyaml.nodes.Node;
import org.yaml.snakeyaml.nodes.NodeTuple;
import org.yaml.snakeyaml.nodes.ScalarNode;
import org.yaml.snakeyaml.nodes.SequenceNode;
import org.yaml.snakeyaml.nodes.Tag;

/** Reads Boot's configuration files from the classpath into documents. */
final class ConfigFiles {
    /** classpath:/ and classpath:/config/, lowest precedence first. */
    private static final List<String> LOCATIONS = List.of("", "config/");
    /** In one location, .properties beats YAML. */
    private static final List<String> EXTENSIONS = List.of("yml", "yaml", "properties");
    private static final Pattern PROFILE_FILE = Pattern.compile("application-(.+)\\.(yml|yaml|properties)");
    private static final Pattern PROPERTIES_SEPARATOR = Pattern.compile("^[#!]---\\s*$", Pattern.MULTILINE);

    private ConfigFiles() {
    }

    /** Every document, lowest precedence first: non-profile files, then profile-specific files by profile name. */
    static List<ConfigDocument> read(Scan scan, CodeIndex index, java.util.Set<String> activationKeys) {
        List<ConfigDocument> documents = new ArrayList<>();
        for (String location : LOCATIONS) {
            for (String extension : EXTENSIONS) {
                first(index, location + "application." + extension)
                        .ifPresent(resource -> documents.addAll(parse(scan, index, resource, Optional.empty(), activationKeys)));
            }
        }
        TreeSet<String> profiles = new TreeSet<>();
        for (String location : LOCATIONS) {
            for (ResourceRef resource : index.resourcesUnder(location + "application-", Origin.APPLICATION)) {
                Matcher matcher = PROFILE_FILE.matcher(resource.path().substring(location.length()));
                if (matcher.matches()) {
                    profiles.add(matcher.group(1));
                }
            }
        }
        for (String profile : profiles) {
            for (String location : LOCATIONS) {
                for (String extension : EXTENSIONS) {
                    first(index, location + "application-" + profile + "." + extension)
                            .ifPresent(resource -> documents.addAll(parse(scan, index, resource, Optional.of(profile), activationKeys)));
                }
            }
        }
        return documents;
    }

    /** {@code classpath:} resources resolve to the first source that has them. */
    private static Optional<ResourceRef> first(CodeIndex index, String path) {
        List<ResourceRef> found = index.resources(path);
        return found.isEmpty() ? Optional.empty() : Optional.of(found.getFirst());
    }

    private static List<ConfigDocument> parse(Scan scan, CodeIndex index, ResourceRef resource, Optional<String> profile, java.util.Set<String> activationKeys) {
        String text = new String(index.read(resource).orElse(new byte[0]), StandardCharsets.UTF_8);
        List<SortedMap<String, PropertyEntry>> raw = resource.path().endsWith(".properties")
                ? properties(text, resource)
                : yaml(text, resource);
        List<ConfigDocument> documents = new ArrayList<>();
        for (int i = 0; i < raw.size(); i++) {
            SortedMap<String, PropertyEntry> entries = raw.get(i);
            List<String> activation = new ArrayList<>();
            for (String key : activationKeys) {
                PropertyEntry entry = entries.get(PropertyKey.canonical(key));
                if (entry != null) {
                    for (String expression : entry.value().split(",")) {
                        if (!expression.isBlank()) {
                            activation.add(expression.strip());
                        }
                    }
                }
                // Lists in YAML flatten to key[0], key[1].
                for (var indexed : entries.entrySet()) {
                    if (indexed.getKey().startsWith(PropertyKey.canonical(key) + "[")) {
                        activation.add(indexed.getValue().value().strip());
                    }
                }
            }
            documents.add(new ConfigDocument(StableId.of(scan, "configDocument", resource.path(), Integer.toString(i)), resource.path(), i,
                    profile, activation, Tri.FALSE, entries));
        }
        return documents;
    }

    private static List<SortedMap<String, PropertyEntry>> properties(String text, ResourceRef resource) {
        List<SortedMap<String, PropertyEntry>> documents = new ArrayList<>();
        String[] lines = text.split("\\R", -1);
        int offset = 0;
        for (String part : PROPERTIES_SEPARATOR.split(text, -1)) {
            Properties properties = new Properties();
            try {
                properties.load(new StringReader(part));
            } catch (IOException | IllegalArgumentException malformed) {
                continue;
            }
            TreeMap<String, PropertyEntry> entries = new TreeMap<>();
            int firstLine = offset;
            for (String key : properties.stringPropertyNames()) {
                int line = lineOf(lines, key, firstLine);
                entries.put(PropertyKey.canonical(key), new PropertyEntry(key, properties.getProperty(key),
                        Location.resource(resource.source(), resource.path(), line)));
            }
            documents.add(entries);
            offset += part.split("\\R", -1).length;
        }
        return documents;
    }

    private static int lineOf(String[] lines, String key, int from) {
        for (int i = from; i < lines.length; i++) {
            String line = lines[i].stripLeading();
            if (line.startsWith(key) && line.length() > key.length() && "=: \t".indexOf(line.charAt(key.length())) >= 0) {
                return i + 1;
            }
        }
        return 0;
    }

    private static List<SortedMap<String, PropertyEntry>> yaml(String text, ResourceRef resource) {
        List<SortedMap<String, PropertyEntry>> documents = new ArrayList<>();
        Yaml yaml = new Yaml(new SafeConstructor(new LoaderOptions()));
        try {
            for (Node node : yaml.composeAll(new StringReader(text))) {
                TreeMap<String, PropertyEntry> entries = new TreeMap<>();
                flatten("", node, entries, resource);
                documents.add(entries);
            }
        } catch (RuntimeException malformed) {
            // A file Boot couldn't read either; nothing from it applies.
        }
        return documents;
    }

    private static void flatten(String prefix, Node node, SortedMap<String, PropertyEntry> entries, ResourceRef resource) {
        switch (node) {
            case MappingNode mapping -> {
                for (NodeTuple tuple : mapping.getValue()) {
                    if (tuple.getKeyNode() instanceof ScalarNode key) {
                        String name = prefix.isEmpty() ? key.getValue() : prefix + "." + key.getValue();
                        flatten(name, tuple.getValueNode(), entries, resource);
                    }
                }
            }
            case SequenceNode sequence -> {
                List<Node> items = sequence.getValue();
                for (int i = 0; i < items.size(); i++) {
                    flatten(prefix + "[" + i + "]", items.get(i), entries, resource);
                }
            }
            case ScalarNode scalar -> {
                String value = scalar.getTag().equals(Tag.NULL) ? "" : scalar.getValue();
                if (scalar.getTag().equals(Tag.BOOL)) {
                    value = switch (value.toLowerCase(java.util.Locale.ROOT)) {
                        case "y", "yes", "true", "on" -> "true";
                        default -> "false";
                    };
                }
                entries.put(PropertyKey.canonical(prefix), new PropertyEntry(prefix, value,
                        Location.resource(resource.source(), resource.path(), node.getStartMark().getLine() + 1)));
            }
            default -> {
            }
        }
    }
}
