package dev.crain.bjteprobe.query.schema;

import dev.crain.bjteprobe.core.Applicability;
import dev.crain.bjteprobe.core.Fact;
import dev.crain.bjteprobe.core.Location;
import java.util.List;

/**
 * A function written in Java, callable from both DSLs: {@code enabled(b)}. The operator {@code has} calls the
 * function of that name. Create one through {@link Fn1} or {@link Fn2}, which also give the Java DSL a typed
 * handle.
 *
 * <p>The result is a {@link Fact}: its value, and the evidence and assumptions behind it, which the query carries
 * into every row the result decides. A function that can't determine a value returns {@link Fact#undetermined()},
 * whose value is null, never an in-band value such as {@code ""}.
 *
 * <p>Each argument comes with where it was read: an attribute's {@link Attr#origin} ({@code i.value} is read at the
 * {@code @Value} it came from), or {@link Location#NOWHERE} for a literal or a computed value.
 *
 * <p>A function whose body is for some versions of a library says which ({@link #covers}, given with
 * {@link Fn1#covering}). On a scan that has the library at a version none covers, a call has no body: its value is
 * undetermined, saying so, and the statement has a {@code NO_BODY} diagnostic. On a scan without the library, it has
 * no value, as a relation has no rows.
 */
public final class FunctionDef {
    private final String name;
    private final List<ParamDef> params;
    private final QType<?> result;
    private final Impl impl;
    private final List<CoarseKey<Object>> keys;
    private final List<Applicability.InRange> covers;

    /** A parameter: its name, as messages and the Java DSL write it, and its type. */
    public record ParamDef(String name, QType<?> type) {
    }

    /** The function's body: its value for {@code args}, each read at the matching {@code origins} entry. */
    @FunctionalInterface
    public interface Impl {
        Fact<?> apply(List<Object> args, List<Location> origins, FunctionContext context);
    }

    FunctionDef(String name, List<ParamDef> params, QType<?> result, Impl impl) {
        this(name, params, result, impl, List.of());
    }

    FunctionDef(String name, List<ParamDef> params, QType<?> result, Impl impl, List<CoarseKey<Object>> keys) {
        this(name, params, result, impl, keys, List.of());
    }

    private FunctionDef(String name, List<ParamDef> params, QType<?> result, Impl impl, List<CoarseKey<Object>> keys,
            List<Applicability.InRange> covers) {
        this.name = name;
        this.params = List.copyOf(params);
        this.result = result;
        this.impl = impl;
        this.keys = List.copyOf(keys);
        this.covers = List.copyOf(covers);
        if (!keys.isEmpty() && (keys.size() != params.size() || result != Prim.BOOL)) {
            throw new IllegalArgumentException(name + ": coarse keys are for a Bool function, one per argument");
        }
    }

    /** The same function with a coarse key per argument ({@link Fn2#keyed}). */
    FunctionDef keyed(List<CoarseKey<Object>> keys) {
        return new FunctionDef(name, params, result, impl, keys, covers);
    }

    /** The same function, its body for {@code versions} only ({@link Fn1#covering}). */
    FunctionDef covering(List<Applicability.InRange> versions) {
        return new FunctionDef(name, params, result, impl, keys, versions);
    }

    /**
     * The versions of a library this function's body is for; empty (the default) for a body that holds on every scan,
     * reading version facts itself where behaviour differs.
     */
    public List<Applicability.InRange> covers() {
        return covers;
    }

    /** Whether each argument has a {@link CoarseKey}, so a join through this function may compare within buckets. */
    public boolean keyed() {
        return !keys.isEmpty();
    }

    /** The bucket of {@code value} as argument {@code index}: {@link CoarseKey#ANY} for no value, or a function without keys. */
    public Object bucket(int index, Object value) {
        if (keys.isEmpty() || value == null) {
            return CoarseKey.ANY;
        }
        Object bucket = keys.get(index).bucket(value);
        return bucket == null ? CoarseKey.ANY : bucket;
    }

    public String name() {
        return name;
    }

    public List<ParamDef> params() {
        return params;
    }

    public QType<?> result() {
        return result;
    }

    /** The function on {@code args}, each read at the matching {@code origins} entry. */
    public Fact<?> apply(List<Object> args, List<Location> origins, FunctionContext context) {
        return impl.apply(args, origins, context);
    }

    public String signature() {
        return name + params.stream().map(param -> param.name() + ": " + param.type().name())
                .collect(java.util.stream.Collectors.joining(", ", "(", ")")) + ": " + result.name();
    }

    @Override
    public String toString() {
        return signature();
    }
}
