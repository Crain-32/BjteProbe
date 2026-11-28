package dev.crain.bjteprobe.dataflow;

import static dev.crain.bjteprobe.dataflow.Containers.ELEMENTS;
import static dev.crain.bjteprobe.dataflow.Containers.KEYS;
import static dev.crain.bjteprobe.dataflow.Containers.elements;
import static dev.crain.bjteprobe.dataflow.Containers.keys;

import dev.crain.bjteprobe.code.Hierarchy;
import dev.crain.bjteprobe.code.JvmType;
import dev.crain.bjteprobe.code.TypeName;
import dev.crain.bjteprobe.code.ir.FieldRef;
import dev.crain.bjteprobe.core.Tri;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/** Models for the JDK: collections and maps, Optional, streams, Objects.requireNonNull, String.valueOf. */
public final class JdkModels {
    private static final String LIST = "java.util.List";
    private static final String SET = "java.util.Set";
    private static final String MAP = "java.util.Map";
    private static final String OPTIONAL = "java.util.Optional";
    private static final String STREAM = "java.util.stream.Stream";
    private static final String ENTRY = "java.util.Map$Entry";

    private JdkModels() {
    }

    public static List<MethodModel> all() {
        List<MethodModel> models = new ArrayList<>();
        // Building collections.
        models.add(MethodModel.of(LIST, Set.of("of"), (call, context) -> returning(container(LIST, of(call)))));
        models.add(MethodModel.of(SET, Set.of("of"), (call, context) -> returning(container(SET, of(call)))));
        models.add(MethodModel.of(LIST, Set.of("copyOf"), (call, context) -> returning(container(LIST, contents(call.args())))));
        models.add(MethodModel.of(SET, Set.of("copyOf"), (call, context) -> returning(container(SET, contents(call.args())))));
        models.add(MethodModel.of(STREAM, Set.of("of"), (call, context) -> returning(container(STREAM, of(call)))));
        models.add(MethodModel.of("java.util.Arrays", Set.of("asList"), (call, context) -> asList(call)));
        models.add(MethodModel.of("java.util.Arrays", Set.of("stream"), (call, context) -> returning(container(STREAM, contents(call.args())))));
        models.add(MethodModel.of("java.util.Collections", Set.of("singletonList", "singleton"),
                (call, context) -> returning(container(LIST, Optional.of(call.args().getFirst())))));
        models.add(MethodModel.of("java.util.Collections", Set.of("unmodifiableList", "unmodifiableSet", "unmodifiableCollection"),
                (call, context) -> returning(container(LIST, Optional.of(elements(call.args().getFirst()))))));
        // A synchronized view writes through to the collection it wraps (read as an immutable container, an add into it
        // would be dropped): it is that collection, as far as its contents go.
        models.add(MethodModel.of("java.util.Collections", Set.of("synchronizedList", "synchronizedSet", "synchronizedCollection",
                "synchronizedMap", "synchronizedSortedMap", "synchronizedSortedSet", "synchronizedNavigableMap", "synchronizedNavigableSet"),
                (call, context) -> call.args().size() == 1 ? returning(call.args().getFirst()) : Optional.empty()));
        models.add(MethodModel.of("java.util.Collections", Set.of("emptyList", "emptySet"), (call, context) -> returning(container(LIST,
                Optional.empty()))));
        models.add(MethodModel.of(MAP, Set.of("of"), (call, context) -> {
            Val keys = null;
            Val values = null;
            for (int i = 0; i + 1 < call.args().size(); i += 2) {
                keys = Dataflow.merge(keys, call.args().get(i));
                values = Dataflow.merge(values, call.args().get(i + 1));
            }
            return returning(new Val.Container(TypeName.of(MAP), Optional.ofNullable(keys), Optional.ofNullable(values)));
        }));

        // Reading them.
        models.add(MethodModel.of("java.util.Collection", Set.of("stream", "parallelStream"),
                (call, context) -> receiver(call).map(receiver -> returning(container(STREAM, Optional.of(elements(receiver))))).orElse(Optional.empty())));
        models.add(MethodModel.of("java.lang.Iterable", Set.of("iterator"), (call, context) -> receiver(call)
                .map(receiver -> receiver instanceof Val.Container ? returning(container("java.util.Iterator", Optional.of(elements(receiver))))
                        : view(call, receiver, "java.util.Iterator", elements(receiver)))
                .orElse(Optional.empty())));
        models.add(MethodModel.of("java.util.Iterator", Set.of("next"), (call, context) -> elementOfReceiver(call)));
        models.add(MethodModel.of(LIST, Set.of("get", "getFirst", "getLast"), (call, context) -> elementOfReceiver(call)));
        models.add(MethodModel.of(MAP, Set.of("get"), (call, context) -> elementOfReceiver(call)));
        models.add(MethodModel.of(MAP, Set.of("getOrDefault"), (call, context) -> receiver(call)
                .map(receiver -> returning(Dataflow.merge(elements(receiver), call.args().get(1)))).orElse(Optional.empty())));
        models.add(MethodModel.of(MAP, Set.of("values"), (call, context) -> receiver(call)
                .map(receiver -> receiver instanceof Val.Container ? returning(container("java.util.Collection", Optional.of(elements(receiver))))
                        : view(call, receiver, "java.util.Collection", elements(receiver)))
                .orElse(Optional.empty())));
        // keySet() only, read by its descriptor: ConcurrentHashMap's keySet(V) is a view whose add(k) puts (k, V) into
        // the map. No model answers it, so the map and V escape there (read as keySet(), m.keySet("/b/**").add("j")
        // would leave m.get("j") as never written, a wrong TRUE).
        models.add(MethodModel.of(MAP, Set.of("keySet"), (call, context) -> call.args().isEmpty() ? receiver(call)
                .map(receiver -> receiver instanceof Val.Container ? returning(container(SET, Optional.of(keys(receiver))))
                        : view(call, receiver, SET, keys(receiver)))
                .orElse(Optional.empty()) : Optional.empty()));
        models.add(MethodModel.of(MAP, Set.of("entrySet"), (call, context) -> receiver(call).map(receiver -> receiver instanceof Val.Container
                ? returning(container(SET, Optional.of(new Val.Container(TypeName.of(ENTRY), Optional.of(keys(receiver)),
                        Optional.of(elements(receiver))))))
                : entrySet(call, receiver))
                .orElse(Optional.empty())));
        models.add(MethodModel.of(ENTRY, Set.of("getValue"), (call, context) -> elementOfReceiver(call)));
        models.add(MethodModel.of(ENTRY, Set.of("getKey"), (call, context) -> receiver(call)
                .map(receiver -> returning(keys(receiver))).orElse(Optional.empty())));
        models.add(MethodModel.of(ENTRY, Set.of("setValue"), (call, context) -> setValue(call)));

        // Writing them: the receiver's pseudo-fields.
        models.add(MethodModel.of("java.util.Collection", Set.of("add"), (call, context) -> receiver(call)
                .map(receiver -> writes(new CallEffect.Write(receiver, ELEMENTS, call.args().getLast()))).orElse(Optional.empty())));
        models.add(MethodModel.of("java.util.Collection", Set.of("addAll"), (call, context) -> receiver(call)
                .map(receiver -> writes(new CallEffect.Write(receiver, ELEMENTS, elements(call.args().getLast())))).orElse(Optional.empty())));
        models.add(MethodModel.of(LIST, Set.of("set"), (call, context) -> receiver(call)
                .map(receiver -> writes(new CallEffect.Write(receiver, ELEMENTS, call.args().getLast()))).orElse(Optional.empty())));
        models.add(MethodModel.of(MAP, Set.of("put", "putIfAbsent"), (call, context) -> receiver(call)
                .map(receiver -> writes(new CallEffect.Write(receiver, KEYS, call.args().get(0)),
                        new CallEffect.Write(receiver, ELEMENTS, call.args().get(1)))).orElse(Optional.empty())));

        // Optional.
        models.add(MethodModel.of(OPTIONAL, Set.of("of", "ofNullable"), (call, context) -> returning(container(OPTIONAL,
                Optional.of(call.args().getFirst())))));
        models.add(MethodModel.of(OPTIONAL, Set.of("empty"), (call, context) -> returning(container(OPTIONAL, Optional.empty()))));
        models.add(MethodModel.of(OPTIONAL, Set.of("get", "orElseThrow"), (call, context) -> elementOfReceiver(call)));
        models.add(MethodModel.of(OPTIONAL, Set.of("orElse"), (call, context) -> receiver(call)
                .map(receiver -> returning(Dataflow.merge(elements(receiver), call.args().getFirst()))).orElse(Optional.empty())));
        models.add(MethodModel.of(OPTIONAL, Set.of("orElseGet"), (call, context) -> receiver(call).map(receiver -> returning(Dataflow.merge(
                elements(receiver), context.call(call.args().getFirst(), List.of(), call.site())))).orElse(Optional.empty())));
        models.add(MethodModel.of(OPTIONAL, Set.of("map"), (call, context) -> mapElements(call, context, OPTIONAL)));
        models.add(MethodModel.of(OPTIONAL, Set.of("flatMap"), (call, context) -> receiver(call)
                .map(receiver -> returning(context.call(call.args().getFirst(), List.of(elements(receiver)), call.site()))).orElse(Optional.empty())));
        models.add(MethodModel.of(OPTIONAL, Set.of("filter", "or"), (call, context) -> receiver(call).map(JdkModels::returning)
                .orElse(Optional.empty())));

        // Streams.
        models.add(MethodModel.of(STREAM, Set.of("map"), (call, context) -> mapElements(call, context, STREAM)));
        models.add(MethodModel.of(STREAM, Set.of("flatMap"), (call, context) -> receiver(call).map(receiver -> returning(container(STREAM,
                Optional.of(elements(context.call(call.args().getFirst(), List.of(elements(receiver)), call.site())))))).orElse(Optional.empty())));
        models.add(MethodModel.of(STREAM, Set.of("filter", "sorted", "distinct", "peek", "limit", "skip", "sequential", "parallel",
                "unordered"), (call, context) -> receiver(call).map(JdkModels::returning).orElse(Optional.empty())));
        models.add(MethodModel.of(STREAM, Set.of("toList"), (call, context) -> receiver(call)
                .map(receiver -> returning(container(LIST, Optional.of(elements(receiver))))).orElse(Optional.empty())));
        models.add(MethodModel.of(STREAM, Set.of("collect"), (call, context) -> receiver(call).map(receiver -> collect(call, receiver, context))
                .orElse(Optional.empty())));
        models.add(MethodModel.of(STREAM, Set.of("findFirst", "findAny", "min", "max"), (call, context) -> receiver(call)
                .map(receiver -> returning(container(OPTIONAL, Optional.of(elements(receiver))))).orElse(Optional.empty())));

        // Pass-throughs.
        models.add(MethodModel.of("java.util.Objects", Set.of("requireNonNull"), (call, context) -> returning(call.args().getFirst())));
        models.add(MethodModel.of("java.util.Objects", Set.of("requireNonNullElse"),
                (call, context) -> returning(Dataflow.merge(call.args().get(0), call.args().get(1)))));
        models.add(MethodModel.of("java.lang.String", Set.of("valueOf"), (call, context) -> call.args().size() == 1
                ? returning(Vals.concat(List.of(new Val.Concat.Value(call.args().getFirst()))))
                : Optional.empty()));
        return models;
    }

