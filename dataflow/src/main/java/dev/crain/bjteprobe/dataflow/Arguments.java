package dev.crain.bjteprobe.dataflow;

import dev.crain.bjteprobe.code.JvmType;
import dev.crain.bjteprobe.code.MethodRef;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.BiConsumer;

/**
 * What a method's arguments hold on one path into it, read as the code fixes them: a grammar trace follows a builder
 * from the method it starts at into helpers and customizer lambdas, and an effect's argument there is read through the
 * calls that led to it. A static field holding text is what {@link StaticFields} says it holds for good; a parameter
 * holding text ({@code requestMatchers(paths)} in {@code configure(HttpSecurity http, String[] paths)}) is what the
 * caller passed at that call ({@code configure(http, new String[]{"/admin/**"})}), read the same way in the caller's
 * terms, and so on up to the method the path starts at. Two callers of one helper each have their own values.
 *
 * <p>A caller's value is fixed when it is made of constants (a literal, an array of constants with every index set, a
 * constant of its own class), possibly through a fixed static field or a parameter fixed further up. An array the
 * caller builds and passes on is fixed only if every use of it where it is built reads it ({@link StaticFields#built}:
 * the helper, and what it passes the array on to, only read it), by the allow-list a static array has. Otherwise the
 * parameter isn't fixed, and its reason says why: the method the path starts at is given it by a caller the path
 * doesn't know (a bean method's is injected), the caller computes it, or something may write into it. The argument then
 * stays the parameter, as an unfixed static field stays the field read, and the reason goes to {@code unfixed}.
 *
 * <p>Only values a reading may take as text are read this way: a parameter whose declared type is a primitive, a boxed
 * primitive, {@code String} or an array ({@link StaticFields#holdsText(JvmType)}). Another parameter (a filter, a
 * converter, the builder itself) stays a reference and says nothing, and so does a lambda's own parameter, which the
 * library passes.
 *
 * <p>A parameter of the method the path starts at is never fixed. Whether a step reports an unfixed part depends
 * instead on what the grammar's readings of the effect read ({@code Tracer}, {@code Grammar#reads}): a URI variable the
 * template keeps as {@code {id}} says nothing, a URL built from it does. An array built on the path is checked at every
 * use where it is built, not only in the helper given it.
 *
 * <p>Not thread-safe; one per method on a path, sharing a {@link StaticFields}.
 */
public final class Arguments {
    /** A parameter's value as the code fixes it, or (empty) why the code doesn't. */
    private record Binding(Optional<Val> value, String why) {
        static Binding fixed(Val value) {
            return new Binding(Optional.of(value), "");
        }

        static Binding unfixed(String why) {
            return new Binding(Optional.empty(), why);
        }
    }

    private final StaticFields statics;
    private final MethodRef method;
    /** The method that called this one on the path, in whose terms {@link #passed} is; null where the path starts. */
    private final Arguments caller;
    /** What the caller passed for each parameter, by index; shorter for a lambda, whose own parameters the library passes. */
    private final List<Val> passed;
    private final Map<Integer, Optional<Binding>> bound = new HashMap<>();

    private Arguments(StaticFields statics, MethodRef method, Arguments caller, List<Val> passed) {
        this.statics = statics;
        this.method = method;
        this.caller = caller;
        this.passed = List.copyOf(passed);
    }

    /** The method a path starts at: whoever calls it passes its parameters, so none is fixed. */
    public static Arguments start(MethodRef method, StaticFields statics) {
        return new Arguments(statics, method, null, List.of());
    }

    public MethodRef method() {
        return method;
    }

    /** {@code callee}, called from this method with {@code args} (this method's values, its receiver left out). */
    public Arguments call(MethodRef callee, List<Val> args) {
        return new Arguments(statics, callee, this, args);
    }

    /**
     * A lambda or method reference this method makes, called on the path: its parameters are first the values it
     * captured (past the receiver of an instance one, which is its {@code this}), then what the library passes it.
     */
    public Arguments lambda(Val.Fn fn) {
        int receiver = fn.kind() == dev.crain.bjteprobe.code.ir.Expr.RefKind.STATIC ? 0 : 1;
        List<Val> captured = fn.captured().size() > receiver ? fn.captured().subList(receiver, fn.captured().size()) : List.of();
        return new Arguments(statics, fn.impl(), this, captured);
    }

