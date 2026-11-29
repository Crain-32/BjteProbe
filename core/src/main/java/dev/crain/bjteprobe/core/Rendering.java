package dev.crain.bjteprobe.core;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * How a result is shown to a reader: in full, every class by its binary name and every place by its JVM descriptor
 * ({@code fixture.route.OrderService#cached(Ljava/lang/Long;)Lfixture/route/Order;:18@5}), or short
 * ({@code f.r.OrderService#cached:18}). Display only: what a value is, how it compares and what {@code render()} gives
 * (memo keys, ordering, JSON) never depend on it.
 *
 * <p>Short names abbreviate every package segment to its first letter; where two classes of one result would then
 * print alike, the segment closest to the class name is written out, then the next, until they don't. A short
 * rendering is made for one result, from the class names it shows: {@link #collecting()} records them on a first
 * pass, {@link #resolved()} gives the rendering that tells them apart.
 */
public final class Rendering {
    /** The value of the {@code verbosity} setting. */
    public enum Verbosity {
        /** Abbreviated packages, a place as {@code Class#method:line}: the default. */
        SHORT,
        /** Binary names and JVM descriptors, as {@code render()} gives them. */
        FULL;

        /** As text writes it: {@code short}, {@code full}. */
        public String word() {
            return name().toLowerCase(Locale.ROOT);
        }
    }

    /** Everything in full. */
    public static final Rendering FULL = new Rendering(Verbosity.FULL, Map.of(), null);

    private final Verbosity verbosity;
    private final Map<String, String> names;
    /** The class names asked about, while collecting; null otherwise. */
    private final Set<String> seen;

    private Rendering(Verbosity verbosity, Map<String, String> names, Set<String> seen) {
        this.verbosity = verbosity;
        this.names = names;
        this.seen = seen;
    }

    /** A first pass of a short rendering: names print in full and are recorded for {@link #resolved()}. */
    public static Rendering collecting() {
        return new Rendering(Verbosity.SHORT, Map.of(), new LinkedHashSet<>());
    }

    /** A short rendering of exactly these classes. */
    public static Rendering of(Collection<String> classNames) {
        return new Rendering(Verbosity.SHORT, abbreviate(classNames), null);
    }

    /** The short rendering of what a {@link #collecting()} pass asked about. */
    public Rendering resolved() {
        return seen == null ? this : of(seen);
    }

    public Verbosity verbosity() {
        return verbosity;
    }

    public boolean full() {
        return verbosity == Verbosity.FULL;
    }

    /** {@code binaryName} ({@code fixture.route.OrderService}, nested classes with {@code $}) as this rendering shows it. */
    public String className(String binaryName) {
        if (full()) {
            return binaryName;
        }
        if (seen != null) {
            seen.add(binaryName);
            return binaryName;
        }
        String known = names.get(binaryName);
        return known != null ? known : abbreviate(List.of(binaryName)).get(binaryName);
    }

    /**
     * Each name with its package segments abbreviated to their first letter, written out from the one closest to the
     * class name wherever two names would otherwise print alike.
     */
    static Map<String, String> abbreviate(Collection<String> classNames) {
        Set<String> all = new TreeSet<>(classNames);
        Map<String, Integer> expanded = new HashMap<>();
        all.forEach(name -> expanded.put(name, 0));
        boolean changed = true;
        while (changed) {
            changed = false;
            Map<String, List<String>> byShort = new HashMap<>();
            for (String name : all) {
                byShort.computeIfAbsent(shortName(name, expanded.get(name)), key -> new ArrayList<>()).add(name);
            }
            for (List<String> alike : byShort.values()) {
                if (alike.size() < 2) {
                    continue;
                }
                for (String name : alike) {
                    int segments = name.split("\\.", -1).length - 1;
                    if (expanded.get(name) < segments) {
                        expanded.merge(name, 1, Integer::sum);
                        changed = true;
                    }
                }
            }
        }
        Map<String, String> out = new HashMap<>();
        all.forEach(name -> out.put(name, shortName(name, expanded.get(name))));
        return out;
    }

    /** {@code name} with all but its last {@code expanded} package segments abbreviated. */
    private static String shortName(String name, int expanded) {
        String[] parts = name.split("\\.", -1);
        int packages = parts.length - 1;
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < packages; i++) {
            String segment = parts[i];
            out.append(i >= packages - expanded || segment.isEmpty() ? segment : segment.substring(0, 1)).append('.');
        }
        return out.append(parts[packages]).toString();
    }
}
