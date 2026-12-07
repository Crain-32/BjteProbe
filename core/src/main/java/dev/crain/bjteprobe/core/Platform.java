package dev.crain.bjteprobe.core;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.SortedMap;
import java.util.TreeMap;
import java.util.function.Function;

/**
 * The versions and classes on a scanned service's classpath: the facts that decide how a question is answered.
 *
 * <p>When the scan was given every library ({@code librariesComplete}), something not found is absent. When it was
 * given only application classes, the engine can't tell, and the answers are {@link Tri#UNKNOWN}.
 */
public final class Platform {
    private final SortedMap<Component, Detected> components;
    private final Function<String, Tri> classPresence;
    private final boolean librariesComplete;
    private final List<Diagnostic> diagnostics;

    public Platform(Collection<Detected> components, Function<String, Tri> classPresence, boolean librariesComplete,
            List<Diagnostic> diagnostics) {
        TreeMap<Component, Detected> byComponent = new TreeMap<>();
        components.forEach(detected -> byComponent.put(detected.component(), detected));
        this.components = java.util.Collections.unmodifiableSortedMap(byComponent);
        this.classPresence = classPresence;
        this.librariesComplete = librariesComplete;
        this.diagnostics = diagnostics.stream().sorted().toList();
    }

    public Optional<Detected> detected(Component component) {
        return Optional.ofNullable(components.get(component));
    }

    /** The exact version, when a jar recorded it. */
    public Optional<Version> version(Component component) {
        return detected(component).flatMap(Detected::version);
    }

    /** Whether {@code component} is present at a version in {@code range}. */
    public Tri in(Component component, VersionRange range) {
        Detected detected = components.get(component);
        if (detected == null) {
            return librariesComplete ? Tri.FALSE : Tri.UNKNOWN;
        }
        return detected.in(range);
    }

    /**
     * This platform with {@code component} assumed to be at a version in {@code range}, which is what a query's
     * {@code version("acme-lib", "3.2.0")} means. Only version tests change: the classpath still holds the
     * detected version's classes. A range that excludes the detected version replaces it (see {@link #contradicts}).
     */
    public Platform assuming(Component component, VersionRange range) {
        Detected current = components.get(component);
        List<Evidence> assumed = List.of(new Evidence("assumed by the query", Location.NOWHERE));
        Detected narrowed;
        if (range.lower().isPresent() && range.lower().equals(range.upper())) {
            narrowed = Detected.exactly(component, range.lower().get(), assumed);
        } else if (current != null && current.version().isPresent() && range.contains(current.version().get())) {
            narrowed = current;
        } else {
            narrowed = Detected.within(component, current == null ? range : current.range().intersect(range).orElse(range), assumed);
        }
        TreeMap<Component, Detected> all = new TreeMap<>(components);
        all.put(component, narrowed);
        return new Platform(all.values(), classPresence, librariesComplete, diagnostics);
    }

    /** Whether assuming {@code range} contradicts what the scan detected: a result under it is hypothetical. */
    public boolean contradicts(Component component, VersionRange range) {
        Detected detected = components.get(component);
        return detected != null && detected.in(range) == Tri.FALSE;
    }

    /** Whether the class with this binary name ({@code java.net.http.HttpClient}) is on the classpath. */
    public Tri classPresent(String binaryName) {
        return classPresence.apply(binaryName);
    }

    public Map<Component, Detected> components() {
        return components;
    }

    public boolean librariesComplete() {
        return librariesComplete;
    }

    /**
     * What was met while the scan was opened and its platform detected ({@code UNREADABLE_ARCHIVE},
     * {@code NO_PLATFORM}, ...). They are recorded here only: no statement's result includes them, they make no answer
     * partial, and {@code bprobe} doesn't print them.
     */
    public List<Diagnostic> diagnostics() {
        return diagnostics;
    }
}
