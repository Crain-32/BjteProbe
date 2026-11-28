package dev.crain.bjteprobe.dataflow;

import dev.crain.bjteprobe.code.CodeIndex;
import dev.crain.bjteprobe.code.FieldInfo;
import dev.crain.bjteprobe.code.JvmType;
import dev.crain.bjteprobe.code.MethodInfo;
import dev.crain.bjteprobe.code.MethodRef;
import dev.crain.bjteprobe.code.TypeInfo;
import dev.crain.bjteprobe.code.TypeName;
import dev.crain.bjteprobe.code.input.Origin;
import dev.crain.bjteprobe.code.ir.Block;
import dev.crain.bjteprobe.code.ir.Body;
import dev.crain.bjteprobe.code.ir.Expr;
import dev.crain.bjteprobe.code.ir.FieldRef;
import dev.crain.bjteprobe.code.ir.Phi;
import dev.crain.bjteprobe.code.ir.Stmt;
import dev.crain.bjteprobe.code.ir.Terminator;
import dev.crain.bjteprobe.code.ir.Var;
import java.lang.reflect.AccessFlag;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.Predicate;
import java.util.stream.Collectors;

/**
 * What a static field holds for good, where the code fixes it: a {@code static final} field of the application that
 * its class initialiser sets once to constants ({@code static final String[] ADMIN_PATHS = {"/admin/**"}}), and whose
 * array nothing can change. A grammar reads a value passed as such a field as that value, not as the field's name.
 * Where the code doesn't fix it (not final, set to something computed, its array used in a way that may change it, a
 * library's field, whose code isn't read), it says why.
 *
 * <p>Only values a reading may take as text are read this way: a field of a primitive type, a boxed primitive,
 * {@code String}, or an array. A field of its own class ({@code HttpMethod.POST}, an enum constant) names a constant,
 * and stays as it is; so does a field holding another object, whose value nothing reads as text.
 *
 * <p><b>An array is fixed only if every use of it is a read</b>, an allow-list: wherever the application reads the field
 * (and its class initialiser, past building it), each use of the array, through casts and phis, is
 * <ul>
 *   <li>an element load, {@code arraylength}, a comparison (a null check), or a method of {@code Object} on the array
 *       itself ({@code clone()}, {@code equals(..)});</li>
 *   <li>an argument to a call the grammar models and reads ({@code requestMatchers(..)}, {@code hasAnyRole(..)}: the
 *       {@code reads} predicate);</li>
 *   <li>an argument to one of a few JDK methods that only read it ({@link #READERS}: {@code Arrays.stream},
 *       {@code List.of}, {@code String.join}, {@code Arrays.copyOf}, ...; not {@code Arrays.asList}, which is a view
 *       of it);</li>
 *   <li>an argument to an application method, or a value a lambda captures, whose code only reads that parameter by
 *       these same rules, checked down to {@link Summaries.Options#maxDepth()} calls deep. A cycle, or the bound, is
 *       not a read.</li>
 * </ul>
 * Anything else (a store into it, a store of it, a return, another call) may change it, and {@code why} names the use:
 * {@code Probe#fill passes it to List#toArray(Object[]), which may write into it}. The rule allows the uses known to
 * read, with {@link #READERS} the JDK methods that only read, rather than denying the writes it recognises (stores, and
 * a list of JDK mutators): a deny-list misses {@code toArray(arr)}, {@code Collections.reverse(Arrays.asList(arr))}, a
 * helper writing into its parameter, and the array escaping.
 *
 * <p>The same rule fixes an array a method builds and passes to a helper or captures in a lambda
 * ({@code configure(http, new String[]{"/admin/**"})}): {@link #built} checks every use of it in the method that builds
 * it, its stores into its own elements counting as building it, as the class initialiser's do ({@link Arguments}).
 *
 * <p>Not thread-safe; keep one per {@link Summaries}.
 */
public final class StaticFields {
    /** What a static field holds for good: its value, or (empty) why the code doesn't fix it. */
    public record Read(Optional<Val> value, String why) {
        static Read fixed(Val value) {
            return new Read(Optional.of(value), "");
        }

