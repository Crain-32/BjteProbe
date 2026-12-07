package dev.crain.bjteprobe.query.schema;

import dev.crain.bjteprobe.query.text.Parser;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;

/**
 * A domain: a namespace a module's area registers its names under, such as {@code acme.items} or {@code acme.paths}.
 * A query brings it in with a setting, {@code with domain acme { ... }}; only the built-ins are in scope without
 * one. Its path's first part is the namespace that bundles every area under it: {@code with domain acme} brings in
 * {@code acme.items}, {@code acme.paths} and the rest, and {@code with domain acme.items} that one area.
 *
 * <p>When two domains in scope register one name, a query qualifies it with the area's path or the trailing parts of
 * it, the last one alone where that is unique: {@code paths.matches(p, q)}, {@code acme.paths.matches(p, q)}.
 */
public record Domain(String path) implements Comparable<Domain> {
    public Domain {
        if (path.isEmpty() || Arrays.stream(path.split("\\.", -1)).anyMatch(part -> !Parser.isName(part))) {
            throw new IllegalArgumentException("'" + path + "' isn't a domain: write names joined by dots, as in spring.beans");
        }
    }

    public static Domain of(String path) {
        return new Domain(path);
    }

    public List<String> parts() {
        return List.of(path.split("\\."));
    }

    /** The namespace that bundles this area: the first part of its path ({@code acme}). */
    public String bundle() {
        return parts().getFirst();
    }

    /** Whether {@code written}, a domain as a {@code with} block writes it, brings this one in: its path, or a namespace above it. */
    public boolean within(String written) {
        return path.equals(written) || path.startsWith(written + ".");
    }

    /**
     * Whether {@code qualifier} names this domain: its path, or the trailing parts of it ({@code paths} for
     * {@code acme.paths}).
     */
    public boolean qualifiedBy(String qualifier) {
        return path.equals(qualifier) || path.endsWith("." + qualifier);
    }

    /**
     * The shortest qualifier that names this domain and none of {@code others}: its last part where that is unique
     * ({@code paths}), else more of its path ({@code acme.paths}).
     */
    public String qualifier(Collection<Domain> others) {
        List<String> parts = parts();
        for (int from = parts.size() - 1; from > 0; from--) {
            String qualifier = String.join(".", parts.subList(from, parts.size()));
            if (others.stream().filter(other -> !other.equals(this)).noneMatch(other -> other.qualifiedBy(qualifier))) {
                return qualifier;
            }
        }
        return path;
    }

    @Override
    public int compareTo(Domain other) {
        return path.compareTo(other.path);
    }

    @Override
    public String toString() {
        return path;
    }
}