    /** The {@code Collectors} methods whose collection is mutable, by name, with the class the JDK makes. */
    private static final java.util.Map<String, String> MUTABLE_COLLECTORS = java.util.Map.of("toList", "java.util.ArrayList",
            "toSet", "java.util.HashSet", "toCollection", "java.util.Collection", "toMap", "java.util.HashMap",
            "toConcurrentMap", "java.util.concurrent.ConcurrentHashMap", "groupingBy", "java.util.HashMap",
            "groupingByConcurrent", "java.util.concurrent.ConcurrentHashMap", "partitioningBy", "java.util.Map");

    /**
     * {@code stream.collect(..)}, modelled as a mutable collection where the JDK makes one, so a chain added to its
     * result is held. Where the collector makes a mutable collection ({@code toList()}, {@code toSet()},
     * {@code toMap(..)}, {@code toCollection(..)}, {@code groupingBy(..)}, and {@code collect(supplier, accumulator,
     * combiner)}), the result is an object allocated at the call whose elements are the stream's (a map's: its mappers'
     * results, where it is given them), so an {@code add} into it is stored and read as a held list's is.
     * {@code toList()}, {@code toSet()} and {@code toMap(..)} don't promise a mutable result, but the JDK's are
     * ({@code ArrayList}, {@code HashSet}, {@code HashMap}), and reading them as mutable can't hide a write.
     * {@code toUnmodifiableList()} and the like, and any other collector, stay an immutable container;
     * {@code Stream.toList()} too.
     */
    static Optional<CallEffect> collect(Invocation call, Val receiver, MethodModel.Context context) {
        String made = null;
        Optional<Val> keys = Optional.empty();
        Val values = elements(receiver);
        if (call.args().size() == 3) {
            made = "java.lang.Object";
        } else if (call.args().size() == 1 && call.args().getFirst() instanceof Val.Call collector
                && collector.method().owner().binaryName().equals("java.util.stream.Collectors")) {
            made = MUTABLE_COLLECTORS.get(collector.method().name());
            if (made != null && (collector.method().name().equals("toMap") || collector.method().name().equals("toConcurrentMap"))
                    && collector.args().size() >= 2) {
                keys = Optional.of(context.call(collector.args().get(0), List.of(elements(receiver)), call.site()));
                values = context.call(collector.args().get(1), List.of(elements(receiver)), call.site());
            }
        }
        if (made == null) {
            return returning(container(LIST, Optional.of(elements(receiver))));
        }
        if (call.args().getFirst() instanceof Val.Call grouping && (grouping.method().name().startsWith("groupingBy")
                || grouping.method().name().equals("partitioningBy"))) {
            values = container(LIST, Optional.of(elements(receiver))); // each key's value is a list of the elements
        }
        Val collection = new Val.Obj(TypeName.of(made), new dev.crain.bjteprobe.code.MethodKey("<init>", "()V"), List.of(), call.site());
        List<CallEffect.Escape> escapes = new ArrayList<>();
        Optional<Val> supplier = supplier(call.args().getFirst());
        if (supplier.isPresent()) {
            // The collection the collector's supplier gives (toCollection(() -> out) fills out itself):
            // where it is an object the code shows, the elements go there; else they go where the code doesn't see.
            Val supplied = context.call(supplier.get(), List.of(), call.site());
            if (supplied instanceof Val.Obj || supplied instanceof Val.OneOf options && options.options().stream().allMatch(Val.Obj.class::isInstance)) {
                collection = supplied;
            } else if (!(supplier.get() instanceof Val.Fn fn && fn.kind() == dev.crain.bjteprobe.code.ir.Expr.RefKind.CONSTRUCTOR)) {
                escapes.add(new CallEffect.Escape(values, "collects them into what " + supplier.get().render() + " gives, which may be kept and written"));
                keys.ifPresent(key -> escapes.add(new CallEffect.Escape(key, "collects them into what " + supplier.get().render() + " gives, which may be kept and written")));
            }
        }
        List<CallEffect.Write> writes = new ArrayList<>();
        writes.add(new CallEffect.Write(collection, ELEMENTS, values));
        Val into = collection;
        keys.ifPresent(key -> writes.add(new CallEffect.Write(into, KEYS, key)));
        return Optional.of(new CallEffect(Optional.of(collection), writes, escapes));
    }