        static Read unfixed(String why) {
            return new Read(Optional.empty(), why);
        }
    }

    /**
     * JDK methods that only read an array argument, by owner and name, with the argument positions they read (empty:
     * every one). {@code System.arraycopy} reads its source and writes its destination.
     */
    static final Map<String, Set<Integer>> READERS = Map.ofEntries(
            Map.entry("java.util.Arrays#stream", Set.of()), Map.entry("java.util.Arrays#toString", Set.of()),
            Map.entry("java.util.Arrays#deepToString", Set.of()), Map.entry("java.util.Arrays#equals", Set.of()),
            Map.entry("java.util.Arrays#deepEquals", Set.of()), Map.entry("java.util.Arrays#hashCode", Set.of()),
            Map.entry("java.util.Arrays#deepHashCode", Set.of()), Map.entry("java.util.Arrays#copyOf", Set.of()),
            Map.entry("java.util.Arrays#copyOfRange", Set.of()), Map.entry("java.util.List#of", Set.of()),
            Map.entry("java.util.Set#of", Set.of()), Map.entry("java.util.stream.Stream#of", Set.of()),
            Map.entry("java.lang.String#join", Set.of()), Map.entry("java.lang.String#format", Set.of()),
            Map.entry("java.lang.System#arraycopy", Set.of(0)),
            Map.entry("kotlin.jvm.internal.Intrinsics#checkNotNullParameter", Set.of()),
            Map.entry("kotlin.jvm.internal.Intrinsics#checkNotNull", Set.of()),
            Map.entry("kotlin.jvm.internal.Intrinsics#checkNotNullExpressionValue", Set.of()));

    /** The collection factories of {@link #READERS}: they read an array only where it is their varargs parameter. */
    private static final Set<String> FACTORIES = Set.of("java.util.List#of", "java.util.Set#of", "java.util.stream.Stream#of");

    /**
     * Whether {@code method} only reads its argument {@code position} ({@link #READERS}). A collection factory reads the
     * array its varargs parameter is given (its elements are the collection's), but a fixed-arity overload holds the array
     * itself ({@code List.of(p, q)} is {@code of(Object, Object)}: a list of two arrays, which whoever gets the list may
     * write into). The overload is read by its descriptor, so only the varargs {@code of} reads the array's elements.
     */
    static boolean reader(MethodRef method, int position) {
        String key = method.owner().binaryName() + "#" + method.name();
        Set<Integer> positions = READERS.get(key);
        if (positions == null || !positions.isEmpty() && !positions.contains(position)) {
            return false;
        }
        return !FACTORIES.contains(key) || varargs(method.descriptor());
    }

    /** Whether a method descriptor takes one array, as a varargs method does ({@code ([Ljava/lang/Object;)}). */
    static boolean varargs(String descriptor) {
        List<JvmType> parameters = JvmType.parameters(descriptor);
        return parameters.size() == 1 && parameters.getFirst() instanceof JvmType.Array;
    }

    /** Methods of {@code Object} that, called on an array, read it at most. */
    private static final Set<String> OBJECT_READERS = Set.of("clone", "equals", "hashCode", "getClass", "toString");

    /** Where a method reads a static field: the variable its {@code getstatic} defines. */
    private record Use(Body body, Var var) {
    }

    /** The use found that isn't a read, by an array's allocation site; empty when every use is a read. */
    private final Map<Site, Optional<String>> builtArrays = new HashMap<>();

    private final CodeIndex index;
    private final Summaries summaries;
    private final Predicate<MethodRef> reads;
    private final ChaResolver resolver;
    private final Map<FieldRef, Read> held = new HashMap<>();
    /** Where the application reads each static field, by declaring class and name; built on first use. */
    private Map<List<Object>, List<Use>> uses;

    /**
     * @param reads the calls a grammar models whose arguments it reads ({@code requestMatchers(..)}): an array given to
     *              one stays as it is
     */
    public StaticFields(CodeIndex index, Summaries summaries, Predicate<MethodRef> reads) {
        this.index = index;
        this.summaries = summaries;
        this.reads = reads;
        this.resolver = new ChaResolver(index, summaries.options().maxTargets());
    }

