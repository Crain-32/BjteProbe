package dev.crain.bjteprobe.query.schema;

import dev.crain.bjteprobe.core.Location;
import dev.crain.bjteprobe.core.Rendering;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.BiFunction;
import java.util.function.Function;

/**
 * A record-like type with named attributes: a fact ({@code Bean}, {@code Property}) or a code entity ({@code Type},
 * {@code Annotation}). Attributes are declared as constants next to the Java class, which the Java DSL uses
 * directly:
 *
 * <pre>
 * public static final EntityType&lt;Bean&gt; TYPE = EntityType.of("Bean", Bean.class, Bean::name);
 * public static final Attr&lt;Bean, String&gt; NAME = TYPE.attr("name", Prim.STRING, Bean::name);
 * </pre>
 */
public final class EntityType<T> implements QType<T> {
    private final String name;
    private final Class<T> javaType;
    private final Function<T, String> renderer;
    private final Map<String, Attr<T, ?>> attributes = Collections.synchronizedMap(new LinkedHashMap<>());
    private final Map<String, MultiAttr<T, ?>> multi = Collections.synchronizedMap(new LinkedHashMap<>());
    private volatile Attr<T, String> discriminator;
    private final Map<String, Variant<? extends T>> variants = Collections.synchronizedMap(new LinkedHashMap<>());
    private final List<Family<? extends T>> families = Collections.synchronizedList(new ArrayList<>());
    private volatile PartialOrder<T> order;
    private volatile BiFunction<T, Rendering, String> displayer;

    private EntityType(String name, Class<T> javaType, Function<T, String> renderer) {
        this.name = name;
        this.javaType = javaType;
        this.renderer = renderer;
    }

    public static <T> EntityType<T> of(String name, Class<T> javaType, Function<T, String> renderer) {
        return new EntityType<>(name, javaType, renderer);
    }

    /**
     * Says how {@code orderedBy} orders this type's values, where the order between some of them isn't known
     * ({@link PartialOrder}). Without one, values are ordered as they print. Once per type; call it from static
     * initialisers only, before the type is used.
     */
    public synchronized EntityType<T> ordered(PartialOrder<T> partialOrder) {
        if (order != null) {
            throw new IllegalStateException(name + " already has an order");
        }
        order = partialOrder;
        return this;
    }

    @Override
    public Optional<PartialOrder<T>> order() {
        return Optional.ofNullable(order);
    }

    /**
     * Says how a result shows this type's values to a reader ({@link #display}), where it differs from
     * {@link #render} by verbosity: a call site prints its place and target short. Call it from static initialisers
     * only, before the type is used.
     */
    public EntityType<T> displayedAs(BiFunction<T, Rendering, String> how) {
        displayer = how;
        return this;
    }

    @Override
    public String display(Object value, Rendering rendering) {
        BiFunction<T, Rendering, String> how = displayer;
        return how == null ? renderObject(value) : how.apply(javaType.cast(value), rendering);
    }

    /** Declares an attribute. Call it from static initialisers only, before the type is used. */
    public <V> Attr<T, V> attr(String attribute, QType<V> type, Function<T, V> getter) {
        return attr(attribute, type, getter, entity -> Location.NOWHERE);
    }

    /**
     * Declares an attribute whose value was read at {@code origin} (an annotation's value, read where the annotation
     * is), which a function given the value can cite ({@link Fn1#located}). Call it from static initialisers only.
     */
    public <V> Attr<T, V> attr(String attribute, QType<V> type, Function<T, V> getter, Function<T, Location> origin) {
        return declare(new Attr<>(this, attribute, type, getter, origin));
    }

    /**
     * Declares an attribute looked up in the scan rather than held by the entity: a {@code Type} is a class name, and
     * its {@code kind} is in the class file. Call it from static initialisers only, before the type is used.
     */
    public <V> Attr<T, V> lookup(String attribute, QType<V> type, Attr.Getter<T, V> getter) {
        return declare(new Attr<>(this, attribute, type, getter, true, entity -> Location.NOWHERE));
    }

    /**
     * Declares a multi-valued attribute: rows of {@code element} a query binds a variable to
     * ({@code from method m, m.annotation a}). It shares a name space with the single-valued attributes. Call it from
     * static initialisers only, before the type is used; another module may declare one on this type (the spring
     * module gives the code types their annotations).
     */
    public <E> MultiAttr<T, E> many(String attribute, QType<E> element, MultiAttr.Getter<T, E> getter) {
        MultiAttr<T, E> declared = new MultiAttr<>(this, attribute, element, getter);
        synchronized (attributes) {
            if (attributes.containsKey(attribute) || multi.putIfAbsent(attribute, declared) != null) {
                throw new IllegalStateException(name + " already has an attribute " + attribute);
            }
        }
        return declared;
    }

    private <V> Attr<T, V> declare(Attr<T, V> attr) {
        synchronized (this) {
            if (variantDeclaring(attr.name()).isPresent()) {
                throw new IllegalStateException(variantDeclaring(attr.name()).get() + " already has an attribute " + attr.name()
                        + ", which every " + name + " would then have");
            }
            synchronized (attributes) {
                if (multi.containsKey(attr.name()) || attributes.putIfAbsent(attr.name(), attr) != null) {
                    throw new IllegalStateException(name + " already has an attribute " + attr.name());
                }
            }
        }
        return attr;
    }

