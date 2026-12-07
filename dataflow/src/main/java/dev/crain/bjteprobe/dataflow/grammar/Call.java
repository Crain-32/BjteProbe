package dev.crain.bjteprobe.dataflow.grammar;

import dev.crain.bjteprobe.code.JvmType;
import dev.crain.bjteprobe.core.Symbol;
import dev.crain.bjteprobe.dataflow.Arguments;
import dev.crain.bjteprobe.dataflow.Invocation;
import dev.crain.bjteprobe.dataflow.StaticFields;
import dev.crain.bjteprobe.dataflow.Val;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;

/**
 * What an effect is built from: the call a transition matched, with its parameter types readable by vocabulary
 * symbol so that an effect never names a class directly.
 *
 * <p>Its arguments are read as the code fixes them ({@link Arguments}): a static field read that holds text
 * ({@code String}, a primitive, an array: {@code requestMatchers(ADMIN_PATHS)}) is what the field holds for good
 * ({@link StaticFields}), its array's elements spread as written ones are; a parameter that holds text, of a helper or
 * lambda the trace followed ({@code requestMatchers(paths)}), is what the caller passed at that call, read the same
 * way. Where the code doesn't fix such a field or parameter, the argument stays as written and {@link #unfixed()} says
 * why, so the step can report it where the grammar's readings of the effect read it.
 */
public final class Call {
    private final Invocation invocation;
    private final Function<Symbol.TypeSym, List<String>> spellings;
    private final Arguments arguments;
    /** Parts of the arguments to read as fixed, each replaced by its placeholder ({@link #fixing}); empty otherwise. */
    private final Map<Val, Val> fixed;
    private final Val[] args;
    /** Why each argument part the code doesn't fix isn't, with the part: the parameter or field read left as written. */
    private final Map<String, Val> unfixed = new LinkedHashMap<>();

    /** @param arguments what the parameters of the method making the call hold on the traced path */
    Call(Invocation invocation, Function<Symbol.TypeSym, List<String>> spellings, Arguments arguments) {
        this(invocation, spellings, arguments, Map.of());
    }

    private Call(Invocation invocation, Function<Symbol.TypeSym, List<String>> spellings, Arguments arguments, Map<Val, Val> fixed) {
        this.invocation = invocation;
        this.spellings = spellings;
        this.arguments = arguments;
        this.fixed = Map.copyOf(fixed);
        this.args = new Val[invocation.args().size()];
    }

    public Invocation invocation() {
        return invocation;
    }

    /** The called method's name. */
    public String name() {
        return invocation.method().name();
    }

    /** The arguments, each with the static fields and parameters it reads that hold text read as the code fixes them. */
    public List<Val> args() {
        List<Val> all = new ArrayList<>();
        for (int i = 0; i < args.length; i++) {
            all.add(read(i));
        }
        return List.copyOf(all);
    }

    public Optional<Val> arg(int index) {
        return index < args.length ? Optional.of(read(index)) : Optional.empty();
    }

    /**
     * Why an argument the effect read isn't fixed by the code: a static field holding text that isn't {@code static
     * final}, isn't set to constants by its class initialiser, or whose array is used other than read
     * ({@code SecurityConfig.ADMIN_PATHS not fixed: SecurityConfig#reset stores into its elements}); a parameter holding
     * text whose caller passes something it doesn't fix, or that the method the trace starts at is given
     * ({@code p0(paths) not fixed: it is SecurityConfig#api's parameter p1(path), which its caller passes}). Empty when
     * every one is.
     */
    public List<String> unfixed() {
        return List.copyOf(unfixed.keySet());
    }

    /** {@link #unfixed()}, each reason with the part it is about: the parameter or field read left in the argument. */
    Map<String, Val> unfixedParts() {
        return Collections.unmodifiableMap(unfixed);
    }

    /**
     * The same call with each of {@code parts} (keys) in its arguments read as the value the map gives it: a placeholder
     * constant, to see what an effect would show if the code fixed that part.
     */
    Call fixing(Map<Val, Val> parts) {
        return new Call(invocation, spellings, arguments, parts);
    }

    private Val read(int index) {
        if (args[index] == null) {
            args[index] = Arguments.replace(arguments.resolve(invocation.args().get(index), (part, why) -> unfixed.putIfAbsent(why, part)), fixed);
        }
        return args[index];
    }

    /**
     * The arguments as the caller wrote them: a trailing array argument (varargs) is spread into its elements, in index
     * order. These DSLs' array parameters are all varargs.
     */
    public List<Val> spread() {
        List<Val> args = args();
        if (args.isEmpty()) {
            return args;
        }
        List<Val> spread = new ArrayList<>(args.subList(0, args.size() - 1));
        spread.addAll(elements(args.getLast()));
        return List.copyOf(spread);
    }

    /** {@link #spread} without the first {@code skip} arguments. */
    public List<Val> spread(int skip) {
        List<Val> spread = spread();
        return skip >= spread.size() ? List.of() : spread.subList(skip, spread.size());
    }

    /** Whether parameter {@code index} of the called method is declared as one of {@code type}'s spellings. */
    public boolean parameterIs(int index, Symbol.TypeSym type) {
        List<JvmType> parameters = JvmType.parameters(invocation.method().descriptor());
        return index < parameters.size() && parameters.get(index) instanceof JvmType.Reference reference
                && spellings.apply(type).contains(reference.name().binaryName());
    }

    /** An array's elements in index order, then what was stored at an unknown index; any other value alone. */
    public static List<Val> elements(Val value) {
        if (value instanceof Val.ArrayOf array) {
            List<Val> elements = new ArrayList<>(array.elements().values());
            array.anyIndex().ifPresent(elements::add);
            return List.copyOf(elements);
        }
        return List.of(value);
    }
}