    /** Whether a static field's value may be read as text: a primitive, a boxed primitive, a String, or an array. */
    public static boolean holdsText(FieldRef field) {
        return holdsText(field.type());
    }

    /** Whether a value of {@code type} may be read as text: a primitive, a boxed primitive, a String, or an array. */
    public static boolean holdsText(JvmType type) {
        return switch (type) {
            case JvmType.Primitive ignored -> true;
            case JvmType.Array ignored -> true;
            case JvmType.Reference reference -> reference.name().binaryName().equals("java.lang.String")
                    || reference.name().packageName().equals("java.lang") && BOXED.contains(reference.name().simpleName());
        };
    }

    private static final Set<String> BOXED = Set.of("Boolean", "Byte", "Character", "Short", "Integer", "Long", "Float", "Double");

    /**
     * {@code value} with each static field read in it that {@link #holdsText holds text} replaced by what the field
     * holds for good; one the code doesn't fix stays, and {@code unfixed} is told why, once per field.
     */
    public Val resolve(Val value, Consumer<String> unfixed) {
        return resolve(value, (part, why) -> unfixed.accept(why));
    }

    /** {@link #resolve(Val, Consumer)}, telling {@code unfixed} each field read left as it is, with why. */
    public Val resolve(Val value, BiConsumer<Val, String> unfixed) {
        if (!readsText(value)) {
            return value;
        }
        Set<FieldRef> told = new HashSet<>();
        return Vals.transform(value, node -> {
            if (!(node instanceof Val.Static read) || !holdsText(read.field())) {
                return node;
            }
            Read held = read(read.field());
            if (held.value().isPresent()) {
                return held.value().get();
            }
            if (told.add(read.field())) {
                unfixed.accept(node, read.field().owner().simpleName() + "." + read.field().name() + " not fixed: " + held.why());
            }
            return node;
        });
    }

    /** Whether a static field read that holds text is a part of {@code value}, as {@link Vals#transform} reaches parts. */
    private static boolean readsText(Val value) {
        return contains(value, node -> node instanceof Val.Static read && holdsText(read.field()));
    }

    /** Whether {@code value} or a part of it, as {@link Vals#transform} reaches parts, is one {@code part} accepts. */
    static boolean contains(Val value, Predicate<Val> part) {
        if (part.test(value)) {
            return true;
        }
        return switch (value) {
            case Val.Field field -> contains(field.base(), part);
            case Val.Obj obj -> obj.args().stream().anyMatch(arg -> contains(arg, part));
            case Val.ArrayOf array -> array.elements().values().stream().anyMatch(element -> contains(element, part))
                    || array.anyIndex().filter(element -> contains(element, part)).isPresent();
            case Val.Call call -> call.receiver().filter(receiver -> contains(receiver, part)).isPresent()
                    || call.args().stream().anyMatch(arg -> contains(arg, part));
            case Val.Fn fn -> fn.captured().stream().anyMatch(captured -> contains(captured, part));
            case Val.Concat concat -> concat.parts().stream().anyMatch(each -> each instanceof Val.Concat.Value inner && contains(inner.value(), part));
            case Val.OneOf oneOf -> oneOf.options().stream().anyMatch(option -> contains(option, part));
            case Val.Container container -> container.key().filter(key -> contains(key, part)).isPresent()
                    || container.element().filter(element -> contains(element, part)).isPresent();
            default -> false;
        };
    }

    /** What {@code field} holds for good, or why the code doesn't fix it. */
    public Read read(FieldRef field) {
        Read known = held.get(field);
        if (known == null) {
            known = compute(field);
            held.put(field, known);
        }
        return known;
    }

