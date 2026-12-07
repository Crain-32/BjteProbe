package dev.crain.bjteprobe.core;

import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;

/**
 * When a strategy applies: every requirement must hold. Unknown versions make the test UNKNOWN, not false.
 *
 * <p>A requirement is also an {@link Assumption}: when the platform can't decide one, the strategy runs anyway and
 * its facts carry the requirement as what they assume ({@code version("spring-boot", "[2.4,3.0)")}).
 */
public record Applicability(List<Requirement> requirements) {
    public static final Applicability ALWAYS = new Applicability(List.of());

    public Applicability {
        requirements = List.copyOf(requirements);
    }

    /**
     * One condition a strategy needs: a component's version in a range, or a symbol present or absent on the classpath.
     * {@link #test} is UNKNOWN when the platform can't decide it.
     */
    public sealed interface Requirement extends Assumption permits InRange, Present, Absent {
        Tri test(Platform platform, Vocabulary vocabulary);
    }

    /**
     * {@code component} is present at a version in {@code range}. As an assumption a query states, it is written
     * {@code version("spring-boot", "3.2.0")} for one version and {@code version("spring-boot", "[3.0,4.0)")} for a
     * range.
     */
    public record InRange(Component component, VersionRange range) implements Requirement {
        @Override
        public Tri test(Platform platform, Vocabulary vocabulary) {
            return platform.in(component, range);
        }

        @Override
        public String render() {
            String text = range.lower().isPresent() && range.lower().equals(range.upper()) ? range.lower().get().toString() : range.toString();
            return "version(\"" + component + "\", \"" + text + "\")";
        }
    }

    /**
     * Some spelling of {@code symbol} is on the classpath ({@link Vocabulary#present}); it renders {@code
     * present("id")}.
     */
    public record Present(Symbol symbol) implements Requirement {
        @Override
        public Tri test(Platform platform, Vocabulary vocabulary) {
            return vocabulary.present(symbol);
        }

        @Override
        public String render() {
            return "present(\"" + symbol.id() + "\")";
        }
    }

    /** No spelling of {@code symbol} is on the classpath; it renders {@code absent("id")}. */
    public record Absent(Symbol symbol) implements Requirement {
        @Override
        public Tri test(Platform platform, Vocabulary vocabulary) {
            return vocabulary.present(symbol).not();
        }

        @Override
        public String render() {
            return "absent(\"" + symbol.id() + "\")";
        }
    }

    public static Applicability inRange(Component component, VersionRange range) {
        return new Applicability(List.of(new InRange(component, range)));
    }

    public static Applicability present(Symbol symbol) {
        return new Applicability(List.of(new Present(symbol)));
    }

    public Applicability and(Requirement requirement) {
        List<Requirement> all = new ArrayList<>(requirements);
        all.add(requirement);
        return new Applicability(all);
    }

    public Tri test(Platform platform, Vocabulary vocabulary) {
        Tri result = Tri.TRUE;
        for (Requirement requirement : requirements) {
            result = result.and(requirement.test(platform, vocabulary));
        }
        return result;
    }

    /** The requirements {@code platform} can't decide: what facts must assume when the strategy runs anyway. */
    public List<Requirement> undecided(Platform platform, Vocabulary vocabulary) {
        return requirements.stream().filter(requirement -> requirement.test(platform, vocabulary) == Tri.UNKNOWN).toList();
    }

    public String render() {
        return requirements.isEmpty() ? "always" : requirements.stream().map(Requirement::render).collect(Collectors.joining(" and "));
    }
}
