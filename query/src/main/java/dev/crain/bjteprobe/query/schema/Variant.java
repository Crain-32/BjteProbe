package dev.crain.bjteprobe.query.schema;

import dev.crain.bjteprobe.core.Location;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;

/**
 * The rows of an entity type that one value of its discriminator picks out: a grammar's steps among the
 * {@code trace} relation's rows, picked by {@code s.grammar == "httpSecurity"}. A variant declares attributes of its
 * own, readings of what only its rows hold ({@code matcherKind}); a {@link Family} declares attributes for every
 * variant whose {@link #kind()} extends the family's. Declared with {@link EntityType#variant}.
 *
 * <p>Text reads a variant's attribute on a variable the where clause narrows to the variant
 * ({@code where s.grammar == "httpSecurity" ... select s.matcherKind}), or names the variant at the point of use
 * ({@code s.*httpSecurity.matcherKind}), which gives no value on other variants' rows. The Java DSL narrows at the
 * source, {@code TRACE.of(variant)}, so javac sees the attributes' row type.
 *
 * @param <U> the rows, as Java sees them
 */
public final class Variant<U> implements Variants<U> {
    private final EntityType<?> base;
    private final String name;
    private final Class<?> kind;
    private final Map<String, Attr<U, ?>> attributes = Collections.synchronizedMap(new LinkedHashMap<>());

    Variant(EntityType<?> base, String name, Class<?> kind) {
        this.base = base;
        this.name = name;
        this.kind = kind;
    }

    @Override
    public EntityType<?> base() {
        return base;
    }

    @Override
    public List<Variant<?>> members() {
        return List.of(this);
    }

    /** The discriminator's value for this variant's rows: {@code httpSecurity}. */
    public String name() {
        return name;
    }

    /** What decides which families this variant belongs to: each family whose kind this extends or implements. */
    public Class<?> kind() {
        return kind;
    }

    /** Whether {@code row}, a row of the base type, is one of this variant's. */
    public boolean has(Object row) {
        return row != null && name.equals(base.discriminator().orElseThrow().getFrom(row, null));
    }

    /**
     * Declares an attribute of this variant's rows, read by {@code getter}; on another variant's row it has no value
     * (null). Its name is unique among the base type's attributes and those of the families this variant belongs to.
     * Call it from static initialisers only, before the type is used.
     */
    public <V> Attr<U, V> attr(String attribute, QType<V> type, Function<U, V> getter) {
        @SuppressWarnings("unchecked")
        EntityType<U> owner = (EntityType<U>) base;
        Attr<U, V> declared = new Attr<>(owner, attribute, type, row -> has(row) ? getter.apply(row) : null, row -> Location.NOWHERE);
        synchronized (base) {
            base.checkVariantAttribute(attribute, this);
            if (attributes.putIfAbsent(attribute, declared) != null) {
                throw new IllegalStateException(name + " already has an attribute " + attribute);
            }
        }
        return declared;
    }

    /** The attribute this variant declares itself, if any. */
    public Optional<Attr<U, ?>> own(String attribute) {
        return Optional.ofNullable(attributes.get(attribute));
    }

    /** The attributes it declares itself, in the order they were declared. */
    public List<Attr<U, ?>> ownAttributes() {
        synchronized (attributes) {
            return List.copyOf(attributes.values());
        }
    }

    /** The families it belongs to, in the order they were declared. */
    public List<Family<?>> families() {
        return base.families().stream().<Family<?>>map(family -> family).filter(family -> family.covers(this)).toList();
    }

    /** {@code attribute} on this variant's rows: its own, or one a family it belongs to declares. */
    public Optional<Attr<?, ?>> attribute(String attribute) {
        Attr<?, ?> own = attributes.get(attribute);
        if (own != null) {
            return Optional.of(own);
        }
        return families().stream().flatMap(family -> family.attribute(attribute).stream()).<Attr<?, ?>>map(found -> found).findFirst();
    }

    /** Every attribute its rows have beyond the base type's, its own first, by name. */
    public List<String> attributeNames() {
        List<String> names = new java.util.ArrayList<>(ownAttributes().stream().map(Attr::name).toList());
        families().forEach(family -> family.ownAttributes().forEach(attribute -> names.add(attribute.name())));
        return names;
    }

    @Override
    public String toString() {
        return name;
    }
}
