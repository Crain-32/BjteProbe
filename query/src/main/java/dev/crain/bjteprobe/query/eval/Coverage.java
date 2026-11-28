package dev.crain.bjteprobe.query.eval;

import dev.crain.bjteprobe.core.Applicability;
import dev.crain.bjteprobe.core.Component;
import dev.crain.bjteprobe.core.Detected;
import dev.crain.bjteprobe.core.Platform;
import dev.crain.bjteprobe.core.Tri;
import dev.crain.bjteprobe.core.Version;
import dev.crain.bjteprobe.core.VersionRange;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;

/**
 * Whether a domain name has a body for the scan's version of each library its bodies cover
 * ({@link dev.crain.bjteprobe.query.schema.FactStrategy#covers}, {@link dev.crain.bjteprobe.query.schema.FunctionDef#covers}),
 * read from the scan's version facts as the statement's version context narrows them. Per library:
 * <ul>
 *   <li>{@link Covered}: present at a covered version;</li>
 *   <li>{@link Absent}: not on the classpath, which the scan can tell only when it was given every library. No body is
 *       needed: a relation has no rows and is complete;</li>
 *   <li>{@link Gap}: present at versions no body covers: an exact version none covers, or an inferred range that
 *       covered ranges leave a part of ({@link Gap#uncovered}). A relation is then incomplete, and a function
 *       undetermined, with a {@code NO_BODY} warning. A range that only partly overlaps the covered versions is a
 *       gap too, naming the uncovered part, and a function's value there is the body's, UNKNOWN;</li>
 *   <li>{@link Undecided}: the scan can't tell whether it is there, or at which version: it may be at one no body
 *       covers, so a relation is incomplete and a function's value UNKNOWN, with a {@code NO_BODY} warning that says
 *       "may": incomplete unless the library is absent.</li>
 * </ul>
 */
final class Coverage {
    sealed interface Library permits Covered, Absent, Gap, Undecided {
        Component library();

        /** What a {@code NO_BODY} diagnostic says about {@code name}, when the scan may be at a version no body covers. */
        default Optional<String> noBody(String name) {
            return Optional.empty();
        }
    }

    record Covered(Component library) implements Library {
    }

    record Absent(Component library) implements Library {
    }

    /** {@code library}, as the scan has it ({@code detected}), at versions no body covers: {@code uncovered}, in order. */
    record Gap(Component library, Detected detected, List<VersionRange> uncovered) implements Library {
        /** Whether no body covers any version the scan may have, rather than a part of an inferred range. */
        boolean whole() {
            return detected.version().isPresent() || uncovered.equals(List.of(detected.range()));
        }

        /** {@code spring.beans.defaultOrder has no body for spring-framework 5.2.0}, or a part of an inferred range. */
        @Override
        public Optional<String> noBody(String name) {
            if (detected.version().isPresent()) {
                return Optional.of(name + " has no body for " + library + " " + detected.version().get());
            }
            String versions = uncovered.stream().map(VersionRange::toString).collect(Collectors.joining(" or "));
            return Optional.of(name + " has no body for " + library + " " + versions + (whole() ? "" : ", part of the scan's " + detected.range()));
        }
    }

    /** Whether it is there, the scan can't tell (it wasn't given every library, and nothing shows a version). */
    record Undecided(Component library, List<VersionRange> covered) implements Library {
        @Override
        public Optional<String> noBody(String name) {
            return Optional.of(name + " may have no body: it has one for " + library + " "
                    + covered.stream().map(VersionRange::toString).collect(Collectors.joining(" or ")) + " only, and the scan can't tell which "
                    + library + " it has, if any");
        }
    }

    private Coverage() {
    }

    /** What the scan has of each library {@code covers} names, in the order they first appear. */
    static List<Library> of(Platform platform, Collection<Applicability.InRange> covers) {
        Map<Component, List<VersionRange>> byLibrary = new LinkedHashMap<>();
        covers.forEach(range -> byLibrary.computeIfAbsent(range.component(), library -> new ArrayList<>()).add(range.range()));
        List<Library> libraries = new ArrayList<>();
        byLibrary.forEach((library, ranges) -> libraries.add(library(platform, library, ranges)));
        return libraries;
    }

    private static Library library(Platform platform, Component library, List<VersionRange> ranges) {
        Optional<Detected> detected = platform.detected(library);
        if (detected.isEmpty()) {
            return platform.in(library, VersionRange.ALL) == Tri.FALSE ? new Absent(library) : new Undecided(library, sorted(ranges));
        }
        Optional<Version> exact = detected.get().version();
        if (exact.isPresent()) {
            return ranges.stream().anyMatch(range -> range.contains(exact.get())) ? new Covered(library)
                    : new Gap(library, detected.get(), List.of(VersionRange.exactly(exact.get())));
        }
        List<VersionRange> uncovered = subtract(detected.get().range(), ranges);
        if (uncovered.isEmpty()) {
            return new Covered(library);
        }
        return new Gap(library, detected.get(), uncovered);
    }

    /** The versions in {@code range} that none of {@code covered} holds, as ranges in order. */
    static List<VersionRange> subtract(VersionRange range, List<VersionRange> covered) {
        List<VersionRange> left = new ArrayList<>(List.of(range));
        for (VersionRange cover : covered) {
            List<VersionRange> next = new ArrayList<>();
            for (VersionRange piece : left) {
                if (piece.isDisjointFrom(cover)) {
                    next.add(piece);
                    continue;
                }
                // What lies below the cover, and above it.
                cover.lower().flatMap(lower -> piece.intersect(new VersionRange(Optional.empty(), false, Optional.of(lower), !cover.lowerInclusive())))
                        .ifPresent(next::add);
                cover.upper().flatMap(upper -> piece.intersect(new VersionRange(Optional.of(upper), !cover.upperInclusive(), Optional.empty(), false)))
                        .ifPresent(next::add);
            }
            left = next;
        }
        return sorted(left);
    }

    /** Ranges by their lower bounds, an unbounded one first. */
    private static List<VersionRange> sorted(List<VersionRange> ranges) {
        List<VersionRange> sorted = new ArrayList<>(ranges);
        sorted.sort(Comparator.comparing(VersionRange::lower, Comparator.comparing((Optional<Version> lower) -> lower.isPresent())
                .thenComparing(lower -> lower.orElse(null), Comparator.nullsFirst(Comparator.naturalOrder()))));
        return sorted;
    }
}