    /**
     * {@code value}, in this method's terms, with what the code fixes in place of each part holding text: a parameter
     * by what its caller passed, a static field by what it holds for good. A part the code doesn't fix stays, and
     * {@code unfixed} is told the part and why, once per part: {@code p0(paths) not fixed: it is Probe#api's parameter
     * p1(path), which its caller passes}, or where the path starts, {@code p1(path) not fixed: it is a parameter of
     * Probe#api, which its caller passes}. Whether a step reports it is the grammar's to say: only where what it shows
     * of the effect reads the part ({@code Tracer}).
     */
    public Val resolve(Val value, BiConsumer<Val, String> unfixed) {
        value = built(value, unfixed);
        escaped(value, unfixed);
        if (!StaticFields.contains(value, Val.Param.class::isInstance)) {
            return statics.resolve(value, unfixed);
        }
        Set<String> told = new LinkedHashSet<>();
        Val bound = Vals.transform(value, node -> {
            if (node instanceof Val.Param param && holdsText(param)) {
                Optional<Binding> binding = binding(param);
                if (binding.isEmpty()) {
                    return node;
                }
                if (binding.get().value().isPresent()) {
                    return binding.get().value().get();
                }
                if (told.add(param.render())) {
                    // The method the path starts at names itself; deeper, the reason names where the value came from.
                    unfixed.accept(node, param.render() + " not fixed: " + (caller == null
                            ? "it is a parameter of " + StaticFields.who(method) + ", which its caller passes" : binding.get().why()));
                }
            }
            return node;
        });
        return statics.resolve(bound, unfixed);
    }

    /**
     * {@code value}, an argument that is an array of text as written here, built by this method or one it called
     * ({@code requestMatchers(paths)}, varargs included; not one read from a parameter, which {@link #bind} checks), or an
     * opaque value in its place where the
     * array may change once built ({@link StaticFields#built}), with {@code unfixed} told why:
     * {@code String[] paths = {"/a/**"}; Runnable widen = () -> paths[0] = "/b/**"; widen.run(); http.securityMatcher(paths)}
     * doesn't fix {@code /a/**}. The method that built the array is checked too, not only a helper or lambda it is
     * passed on to: reading its elements as written there would give a wrong {@code /a/**} and no {@code /b/**}. The
     * array becomes an opaque value, so the step's patterns are unknown, as for an unfixed parameter (not: its elements
     * as written, reported unfixed, which would read "a {@code /a/**} matcher" TRUE where the lambda replaced it). An
     * element read from it is the dataflow's ({@link #escaped}).
     */
    private Val built(Val value, BiConsumer<Val, String> unfixed) {
        if (!(value instanceof Val.ArrayOf array) || !StaticFields.holdsText(array.component())) {
            return value;
        }
        Optional<String> changed = statics.built(array.site());
        if (changed.isPresent()) {
            Val unknown = new Val.Opaque("array changed after building", array.sources());
            unfixed.accept(unknown, array.render() + " not fixed: " + changed.get());
            return unknown;
        }
        return value;
    }

    /**
     * Tells {@code unfixed} each part of {@code value} that is a read of a slot of an object or array that escaped
     * ({@link Escapes}): {@code String[] p = {"/a/**"}; Runnable w = () -> p[0] = "/b/**"; w.run();
     * http.securityMatcher(p[0])} gives {@code String[]{0: "/a/**"}[0] not fixed: Probe#patternElement captures it in
     * Probe#lambda$patternElement$0(String[]), which stores into its elements}, where reading the element as written
     * would give a wrong {@code /a/**}, and no {@code /b/**}.
     */
    private static void escaped(Val value, BiConsumer<Val, String> unfixed) {
        if (StaticFields.contains(value, part -> Escapes.unfixed(part).isPresent())) {
            Vals.transform(value, node -> {
                Escapes.unfixed(node).ifPresent(why -> unfixed.accept(node, why));
                return node;
            });
        }
    }

    /** {@code value} with each of {@code parts} in it replaced by what the map gives for it. */
    public static Val replace(Val value, Map<Val, Val> parts) {
        return parts.isEmpty() ? value : Vals.transform(value, node -> parts.getOrDefault(node, node));
    }

