package dev.crain.bjteprobe.core;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * A library version as found in a jar: {@code 5.3.31}, {@code 5.2.0.RELEASE}, {@code 6.0.0-M1}, {@code 7.0.0-SNAPSHOT}.
 *
 * <p>Ordering compares the numeric parts (missing parts count as 0, so {@code 6.0 == 6.0.0}), then the qualifier:
 * snapshot &lt; milestone &lt; release candidate &lt; release. {@code RELEASE}, {@code GA} and {@code FINAL} are the same as
 * no qualifier. Qualifiers the engine doesn't know sort after a release, by text.
 *
 * <p>{@link VersionRange} looks only at the numeric parts: a pre-release of 6.0 belongs to the 6.0 line.
 */
public final class Version implements Comparable<Version> {
    private static final Pattern SHAPE = Pattern.compile("(\\d+(?:\\.\\d+)*)(?:[.-]?(.*))?");
    private static final Pattern NUMBERED_QUALIFIER = Pattern.compile("([a-z]+)[.-]?(\\d*)");

    private final String text;
    private final List<Integer> numbers;
    private final Qualifier qualifier;

    private Version(String text, List<Integer> numbers, Qualifier qualifier) {
        this.text = text;
        this.numbers = List.copyOf(numbers);
        this.qualifier = qualifier;
    }

    /** Parses {@code text}, or returns empty when it doesn't start with a number. */
    public static Optional<Version> tryParse(String text) {
        if (text == null) {
            return Optional.empty();
        }
        String trimmed = text.strip();
        Matcher matcher = SHAPE.matcher(trimmed);
        if (!matcher.matches()) {
            return Optional.empty();
        }
        List<Integer> numbers = new ArrayList<>();
        for (String part : matcher.group(1).split("\\.")) {
            try {
                numbers.add(Integer.parseInt(part));
            } catch (NumberFormatException tooLong) {
                return Optional.empty();
            }
        }
        return Optional.of(new Version(trimmed, numbers, Qualifier.parse(matcher.group(2))));
    }

    public static Version parse(String text) {
        return tryParse(text).orElseThrow(() -> new IllegalArgumentException("Not a version: " + text));
    }

    /** The numeric part only: {@code 6.0.0-M1} → {@code 6.0.0}. */
    public Version release() {
        return qualifier.kind == Qualifier.Kind.RELEASE && qualifier.text.isEmpty()
                ? this
                : new Version(joinNumbers(), numbers, Qualifier.NONE);
    }

    public boolean isPreRelease() {
        return qualifier.kind != Qualifier.Kind.RELEASE && qualifier.kind != Qualifier.Kind.OTHER;
    }

    public int major() {
        return number(0);
    }

    public int minor() {
        return number(1);
    }

    public int patch() {
        return number(2);
    }

    /** The {@code index}th numeric part, 0 when absent. */
    public int number(int index) {
        return index < numbers.size() ? numbers.get(index) : 0;
    }

    public boolean isAtLeast(String other) {
        return compareTo(parse(other)) >= 0;
    }

    public boolean isBefore(String other) {
        return compareTo(parse(other)) < 0;
    }

    @Override
    public int compareTo(Version other) {
        int numeric = compareNumbers(other);
        return numeric != 0 ? numeric : qualifier.compareTo(other.qualifier);
    }

    int compareNumbers(Version other) {
        int length = Math.max(numbers.size(), other.numbers.size());
        for (int i = 0; i < length; i++) {
            int compared = Integer.compare(number(i), other.number(i));
            if (compared != 0) {
                return compared;
            }
        }
        return 0;
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof Version version && compareTo(version) == 0;
    }

    @Override
    public int hashCode() {
        int last = numbers.size();
        while (last > 0 && numbers.get(last - 1) == 0) {
            last--;
        }
        return Objects.hash(numbers.subList(0, last), qualifier);
    }

    /** The version as written in its source. */
    @Override
    public String toString() {
        return text;
    }

    private String joinNumbers() {
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < numbers.size(); i++) {
            if (i > 0) {
                out.append('.');
            }
            out.append(numbers.get(i));
        }
        return out.toString();
    }

    private record Qualifier(Kind kind, int number, String text) implements Comparable<Qualifier> {
        static final Qualifier NONE = new Qualifier(Kind.RELEASE, 0, "");

        enum Kind { SNAPSHOT, MILESTONE, RELEASE_CANDIDATE, RELEASE, OTHER }

        static Qualifier parse(String raw) {
            if (raw == null || raw.isEmpty()) {
                return NONE;
            }
            String text = raw.toLowerCase(Locale.ROOT);
            if (text.equals("release") || text.equals("ga") || text.equals("final")) {
                return NONE;
            }
            if (text.endsWith("snapshot")) {
                return new Qualifier(Kind.SNAPSHOT, 0, "");
            }
            Matcher matcher = NUMBERED_QUALIFIER.matcher(text);
            if (matcher.matches()) {
                int number = matcher.group(2).isEmpty() ? 0 : Integer.parseInt(matcher.group(2));
                switch (matcher.group(1)) {
                    case "m", "milestone" -> {
                        return new Qualifier(Kind.MILESTONE, number, "");
                    }
                    case "rc", "cr" -> {
                        return new Qualifier(Kind.RELEASE_CANDIDATE, number, "");
                    }
                    default -> {
                    }
                }
            }
            return new Qualifier(Kind.OTHER, 0, text);
        }

        @Override
        public int compareTo(Qualifier other) {
            int byKind = kind.compareTo(other.kind);
            if (byKind != 0) {
                return byKind;
            }
            int byNumber = Integer.compare(number, other.number);
            return byNumber != 0 ? byNumber : text.compareTo(other.text);
        }
    }
}
