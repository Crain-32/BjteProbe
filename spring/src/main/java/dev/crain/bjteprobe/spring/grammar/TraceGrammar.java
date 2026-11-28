package dev.crain.bjteprobe.spring.grammar;

import dev.crain.bjteprobe.core.Symbol;
import dev.crain.bjteprobe.dataflow.Arguments;
import dev.crain.bjteprobe.dataflow.Val;
import dev.crain.bjteprobe.dataflow.grammar.Effect;
import dev.crain.bjteprobe.dataflow.grammar.Grammar;
import dev.crain.bjteprobe.query.schema.Attr;
import dev.crain.bjteprobe.query.schema.EntityType;
import dev.crain.bjteprobe.query.schema.QType;
import dev.crain.bjteprobe.query.schema.Variant;
import dev.crain.bjteprobe.query.schema.Variants;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Function;

/**
 * A grammar whose trace steps are rows of the {@code trace} relation: the grammar, and the variant of
 * {@link TraceStep} its steps are, named as the grammar is. Its area declares the attributes of its steps as readings
 * of its typed effect, next to the grammar:
 *
 * <pre>
 * public static final Attr&lt;TraceStep&lt;SecurityEffect&gt;, Api&gt; API = GRAMMAR.attr("api", EnumType.of(Api.class),
 *         effect -&gt; effect instanceof Authorize authorize ? authorize.api() : null);
 * </pre>
 *
 * Text reads one on a variable narrowed to the grammar ({@code where s.grammar == "httpSecurity" ... s.api}), or
 * with a qualifier ({@code s.*httpSecurity.api}). Java binds the variable narrowed,
 * {@code TRACE.of(GRAMMAR).as("s")}, so javac rejects another grammar's attribute on it. The grammar belongs to the
 * family of each parent effect type its effects extend ({@link WebSecurityEffect}), and reads that family's attributes
 * too.
 *
 * <p>What the grammar shows of an effect is what its attributes read, its own and its families' ({@link #readings},
 * {@link #reads}): a value the code doesn't fix is reported on its step only where they read it. The generic columns
 * ({@code effect}, {@code args}) don't count: they show every argument.
 */
public final class TraceGrammar<S extends Enum<S>, E extends Effect> extends Grammar<S, E> implements Variants<TraceStep<E>> {
    private final Variant<TraceStep<E>> variant;
    /** The readings of the effect its own attributes are ({@link #attr}), in the order they were declared. */
    private final List<Function<? super E, ?>> readings = new CopyOnWriteArrayList<>();
    /** Its own readings and its families', once every class declaring them is initialised; null until first asked. */
    private volatile List<Function<? super E, ?>> all;
    /** The types a method's signature must name for it to be traced; empty for every method ({@link #tracing}). */
    private final List<Symbol.TypeSym> tracing;

    private TraceGrammar(Grammar<S, E> grammar, List<Symbol.TypeSym> tracing) {
        super(grammar);
        this.variant = TraceStep.TYPE.variant(grammar.name(), grammar.effects());
        this.tracing = List.copyOf(tracing);
    }

    /** {@code grammar}, as the {@code trace} relation's rows of it. One per grammar name. */
    public static <S extends Enum<S>, E extends Effect> TraceGrammar<S, E> of(Grammar<S, E> grammar) {
        return new TraceGrammar<>(grammar, List.of());
    }

    /**
     * {@code grammar}, tracing only the application methods whose signature (descriptor: parameters and return type)
     * names one of {@code tracing}'s spellings in the scan: a bean method returning a router function, a helper given a
     * builder, a lambda given one. Its steps still follow values into any helper or lambda, as every grammar's do. A scan
     * where no method names one traces nothing for it, which is what keeps a grammar for a DSL few applications use from
     * slowing every scan; one whose chains start in methods that name none of these types would lose them, so this is
     * for DSLs whose values a signature carries.
     */
    public static <S extends Enum<S>, E extends Effect> TraceGrammar<S, E> of(Grammar<S, E> grammar, List<Symbol.TypeSym> tracing) {
        if (tracing.isEmpty()) {
            throw new IllegalArgumentException("A grammar that traces only some methods needs the types that say which");
        }
        return new TraceGrammar<>(grammar, tracing);
    }

    /** The types a method's signature must name for this grammar to trace it; empty when it traces every method. */
    public List<Symbol.TypeSym> tracing() {
        return tracing;
    }

    /**
     * An attribute of this grammar's steps: {@code reading} of a step's effect, no value where it gives null, where the
     * step has no effect, and on another grammar's steps. Call it from static initialisers only.
     */
    public <V> Attr<TraceStep<E>, V> attr(String name, QType<V> type, Function<? super E, V> reading) {
        readings.add(reading);
        all = null;
        return variant.attr(name, type, step -> step.effect().<V>map(reading).orElse(null));
    }

    /** What the attributes of a step with {@code effect} read, in order: the grammar's own, then its families'. */
    @Override
    public Object readings(E effect) {
        List<Object> values = new ArrayList<>();
        for (Function<? super E, ?> reading : attributeReadings()) {
            values.add(reading.apply(effect));
        }
        return values;
    }

    /** Whether an attribute's reading of {@code effect} takes a value that holds {@code part}. */
    @Override
    public boolean reads(E effect, Val part) {
        List<Val> taken = new ArrayList<>();
        Readings.recording(taken::add, () -> readings(effect));
        return taken.stream().anyMatch(value -> Arguments.holds(value, part));
    }

    /**
     * Every reading of the effect an attribute of these steps is. The families' are declared by their parent types'
     * initialisers ({@link WebSecurityEffect}), and an interface isn't initialised with the classes implementing it, so
     * the effect type and its supertypes are first.
     */
    private List<Function<? super E, ?>> attributeReadings() {
        List<Function<? super E, ?>> known = all;
        if (known == null) {
            initialise(effects());
            List<Function<? super E, ?>> combined = new ArrayList<>(readings);
            EffectFamily.readingsOf(effects()).forEach(combined::add);
            known = List.copyOf(combined);
            all = known;
        }
        return known;
    }

    private static void initialise(Class<?> type) {
        try {
            Class.forName(type.getName(), true, type.getClassLoader());
        } catch (ClassNotFoundException impossible) {
            throw new IllegalStateException(impossible);
        }
        for (Class<?> up : type.getInterfaces()) {
            initialise(up);
        }
    }

    /** The {@code trace} rows of this grammar, as the query language sees them. */
    public Variant<TraceStep<E>> variant() {
        return variant;
    }

    @Override
    public EntityType<?> base() {
        return TraceStep.TYPE;
    }

    @Override
    public List<Variant<?>> members() {
        return List.of(variant);
    }
}
