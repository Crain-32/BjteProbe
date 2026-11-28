package dev.crain.bjteprobe.spring.grammar;

import dev.crain.bjteprobe.dataflow.grammar.Effect;
import dev.crain.bjteprobe.query.schema.Attr;
import dev.crain.bjteprobe.query.schema.Family;
import dev.crain.bjteprobe.query.schema.QType;
import dev.crain.bjteprobe.query.schema.Variants;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Function;

/**
 * The machinery behind a parent effect type: the {@link Family} of every grammar whose effects extend it, whose
 * attributes those grammars share. Servlet and reactive security fork from one, {@link WebSecurityEffect}, so a query
 * over both stacks reads a matcher's {@code patterns} on either without narrowing further.
 *
 * <p>A parent is a sealed interface that declares its attributes and its union as its own static members, built with
 * this class ({@code WebSecurityEffect.MATCHER_KIND}, {@code WebSecurityEffect.union(a, b)}); Java code names the
 * parent, never this class. List the parent's family in {@link GrammarFacts#FAMILIES}, so it exists, with its
 * attributes, before any query is checked, and is the {@code spring.grammar} domain's. One no domain registers is read
 * wherever {@code trace} is.
 *
 * @param <P> the parent effect type
 */
final class EffectFamily<P extends Effect> {
    /** One per parent: the query language allows one family per kind. */
    private static final Map<Class<?>, EffectFamily<?>> BY_PARENT = new ConcurrentHashMap<>();

    private final Class<P> parent;
    private final Family<TraceStep<? extends P>> family;
    /** The readings of the effect its attributes are ({@link #attr}), in the order they were declared. */
    private final List<Function<? super P, ?>> readings = new CopyOnWriteArrayList<>();

    private EffectFamily(Class<P> parent) {
        this.parent = parent;
        this.family = TraceStep.TYPE.family(parent.getSimpleName(), parent);
    }

    /**
     * The readings of an effect the families of {@code effects} (a grammar's effect type) declare as attributes: those
     * of every family whose parent it extends. Each family's parent must be initialised, so its attributes are declared.
     */
    @SuppressWarnings("unchecked")
    static List<Function<Object, ?>> readingsOf(Class<?> effects) {
        List<Function<Object, ?>> all = new ArrayList<>();
        for (EffectFamily<?> family : BY_PARENT.values()) {
            if (family.parent.isAssignableFrom(effects)) {
                family.readings.forEach(reading -> all.add((Function<Object, ?>) reading));
            }
        }
        return all;
    }

    /** The family of every grammar whose effects extend {@code parent}: declared on first use, the same one after. */
    @SuppressWarnings("unchecked")
    static <P extends Effect> EffectFamily<P> of(Class<P> parent) {
        return (EffectFamily<P>) BY_PARENT.computeIfAbsent(parent, kind -> new EffectFamily<>(parent));
    }

    /**
     * An attribute of every member grammar's steps: {@code reading} of a step's effect, no value where it gives null,
     * where the step has no effect, and on the steps of grammars outside the family. Call it from static initialisers
     * only.
     */
    <V> Attr<TraceStep<? extends P>, V> attr(String name, QType<V> type, Function<? super P, V> reading) {
        readings.add(reading);
        return family.attr(name, type, step -> step.effect().<V>map(reading).orElse(null));
    }

    /**
     * An attribute of every member grammar's steps that reads more than the step's own effect: {@code reading} of the
     * step ({@link TraceStep#subject}, what its effect applies to), no value where it gives null and on the steps of
     * grammars outside the family. Call it from static initialisers only.
     */
    <V> Attr<TraceStep<? extends P>, V> stepAttr(String name, QType<V> type, Function<TraceStep<? extends P>, V> reading) {
        return family.attr(name, type, reading);
    }

    /**
     * A source over the steps of {@code grammars}, typed by the parent: {@code TRACE.of(Parent.union(A, B)).as("s")}
     * prints {@code where (s.grammar == "a" or s.grammar == "b")}.
     */
    Variants<TraceStep<? extends P>> union(List<? extends TraceGrammar<?, ? extends P>> grammars) {
        return family.union(grammars);
    }

    /** The family, as the query language sees it. */
    Family<TraceStep<? extends P>> family() {
        return family;
    }

    @Override
    public String toString() {
        return family.name();
    }
}
