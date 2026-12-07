package dev.crain.bjteprobe.query.schema;

import dev.crain.bjteprobe.core.Rendering;

/**
 * The type of a query value. Types are nominal: two entity types with the same Java class are still different
 * types. {@code V} is the Java class of the values, which is what makes the Java DSL type-safe.
 */
public sealed interface QType<V> permits Prim, EntityType, UnionType, ListType, EnumType {
    /** The name a query writes: {@code String}, {@code Bean}. */
    String name();

    Class<V> javaType();

    /** How results print a value of this type. */
    String render(V value);

    /** {@link #render} for a value known only as an object, checked against {@link #javaType()}. */
    default String renderObject(Object value) {
        return render(javaType().cast(value));
    }

    /**
     * How a result shows a value to a reader under {@code rendering} (the {@code verbosity} setting): {@link #render}
     * unless the type prints shorter. Display only: ordering, {@code str()} and JSON use {@link #renderObject}.
     */
    default String display(Object value, Rendering rendering) {
        return renderObject(value);
    }

    /**
     * How {@code orderedBy} orders values of this type where the order between some isn't known
     * ({@link EntityType#ordered}); empty for a type ordered as numbers, strings, constants or text.
     */
    default java.util.Optional<PartialOrder<V>> order() {
        return java.util.Optional.empty();
    }
}
