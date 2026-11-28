package dev.crain.bjteprobe.query.schema;

import dev.crain.bjteprobe.core.Location;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;

/**
 * Attributes shared by several variants of an entity type: every {@link Variant} whose {@link Variant#kind() kind}
 * extends or implements this family's kind. For traces, a family is a parent effect type: an attribute declared on
 * it reads on the steps of every grammar whose effects extend it. That is how a union of variants reads an attribute
 * without narrowing further: one the family declares is aligned across its members. Declared with
 * {@link EntityType#family}.
 *
 * <p>The Java DSL ranges over a union of the family's variants with {@link #union}, typed by the family, so javac
 * lets a query read only what every member has: the base type's attributes and the family's.
 *
 * @param <U> the rows of any member, as Java sees them: {@code TraceStep<? extends WebSecurityEffect>}
 */
public final class Family<U> {
    private final EntityType<?> base;
    private final String name;
    private final Class<?> kind;
    private final Map<String, Attr<U, ?>> attributes = Collections.synchronizedMap(new LinkedHashMap<>());

    Family(EntityType<?> base, String name, Class<?> kind) {
        this.base = base;
        this.name = name;
        this.kind = kind;
    }

    public EntityType<?> base() {
        return base;
    }

    /** As messages name it: {@code WebSecurityEffect}. */
    public String name() {
        return name;
    }

    public Class<?> kind() {
        return kind;
    }

    /** Whether {@code variant} is a member: its kind extends or implements this family's. */
    public boolean covers(Variant<?> variant) {
        return variant.base() == base && kind.isAssignableFrom(variant.kind());
    }

    /** The variants declared so far that are members, in the order they were declared. */
    public List<Variant<?>> members() {
        return base.variants().stream().<Variant<?>>map(variant -> variant).filter(this::covers).toList();
    }

    /** Whether {@code row}, a row of the base type, is a row of a member. */
    public boolean has(Object row) {
        if (row == null) {
            return false;
        }
        String variant = base.discriminator().orElseThrow().getFrom(row, null);
        return base.variant(variant).filter(this::covers).isPresent();
    }

    /**
     * Declares an attribute of every member's rows, read by {@code getter}; on another variant's row it has no value
     * (null). Its name is unique among the base type's attributes and those of each member. Call it from static
     * initialisers only, before the type is used.
     */
    public <V> Attr<U, V> attr(String attribute, QType<V> type, Function<U, V> getter) {
        @SuppressWarnings("unchecked")
        EntityType<U> owner = (EntityType<U>) base;
        return declare(attribute, new Attr<>(owner, attribute, type, row -> has(row) ? getter.apply(row) : null, row -> Location.NOWHERE));
    }

    /**
     * Declares an attribute of every member's rows looked up in the scan rather than held by the row, as
     * {@link EntityType#lookup} does for a type: a security matcher step's {@code request}, whose dialect the version
     * facts give. On another variant's row it has no value (null). As {@link #attr}, its name is unique, and it is
     * declared from static initialisers only; the class declaring it may be another area's than the family's, and is
     * then initialised before the family is registered.
     */
    public <V> Attr<U, V> lookup(String attribute, QType<V> type, Attr.Getter<U, V> getter) {
        @SuppressWarnings("unchecked")
        EntityType<U> owner = (EntityType<U>) base;
        return declare(attribute, new Attr<>(owner, attribute, type, (row, facts) -> has(row) ? getter.get(row, facts) : null, true,
                row -> Location.NOWHERE));
    }

    private <V> Attr<U, V> declare(String attribute, Attr<U, V> declared) {
        synchronized (base) {
            base.checkFamilyAttribute(attribute, this);
            if (attributes.putIfAbsent(attribute, declared) != null) {
                throw new IllegalStateException(name + " already has an attribute " + attribute);
            }
        }
        return declared;
    }

    /** The attribute this family declares, if any. */
    public Optional<Attr<U, ?>> attribute(String attribute) {
        return Optional.ofNullable(attributes.get(attribute));
    }

    /** Its attributes, in the order they were declared. */
    public List<Attr<U, ?>> ownAttributes() {
        synchronized (attributes) {
            return List.copyOf(attributes.values());
        }
    }

    /**
     * A source over the rows of several members, typed by this family: {@code TRACE.of(WEB.union(A, B))} ranges over
     * both grammars' steps and prints {@code where (s.grammar == "a" or s.grammar == "b")}. Each part is a member or a
     * union of members.
     */
    @SafeVarargs
    public final Variants<U> union(Variants<? extends U>... parts) {
        List<Variants<? extends U>> list = new ArrayList<>();
        for (Variants<? extends U> part : parts) {
            list.add(part);
        }
        return union(list);
    }

    /** As {@link #union(Variants[])}. */
    public Variants<U> union(List<? extends Variants<? extends U>> parts) {
        List<Variant<?>> members = new ArrayList<>();
        for (Variants<? extends U> part : parts) {
            for (Variant<?> member : part.members()) {
                if (!covers(member)) {
                    throw new IllegalArgumentException(member + " is not a member of " + name);
                }
                if (!members.contains(member)) {
                    members.add(member);
                }
            }
        }
        if (members.isEmpty()) {
            throw new IllegalArgumentException("A union has at least one member");
        }
        return new Union<>(base, List.copyOf(members));
    }

    private record Union<U>(EntityType<?> base, List<Variant<?>> members) implements Variants<U> {
    }

    @Override
    public String toString() {
        return name;
    }
}