    private Read compute(FieldRef field) {
        Optional<TypeInfo> owner = declaring(field.owner(), field.name(), new HashSet<>());
        Optional<FieldInfo> info = owner.flatMap(type -> type.field(field.name()));
        if (info.isEmpty()) {
            return Read.unfixed("its class can't be read");
        }
        if (info.get().constantValue().isPresent()) {
            return Read.fixed(new Val.Const(info.get().constantValue().get(), info.get().type()));
        }
        if (!info.get().is(AccessFlag.STATIC) || !info.get().is(AccessFlag.FINAL)) {
            return Read.unfixed("it isn't static final, so other code may set it");
        }
        if (owner.get().origin() != Origin.APPLICATION) {
            return Read.unfixed("it is a library's, whose code isn't read for what changes it");
        }
        Optional<MethodRef> initialiser = owner.get().methods().stream().filter(method -> method.name().equals("<clinit>") && method.hasCode())
                .findFirst().map(MethodInfo::ref);
        List<Val> written = initialiser.flatMap(summaries::analyze).map(flow -> flow.writes().stream()
                .filter(write -> write.base().isEmpty() && write.field().owner().equals(owner.get().name()) && write.field().name().equals(field.name()))
                .map(FieldWrite::value).toList()).orElse(List.of());
        if (written.size() != 1) {
            return Read.unfixed("its class initialiser doesn't set it once");
        }
        Val value = written.getFirst();
        if (!constant(value)) {
            return Read.unfixed("its class initialiser sets it to " + value.render() + ", which isn't made of constants");
        }
        if (value instanceof Val.ArrayOf) {
            Optional<String> changed = changed(owner.get().name(), field.name(), initialiser.get());
            if (changed.isPresent()) {
                return Read.unfixed(changed.get());
            }
        }
        return Read.fixed(value);
    }

    /** The class that declares static field {@code name}, as one read through {@code type} finds it: its own, a superclass's, an interface's. */
    private Optional<TypeInfo> declaring(TypeName type, String name, Set<TypeName> seen) {
        if (!seen.add(type)) {
            return Optional.empty();
        }
        Optional<TypeInfo> info = index.type(type);
        if (info.isEmpty() || info.get().field(name).isPresent()) {
            return info;
        }
        for (TypeName up : info.get().interfaces()) {
            Optional<TypeInfo> found = declaring(up, name, seen).filter(declared -> declared.field(name).isPresent());
            if (found.isPresent()) {
                return found;
            }
        }
        return info.get().superclass().flatMap(up -> declaring(up, name, seen)).filter(declared -> declared.field(name).isPresent());
    }

    /**
     * Whether a value is made of constants: a literal, a class literal, a constant of its own class (an enum's), or an
     * array of these whose every element up to the last is known.
     */
    static boolean constant(Val value) {
        return switch (value) {
            case Val.Const ignored -> true;
            case Val.ClassLit ignored -> true;
            case Val.Static read -> read.field().type() instanceof JvmType.Reference type && type.name().equals(read.field().owner());
            case Val.ArrayOf array -> array.anyIndex().isEmpty() && array.elements().keySet().equals(indexes(array.elements().size()))
                    && array.elements().values().stream().allMatch(StaticFields::constant);
            default -> false;
        };
    }

    private static Set<Integer> indexes(int size) {
        Set<Integer> all = new HashSet<>();
        for (int i = 0; i < size; i++) {
            all.add(i);
        }
        return all;
    }

    // ---- Whether anything may change an array: every use of it must be a read ----

    /**
     * Why the array static field {@code name} of {@code owner} holds may change: the first use of it, in the order the
     * application's methods come, that isn't a read, named with its method ({@code Probe#reset stores into its
     * elements}). Empty when every use is a read. The class initialiser's own use of the array it builds counts too,
     * past filling it and storing it in the field.
     */
    private Optional<String> changed(TypeName owner, String name, MethodRef initialiser) {
        Optional<Body> building = index.body(initialiser);
        if (building.isPresent()) {
            for (Block block : building.get().blocks()) {
                for (Stmt statement : block.statements()) {
                    if (statement instanceof Stmt.PutStatic put && put.field().name().equals(name) && declared(put.field()).equals(owner)) {
                        Optional<String> misuse = misuse(building.get(), put.value(), true, Optional.of(put.field()), 0, new HashSet<>());
                        if (misuse.isPresent()) {
                            return Optional.of(who(initialiser) + " " + misuse.get());
                        }
                    }
                }
            }
        }
        for (Use use : uses().getOrDefault(List.of(owner, name), List.of())) {
            Optional<String> misuse = misuse(use.body(), use.var(), false, Optional.empty(), 0, new HashSet<>());
            if (misuse.isPresent()) {
                return Optional.of(who(use.body().method()) + " " + misuse.get());
            }
        }
        return Optional.empty();
    }

