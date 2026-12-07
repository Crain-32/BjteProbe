package dev.crain.bjteprobe.spring.environment;

import dev.crain.bjteprobe.core.Tri;
import dev.crain.bjteprobe.query.syntax.Problem;
import dev.crain.bjteprobe.query.syntax.SourceText;
import dev.crain.bjteprobe.query.syntax.Span;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.SequencedSet;
import java.util.SortedMap;
import java.util.TreeMap;

/**
 * The application's properties for one set of active profiles, as its own configuration files define them. What
 * the runtime adds (environment variables, command-line arguments, config servers) is unknown, so a placeholder
 * that only the runtime could fill stays unresolved and says so.
 */
public final class Environment {
    /** Keys followed through each other's values before resolution stops: far more than real configuration needs. */
    static final int MAX_HOPS = 32;
    /** The longest value resolution builds before it stops. */
    static final int MAX_LENGTH = 1 << 16;

    private final List<String> activeProfiles;
    private final List<ConfigDocument> applied;
    private final SortedMap<String, PropertyEntry> effective;
    private final PlaceholderSyntax syntax;

    private Environment(List<String> activeProfiles, List<ConfigDocument> applied, SortedMap<String, PropertyEntry> effective,
            PlaceholderSyntax syntax) {
        this.activeProfiles = activeProfiles;
        this.applied = applied;
        this.effective = effective;
        this.syntax = syntax;
    }

    /** As {@link #of(List, Collection, PlaceholderSyntax)}, with the newest placeholder rules. */
    public static Environment of(List<ConfigDocument> documents, Collection<String> profiles) {
        return of(documents, profiles, PlaceholderSyntax.LATEST);
    }

    /**
     * With no {@code profiles} given, the active profiles are those the files set with {@code spring.profiles.active}
     * (and {@code .include}), or {@code default} when they set none. Placeholders are read with {@code syntax}.
     */
    public static Environment of(List<ConfigDocument> documents, Collection<String> profiles, PlaceholderSyntax syntax) {
        List<ConfigDocument> base = documents.stream().filter(document -> document.profile().isEmpty()).toList();
        SequencedSet<String> active = new LinkedHashSet<>(profiles);
        if (active.isEmpty()) {
            for (ConfigDocument document : base) {
                if (document.activation().isEmpty() && document.rejected() != Tri.TRUE) {
                    split(document, "spring.profiles.active").ifPresent(names -> {
                        active.clear();
                        active.addAll(names);
                    });
                    split(document, "spring.profiles.include").ifPresent(active::addAll);
                }
            }
        }
        if (active.isEmpty()) {
            active.add("default");
        }
        java.util.Set<String> activeSet = Collections.unmodifiableSet(new LinkedHashSet<>(active));
        List<ConfigDocument> applied = new ArrayList<>();
        for (ConfigDocument document : base) {
            if (applies(document, activeSet)) {
                applied.add(document);
            }
        }
        for (String profile : active) {
            for (ConfigDocument document : documents) {
                if (document.profile().filter(profile::equals).isPresent() && applies(document, activeSet)) {
                    applied.add(document);
                }
            }
        }
        TreeMap<String, PropertyEntry> effective = new TreeMap<>();
        applied.forEach(document -> effective.putAll(document.entries()));
        return new Environment(List.copyOf(active), List.copyOf(applied), Collections.unmodifiableSortedMap(effective), syntax);
    }

    private static boolean applies(ConfigDocument document, java.util.Set<String> active) {
        if (document.rejected() == Tri.TRUE) {
            return false;
        }
        return document.activation().isEmpty() || ProfileExpression.anyMatches(document.activation(), active);
    }

    private static Optional<List<String>> split(ConfigDocument document, String key) {
        PropertyEntry entry = document.entries().get(PropertyKey.canonical(key));
        if (entry == null) {
            List<String> indexed = document.entries().entrySet().stream()
                    .filter(item -> item.getKey().startsWith(PropertyKey.canonical(key) + "["))
                    .map(item -> item.getValue().value().strip())
                    .toList();
            return indexed.isEmpty() ? Optional.empty() : Optional.of(indexed);
        }
        return Optional.of(List.of(entry.value().split("\\s*,\\s*")));
    }

