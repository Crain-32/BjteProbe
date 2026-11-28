package dev.crain.bjteprobe.core;

import java.util.Optional;

/**
 * A Maven-style version range: {@code [5.7,6.0)}, {@code [6.0,)}, {@code (,6.0)}, {@code [5.3.31]}.
 *
 * <p>Membership looks at a version's numeric part only, so {@code 6.0.0-M1} and {@code 6.0.0-SNAPSHOT} are in
 * {@code [6.0,7.0)}: a pre-release already has its line's API.
 */
public record VersionRange(Optional<Version> lower, boolean lowerInclusive, Optional<Version> upper, boolean upperInclusive) {
    public static final VersionRange ALL = new VersionRange(Optional.empty(), false, Optional.empty(), false);

    public VersionRange {
        lower = lower.map(Version::release);
        upper = upper.map(Version::release);
        if (lower.isPresent() && upper.isPresent()) {
            int compared = lower.get().compareTo(upper.get());
            if (compared > 0 || (compared == 0 && !(lowerInclusive && upperInclusive))) {
                throw new IllegalArgumentException("Empty version range: " + render(lower, lowerInclusive, upper, upperInclusive));
            }
        }
    }

    /** {@code [version,)} */
    public static VersionRange atLeast(String version) {
        return new VersionRange(Optional.of(Version.parse(version)), true, Optional.empty(), false);
    }

    /** {@code (,version)} */
    public static VersionRange below(String version) {
        return new VersionRange(Optional.empty(), false, Optional.of(Version.parse(version)), false);
    }

    /** {@code [from,to)} */
    public static VersionRange between(String from, String to) {
        return new VersionRange(Optional.of(Version.parse(from)), true, Optional.of(Version.parse(to)), false);
    }

    public static VersionRange parse(String text) {
        String range = text.strip();
        if (range.length() < 2) {
            throw new IllegalArgumentException("Not a version range: " + text);
        }
        char open = range.charAt(0);
        char close = range.charAt(range.length() - 1);
        if ((open != '[' && open != '(') || (close != ']' && close != ')')) {
            throw new IllegalArgumentException("Not a version range: " + text);
        }
        String body = range.substring(1, range.length() - 1);
        int comma = body.indexOf(',');
        if (comma < 0) {
            if (open != '[' || close != ']') {
                throw new IllegalArgumentException("An exact version range uses brackets: " + text);
            }
            Optional<Version> exact = Optional.of(Version.parse(body));
            return new VersionRange(exact, true, exact, true);
        }
        Optional<Version> lower = bound(body.substring(0, comma));
        Optional<Version> upper = bound(body.substring(comma + 1));
        return new VersionRange(lower, open == '[' && lower.isPresent(), upper, close == ']' && upper.isPresent());
    }

    private static Optional<Version> bound(String text) {
        return text.isBlank() ? Optional.empty() : Optional.of(Version.parse(text));
    }

    public boolean contains(Version version) {
        if (lower.isPresent()) {
            int compared = version.compareNumbers(lower.get());
            if (compared < 0 || (compared == 0 && !lowerInclusive)) {
                return false;
            }
        }
        if (upper.isPresent()) {
            int compared = version.compareNumbers(upper.get());
            return compared < 0 || (compared == 0 && upperInclusive);
        }
        return true;
    }

    /** Every version in this range is also in {@code other}. */
    public boolean isSubsetOf(VersionRange other) {
        return lowerAtLeast(other) && upperAtMost(other);
    }

    /** No version is in both ranges. */
    public boolean isDisjointFrom(VersionRange other) {
        return intersect(other).isEmpty();
    }

    /** The versions in both ranges, or empty when there are none. */
    public Optional<VersionRange> intersect(VersionRange other) {
        Optional<Version> low = lower;
        boolean lowInclusive = lowerInclusive;
        if (other.lower.isPresent() && (low.isEmpty() || other.lower.get().compareTo(low.get()) > 0
                || (other.lower.get().compareTo(low.get()) == 0 && !other.lowerInclusive))) {
            low = other.lower;
            lowInclusive = other.lowerInclusive;
        }
        Optional<Version> high = upper;
        boolean highInclusive = upperInclusive;
        if (other.upper.isPresent() && (high.isEmpty() || other.upper.get().compareTo(high.get()) < 0
                || (other.upper.get().compareTo(high.get()) == 0 && !other.upperInclusive))) {
            high = other.upper;
            highInclusive = other.upperInclusive;
        }
        if (low.isPresent() && high.isPresent()) {
            int compared = low.get().compareTo(high.get());
            if (compared > 0 || (compared == 0 && !(lowInclusive && highInclusive))) {
                return Optional.empty();
            }
        }
        return Optional.of(new VersionRange(low, lowInclusive, high, highInclusive));
    }

    private boolean lowerAtLeast(VersionRange other) {
        if (other.lower.isEmpty()) {
            return true;
        }
        if (lower.isEmpty()) {
            return false;
        }
        int compared = lower.get().compareTo(other.lower.get());
        return compared > 0 || (compared == 0 && (other.lowerInclusive || !lowerInclusive));
    }

    private boolean upperAtMost(VersionRange other) {
        if (other.upper.isEmpty()) {
            return true;
        }
        if (upper.isEmpty()) {
            return false;
        }
        int compared = upper.get().compareTo(other.upper.get());
        return compared < 0 || (compared == 0 && (other.upperInclusive || !upperInclusive));
    }

    /** {@code [version]} */
    public static VersionRange exactly(Version version) {
        Optional<Version> exact = Optional.of(version);
        return new VersionRange(exact, true, exact, true);
    }

    @Override
    public String toString() {
        return render(lower, lowerInclusive, upper, upperInclusive);
    }

    private static String render(Optional<Version> lower, boolean lowerInclusive, Optional<Version> upper, boolean upperInclusive) {
        if (lower.isPresent() && lower.equals(upper)) {
            return "[" + lower.get() + "]";
        }
        return (lowerInclusive ? "[" : "(") + lower.map(Version::toString).orElse("")
                + "," + upper.map(Version::toString).orElse("") + (upperInclusive ? "]" : ")");
    }
}