    /**
     * The supplier of the collection a {@code Collectors} call fills, where it takes one: {@code toCollection(s)},
     * {@code toMap(k, v, merge, s)}, {@code groupingBy(f, s, downstream)} (and the concurrent ones).
     */
    private static Optional<Val> supplier(Val collector) {
        if (!(collector instanceof Val.Call made) || !made.method().owner().binaryName().equals("java.util.stream.Collectors")) {
            return Optional.empty();
        }
        return switch (made.method().name()) {
            case "toCollection" -> made.args().isEmpty() ? Optional.empty() : Optional.of(made.args().getFirst());
            case "toMap", "toConcurrentMap" -> made.args().size() == 4 ? Optional.of(made.args().get(3)) : Optional.empty();
            case "groupingBy", "groupingByConcurrent" -> made.args().size() == 3 ? Optional.of(made.args().get(1)) : Optional.empty();
            default -> Optional.empty();
        };
    }

    /**
     * {@code Arrays.asList(array)}: a list that writes through to the array. It is an object allocated at the call,
     * holding the array's elements, so a {@code set} into it is stored (an immutable container would drop it); and the
     * array escapes there, so its own elements read as not fixed ({@link Escapes}). The synchronized views are read the
     * same way, as the collection they wrap.
     */
    static Optional<CallEffect> asList(Invocation call) {
        Val.Obj list = new Val.Obj(TypeName.of("java.util.Arrays$ArrayList"), new dev.crain.bjteprobe.code.MethodKey("<init>", "([Ljava/lang/Object;)V"),
                List.of(), call.site());
        Val elements = contents(call.args()).orElse(new Val.Opaque("empty", new java.util.TreeSet<>()));
        List<CallEffect.Escape> escapes = call.args().stream().filter(Val.ArrayOf.class::isInstance)
                .map(array -> new CallEffect.Escape(array, "passes it to Arrays#asList(Object[]), whose list writes into it")).toList();
        return Optional.of(new CallEffect(Optional.of(list), List.of(new CallEffect.Write(list, ELEMENTS, elements)), escapes));
    }

