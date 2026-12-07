package dev.crain.bjteprobe.dataflow;

import dev.crain.bjteprobe.code.MethodRef;
import dev.crain.bjteprobe.code.ir.FieldRef;
import java.util.Collection;
import java.util.HashSet;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.SortedMap;
import java.util.SortedSet;
import java.util.TreeSet;

/**
 * The heap's escapes: a slot of an object or array that escapes into a lambda, or into a call that may write it, is not
 * fixed. A method's heap ({@link Dataflow}) knows what the method,
 * and the calls whose models or summaries it applied, stored into the objects and arrays it allocated. It can't know
 * what other code stores there: a lambda that captured one (it runs when the library or the method calls it, which the
 * analysis doesn't place), a call no model or summary answers, a field or array of an object the method didn't allocate
 * (any code that reaches it may write it). Such an object or array <em>escapes</em>, and so does whatever it holds. A
 * read of one of its slots ({@code p[0]}, {@code l.get(0)}, {@code holder.path}) is then an {@link #unfixed} opaque value,
 * which says why, so a grammar step reading it reports it ({@code TRACE_UNFIXED}) and reads no pattern from it.
 *
 * <p>The rules:
 * <ul>
 *   <li>A lambda escapes only what its code may write into: its summary's writes to, and escapes of, what it captured
 *       ({@code () -> paths[0] = "/b/**"} does; {@code () -> System.out.println(paths.length)} doesn't). Letting
 *       anything a lambda captures escape would read {@code paths[0]} as not fixed in the second too.</li>
 *   <li>A call nothing answers escapes what it is given, but for a few JDK methods that only read their receiver
 *       ({@link #RECEIVER_READERS}: {@code list.size()}) or argument ({@link StaticFields#READERS}:
 *       {@code Arrays.stream(paths)}). Without them, {@code list.size()} would unfix {@code list.get(0)}.</li>
 *   <li>A read of an escaped slot is wholly opaque, as an unfixed parameter is, rather than what was written with an
 *       opaque value beside it ({@code oneof("/a/**" | opaque)}): that would read "includes {@code /a/**}" TRUE
 *       where the lambda replaced it.</li>
 * </ul>
 */
public final class Escapes {
    /** What starts an unfixed slot's {@link Val.Opaque#why()}: the rest is {@code <slot> not fixed: <why>}. */
    private static final String UNFIXED = "unfixed: ";

    /**
     * Calls on a JDK collection, string or array (or any {@code Object}) that only read it: given one as their receiver,
     * it doesn't escape. Other unanswered calls may write it.
     */
    private static final Set<String> RECEIVER_READERS = Set.of("size", "isEmpty", "contains", "containsAll", "containsKey", "containsValue",
            "indexOf", "lastIndexOf", "toArray", "hashCode", "equals", "toString", "getClass", "clone", "length", "charAt", "hasNext");

    private Escapes() {
    }

    /** An opaque value for a read of {@code slot} of an escaped object or array: {@code why} names the escape. */
    static Val.Opaque unfixed(String slot, String why, SortedSet<Source> sources) {
        return new Val.Opaque(UNFIXED + slot + " not fixed: " + why, sources);
    }

    /** Why {@code value} is not fixed, where it is a read of an escaped slot ({@link #unfixed}): {@code <slot> not fixed: <why>}. */
    public static Optional<String> unfixed(Val value) {
        return value instanceof Val.Opaque opaque && opaque.why().startsWith(UNFIXED) ? Optional.of(opaque.why().substring(UNFIXED.length()))
                : Optional.empty();
    }

    /** Whether an unanswered call only reads its receiver (a JDK collection's {@code size()}, an array's {@code clone()}). */
    static boolean readsReceiver(MethodRef method) {
        String owner = method.owner().binaryName();
        return RECEIVER_READERS.contains(method.name()) && (owner.startsWith("java.util.") || owner.startsWith("java.lang."));
    }

    /**
     * Whether an unanswered call that only reads its receiver gives out a shallow copy of it ({@code toArray()},
     * {@code clone()}): the copy's elements are the receiver's, so they escape.
     */
    static boolean copiesOut(MethodRef method) {
        return (method.name().equals("toArray") || method.name().equals("clone")) && readsReceiver(method);
    }

    /** Whether an unanswered call only reads its argument {@code position} ({@link StaticFields#READERS}). */
    static boolean readsArgument(MethodRef method, int position) {
        return StaticFields.reader(method, position);
    }

