package dev.crain.bjteprobe.core;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.SortedSet;
import java.util.TreeSet;

/**
 * One thing the engine knows, with how far it can be trusted: a row of a relation, a query row, or the value of an
 * expression.
 *
 * @param value        what is known; for the value of an expression, null when the engine can't determine it
 *                     ({@link #undetermined()}), which query results print as {@code UNKNOWN}
 * @param truth        whether it holds: rows whose truth is {@link Tri#FALSE} are dropped from query results, and
 *                     {@link Tri#UNKNOWN} ones are kept with what they depend on
 * @param completeness {@code PARTIAL} when part of what decides it is known to be missing (an unreadable class, a
 *                     depth cut)
 * @param evidence     why the engine believes it, nearest first
 * @param assumptions  what its truth relies on beyond the scanned files: assumptions a query stated, or the
 *                     applicability of the strategy that extracted it
 */
public record Fact<T>(T value, Tri truth, Completeness completeness, List<Evidence> evidence, SortedSet<Assumption> assumptions) {
    /** Every fact without assumptions shares this one, so labelling a row copies no set. */
    private static final SortedSet<Assumption> NONE = Collections.emptySortedSet();

    public Fact {
        // List.copyOf keeps a list that is already unmodifiable, as the evidence of another fact is.
        evidence = List.copyOf(evidence);
        assumptions = assumptions.isEmpty() ? NONE : Collections.unmodifiableSortedSet(new TreeSet<>(assumptions));
    }

    /** A value that simply holds: true, complete, with no evidence or assumptions. */
    public static <T> Fact<T> of(T value) {
        return new Fact<>(value, Tri.TRUE, Completeness.COMPLETE, List.of(), NONE);
    }

    public static <T> Fact<T> of(T value, Evidence evidence) {
        return new Fact<>(value, Tri.TRUE, Completeness.COMPLETE, List.of(evidence), NONE);
    }

    @SuppressWarnings("unchecked")
    public <U> Fact<U> withValue(U newValue) {
        return newValue == value ? (Fact<U>) this : new Fact<>(newValue, truth, completeness, evidence, assumptions);
    }

    /**
     * This fact with no value, because the engine can't determine one (a key only the runtime sets, an expression only
     * the running application can evaluate): UNKNOWN, with this fact's evidence and assumptions. Not an in-band value
     * such as {@code ""}: results print it as {@code UNKNOWN} in every column type, distinct from the string
     * {@code "UNKNOWN"}, and comparing it is UNKNOWN.
     */
    public <U> Fact<U> undetermined() {
        return new Fact<>(null, Tri.UNKNOWN, completeness, evidence, assumptions);
    }

    public Fact<T> withTruth(Tri newTruth) {
        return newTruth == truth ? this : new Fact<>(value, newTruth, completeness, evidence, assumptions);
    }

    public Fact<T> because(Evidence more) {
        List<Evidence> all = new ArrayList<>(evidence);
        all.add(more);
        return new Fact<>(value, truth, completeness, all, assumptions);
    }

    public Fact<T> assuming(Collection<? extends Assumption> more) {
        TreeSet<Assumption> all = new TreeSet<>(assumptions);
        all.addAll(more);
        return new Fact<>(value, truth, completeness, evidence, all);
    }

    public Fact<T> partial() {
        return new Fact<>(value, truth, Completeness.PARTIAL, evidence, assumptions);
    }

    /**
     * This fact's value, holding only where both hold: truth is the conjunction, completeness the weaker of the two,
     * and evidence and assumptions are both facts' (without repeats).
     */
    public Fact<T> and(Fact<?> other) {
        // Most rows are plain (TRUE, complete, no evidence or assumptions): conjoining one changes nothing, and copies nothing.
        if (other.plain()) {
            return this;
        }
        List<Evidence> all;
        if (other.evidence.isEmpty()) {
            all = evidence;
        } else if (evidence.isEmpty() && other.evidence.size() == 1) {
            all = other.evidence;
        } else {
            all = new ArrayList<>(evidence);
            for (Evidence item : other.evidence) {
                if (!all.contains(item)) {
                    all.add(item);
                }
            }
        }
        SortedSet<Assumption> assumed;
        if (other.assumptions.isEmpty()) {
            assumed = assumptions;
        } else if (assumptions.isEmpty()) {
            assumed = other.assumptions;
        } else {
            TreeSet<Assumption> both = new TreeSet<>(assumptions);
            both.addAll(other.assumptions);
            assumed = both;
        }
        return new Fact<>(value, truth.and(other.truth), completeness.and(other.completeness), all, assumed);
    }

    /**
     * Whether this fact rests on an ambiguous choice ({@link Evidence#ambiguous}): a TRUE one then means "may", as a
     * flow through one branch of an {@code if} may happen. Results label such a row {@code [AMBIGUOUS]}.
     */
    public boolean ambiguous() {
        for (Evidence item : evidence) {
            if (item.isAmbiguity()) {
                return true;
            }
        }
        return false;
    }

    /** The {@linkplain Evidence#recursive recursion notes} among the evidence: the cycles it goes round once. */
    public List<Evidence> recursions() {
        return evidence.stream().filter(Evidence::isRecursion).toList();
    }

    /** The {@linkplain Evidence#ambiguous ambiguity notes} among the evidence: why the fact is only one branch. */
    public List<Evidence> ambiguities() {
        return evidence.stream().filter(Evidence::isAmbiguity).toList();
    }

    /** TRUE and complete, with no evidence and no assumptions: what {@link #and} with it leaves unchanged. */
    private boolean plain() {
        return truth == Tri.TRUE && completeness == Completeness.COMPLETE && evidence.isEmpty() && assumptions.isEmpty();
    }
}