    /**
     * Why the array a method builds at {@code allocation} ({@code new String[]{"/admin/**"}}) may change once built:
     * the first use of it there that isn't a read, by the rules above, named with the method ({@code Probe#admin passes
     * it to Probe#configure(HttpSecurity, String[]), which stores into its elements}). Its stores into its own elements
     * are its building: the method's dataflow already has them in the array's value. Empty when every other use is a
     * read, so the value the method passes is what the array holds for good.
     */
    Optional<String> built(Site allocation) {
        Optional<String> known = builtArrays.get(allocation);
        if (known == null) {
            known = changedAfterBuilding(allocation);
            builtArrays.put(allocation, known);
        }
        return known;
    }

    private Optional<String> changedAfterBuilding(Site allocation) {
        Optional<Body> body = index.body(allocation.method()).filter(found -> !found.blocks().isEmpty());
        if (body.isPresent()) {
            for (Block block : body.get().blocks()) {
                for (Stmt statement : block.statements()) {
                    if (statement instanceof Stmt.Assign assign && assign.bci() == allocation.bci() && assign.expr() instanceof Expr.NewArray) {
                        return misuse(body.get(), assign.target(), true, Optional.empty(), 0, new HashSet<>())
                                .map(misuse -> who(allocation.method()) + " " + misuse);
                    }
                }
            }
        }
        return Optional.of(who(allocation.method()) + " builds it where its code can't be read");
    }

    /**
     * What {@code body} does with the array {@code var} holds, other than read it: a phrase whose subject is the method
     * ({@code stores into its elements}, {@code returns it}, {@code passes it to List#toArray(Object[]), which may write
     * into it}). Empty when every use, through casts and phis, is a read. While {@code filling}, this method builds the
     * array, so storing into its elements is its building, not a use; while {@code building} names the field the class
     * initialiser builds the array for, storing it there is too.
     *
     * @param depth how many application calls deep this method is, from where the field was read
     * @param path  the (method, parameter) pairs being checked, one calling the next: meeting one again is a cycle
     */
    private Optional<String> misuse(Body body, Var var, boolean filling, Optional<FieldRef> building, int depth, Set<List<Object>> path) {
        Set<Var> aliases = aliases(body, var);
        for (Block block : body.blocks()) {
            for (Stmt statement : block.statements()) {
                Optional<String> found = switch (statement) {
                    case Stmt.Assign assign -> misuse(body, assign.expr(), aliases, assign.bci(), assign.line(), depth, path);
                    case Stmt.Eval eval -> misuse(body, eval.expr(), aliases, eval.bci(), eval.line(), depth, path);
                    case Stmt.PutField put -> aliases.contains(put.value())
                            ? Optional.of("stores it in " + put.field().owner().simpleName() + "." + put.field().name()) : Optional.empty();
                    case Stmt.PutStatic put -> aliases.contains(put.value()) && !building.filter(put.field()::equals).isPresent()
                            ? Optional.of("stores it in " + put.field().owner().simpleName() + "." + put.field().name()) : Optional.empty();
                    case Stmt.ArrayPut put -> aliases.contains(put.value()) ? Optional.of("stores it in an array")
                            : aliases.contains(put.array()) && !filling ? Optional.of("stores into its elements") : Optional.empty();
                };
                if (found.isPresent()) {
                    return found;
                }
            }
            if (block.terminator() instanceof Terminator.Return ret && ret.value().filter(aliases::contains).isPresent()) {
                return Optional.of("returns it");
            }
        }
        return Optional.empty();
    }