    /** The same properties, with placeholders read by {@code other}'s rules. */
    public Environment withSyntax(PlaceholderSyntax other) {
        return other.equals(syntax) ? this : new Environment(activeProfiles, applied, effective, other);
    }

    public PlaceholderSyntax syntax() {
        return syntax;
    }

    public List<String> activeProfiles() {
        return activeProfiles;
    }

    /** The documents that apply, lowest precedence first. */
    public List<ConfigDocument> applied() {
        return applied;
    }

    /** Every property that applies, by canonical key, with the value that wins. */
    public SortedMap<String, PropertyEntry> all() {
        return effective;
    }

    /** The winning entry for {@code key}, in any relaxed form. Its value is as written, placeholders included. */
    public Optional<PropertyEntry> entry(String key) {
        return Optional.ofNullable(effective.get(PropertyKey.canonical(key)));
    }

    /**
     * {@code key}'s value with placeholders resolved, if the files define it. Its {@code consulted} keys start with
     * {@code key}.
     */
    public Optional<Resolution> get(String key) {
        return entry(key).map(entry -> new Resolver().key(key, entry));
    }

    /** {@code text} with placeholders resolved; see {@link Resolution}. */
    public Resolution resolve(String text) {
        return new Resolver().text("text", text);
    }

    /**
     * A value with as many {@code ${name:default}} placeholders resolved as the files allow, under this
     * environment's {@link PlaceholderSyntax}.
     *
     * <p>Resolution stops, leaving the text as written, where Spring would fail or where following it could blow up:
     * a circular reference ({@code CIRCULAR_PLACEHOLDER}, an error: Spring refuses one), keys followed through each
     * other more than {@link #MAX_HOPS} deep, or a value longer than {@link #MAX_LENGTH} ({@code PLACEHOLDER_TOO_DEEP},
     * {@code PLACEHOLDER_TOO_LONG}). Each key's value is resolved once per resolution, so a value that repeats a
     * placeholder ({@code a=${b}${b}}, {@code b=${c}${c}}, ...) costs no more than the length it reaches.
     *
     * @param value      the resolved text, or the text as written when resolution stopped
     * @param unresolved keys the files don't set and that have no default, or the key where resolution stopped
     * @param defaulted  keys the files don't set, whose default written in the text settled them
     * @param consulted  every key looked up on the way, canonical, whether or not the files set it
     * @param cycles     each circular reference found, as the keys it goes through: {@code a -> b -> a}
     * @param problems   what is malformed in the text, or in a value it reads ({@code UNCLOSED_PLACEHOLDER}), and
     *                   why resolution stopped, each rendered with a caret under it. Malformed text stays in
     *                   {@code value} as written.
     */
    public record Resolution(String value, List<String> unresolved, List<String> defaulted, List<String> consulted, List<String> cycles,
            List<String> problems) {
        public Resolution {
            unresolved = List.copyOf(unresolved);
            defaulted = List.copyOf(defaulted);
            consulted = List.copyOf(consulted);
            cycles = List.copyOf(cycles);
            problems = List.copyOf(problems);
        }

        /** Whether every placeholder resolved, from the files or from a default. */
        public boolean complete() {
            return unresolved.isEmpty();
        }
    }

    /**
     * One resolution: what it gathers on its way, the keys whose values are being resolved (outermost first, to find
     * cycles), and the values already resolved. Once it stops, every step returns at once.
     */
    private final class Resolver {
        private final SequencedSet<String> unresolved = new LinkedHashSet<>();
        private final SequencedSet<String> defaulted = new LinkedHashSet<>();
        private final SequencedSet<String> consulted = new LinkedHashSet<>();
        private final SequencedSet<String> cycles = new LinkedHashSet<>();
        private final SequencedSet<String> problems = new LinkedHashSet<>();
        private final List<String> chain = new ArrayList<>();
        private final List<String> chainKeys = new ArrayList<>();
        private final Map<String, String> resolved = new HashMap<>();
        private boolean stopped;

