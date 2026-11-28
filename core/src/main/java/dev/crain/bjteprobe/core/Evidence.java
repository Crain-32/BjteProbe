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

    private static final Comparator<Evidence> ORDER = Comparator.comparing(Evidence::at).thenComparing(Evidence::fact);

    /**
     * An ambiguity note: several candidates could serve what the fact rests on (several beans could be injected where a
     * call is made), each one a branch the application may take.
     *
     * @param detail what the candidates are, without the {@code AMBIGUOUS: } prefix
     */
    public static Evidence ambiguous(String detail, Location at) {
        return new Evidence(AMBIGUOUS + detail, at);
    }

    /** Whether this is an {@linkplain #ambiguous ambiguity note}. */
    public boolean isAmbiguity() {
        return fact.startsWith(AMBIGUOUS);
    }

    public String render() {
        return fact + " @ " + at.render();
    }

    @Override
    public int compareTo(Evidence other) {
        return ORDER.compare(this, other);
    }
}
