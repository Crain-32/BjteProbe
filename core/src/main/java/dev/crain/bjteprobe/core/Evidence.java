package dev.crain.bjteprobe.core;

import java.util.Comparator;

/**
 * Why the engine believes something: {@code fact} in words, and where it was read.
 *
 * <p>One kind of evidence is a note rather than a reason: an {@linkplain #ambiguous ambiguity}, which says a row holds
 * on one branch of a choice the scan can't make (an ambiguous call is read as an {@code if}, so a flow, a caller or a
 * target through it is TRUE, "may", with the note). Results render a row carrying one with an {@code [AMBIGUOUS]}
 * label, and Java reads it with {@link Fact#ambiguous()}.
 */
public record Evidence(String fact, Location at) implements Comparable<Evidence> {
    /** What an ambiguity note's text starts with. */
    public static final String AMBIGUOUS = "AMBIGUOUS: ";
    /** What a recursion note's text starts with. */
    public static final String RECURSIVE = "RECURSIVE: ";

    private static final Comparator<Evidence> ORDER = Comparator.comparing(Evidence::at).thenComparing(Evidence::fact);

    /**
     * An ambiguity note: several candidates could serve what the fact rests on (several objects could be the receiver
     * where a call is made), each one a branch the application may take.
     *
     * @param detail what the candidates are, without the {@code AMBIGUOUS: } prefix
     */
    public static Evidence ambiguous(String detail, Location at) {
        return new Evidence(AMBIGUOUS + detail, at);
    }

    /**
     * A recursion note: what the fact rests on goes through methods that call each other (a recursion cycle), which it
     * could go round again; it is read going round once. Results label a row carrying one {@code [RECURSIVE: a ↔ b]}.
     *
     * @param cycle the cycle's methods as the label names them ({@code OrderService#ping ↔ OrderService#pong})
     * @param why   what the note says past the label
     */
    public static Evidence recursive(String cycle, String why, Location at) {
        return new Evidence(RECURSIVE + cycle + ": " + why, at);
    }

    /** Whether this is a {@linkplain #recursive recursion note}. */
    public boolean isRecursion() {
        return fact.startsWith(RECURSIVE);
    }

    /** A recursion note's cycle, as its label names it. */
    public String cycle() {
        String rest = fact.substring(RECURSIVE.length());
        int end = rest.indexOf(": ");
        return end < 0 ? rest : rest.substring(0, end);
    }

    /** Whether this is an {@linkplain #ambiguous ambiguity note}. */
    public boolean isAmbiguity() {
        return fact.startsWith(AMBIGUOUS);
    }

    public String render() {
        return fact + " @ " + at.render();
    }

    /** As {@code rendering} shows it: the place short where it is short. */
    public String render(Rendering rendering) {
        return fact + " @ " + at.render(rendering);
    }

    @Override
    public int compareTo(Evidence other) {
        return ORDER.compare(this, other);
    }
}
