package dev.crain.bjteprobe.core;

import java.util.List;
import java.util.Optional;

/**
 * What the engine knows about a component's version: exactly ({@code version} present, e.g. read from a jar's
 * manifest) or only as a range (inferred from what the application code references).
 */
public record Detected(Component component, Optional<Version> version, VersionRange range, List<Evidence> evidence) {
    public Detected {
        evidence = evidence.stream().sorted().distinct().toList();
    }

    public static Detected exactly(Component component, Version version, List<Evidence> evidence) {
        return new Detected(component, Optional.of(version), VersionRange.exactly(version), evidence);
    }

    public static Detected within(Component component, VersionRange range, List<Evidence> evidence) {
        return new Detected(component, Optional.empty(), range, evidence);
    }

    /** Whether the detected version is in {@code wanted}: UNKNOWN when only a range is known and it overlaps. */
    public Tri in(VersionRange wanted) {
        if (version.isPresent()) {
            return Tri.of(wanted.contains(version.get()));
        }
        if (range.isSubsetOf(wanted)) {
            return Tri.TRUE;
        }
        return range.isDisjointFrom(wanted) ? Tri.FALSE : Tri.UNKNOWN;
    }

    public String render() {
        return component + " " + version.map(Version::toString).orElse(range.toString());
    }
}
