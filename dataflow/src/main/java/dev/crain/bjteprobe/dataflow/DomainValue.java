package dev.crain.bjteprobe.dataflow;

import java.util.Optional;
import java.util.SortedSet;
import java.util.function.UnaryOperator;

/**
 * A value an area models itself, which dataflow carries as {@link Val.Domain} without reading it: a request pattern
 * (spring.web's {@code RequestPattern}); a SpEL expression or a URI template could be others. It lives in area code,
 * so a new kind needs no change here.
 *
 * <p>Implementations are immutable and compare by value ({@code equals}), as every {@link Val} does, and render
 * deterministically, since values are ordered by their rendering.
 */
public interface DomainValue {
    /** How results and evidence print it. */
    String render();

    /** The parameters, fields, calls and allocations it was computed from; empty for one built from constants. */
    SortedSet<Source> sources();

    /** Its nesting depth, as {@link Val#depth()} counts it; 1 for a value that holds no {@link Val}s. */
    default int depth() {
        return 1;
    }

    /**
     * This value in another method's terms: each {@link Val} it holds passed through {@code each}, which a callee's
     * summary uses to put the caller's arguments in place of its parameters. A value that holds no {@code Val}s is
     * unchanged (the default).
     */
    default DomainValue substitute(UnaryOperator<Val> each) {
        return this;
    }

    /**
     * One value standing for this one or {@code other}, where two paths of a method meet; empty when they can't be one,
     * and dataflow keeps both as a {@link Val.OneOf}. Called only for two values that aren't equal. The result must keep
     * what both say: a value read as either of them, never as something both aren't.
     */
    Optional<DomainValue> merge(DomainValue other);
}
