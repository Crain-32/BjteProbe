package dev.crain.bjteprobe.spring.environment;

import dev.crain.bjteprobe.code.CodeIndex;
import dev.crain.bjteprobe.code.ResourceRef;
import dev.crain.bjteprobe.code.input.Origin;
import dev.crain.bjteprobe.core.Location;
import dev.crain.bjteprobe.core.Scan;
import dev.crain.bjteprobe.core.StableId;
import dev.crain.bjteprobe.core.Tri;
import java.io.ByteArrayInputStream;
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
    /**
     * In one location, lowest precedence first: Boot's loaders list properties, xml, yml, yaml, and the first wins.
     */
    private static final List<String> EXTENSIONS = List.of("yaml", "yml", "xml", "properties");
    private static final Pattern PROFILE_FILE = Pattern.compile("application-(.+)\\.(yaml|yml|xml|properties)");
    private static final Pattern PROPERTIES_SEPARATOR = Pattern.compile("[#!]---\\s*");

    private ConfigFiles() {
    }

    /**
     * Every document, lowest precedence first: non-profile files, then profile-specific files by profile name. In each
     * location, {@code .yaml}, then {@code .yml}, then XML properties ({@code .xml}), then {@code .properties}.
     */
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

    /**
     * The file a {@code @PropertySource} on {@code owner} names, read as Spring's default factory reads it: one
     * document, {@code .xml} with {@code Properties.loadFromXML}, anything else with {@code Properties.load} in
     * {@code charset} (ISO-8859-1 unless the annotation's {@code encoding} says otherwise). Empty where the
     * classpath doesn't have it.
     */
    static Optional<ConfigDocument> propertySource(Scan scan, CodeIndex index, String path, java.nio.charset.Charset charset, String owner,
            int ordinal) {
        return first(index, path).map(resource -> {
            byte[] bytes = index.read(resource).orElse(new byte[0]);
            List<SortedMap<String, PropertyEntry>> raw;
            if (path.endsWith(".xml")) {
                raw = xml(bytes, resource);
            } else {
                String text = new String(bytes, charset);
                raw = properties(text, resource, List.of(new int[] {0, text.split("\\R", -1).length}));
            }
            // Its index sets it apart from a config file of the same name (a property's id is the file and the index).
            return new ConfigDocument(StableId.of(scan, "configDocument", "@PropertySource", owner, Integer.toString(ordinal), path), path, ordinal,
                    Optional.empty(), List.of(), Optional.empty(), Optional.of(owner), Tri.FALSE, raw.isEmpty() ? new TreeMap<>() : raw.getFirst());
        });
    }

    /** {@code classpath:} resources resolve to the first source that has them. */
    private static Optional<ResourceRef> first(CodeIndex index, String path) {
        List<ResourceRef> found = index.resources(path);
        return found.isEmpty() ? Optional.empty() : Optional.of(found.getFirst());
    }

    private static List<ConfigDocument> parse(Scan scan, CodeIndex index, ResourceRef resource, Optional<String> profile, java.util.Set<String> activationKeys) {
        byte[] bytes = index.read(resource).orElse(new byte[0]);
        // Boot reads .properties files as ISO-8859-1, as Properties.load(InputStream) does; YAML as UTF-8.
        List<SortedMap<String, PropertyEntry>> raw = resource.path().endsWith(".properties")
                ? properties(new String(bytes, StandardCharsets.ISO_8859_1), resource)
                : resource.path().endsWith(".xml") ? xml(bytes, resource) : yaml(new String(bytes, StandardCharsets.UTF_8), resource);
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
            Optional<String> cloudPlatform = Optional.ofNullable(entries.get(PropertyKey.canonical(ActivationKey.ON_CLOUD_PLATFORM)))
                    .map(entry -> entry.value().strip());
            documents.add(new ConfigDocument(StableId.of(scan, "configDocument", resource.path(), Integer.toString(i)), resource.path(), i,
                    profile, activation, cloudPlatform, Optional.empty(), Tri.FALSE, entries));
        }
        return documents;
    }

    private static List<SortedMap<String, PropertyEntry>> properties(String text, ResourceRef resource) {
        return properties(text, resource, propertiesDocuments(text.split("\\R", -1)));
    }

    private static List<SortedMap<String, PropertyEntry>> properties(String text, ResourceRef resource, List<int[]> ranges) {
        List<SortedMap<String, PropertyEntry>> documents = new ArrayList<>();
        String[] lines = text.split("\\R", -1);
        for (int[] range : ranges) {
            Properties properties = new Properties();
            try {
                properties.load(new StringReader(String.join("\n", java.util.Arrays.asList(lines).subList(range[0], range[1]))));
            } catch (IOException | IllegalArgumentException malformed) {
                continue;
            }
            TreeMap<String, PropertyEntry> entries = new TreeMap<>();
            for (String key : properties.stringPropertyNames()) {
                int line = lineOf(lines, key, range[0]);
                entries.put(PropertyKey.canonical(key), new PropertyEntry(key, properties.getProperty(key),
                        Location.resource(resource.source(), resource.path(), line)));
            }
            documents.add(entries);
        }
        return documents;
    }

    /** An XML properties file ({@code Properties.loadFromXML}): one document. */
    private static List<SortedMap<String, PropertyEntry>> xml(byte[] bytes, ResourceRef resource) {
        Properties properties = new Properties();
        try {
            properties.loadFromXML(new ByteArrayInputStream(bytes));
        } catch (IOException | IllegalArgumentException malformed) {
            // A file Boot couldn't read either; nothing from it applies.
            return List.of();
        }
        String[] lines = new String(bytes, StandardCharsets.UTF_8).split("\\R", -1);
        TreeMap<String, PropertyEntry> entries = new TreeMap<>();
        for (String key : properties.stringPropertyNames()) {
            int line = 0;
            for (int i = 0; i < lines.length && line == 0; i++) {
                if (lines[i].contains("key=\"" + key + "\"")) {
                    line = i + 1;
                }
            }
            entries.put(PropertyKey.canonical(key), new PropertyEntry(key, properties.getProperty(key),
                    Location.resource(resource.source(), resource.path(), line)));
        }
        return List.of(entries);
    }

    /**
     * The documents of a {@code .properties} file, as line ranges {@code [start, end)}, split as Boot's
     * {@code OriginTrackedPropertiesLoader} splits them. A line {@code #---} or {@code !---} at the start of a line,
     * with nothing but whitespace after it, separates documents, unless the line before is a comment with the same
     * prefix; a comment right after a separator, before anything else in the new document, joins it to the one before
     * again. Documents with nothing in them are dropped; a file with nothing in it is one empty document.
     */
    static List<int[]> propertiesDocuments(String[] lines) {
        List<int[]> documents = new ArrayList<>();
        int start = 0;
        boolean content = false;
        boolean continued = false;
        char lastComment = 0;
        for (int i = 0; i < lines.length; i++) {
            String line = lines[i];
            if (continued) {
                continued = endsInEscape(line);
                continue;
            }
            if (PROPERTIES_SEPARATOR.matcher(line).matches() && line.charAt(0) != lastComment) {
                if (content) {
                    documents.add(new int[] {start, i});
                }
                start = i + 1;
                content = false;
                lastComment = 0;
                continue;
            }
            String stripped = line.stripLeading();
            if (stripped.startsWith("#") || stripped.startsWith("!")) {
                if (!content && !documents.isEmpty()) {
                    start = documents.removeLast()[0];
                    content = true;
                }
                lastComment = stripped.charAt(0);
                continue;
            }
            lastComment = 0;
            if (!stripped.isEmpty()) {
                content = true;
                continued = endsInEscape(line);
            }
        }
        if (content) {
            documents.add(new int[] {start, lines.length});
        }
        if (documents.isEmpty()) {
            documents.add(new int[] {0, lines.length});
        }
        return documents;
    }

    /** Whether a line ends in an odd number of backslashes, so the next line continues its value. */
    private static boolean endsInEscape(String line) {
        int backslashes = 0;
        for (int i = line.length() - 1; i >= 0 && line.charAt(i) == '\\'; i--) {
            backslashes++;
        }
        return backslashes % 2 == 1;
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

    /**
     * YAML 1.1 numbers as Boot loads them: SnakeYAML's safe constructor makes an {@code Integer}, {@code Long},
     * {@code BigInteger} or {@code Double} ({@code 0x1F} is 31, {@code 0123} is 83, {@code 0b101} is 5, {@code 1:30}
     * is 90, {@code 1_000} is 1000, {@code 3.10} is 3.1, {@code .inf} is Infinity), and the binder reads it as text
     * with {@code toString()}.
     */
    private static final class Scalars extends SafeConstructor {
        private Scalars() {
            super(new LoaderOptions());
        }

        static String text(ScalarNode scalar) {
            try {
                // A constructor keeps what it made, so each scalar gets its own.
                return String.valueOf(new Scalars().constructObject(scalar));
            } catch (RuntimeException unreadable) {
                // A scalar the resolver tagged but the constructor refuses: kept as written.
                return scalar.getValue();
            }
        }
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
                if (items.isEmpty() && !prefix.isEmpty()) {
                    // Framework's YamlProcessor sets an empty sequence to an empty value: the key is set.
                    entries.put(PropertyKey.canonical(prefix), new PropertyEntry(prefix, "",
                            Location.resource(resource.source(), resource.path(), node.getStartMark().getLine() + 1)));
                }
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
                } else if (scalar.getTag().equals(Tag.INT) || scalar.getTag().equals(Tag.FLOAT)) {
                    value = Scalars.text(scalar);
                }
                entries.put(PropertyKey.canonical(prefix), new PropertyEntry(prefix, value,
                        Location.resource(resource.source(), resource.path(), node.getStartMark().getLine() + 1)));
            }
            default -> {
            }
        }
    }
}