    /**
     * A view of the collection or map {@code backing} ({@code map.values()}, {@code map.keySet()},
     * {@code list.iterator()}), holding {@code elements}: an object allocated at the call, made with what it views, a
     * write-through view of its map as {@link #asList} is of its array. What the view holds is read as its map's; and
     * where the view escapes (given to a call nothing answers, an iterator's {@code remove},
     * {@code values().removeIf(..)}, a lambda that writes it), what it was made with does too ({@link Escapes#reach}
     * reads an object's constructor arguments), so the map's slots read as not fixed. Read as an immutable copy, a
     * write through it would be lost: {@code e.setValue("/b/**")} would leave {@code m.get("k")} as written, a wrong
     * TRUE. An immutable container's views stay containers: nothing writes through them.
     */
    static Optional<CallEffect> view(Invocation call, Val backing, String kind, Val elements) {
        Val.Obj view = new Val.Obj(TypeName.of(kind), view(call.method().name()), List.of(backing), call.site());
        return Optional.of(new CallEffect(Optional.of(view), List.of(new CallEffect.Write(view, ELEMENTS, elements))));
    }

    /**
     * The "constructor" of a view, named by the call that made it ({@code values}, {@code keySet}, {@code entrySet},
     * {@code iterator}; an entry's, {@code entrySet().iterator().next}), so it renders as that code: {@code
     * p0(chains).iterator()}, {@code new HashMap().values()} ({@link Val.Obj#view()}). Named {@code <init>}, a view would
     * render as an object made with {@code new} ({@code new Collection(new HashMap())}), which the code never does, and
     * reasons naming it (such as {@code proxied(c)}'s "made here with new") would mislead.
     */
    private static dev.crain.bjteprobe.code.MethodKey view(String madeBy) {
        return new dev.crain.bjteprobe.code.MethodKey(madeBy, "(Ljava/lang/Object;)V");
    }

