package dev.crain.bjteprobe.query.schema;

import dev.crain.bjteprobe.core.Completeness;
import dev.crain.bjteprobe.core.Fact;
import java.util.List;

/**
 * A multi-valued attribute of an entity type: rows, not a value. A query binds a variable to them after the variable
 * they belong to, {@code from method m, m.annotation a}, and Java writes {@code m.get(METHOD_ANNOTATIONS).as("a")}.
 * Its rows are facts, with their own labels, and say whether some may be missing, as a relation's do. Declared with
 * {@link EntityType#many}; compared by identity.
 *
 * @param <T> the entity it is read from
 * @param <E> each row
 */
public final class MultiAttr<T, E> {
    /** Reads the rows, from the entity alone or by looking them up in the scan. */
    @FunctionalInterface
    public interface Getter<T, E> {
        Rows<E> get(T entity, FactAccess facts);
    }

    private final EntityType<T> owner;
    private final String name;
    private final QType<E> element;
    private final Getter<T, E> getter;

    MultiAttr(EntityType<T> owner, String name, QType<E> element, Getter<T, E> getter) {
        this.owner = owner;
        this.name = name;
        this.element = element;
        this.getter = getter;
    }

    public EntityType<T> owner() {
        return owner;
    }

    public String name() {
        return name;
    }

    /** The type of each row. */
    public QType<E> element() {
        return element;
    }

    public Rows<E> rows(T entity, FactAccess facts) {
        return getter.get(entity, facts);
    }

    /** {@link #rows(Object, FactAccess)} for an entity known only as an object. */
    public Rows<E> rowsFrom(Object entity, FactAccess facts) {
        return rows(owner.javaType().cast(entity), facts);
    }

    /**
     * This attribute read by another getter: same owner, name and rows' type, not declared on the entity, so a query
     * reaches it only where a domain says its navigation means this ({@link Schema.Area#implies}).
     */
    public MultiAttr<T, E> readBy(Getter<T, E> other) {
        return new MultiAttr<>(owner, name, element, other);
    }

    /** Rows with nothing missing. */
    public static <E> Rows<E> complete(List<Fact<E>> facts) {
        return new Rows<>(facts, Completeness.COMPLETE, List.of(), List.of());
    }

    @Override
    public String toString() {
        return owner.name() + "." + name;
    }
}