    /** What an expression of {@code body} does with the array (one of {@code aliases}), other than read it. */
    private Optional<String> misuse(Body body, Expr expr, Set<Var> aliases, int bci, int line, int depth, Set<List<Object>> path) {
        return switch (expr) {
            case Expr.ArrayGet ignored -> Optional.empty();
            case Expr.Cast ignored -> Optional.empty();
            case Expr.Op op -> op.inputs().stream().noneMatch(aliases::contains) || op.operator().equals("arraylength") ? Optional.empty()
                    : Optional.of("applies " + op.operator() + " to it");
            case Expr.Invoke invoke -> {
                if (invoke.receiver().filter(aliases::contains).isPresent() && !OBJECT_READERS.contains(invoke.method().name())) {
                    yield Optional.of("calls " + signature(invoke.method()) + " on it");
                }
                for (int i = 0; i < invoke.args().size(); i++) {
                    if (aliases.contains(invoke.args().get(i))) {
                        Optional<String> call = call(body, invoke.kind(), invoke.method(), i, bci, line, depth, path);
                        if (call.isPresent()) {
                            yield call;
                        }
                    }
                }
                yield Optional.empty();
            }
            case Expr.New allocation -> {
                for (int i = 0; i < allocation.args().size(); i++) {
                    if (aliases.contains(allocation.args().get(i))) {
                        Optional<String> call = call(body, Expr.InvokeKind.SPECIAL, new MethodRef(allocation.type(), allocation.constructor()), i, bci,
                                line, depth, path);
                        if (call.isPresent()) {
                            yield call;
                        }
                    }
                }
                yield Optional.empty();
            }
            case Expr.FnRef fn -> {
                for (int i = 0; i < fn.captured().size(); i++) {
                    if (aliases.contains(fn.captured().get(i))) {
                        Optional<String> captured = captured(fn.impl(), i, depth, path);
                        if (captured.isPresent()) {
                            yield captured;
                        }
                    }
                }
                yield Optional.empty();
            }
            case Expr.InstanceOf check -> aliases.contains(check.value()) ? Optional.of("tests its type") : Optional.empty();
            case Expr.Concat concat -> concat.parts().stream().anyMatch(part -> part instanceof Expr.Concat.Value value && aliases.contains(value.value()))
                    ? Optional.of("makes a string of it") : Optional.empty();
            case Expr.Opaque opaque -> opaque.inputs().stream().anyMatch(aliases::contains) ? Optional.of("passes it to " + opaque.reason())
                    : Optional.empty();
            default -> Optional.empty();
        };
    }

    /**
     * The array given as argument {@code argument} of a call {@code body} makes: a read when the grammar reads the
     * call's arguments, when a JDK method only reads it, or when every application method the call may run only reads
     * the parameter it becomes. Otherwise why not.
     */
    private Optional<String> call(Body body, Expr.InvokeKind kind, MethodRef method, int argument, int bci, int line, int depth,
            Set<List<Object>> path) {
        if (reads.test(method)) {
            return Optional.empty();
        }
        if (reader(method, argument)) {
            return Optional.empty();
        }
        String passed = "passes it to " + signature(method);
        List<MethodRef> targets = resolver.targets(new Invocation(new Site(body.method(), bci, line), kind, method, Optional.empty(), List.of()));
        if (targets.isEmpty() || targets.stream().anyMatch(target -> index.origin(target.owner()) != Origin.APPLICATION)) {
            return Optional.of(passed + ", which may write into it");
        }
        for (MethodRef target : targets) {
            Optional<String> inside = parameter(target, argument, false, depth, path);
            if (inside.isPresent()) {
                return Optional.of(passed + (target.equals(method) ? "" : " (" + signature(target) + ")") + ", which " + inside.get());
            }
        }
        return Optional.empty();
    }

    /** The array captured as value {@code position} of a lambda or method reference: a read when its code only reads it. */
    private Optional<String> captured(MethodRef impl, int position, int depth, Set<List<Object>> path) {
        if (index.origin(impl.owner()) != Origin.APPLICATION) {
            return Optional.of("binds it to " + signature(impl) + ", which may write into it");
        }
        return parameter(impl, position, true, depth, path).map(inside -> "captures it in " + signature(impl) + ", which " + inside);
    }

