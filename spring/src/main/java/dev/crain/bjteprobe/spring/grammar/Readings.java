package dev.crain.bjteprobe.spring.grammar;

import dev.crain.bjteprobe.code.JvmType;
import dev.crain.bjteprobe.code.TypeName;
import dev.crain.bjteprobe.core.Candidate;
import dev.crain.bjteprobe.core.Symbol;
import dev.crain.bjteprobe.dataflow.Site;
import dev.crain.bjteprobe.dataflow.Val;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * How grammar attributes read the dataflow values an effect holds: as the values a query compares with. Each value a
 * reading takes is told to the recorder {@link #recording} sets, so a grammar can say which parts of an effect its
 * attributes read ({@link TraceGrammar#reads}).
 */
final class Readings {
    /** Told each value a reading takes, while {@link #recording}; none otherwise. */
    private static final ThreadLocal<Consumer<Val>> READ = new ThreadLocal<>();

    private Readings() {
    }

    /** {@code reading}, telling {@code read} each value it takes. */
    static <T> T recording(Consumer<Val> read, Supplier<T> reading) {
        Consumer<Val> outer = READ.get();
        READ.set(outer == null ? read : outer.andThen(read));
        try {
            return reading.get();
        } finally {
            READ.set(outer);
        }
    }

    /** {@code value}, told to the recorder if there is one. */
    private static Val read(Val value) {
        Consumer<Val> recorder = READ.get();
        if (recorder != null && value != null) {
            recorder.accept(value);
        }
        return value;
    }

    /**
     * {@code predicate}, every value it holds told to the recorder: an attribute that shows the predicate (rendered) reads
     * all of them, so a value the code doesn't fix in it is reported on its step.
     */
    static <T extends RoutePredicate> T recorded(T predicate) {
        predicate.values().forEach(Readings::read);
        return predicate;
    }

    /** A string constant's text; null (no value) for anything else, whose text the code doesn't fix. */
    static String text(Val value) {
        return read(value) instanceof Val.Const constant && constant.value() instanceof String text ? text : null;
    }

    /** {@link #text} of an optional value; null when there is none. */
    static String text(Optional<Val> value) {
        return value.map(Readings::text).orElse(null);
    }

    /** {@link #text} of the first value; null when there is none. */
    static String first(List<Val> values) {
        return values.isEmpty() ? null : text(values.getFirst());
    }

    /** Each value's text, in order; null (no value) when one isn't a string constant, so the list isn't known. */
    static List<String> texts(List<Val> values) {
        return each(values, Readings::text);
    }

    /**
     * The constant a static field read names: a field of its own class, an enum's constant or {@code HttpMethod.POST}
     * ({@code POST}). Null for anything else, a field holding a value included ({@code SecurityConfig.ADMIN_PATHS}, a
     * {@code String[]}): its name is no value of it. What such a field holds for good the tracer has already read in
     * its place ({@link dev.crain.bjteprobe.dataflow.StaticFields}); one left as a field read isn't fixed by the
     * code, and its step says so.
     */
    static String constant(Val value) {
        return read(value) instanceof Val.Static read && read.field().type() instanceof JvmType.Reference type && type.name().equals(read.field().owner())
                ? read.field().name() : null;
    }

    /** A string's text, or a constant's name ({@code DispatcherType.FORWARD} is {@code FORWARD}); null for anything else. */
    static String name(Val value) {
        return text(value) != null ? text(value) : constant(value);
    }

    /** Each value's {@link #name}, in order; null (no value) when one has none. */
    static List<String> constants(List<Val> values) {
        return each(values, Readings::name);
    }

    /**
     * Each value as a literal the code fixes: a string, number or boolean constant's text, or a constant's name; null
     * (no value) when one is none of these (a bean, a call's result, a parameter or field holding a value the code
     * doesn't fix: one it fixes, the tracer has already read in its place).
     */
    static List<String> literals(List<Val> values) {
        return each(values, value -> value instanceof Val.Const constant
                && (constant.value() instanceof String || constant.value() instanceof Number || constant.value() instanceof Boolean)
                ? String.valueOf(constant.value()) : constant(value));
    }

    /** Each value read as {@code read} does; null when one has no value. The list is read whole, every value taken. */
    private static List<String> each(List<Val> values, Function<Val, String> read) {
        values.forEach(Readings::read);
        List<String> all = new ArrayList<>();
        for (Val value : values) {
            String one = read.apply(value);
            if (one == null) {
                return null;
            }
            all.add(one);
        }
        return List.copyOf(all);
    }

    /**
     * The class a value shows: what was constructed, a call's declared result, a class literal, a lambda's interface, or
     * a parameter's declared type in the method {@code site} is in. Empty when it shows none.
     */
    static Optional<TypeName> typeOf(Val value, Site site) {
        JvmType type = switch (read(value)) {
            case Val.Obj obj -> JvmType.of(obj.type());
            case Val.Call call -> JvmType.returnType(call.method().descriptor());
            case Val.ClassLit literal -> literal.type();
            case Val.Fn fn -> JvmType.of(fn.iface());
            case Val.Param param -> {
                List<JvmType> parameters = JvmType.parameters(site.method().descriptor());
                yield param.index() < parameters.size() ? parameters.get(param.index()) : null;
            }
            default -> null;
        };
        return type instanceof JvmType.Reference reference ? Optional.of(reference.name()) : Optional.empty();
    }

    /**
     * Where a value was made: the {@code new} it is, or the static call that made it ({@code fromHierarchy(..)}). Empty
     * for anything else (a parameter, a field, an instance call's result), whose origin the value doesn't show. Objects
     * are joined by it: a chain's {@code jwtAuthenticationConverter(..)} argument and the converter's own setters.
     */
    static Optional<Site> madeAt(Val value) {
        return switch (read(value)) {
            case Val.Obj obj -> Optional.of(obj.site());
            case Val.Call call when call.receiver().isEmpty() -> Optional.of(call.site());
            default -> Optional.empty();
        };
    }

    /**
     * Whether {@code type} is one of {@code symbol}'s spellings, in any version: the class a value was built as names
     * the version that built it, so no version needs choosing.
     */
    static boolean is(TypeName type, Symbol.TypeSym symbol) {
        return symbol.candidates().stream().map(Candidate::name).anyMatch(type.binaryName()::equals);
    }
}