    /**
     * {@code map.entrySet()}: a view ({@link #view}) whose elements are the map's entries, each one object made with the
     * map, holding its keys and values, so an entry's {@code setValue} writes into the map ({@link #setValue}), and an
     * entry given away lets the map escape. The entries are allocated at the call too, at a site of their own (the call's,
     * with its offset negated: one site per call, as the heap keys objects by site).
     */
    static Optional<CallEffect> entrySet(Invocation call, Val map) {
        Site at = call.site();
        Val.Obj entry = new Val.Obj(TypeName.of(ENTRY), view("entrySet().iterator().next"), List.of(map), new Site(at.method(), -1 - at.bci(), at.line()));
        Val.Obj view = new Val.Obj(TypeName.of(SET), view("entrySet"), List.of(map), at);
        return Optional.of(new CallEffect(Optional.of(view), List.of(new CallEffect.Write(view, ELEMENTS, entry),
                new CallEffect.Write(entry, KEYS, keys(map)), new CallEffect.Write(entry, ELEMENTS, elements(map)))));
    }

    /**
     * {@code entry.setValue(v)}: where the entry is one of a map's ({@link #entrySet}), {@code v} is written into the map
     * (and the entry), as a {@code put} would; its result is the value it replaced. Any other entry is left unanswered, so
     * it escapes.
     */
    static Optional<CallEffect> setValue(Invocation call) {
        if (call.receiver().orElse(null) instanceof Val.Obj entry && entry.type().binaryName().equals(ENTRY) && entry.args().size() == 1
                && call.args().size() == 1) {
            Val map = entry.args().getFirst();
            Val value = call.args().getFirst();
            return Optional.of(new CallEffect(Optional.of(elements(entry)), List.of(new CallEffect.Write(map, ELEMENTS, value),
                    new CallEffect.Write(entry, ELEMENTS, value))));
        }
        return Optional.empty();
    }