    /**
     * What application method {@code target} does with the array given as its argument {@code argument} (or, for a
     * lambda's captured values, its {@code argument}th value, {@code this} first), other than read it.
     */
    private Optional<String> parameter(MethodRef target, int argument, boolean captured, int depth, Set<List<Object>> path) {
        if (depth + 1 > summaries.options().maxDepth()) {
            return Optional.of("passes it on past " + summaries.options().maxDepth() + " calls, the depth the code is read to");
        }
        Optional<Body> body = index.body(target).filter(found -> !found.blocks().isEmpty());
        if (body.isEmpty()) {
            return Optional.of("may write into it: its code can't be read");
        }
        int declared = JvmType.parameters(target.descriptor()).size();
        int slot = captured ? argument : argument + body.get().params().size() - declared;
        if (slot < 0 || slot >= body.get().params().size()) {
            return Optional.of("may write into it: its parameters can't be matched");
        }
        List<Object> step = List.of(target, slot);
        if (!path.add(step)) {
            return Optional.of("is part of a cycle of calls passing it on");
        }
        try {
            return misuse(body.get(), body.get().params().get(slot), false, Optional.empty(), depth + 1, path);
        } finally {
            path.remove(step);
        }
    }

    /** {@code var}, and the variables that hold the same array: casts of it, and phis it flows into. */
    private static Set<Var> aliases(Body body, Var var) {
        Set<Var> aliases = new LinkedHashSet<>(List.of(var));
        boolean grew = true;
        while (grew) {
            grew = false;
            for (Block block : body.blocks()) {
                for (Phi phi : block.phis()) {
                    if (!aliases.contains(phi.target()) && phi.inputs().values().stream().anyMatch(aliases::contains)) {
                        grew |= aliases.add(phi.target());
                    }
                }
                for (Stmt statement : block.statements()) {
                    if (statement instanceof Stmt.Assign assign && assign.expr() instanceof Expr.Cast cast && aliases.contains(cast.value())) {
                        grew |= aliases.add(assign.target());
                    }
                }
            }
        }
        return aliases;
    }

    /** Where the application reads each static field: every {@code getstatic}, by the field's declaring class and name. */
    private Map<List<Object>, List<Use>> uses() {
        if (uses != null) {
            return uses;
        }
        uses = new HashMap<>();
        for (TypeInfo type : index.applicationTypes()) {
            for (MethodInfo method : type.methods()) {
                if (!method.hasCode()) {
                    continue;
                }
                index.body(method.ref()).ifPresent(body -> {
                    for (Block block : body.blocks()) {
                        for (Stmt statement : block.statements()) {
                            if (statement instanceof Stmt.Assign assign && assign.expr() instanceof Expr.GetStatic read) {
                                uses.computeIfAbsent(List.of(declared(read.field()), read.field().name()), key -> new ArrayList<>())
                                        .add(new Use(body, assign.target()));
                            }
                        }
                    }
                });
            }
        }
        return uses;
    }

    /** The class that declares {@code field}, as a read through its named class finds it. */
    private TypeName declared(FieldRef field) {
        return declaring(field.owner(), field.name(), new HashSet<>()).map(TypeInfo::name).orElse(field.owner());
    }

    /** A method as a reason names it: {@code Probe#reset}, or a class's initialiser. */
    static String who(MethodRef method) {
        return method.name().equals("<clinit>") ? method.owner().simpleName() + "'s class initialiser" : method.owner().simpleName() + "#" + method.name();
    }

    /** A called method with its parameter types, simply named: {@code List#toArray(Object[])}. */
    static String signature(MethodRef method) {
        String parameters = JvmType.parameters(method.descriptor()).stream().map(StaticFields::simple).collect(Collectors.joining(", "));
        String name = method.name().equals("<init>") ? "new " + method.owner().simpleName() : method.owner().simpleName() + "#" + method.name();
        return name + "(" + parameters + ")";
    }

    private static String simple(JvmType type) {
        return switch (type) {
            case JvmType.Array array -> simple(array.component()) + "[]";
            case JvmType.Reference reference -> reference.name().simpleName();
            case JvmType.Primitive primitive -> primitive.render();
        };
    }
}