    /**
     * Says which attribute tells this type's rows apart: its value names the {@link Variant} a row is
     * ({@code grammar}, whose {@code "httpSecurity"} picks that grammar's trace steps). A where clause that compares it
     * with a string literal ({@code s.grammar == "httpSecurity"}) narrows the variable to that variant, so its
     * attributes can be read. Once per type, an attribute of its own that needs nothing but the row; call it from
     * static initialisers only. Every row's value names a declared variant, so a string that names none is a mistake
     * the checker reports.
     */
    public synchronized void discriminator(Attr<T, String> attribute) {
        if (attribute.owner() != this || attribute.looksUp()) {
            throw new IllegalArgumentException(attribute + " must be an attribute of " + name + " read from the row alone");
        }
        if (discriminator != null) {
            throw new IllegalStateException(name + " is already told apart by " + discriminator.name());
        }
        discriminator = attribute;
    }

    /** The attribute that tells this type's rows apart, if one does. */
    public Optional<Attr<T, String>> discriminator() {
        return Optional.ofNullable(discriminator);
    }

    /**
     * Declares the variant of rows whose discriminator is {@code value}, of {@code kind}: it belongs to each family
     * whose kind {@code kind} extends or implements. {@code U} is the variant's rows as Java sees them, a subtype of
     * {@code T} ({@code TraceStep<SecurityEffect>}). Call it from static initialisers only.
     */
    public synchronized <U extends T> Variant<U> variant(String value, Class<?> kind) {
        if (discriminator == null) {
            throw new IllegalStateException(name + " has no discriminator, so it has no variants");
        }
        Variant<U> declared = new Variant<>(this, value, kind);
        // Two families it belongs to mustn't give it one attribute twice.
        java.util.Set<String> inherited = new java.util.HashSet<>();
        for (Family<? extends T> family : families) {
            if (family.covers(declared)) {
                for (Attr<?, ?> attribute : family.ownAttributes()) {
                    if (!inherited.add(attribute.name())) {
                        throw new IllegalStateException(value + " would have two attributes " + attribute.name() + ", from two of its families");
                    }
                }
            }
        }
        if (variants.putIfAbsent(value, declared) != null) {
            throw new IllegalStateException(name + " already has a variant " + value);
        }
        return declared;
    }

    /** The variant whose discriminator is {@code value}, if one is declared. */
    public Optional<Variant<? extends T>> variant(String value) {
        return Optional.ofNullable(variants.get(value));
    }

    /** The variants, in the order they were declared. */
    public List<Variant<? extends T>> variants() {
        synchronized (variants) {
            return List.copyOf(variants.values());
        }
    }

    /**
     * Declares the family of every variant whose kind extends or implements {@code kind}, named {@code family} in
     * messages. {@code U} is a member's rows as Java sees them ({@code TraceStep<? extends WebSecurityEffect>}). Call it
     * from static initialisers only.
     */
    public synchronized <U extends T> Family<U> family(String family, Class<?> kind) {
        if (discriminator == null) {
            throw new IllegalStateException(name + " has no discriminator, so it has no families");
        }
        if (families.stream().anyMatch(other -> other.kind() == kind)) {
            throw new IllegalStateException(name + " already has a family for " + kind.getName());
        }
        Family<U> declared = new Family<>(this, family, kind);
        families.add(declared);
        return declared;
    }

    /** The families, in the order they were declared. */
    public List<Family<? extends T>> families() {
        synchronized (families) {
            return List.copyOf(families);
        }
    }

    /** A variant that declares {@code attribute}, itself or through a family. */
    private Optional<Variant<? extends T>> variantDeclaring(String attribute) {
        return variants().stream().filter(variant -> variant.attribute(attribute).isPresent()).findFirst();
    }

    /** Refuses a variant's attribute whose name the base type, the variant or a family covering it already has. */
    synchronized void checkVariantAttribute(String attribute, Variant<?> variant) {
        if (attributes.containsKey(attribute) || multi.containsKey(attribute)) {
            throw new IllegalStateException(name + " already has an attribute " + attribute + ", which " + variant + "'s rows have");
        }
        variant.attribute(attribute).ifPresent(found -> {
            throw new IllegalStateException(variant + " already has an attribute " + attribute);
        });
    }

    /** Refuses a family's attribute whose name the base type, or a variant it covers, already has. */
    synchronized void checkFamilyAttribute(String attribute, Family<?> family) {
        if (attributes.containsKey(attribute) || multi.containsKey(attribute)) {
            throw new IllegalStateException(name + " already has an attribute " + attribute + ", which " + family + "'s rows have");
        }
        for (Variant<?> member : family.members()) {
            member.attribute(attribute).ifPresent(found -> {
                throw new IllegalStateException(member + " already has an attribute " + attribute);
            });
        }
    }

    public Optional<Attr<T, ?>> attribute(String attribute) {
        return Optional.ofNullable(attributes.get(attribute));
    }

    /** The multi-valued attribute named {@code attribute}, if there is one. */
    public Optional<MultiAttr<T, ?>> many(String attribute) {
        return Optional.ofNullable(multi.get(attribute));
    }

    /** The multi-valued attributes, in the order they were declared. */
    public List<MultiAttr<T, ?>> manyAttributes() {
        synchronized (attributes) {
            return List.copyOf(multi.values());
        }
    }

    public Collection<Attr<T, ?>> attributes() {
        return Collections.unmodifiableCollection(attributes.values());
    }

    @Override
    public String name() {
        return name;
    }

    @Override
    public Class<T> javaType() {
        return javaType;
    }

    @Override
    public String render(T value) {
        return renderer.apply(value);
    }

    @Override
    public String toString() {
        return name;
    }
}