    /**
     * The allocation sites {@code value} is or holds, as deep as they go: an object (its constructor's arguments, and
     * what the heap says was stored in it), an array (its elements, as written and as stored), options, a container's
     * contents, and the allocations an opaque value that may be a reference merged ({@link Source.Alloc} among the
     * sources of an approximation, an unknown array element, an applied function's or {@code invokedynamic}'s result, a
     * cut value, or an unfixed slot's read; not an operator's, {@code instanceof}'s or a caught exception's). Not a
     * call's result: the call itself made what it was given escape, or answered for it. Not a lambda's captures: its
     * code's writes are accounted for where it is made ({@link Calls#captured}), whoever runs it, and nothing else can
     * reach them.
     */
    static Set<Site> reach(Val value, SortedMap<Site, SortedMap<String, Val>> objects, Map<Site, ? extends Collection<Val>> arrays) {
        Set<Site> found = new HashSet<>();
        reach(value, objects, arrays, found, new HashSet<>());
        return found;
    }

    private static void reach(Val value, SortedMap<Site, SortedMap<String, Val>> objects, Map<Site, ? extends Collection<Val>> arrays, Set<Site> found,
            Set<Site> opened) {
        switch (value) {
            case Val.Obj made -> {
                if (found.add(made.site())) {
                    made.args().forEach(arg -> reach(arg, objects, arrays, found, opened));
                    SortedMap<String, Val> fields = objects.get(made.site());
                    if (fields != null) {
                        fields.values().forEach(field -> reach(field, objects, arrays, found, opened));
                    }
                }
            }
            case Val.ArrayOf array -> {
                if (found.add(array.site())) {
                    array.elements().values().forEach(element -> reach(element, objects, arrays, found, opened));
                    array.anyIndex().ifPresent(element -> reach(element, objects, arrays, found, opened));
                    Collection<Val> stored = arrays.get(array.site());
                    if (stored != null) {
                        stored.forEach(element -> reach(element, objects, arrays, found, opened));
                    }
                }
            }
            case Val.OneOf options -> options.options().forEach(option -> reach(option, objects, arrays, found, opened));
            case Val.Container container -> {
                container.key().ifPresent(key -> reach(key, objects, arrays, found, opened));
                container.element().ifPresent(element -> reach(element, objects, arrays, found, opened));
            }
            case Val.Opaque opaque -> {
                if (reference(opaque)) {
                    allocations(opaque.sources(), !opaque.why().equals("array element"), objects, arrays, found, opened);
                }
            }
            case Val.Cut cut -> allocations(cut.sources(), true, objects, arrays, found, opened);
            default -> {
            }
        }
    }

    /** Whether {@code value} may be or hold an allocation {@link #reach} finds: cheap, by its kind. */
    static boolean mayHold(Val value) {
        return value instanceof Val.Obj || value instanceof Val.ArrayOf || value instanceof Val.OneOf || value instanceof Val.Container
                || value instanceof Val.Opaque || value instanceof Val.Cut;
    }

    /**
     * Whether an escape of {@code value} can matter: it may hold an allocation ({@link #mayHold}), or it is a caller's
     * value (a parameter, {@code this}, a static field, or a field read of one), which a summary reports to the caller.
     * Not a constant, nor a call's result (the call answered for what it was given).
     */
    static boolean relevant(Val value) {
        return mayHold(value) || value instanceof Val.Param || value instanceof Val.This || value instanceof Val.Static
                || value instanceof Val.Field;
    }

    /** Whether an opaque value may be a reference to an object it was computed from. */
    private static boolean reference(Val.Opaque opaque) {
        String why = opaque.why();
        return why.equals("widened") || why.startsWith("more than ") || why.equals("array element") || why.equals("applied function")
                || why.startsWith("indy ") || why.startsWith(UNFIXED);
    }

    /**
     * The allocations among an opaque or cut value's sources, and what the heap says they hold (an object in an array
     * the value merged, too). For an unknown array element ({@code arrays} false), an array among them is
     * the one it was read from, not the element: what the array holds is reached, not the array.
     */
    private static void allocations(SortedSet<Source> sources, boolean arraysToo, SortedMap<Site, SortedMap<String, Val>> objects,
            Map<Site, ? extends Collection<Val>> arrays, Set<Site> found, Set<Site> opened) {
        for (Source source : sources) {
            if (source instanceof Source.Alloc alloc) {
                Collection<Val> stored = arrays.get(alloc.site());
                boolean array = stored != null || alloc.type().binaryName().equals("java.lang.Object");
                if (array && !arraysToo) {
                    if (stored != null && opened.add(alloc.site())) { // its contents, once, without the array
                        stored.forEach(element -> reach(element, objects, arrays, found, opened));
                    }
                } else if (found.add(alloc.site())) {
                    SortedMap<String, Val> fields = objects.get(alloc.site());
                    if (fields != null) {
                        fields.values().forEach(field -> reach(field, objects, arrays, found, opened));
                    }
                    if (stored != null) {
                        stored.forEach(element -> reach(element, objects, arrays, found, opened));
                    }
                }
            }
        }
    }