    /**
     * What a JDK collection's or map's copy constructor puts in the object it makes, read as a shallow copy: {@code new
     * ArrayList<>(src)}, {@code new HashSet<>(c)}, {@code new LinkedList<>(src)}, {@code new HashMap<>(m)}, {@code new
     * TreeMap<>(m)}, {@code new CopyOnWriteArrayList<>(array)} and the like hold the source's own elements (a map's:
     * its keys and values), not copies of them, so {@code new ArrayList<>(src).get(0)[0] = "/b/**"} writes into the
     * array {@code src} holds. Read by the constructor's descriptor: one parameter, a {@code Collection} (or a
     * {@code Map}, for a map), or an object array. Without it, the copy would hold nothing the heap knew, and a write
     * through it would be lost, a wrong TRUE.
     * Empty for any other constructor or field, and for a class outside {@code java.util}.
     */
    static Optional<Val> constructed(Val.Obj object, FieldRef field, Hierarchy hierarchy) {
        if (!field.equals(ELEMENTS) && !field.equals(KEYS) || object.args().size() != 1) {
            return Optional.empty();
        }
        List<JvmType> parameters = JvmType.parameters(object.constructor().descriptor());
        TypeName made = object.type();
        if (parameters.size() != 1 || !object.constructor().name().equals("<init>") || !made.binaryName().startsWith("java.util.")) {
            return Optional.empty();
        }
        boolean map = hierarchy.isSubtype(made, TypeName.of(MAP)) == Tri.TRUE;
        boolean collection = hierarchy.isSubtype(made, TypeName.of(COLLECTION)) == Tri.TRUE;
        Val source = object.args().getFirst();
        return switch (parameters.getFirst()) {
            case JvmType.Array array when collection && array.component() instanceof JvmType.Reference && field.equals(ELEMENTS) ->
                    Optional.of(elements(source));
            case JvmType.Reference reference when map && hierarchy.isSubtype(reference.name(), TypeName.of(MAP)) == Tri.TRUE ->
                    Optional.of(field.equals(KEYS) ? keys(source) : elements(source));
            case JvmType.Reference reference when collection && field.equals(ELEMENTS)
                    && hierarchy.isSubtype(reference.name(), TypeName.of(COLLECTION)) == Tri.TRUE -> Optional.of(elements(source));
            default -> Optional.empty();
        };
    }

    private static final String COLLECTION = "java.util.Collection";

    /** Applies the function argument to each element, keeping the container kind. */
    static Optional<CallEffect> mapElements(Invocation call, MethodModel.Context context, String kind) {
        return receiver(call).map(receiver -> returning(container(kind,
                Optional.of(context.call(call.args().getFirst(), List.of(elements(receiver)), call.site())))))
                .orElse(Optional.empty());
    }

    static Optional<Val> receiver(Invocation call) {
        return call.receiver();
    }

    static Optional<CallEffect> elementOfReceiver(Invocation call) {
        return call.receiver().map(receiver -> returning(elements(receiver))).orElse(Optional.empty());
    }

    /**
     * What {@code List.of}, {@code Set.of} or {@code Stream.of} holds, read by the overload's descriptor. The varargs
     * overload ({@code of(E...)}, one array parameter) holds the array's elements; a fixed-arity one ({@code of(E)},
     * {@code of(E, E)}, ...) holds its arguments themselves, so {@code List.of(p, q)} of two arrays is a list of the
     * arrays: whoever gets the list may write into them ({@link Escapes#reach} reads a container's elements), and
     * {@code l.get(0)[0] = "/b/**"} writes into {@code p}; read as varargs, the list would hold {@code p}'s strings,
     * not {@code p}.
     */
    static Optional<Val> of(Invocation call) {
        if (StaticFields.varargs(call.method().descriptor())) {
            return contents(call.args());
        }
        Val all = null;
        for (Val arg : call.args()) {
            all = Dataflow.merge(all, arg);
        }
        return Optional.ofNullable(all);
    }

    /** Everything passed: each argument, or the elements of a varargs array. */
    static Optional<Val> contents(List<Val> args) {
        Val all = null;
        for (Val arg : args) {
            all = Dataflow.merge(all, arg instanceof Val.ArrayOf array ? elements(array) : arg);
        }
        return Optional.ofNullable(all);
    }

    static Val.Container container(String kind, Optional<Val> element) {
        return new Val.Container(TypeName.of(kind), Optional.empty(), element);
    }

    static Optional<CallEffect> returning(Val value) {
        return Optional.of(CallEffect.returning(value));
    }

    static Optional<CallEffect> writes(CallEffect.Write... writes) {
        return Optional.of(CallEffect.writing(List.of(writes)));
    }
}
