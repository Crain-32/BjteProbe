package dev.crain.bjteprobe.spring.environment;

import dev.crain.bjteprobe.core.Evidence;
import dev.crain.bjteprobe.core.Location;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.SequencedSet;

/**
 * The profiles the configuration files activate, as Boot binds them before it reads any profile-specific document:
 * from the documents that apply whatever the profiles, with placeholders resolved against those documents only.
 *
 * @param active     the profiles that apply, in Boot's order: the active ones, or the default profiles when the files
 *                   activate none ({@code spring.profiles.default}, else {@code default}), each followed by the
 *                   members of its group ({@code spring.profiles.group.<name>})
 * @param set        whether the files set {@code spring.profiles.active} or {@code .include}, so that they decide
 *                   the profiles unless the runtime overrides them
 * @param unresolved why the profiles can't be read from the files: a placeholder in a profile key that nothing in
 *                   those documents resolves, which only the runtime could fill
 * @param defaulted  the placeholders in a profile key whose default written there settled them
 */
public record FileProfiles(List<String> active, boolean set, List<Evidence> unresolved, List<Evidence> defaulted) {
    static final String ACTIVE = "spring.profiles.active";
    static final String INCLUDE = "spring.profiles.include";
    static final String DEFAULT = "spring.profiles.default";
    static final String GROUP = "spring.profiles.group";

    /** For an environment that reads no profiles. */
    static final FileProfiles NONE = new FileProfiles(List.of("default"), false, List.of(), List.of());

    public FileProfiles {
        active = List.copyOf(active);
        unresolved = List.copyOf(unresolved);
        defaulted = List.copyOf(defaulted);
    }

    /**
     * Reads the profile keys of {@code unconditional} (the base documents with no activation, lowest precedence
     * first), resolving their placeholders with {@code initial}, the environment those documents make.
     */
    static FileProfiles read(List<ConfigDocument> unconditional, Environment initial) {
        Reader reader = new Reader(initial);
        List<String> named = List.of();
        SequencedSet<String> included = new LinkedHashSet<>();
        boolean set = false;
        Optional<List<String>> defaults = Optional.empty();
        Reader defaultsReader = new Reader(initial);
        for (ConfigDocument document : unconditional) {
            Optional<List<String>> fallback = defaultsReader.names(document, DEFAULT);
            if (fallback.isPresent()) {
                defaults = fallback;
            }
            // The document with the highest precedence names the active profiles; every document adds its includes.
            Optional<List<String>> names = reader.names(document, ACTIVE);
            if (names.isPresent()) {
                named = names.get();
                set = true;
            }
            Optional<List<String>> includes = reader.names(document, INCLUDE);
            includes.ifPresent(included::addAll);
            set |= includes.isPresent();
        }
        // Boot puts the included profiles first, so a profile the files name as active comes later and its documents win.
        SequencedSet<String> active = new LinkedHashSet<>(included);
        active.addAll(named);
        if (active.isEmpty()) {
            // Spring's fallback: the default profiles apply while none is active.
            active.addAll(defaults.orElse(List.of("default")));
            reader.unresolved.addAll(defaultsReader.unresolved);
            reader.defaulted.addAll(defaultsReader.defaulted);
        }
        Reader groupsReader = new Reader(initial);
        Map<String, List<String>> groups = groups(unconditional, groupsReader);
        List<String> expanded = expand(active, groups);
        if (expanded.size() > active.size() || active.stream().anyMatch(groups::containsKey)) {
            reader.unresolved.addAll(groupsReader.unresolved);
            reader.defaulted.addAll(groupsReader.defaulted);
        }
        return new FileProfiles(expanded, set, reader.unresolved, reader.defaulted);
    }

    /**
     * The profile groups the documents define, by group name: for each name, the document with the highest
     * precedence that defines it, as Boot binds the map.
     */
    private static Map<String, List<String>> groups(List<ConfigDocument> unconditional, Reader reader) {
        String prefix = PropertyKey.canonical(GROUP) + ".";
        Map<String, List<String>> groups = new LinkedHashMap<>();
        for (ConfigDocument document : unconditional.reversed()) {
            SequencedSet<String> names = new LinkedHashSet<>();
            for (Map.Entry<String, PropertyEntry> entry : document.entries().entrySet()) {
                if (entry.getKey().startsWith(prefix)) {
                    // The group's name as written: what follows the third dot, less a YAML list index.
                    String written = entry.getValue().key();
                    int dot = nthIndexOf(written, '.', 3);
                    String name = written.substring(dot + 1).replaceFirst("\\[[0-9]+]$", "");
                    names.add(name);
                }
            }
            for (String name : names) {
                if (!groups.containsKey(name)) {
                    reader.names(document, GROUP + "." + name).ifPresent(members -> groups.put(name, members));
                }
            }
        }
        return groups;
    }

    private static int nthIndexOf(String text, char c, int n) {
        int at = -1;
        for (int i = 0; i < n; i++) {
            at = text.indexOf(c, at + 1);
        }
        return at;
    }

    /** Each profile followed by its group's members, depth first, each once: Boot's {@code expandProfiles}. */
    private static List<String> expand(SequencedSet<String> profiles, Map<String, List<String>> groups) {
        Deque<String> stack = new ArrayDeque<>();
        profiles.reversed().forEach(stack::push);
        SequencedSet<String> expanded = new LinkedHashSet<>();
        while (!stack.isEmpty()) {
            String current = stack.pop();
            if (expanded.add(current)) {
                groups.getOrDefault(current, List.of()).reversed().forEach(stack::push);
            }
        }
        return List.copyOf(expanded);
    }

    /** Reads profile names out of keys, resolving placeholders and keeping what that needed. */
    private static final class Reader {
        private final Environment initial;
        private final List<Evidence> unresolved = new ArrayList<>();
        private final List<Evidence> defaulted = new ArrayList<>();

        Reader(Environment initial) {
            this.initial = initial;
        }

        /**
         * The names {@code key} lists in {@code document}, if it sets the key: a comma-separated value, or a YAML list.
         * As Boot's binder converts them, each name is trimmed and blank ones are dropped, so a blank value lists none.
         */
        Optional<List<String>> names(ConfigDocument document, String key) {
            String canonical = PropertyKey.canonical(key);
            PropertyEntry entry = document.entries().get(canonical);
            List<String> values = entry != null ? List.of(resolve(entry)) : document.entries().entrySet().stream()
                    .filter(item -> item.getKey().startsWith(canonical + "["))
                    .map(item -> resolve(item.getValue()))
                    .toList();
            if (values.isEmpty()) {
                return Optional.empty();
            }
            List<String> names = new ArrayList<>();
            for (String value : values) {
                for (String name : (entry != null ? value.split(",") : new String[] {value})) {
                    if (!name.isBlank()) {
                        names.add(name.strip());
                    }
                }
            }
            return Optional.of(names);
        }

        private String resolve(PropertyEntry entry) {
            Environment.Resolution resolution = initial.resolve(entry.value());
            Location at = entry.at();
            if (!resolution.complete()) {
                unresolved.add(new Evidence(entry.key() + " depends on " + resolution.unresolved()
                        + ", which the config files don't set, so the runtime decides which profiles are active", at));
            } else if (!resolution.defaulted().isEmpty()) {
                defaulted.add(new Evidence(entry.key() + " uses the default for " + String.join(", ", resolution.defaulted())
                        + ", which the config files don't set", at));
            }
            return resolution.value();
        }
    }
}