        Resolution key(String key, PropertyEntry entry) {
            consulted.add(PropertyKey.canonical(key));
            String value = valueOf(key, entry, null, null);
            return finish(stopped ? entry.value() : value);
        }

        Resolution text(String name, String text) {
            String value = resolveText(name, text);
            return finish(stopped ? text : value);
        }

        private Resolution finish(String value) {
            return new Resolution(value, List.copyOf(unresolved), List.copyOf(defaulted), List.copyOf(consulted), List.copyOf(cycles),
                    List.copyOf(problems));
        }

        /** {@code name} says where {@code text} came from, for problems. */
        private String resolveText(String name, String text) {
            Placeholders.Parsed parsed = Placeholders.parse(name, text, syntax);
            parsed.problems().forEach(problem -> problems.add(problem.render(parsed.source())));
            return template(parsed, parsed.template());
        }

        private String template(Placeholders.Parsed parsed, Placeholders.Template template) {
            StringBuilder out = new StringBuilder();
            for (Placeholders.Part part : template.parts()) {
                switch (part) {
                    case Placeholders.Text text -> out.append(text.text());
                    case Placeholders.Placeholder placeholder -> out.append(placeholder(parsed, placeholder));
                }
                if (stopped) {
                    return "";
                }
                if (out.length() > MAX_LENGTH) {
                    stop(parsed, template.span(), "PLACEHOLDER_TOO_LONG",
                            "Resolving the placeholders here makes a value longer than " + MAX_LENGTH + " characters", parsed.text(template));
                    return "";
                }
            }
            return out.toString();
        }

        /**
         * The key is resolved first (it may hold placeholders), then looked up. Its value is resolved in turn;
         * failing that, the default; failing that, the placeholder stays as {@code ${key}} and the key is unresolved.
         */
        private String placeholder(Placeholders.Parsed parsed, Placeholders.Placeholder placeholder) {
            String name = template(parsed, placeholder.key());
            if (stopped) {
                return "";
            }
            consulted.add(PropertyKey.canonical(name));
            Optional<PropertyEntry> entry = entry(name);
            if (entry.isPresent()) {
                return valueOf(name, entry.get(), parsed, placeholder);
            }
            if (placeholder.fallback().isPresent()) {
                defaulted.add(name);
                return template(parsed, placeholder.fallback().get());
            }
            unresolved.add(name);
            return "${" + name + "}";
        }

        /** {@code name}'s value, resolved once per resolution; {@code at} is the placeholder that reads it, if any. */
        private String valueOf(String name, PropertyEntry entry, Placeholders.Parsed parsed, Placeholders.Placeholder at) {
            String key = PropertyKey.canonical(name);
            String known = resolved.get(key);
            if (known != null) {
                return known;
            }
            Span span = at == null ? Span.NONE : at.span();
            int index = chainKeys.indexOf(key);
            if (index >= 0) {
                List<String> loop = new ArrayList<>(chain.subList(index, chain.size()));
                loop.add(name);
                String cycle = String.join(" -> ", loop);
                cycles.add(cycle);
                stop(parsed, span, "CIRCULAR_PLACEHOLDER", "Circular placeholder reference " + cycle + ", which Spring refuses", name);
                return "";
            }
            if (chain.size() >= MAX_HOPS) {
                stop(parsed, span, "PLACEHOLDER_TOO_DEEP", name + " is reached through more than " + MAX_HOPS + " keys' values", name);
                return "";
            }
            chain.add(name);
            chainKeys.add(key);
            String value = resolveText(entry.key(), entry.value());
            chain.removeLast();
            chainKeys.removeLast();
            if (!stopped) {
                resolved.put(key, value);
            }
            return value;
        }

        private void stop(Placeholders.Parsed parsed, Span span, String code, String message, String key) {
            Problem problem = Problem.error(code, message, span);
            problems.add(problem.render(parsed == null ? new SourceText("text", "") : parsed.source()));
            unresolved.add(key);
            stopped = true;
        }
    }
}
