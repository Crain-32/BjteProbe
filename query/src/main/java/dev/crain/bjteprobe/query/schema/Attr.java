package dev.crain.bjteprobe.query.schema;

import dev.crain.bjteprobe.core.Location;
import java.util.function.Function;

/**
 * An attribute of an entity type: {@code b.name} in text, {@code b.get(Bean.NAME)} in Java. Attributes are
 * singletons created by {@link EntityType#attr} or {@link EntityType#lookup}, compared by identity.
 */
public final class Attr<T, V> {
    /** Reads an attribute, from the entity alone or by looking it up in the scan. */
    @FunctionalInterface
    public interface Getter<T, V> {
        V get(T entity, FactAccess facts);
    }

    private final EntityType<T> owner;
    private final String name;
    private final QType<V> type;
    private final Getter<T, V> getter;
    private final boolean looksUp;
    private final Function<T, Location> origin;

    Attr(EntityType<T> owner, String name, QType<V> type, Function<T, V> getter, Function<T, Location> origin) {
        this(owner, name, type, (entity, facts) -> getter.apply(entity), false, origin);
    }

    Attr(EntityType<T> owner, String name, QType<V> type, Getter<T, V> getter, boolean looksUp, Function<T, Location> origin) {
        this.owner = owner;
        this.name = name;
        this.type = type;
        this.getter = getter;
        this.looksUp = looksUp;
        this.origin = origin;
    }

    public EntityType<T> owner() {
        return owner;
    }

    public String name() {
        return name;
    }

    public QType<V> type() {
        return type;
    }

    /** Whether reading it looks something up in the scan ({@code t.kind} reads the class file), rather than the entity alone. */
    public boolean looksUp() {
        return looksUp;
    }

    /** The attribute of an entity, for an attribute that needs nothing but the entity. */
    public V get(T entity) {
        if (looksUp) {
            throw new IllegalStateException(this + " is looked up in a scan; read it with get(entity, facts)");
        }
        return getter.get(entity, null);
    }

    public V get(T entity, FactAccess facts) {
        return getter.get(entity, facts);
    }

    /** {@link #get(Object, FactAccess)} for an entity known only as an object. */
    public V getFrom(Object entity, FactAccess facts) {
        return get(owner.javaType().cast(entity), facts);
    }

    /**
     * Where this attribute's value was read for {@code entity} ({@code i.value}: the {@code @Value} it came from), so
     * a function given the value can cite it; {@link Location#NOWHERE} when the attribute doesn't say.
     */
    public Location origin(Object entity) {
        return entity == null ? Location.NOWHERE : origin.apply(owner.javaType().cast(entity));
    }

    @Override
    public String toString() {
        return owner.name() + "." + name;
    }
}