    /**
     * A slot as a reason names it: {@code String[]{0: "a"}[0]}, {@code an element of new ArrayList()},
     * {@code new Holder().b}.
     */
    static String slot(Val base, FieldRef field) {
        if (field.equals(Containers.ELEMENTS)) {
            return "an element of " + base.render();
        }
        if (field.equals(Containers.KEYS)) {
            return "a key of " + base.render();
        }
        return base.render() + "." + field.name();
    }

    /** A field a lambda writes, as a reason names it: {@code its field b}, {@code its elements}, {@code its keys}. */
    static String field(FieldRef field) {
        return field.equals(Containers.ELEMENTS) ? "its elements" : field.equals(Containers.KEYS) ? "its keys" : "its field " + field.name();
    }

    static String element(Val.ArrayOf array, Val index) {
        return index instanceof Val.Const constant && constant.value() instanceof Integer position ? array.render() + "[" + position + "]"
                : "an element of " + array.render();
    }

    /**
     * Why a slot of the allocation at {@code site} escaped, where the escaping value was {@code value} and the escape's
     * reason {@code why} speaks of it as "it" or "them", so that each reason describes the code. Where {@code value} is
     * the allocation itself, as it is. Where it only holds it (a view of a map, a list of arrays, a holder), the reason
     * names what the code passed, threw or stored: {@code passes new HashMap().values(), which holds it, to
     * ShapesLibrary#any(Object), which may write into it}, not "passes it", which would name the map where the code passed
     * {@code m.values()}.
     */
    static String through(String why, Val value, Site site) {
        if (value instanceof Val.Obj made && made.site().equals(site) || value instanceof Val.ArrayOf array && array.site().equals(site)
                || why.contains(", which holds it")) {
            return why;
        }
        if (!(value instanceof Val.Obj || value instanceof Val.ArrayOf || value instanceof Val.Container)) {
            return why; // an opaque value or options may be the allocation itself: "it" stays right
        }
        java.util.regex.Matcher callee = CALLEE.matcher(why);
        if (callee.matches()) {
            // A callee's escape (Summaries: "passes it to X, which <its why>"): the callee is what threw, stored or passed it.
            return "passes it to " + callee.group(1) + ", which " + through(callee.group(2), value, site);
        }
        java.util.regex.Matcher pronoun = PRONOUN.matcher(why);
        if (!pronoun.find()) {
            return why;
        }
        String rendered = value.render();
        if (rendered.length() > 160) {
            rendered = switch (value) {
                case Val.Obj made when !made.view() -> "new " + made.type().simpleName() + "(..)";
                case Val.Container container -> container.kind().simpleName() + "{..}";
                case Val.ArrayOf array -> array.render().substring(0, array.render().indexOf('{')) + "{..}";
                default -> "a value";
            };
        }
        String tail = why.substring(pronoun.end());
        tail = tail.startsWith(",") ? tail.substring(1) : tail;
        return why.substring(0, pronoun.start()) + rendered + ", which holds " + pronoun.group(1) + "," + tail;
    }

    private static final java.util.regex.Pattern CALLEE = java.util.regex.Pattern.compile("passes it to ([^ ]+\\([^)]*\\)), which ((?:throws|stores|passes|calls|captures|copies|collects|binds|returns) .*)");
    private static final java.util.regex.Pattern PRONOUN = java.util.regex.Pattern.compile("\\b(it|them)\\b");

    /** A called method with its parameter types, simply named: {@code List#toArray(Object[])}. */
    public static String signature(MethodRef method) {
        return StaticFields.signature(method);
    }

    /** {@code sources} without the allocation at {@code site}: what an unfixed slot of it may hold isn't it. */
    static SortedSet<Source> without(SortedSet<Source> sources, Site site) {
        TreeSet<Source> rest = new TreeSet<>(sources);
        rest.removeIf(source -> source instanceof Source.Alloc alloc && alloc.site().equals(site));
        return rest;
    }

}