    /** Whether {@code part} is {@code value} or a part of it. */
    public static boolean holds(Val value, Val part) {
        return StaticFields.contains(value, part::equals);
    }

    /** Whether a parameter of this method holds text, by its declared type. */
    private boolean holdsText(Val.Param param) {
        List<JvmType> declared = JvmType.parameters(method.descriptor());
        return param.index() < declared.size() && StaticFields.holdsText(declared.get(param.index()));
    }

    /**
     * What parameter {@code param} of this method holds on this path, fixed or not; empty for a lambda's own parameter,
     * which the library passes. Computed once.
     */
    private Optional<Binding> binding(Val.Param param) {
        Optional<Binding> known = bound.get(param.index());
        if (known == null) {
            if (caller == null) {
                known = Optional.of(Binding.unfixed("it is " + StaticFields.who(method) + "'s parameter " + param.render() + ", which its caller passes"));
            } else if (param.index() < passed.size()) {
                known = Optional.of(caller.bind(passed.get(param.index())));
            } else {
                known = Optional.empty();
            }
            bound.put(param.index(), known);
        }
        return known;
    }

    /** What this method passes as {@code raw}, in its own terms, holds for good, or why the code doesn't fix it. */
    private Binding bind(Val raw) {
        if (raw instanceof Val.Param param) {
            return binding(param).orElseGet(() -> Binding.unfixed("it is " + StaticFields.who(method) + "'s parameter " + param.render()
                    + ", which the library passes"));
        }
        List<String> inside = new ArrayList<>();
        Set<Val> unknown = new HashSet<>();
        Val value = Vals.transform(raw, node -> switch (node) {
            case Val.Param param -> {
                Optional<Binding> binding = binding(param);
                if (binding.isPresent() && binding.get().value().isPresent()) {
                    yield binding.get().value().get();
                }
                unknown.add(node);
                inside.add(param.render() + " not fixed: " + binding.map(Binding::why).orElse("the library passes it"));
                yield node;
            }
            case Val.Static read when StaticFields.holdsText(read.field()) -> {
                StaticFields.Read held = statics.read(read.field());
                if (held.value().isPresent()) {
                    yield held.value().get();
                }
                unknown.add(node);
                inside.add(read.field().owner().simpleName() + "." + read.field().name() + " not fixed: " + held.why());
                yield node;
            }
            default -> node;
        });
        String passes = StaticFields.who(method) + " passes " + raw.render();
        if (!constant(value, unknown)) {
            return Binding.unfixed(passes + ", which isn't made of constants");
        }
        if (!inside.isEmpty()) {
            return Binding.unfixed(passes + ", and " + inside.getFirst());
        }
        // An array built on the path is fixed only if every use of it where it is built reads it.
        for (Val.ArrayOf array : arrays(raw, new ArrayList<>())) {
            Optional<String> changed = statics.built(array.site());
            if (changed.isPresent()) {
                return Binding.unfixed(changed.get());
            }
        }
        return Binding.fixed(value);
    }

    /** Whether a value is made of constants, counting {@code unknown} (parts the code doesn't fix) as constants. */
    private static boolean constant(Val value, Set<Val> unknown) {
        if (unknown.contains(value)) {
            return true;
        }
        if (value instanceof Val.ArrayOf array) {
            return array.anyIndex().isEmpty() && array.elements().keySet().equals(indexes(array.elements().size()))
                    && array.elements().values().stream().allMatch(element -> constant(element, unknown));
        }
        return StaticFields.constant(value);
    }

    private static Set<Integer> indexes(int size) {
        Set<Integer> all = new HashSet<>();
        for (int i = 0; i < size; i++) {
            all.add(i);
        }
        return all;
    }

    /** The arrays a value is or holds, as written: built on the path, not read from a parameter or a field. */
    private static List<Val.ArrayOf> arrays(Val value, List<Val.ArrayOf> into) {
        if (value instanceof Val.ArrayOf array) {
            into.add(array);
            array.elements().values().forEach(element -> arrays(element, into));
            array.anyIndex().ifPresent(element -> arrays(element, into));
        }
        return into;
    }
}
