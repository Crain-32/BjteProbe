package dev.crain.bjteprobe.query.schema;

import dev.crain.bjteprobe.core.Fact;
import dev.crain.bjteprobe.core.Location;
import dev.crain.bjteprobe.core.Symbol.TypeSym;
import dev.crain.bjteprobe.core.Tri;
import java.util.Objects;

/**
 * What {@code ==} and {@code ===} mean between an entity and a symbol: {@code t == Repository} for a type and a type
 * symbol, {@code m == A#x(..)} for a method and a method reference, {@code a == @PreAuthorize} for an annotation row
 * and an annotation symbol. Against a symbol, {@code ==} matches a branch (the symbol and what descends from it:
 * subtypes, overrides, meta-annotations) and {@code ===} a node (the symbol itself). Between two values of one type
 * there is no matcher, and both operators are plain equality.
 *
 * <p>A schema registers one matcher per pair of types; the checker picks it when the two sides of a comparison have
 * those types, in either order.
 *
 * <p>A {@link #narrowing narrowing} matcher also reads the typed attributes ({@link AttrSym}) of the symbol an entity
 * matched: a where clause that compares a variable with such a symbol narrows the variable to it, so the rest of its
 * {@code and} chain and the {@code select} may read {@code a.value}.
 */
public final class Matcher<V, S> {
    /** Whether a comparison asks for the branch ({@code ==}) or the node ({@code ===}). */
    public enum Reach { BRANCH, NODE }

    /** What the matcher runs: whether {@code value} matches {@code symbol}, at {@code reach}. */
    @FunctionalInterface
    public interface Impl<V, S> {
        /** TRUE, FALSE, or UNKNOWN when what decides it is missing from the scan (an incomplete hierarchy). */
        Fact<Tri> match(V value, S symbol, Reach reach, FunctionContext context);
    }

    /** Reads typed attributes from entities a narrowing matcher matched. */
    @FunctionalInterface
    public interface Attributes<V> {
        /**
         * {@code attribute} on {@code value}, which matches the attribute's symbol as a branch: its value (null when
         * it holds none) and where it was read, which a function given the value can cite.
         */
        Read read(V value, AttrSym<?> attribute, FactAccess facts);
    }

    /** Says which elements (attributes) the annotation an entity is declares. */
    @FunctionalInterface
    public interface Elements<V> {
        /**
         * The names of the elements the annotation {@code value} is declares, in the scan; empty when they can't be
         * read (its class is missing).
         */
        java.util.Optional<java.util.List<String>> of(V value, FactAccess facts);
    }

    /** An attribute's value and where it was read; a null value when the entity holds none. */
    public record Read(Object value, Location origin) {
        public Read {
            Objects.requireNonNull(origin);
        }
    }

    private final QType<V> valueType;
    private final QType<S> symbolType;
    private final Impl<V, S> impl;
    private final Attributes<V> attributes;
    private final Elements<V> elements;

    private Matcher(QType<V> valueType, QType<S> symbolType, Impl<V, S> impl, Attributes<V> attributes, Elements<V> elements) {
        this.valueType = valueType;
        this.symbolType = symbolType;
        this.impl = impl;
        this.attributes = attributes;
        this.elements = elements;
    }

    public static <V, S> Matcher<V, S> of(QType<V> valueType, QType<S> symbolType, Impl<V, S> impl) {
        return new Matcher<>(valueType, symbolType, impl, null, null);
    }

    /**
     * A matcher whose symbols carry typed attributes, which {@code attributes} reads: comparing a variable with a
     * symbol in a where clause ({@code a == @X}) narrows the variable to that symbol. It can't say which elements an
     * annotation declares, so the shorthand {@code a.text} has no value on its rows.
     */
    public static <V> Matcher<V, TypeSym> narrowing(QType<V> valueType, QType<TypeSym> symbolType, Impl<V, TypeSym> impl,
            Attributes<V> attributes) {
        return narrowing(valueType, symbolType, impl, attributes, (value, facts) -> java.util.Optional.empty());
    }

    /**
     * As {@link #narrowing(QType, QType, Impl, Attributes)}, saying with {@code elements} which elements an annotation
     * declares: the text shorthand {@code a.text}, for {@code a.value.text}, holds on an annotation with one.
     */
    public static <V> Matcher<V, TypeSym> narrowing(QType<V> valueType, QType<TypeSym> symbolType, Impl<V, TypeSym> impl,
            Attributes<V> attributes, Elements<V> elements) {
        return new Matcher<>(valueType, symbolType, impl, Objects.requireNonNull(attributes), Objects.requireNonNull(elements));
    }

    public QType<V> valueType() {
        return valueType;
    }

    public QType<S> symbolType() {
        return symbolType;
    }

    /** Whether comparing with a symbol narrows a variable, so its symbol's typed attributes can be read. */
    public boolean narrows() {
        return attributes != null;
    }

    /** {@link Impl#match} for values known only as objects, checked against the two types. */
    public Fact<Tri> match(Object value, Object symbol, Reach reach, FunctionContext context) {
        return impl.match(valueType.javaType().cast(value), symbolType.javaType().cast(symbol), reach, context);
    }

    /** {@link Attributes#read} for a value known only as an object; only for a {@link #narrows() narrowing} matcher. */
    public Read read(Object value, AttrSym<?> attribute, FactAccess facts) {
        if (attributes == null) {
            throw new IllegalStateException(this + " reads no attributes");
        }
        return attributes.read(valueType.javaType().cast(value), attribute, facts);
    }

    /** {@link Elements#of} for a value known only as an object; only for a {@link #narrows() narrowing} matcher. */
    public java.util.Optional<java.util.List<String>> elements(Object value, FactAccess facts) {
        if (elements == null) {
            throw new IllegalStateException(this + " reads no attributes");
        }
        return elements.of(valueType.javaType().cast(value), facts);
    }

    @Override
    public String toString() {
        return valueType.name() + " ~ " + symbolType.name();
    }
}
