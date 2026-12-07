package dev.crain.bjteprobe.code.calls;

import dev.crain.bjteprobe.code.CodeIndex;
import dev.crain.bjteprobe.code.FieldInfo;
import dev.crain.bjteprobe.code.JvmType;
import dev.crain.bjteprobe.code.MethodInfo;
import dev.crain.bjteprobe.code.MethodKey;
import dev.crain.bjteprobe.code.MethodRef;
import dev.crain.bjteprobe.code.TypeInfo;
import dev.crain.bjteprobe.code.TypeName;
import dev.crain.bjteprobe.code.input.Origin;
import dev.crain.bjteprobe.core.Evidence;
import dev.crain.bjteprobe.core.Fact;
import dev.crain.bjteprobe.core.Location;
import dev.crain.bjteprobe.core.Tri;
import java.lang.reflect.AccessFlag;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.ConcurrentHashMap;

/**
 * The application's call graph: for each application method, the methods its calls may run, as the class hierarchy
 * says, narrowed by a {@link Dispatch} where one answers. One graph serves every walk over calls: {@code reaches}
 * ({@link Reachability}), {@code m.callers} (its steps reversed), and the order and extent of {@code flow}'s analysis
 * ({@link Components}, {@link Chop}).
 *
 * <ul>
 *   <li><b>A call</b> ({@code invokevirtual}, {@code invokeinterface}, {@code invokespecial}, {@code invokestatic})
 *       runs what the dispatch says, else what the class hierarchy says: a static or special call the method
 *       it names, as the JVM resolves it; a virtual or interface call that method on each concrete class the receiver may
 *       be (the named class and its application subtypes), a library class's method where a library class may be the
 *       receiver, and the body of each lambda or method reference the application makes of a functional interface
 *       whose method it is. One method is TRUE; several are each UNKNOWN, as the receiver's class decides.</li>
 *   <li><b>{@code new X(..)}</b> runs {@code X}'s constructor, TRUE.</li>
 *   <li><b>A lambda or method reference</b> makes a function object: its body runs only where the object is called,
 *       which the walk doesn't read, so the step to it is UNKNOWN.</li>
 *   <li><b>Static initializers.</b> A static call, a {@code new} or a static field's use may be a class's first use,
 *       which runs its static initializer (and its application superclasses'): UNKNOWN, as it runs once.</li>
 *   <li><b>Library methods are ends</b>: their code isn't read. A library method may still call application code
 *       back, through what it is given: a library class an application class extends calls the overrides it inherits
 *       code for ({@code put} calling {@code removeEldestEntry}); a library method given an object of a library
 *       interface or class calls what an application implementation of it overrides ({@code executor.submit(task)}
 *       calls {@code run}), and what a lambda of it runs. Each is UNKNOWN. A parameter declared {@code Object} is
 *       not read so ({@code toString}, {@code equals}), nor is reflection.</li>
 *   <li><b>Open</b> where code can't be read, and where a dispatch says the call may run what it doesn't list.</li>
 * </ul>
 *
 * Each method's steps are read once per graph, on first use; what a method's code holds ({@link Code}) is the scan's.
 * Thread-safe: two threads may read one method's steps twice, with the same result.
 */
public final class CallGraph implements Reachability.Graph {
    /** What the graph reads of the application's code: a method's call sites and the function objects it makes. */
    public interface Code {
        /** {@code method}'s call sites and field accesses, in bytecode order. */
        Uses uses(MethodRef method);

        /** Every function object the application's code makes. */
        List<Made> functions();
    }

    /** A method's steps, read once: every step its calls take ({@code each}), and one per method reached. */
    private record Read(List<Reachability.Step> each, Reachability.Steps steps) {
    }

    private final Dispatch dispatch;
    private final CodeIndex index;
    private final Code code;
    private final Map<TypeName, List<MethodRef>> callbacks = new ConcurrentHashMap<>();
    private final Map<TypeName, List<Made>> functions = new ConcurrentHashMap<>();
    private final Map<MethodRef, Read> read = new ConcurrentHashMap<>();
    private volatile List<Made> made;

    public CallGraph(CodeIndex index, Code code, Dispatch dispatch) {
        this.index = index;
        this.code = code;
        this.dispatch = dispatch;
    }

    public CodeIndex index() {
        return index;
    }

    @Override
    public Reachability.Steps steps(MethodRef method) {
        return read(method).steps();
    }

    /**
     * Every step {@code method}'s code takes, one per call and method it may run (not one per method, as
     * {@link #steps} gives them), in bytecode order: what {@code m.callers} reverses.
     */
    public List<Reachability.Step> each(MethodRef method) {
        return read(method).each();
    }

    private Read read(MethodRef method) {
        Read known = read.get(method);
        if (known == null) {
            known = compute(method);
            read.putIfAbsent(method, known);
        }
        return known;
    }

    private Read compute(MethodRef method) {
        if (index.origin(method.owner()) != Origin.APPLICATION) {
            return new Read(List.of(), Reachability.Steps.NONE);
        }
        List<Reachability.Step> steps = new ArrayList<>();
        List<Reachability.Call> calls = new ArrayList<>();
        List<Evidence> open = new ArrayList<>();
        Location here = Location.member(method.owner().binaryName(), method.key().render());
        Optional<MethodInfo> info = index.type(method.owner()).flatMap(type -> type.method(method.key()));
        if (info.isPresent() && info.get().is(AccessFlag.NATIVE)) {
            open.add(new Evidence(Calls.render(method) + " is native: what its code calls isn't read", here));
        }
        Uses uses = code.uses(method);
        uses.problem().ifPresent(problem -> open.add(new Evidence(problem.message(), problem.at())));
        for (CallSite site : uses.calls()) {
            if (site.kind() != CallSite.CallKind.LAMBDA && site.kind() != CallSite.CallKind.REFERENCE) {
                calls.add(new Reachability.Call(site.target(), site.location(), virtual(site)));
            }
            site(method, site, steps, open);
        }
        for (FieldAccess access : uses.accesses()) {
            declaredStatic(access).ifPresent(owner -> initialize(method, owner, access.location(), Optional.empty(), steps));
        }
        return new Read(List.copyOf(steps), new Reachability.Steps(dedupe(steps), calls, open));
    }

    /** The steps one call takes. */
    private void site(MethodRef caller, CallSite site, List<Reachability.Step> steps, List<Evidence> open) {
        Location at = site.location();
        List<Reachability.Step> direct = new ArrayList<>();
        switch (site.kind()) {
            case NEW -> {
                direct.add(step(site.target(), Fact.of(site.target()), site, Reachability.Step.Kind.RUNS));
                initialize(caller, site.target().owner(), at, Optional.of(site), steps);
            }
            case LAMBDA -> direct.add(step(site.target(), made(site), site, Reachability.Step.Kind.MADE));
            case REFERENCE -> {
                MethodRef target = resolved(site.target());
                direct.add(step(target, made(site), site, Reachability.Step.Kind.MADE));
                if (!target.name().startsWith("<") && !index.type(target.owner()).flatMap(type -> type.method(target.key()))
                        .map(MethodInfo::isStatic).orElse(false)) {
                    // An unbound reference to an instance method runs it on whatever object it is given: an override too.
                    for (MethodRef override : overrides(target)) {
                        direct.add(step(override, made(site), site, Reachability.Step.Kind.MADE));
                    }
                }
            }
            case STATIC, SPECIAL, VIRTUAL, INTERFACE -> {
                Optional<Dispatch.Targets> answered = dispatch.targets(site);
                if (answered.isPresent()) {
                    targets(site, answered.get(), direct);
                } else {
                    hierarchy(site, direct, open);
                }
                if (site.kind() == CallSite.CallKind.STATIC) {
                    initialize(caller, site.target().owner(), at, Optional.of(site), steps);
                }
            }
        }
        steps.addAll(direct);
        for (Reachability.Step step : direct) {
            if (index.origin(step.to().owner()) != Origin.APPLICATION) {
                calledBack(site, step.to(), steps);
            }
        }
    }

    /** A lambda or method reference: the function object is made here, and its body runs where it is called. */
    private static Fact<Object> made(CallSite site) {
        return Fact.<Object>of(null).withTruth(Tri.UNKNOWN).because(new Evidence("a " + (site.kind() == CallSite.CallKind.LAMBDA ? "lambda"
                : "method reference") + " is made here: its body runs where the function object is called, which isn't read", site.location()));
    }

    // ---- Dispatch ----

    /** A step {@code site} takes. */
    private static Reachability.Step step(MethodRef to, Fact<?> how, CallSite site, Reachability.Step.Kind kind) {
        return new Reachability.Step(to, how, site.location(), kind, Optional.of(site));
    }

    /** A dispatch's answer as steps. */
    private void targets(CallSite site, Dispatch.Targets targets, List<Reachability.Step> direct) {
        Fact<List<MethodRef>> methods = targets.methods();
        boolean virtual = virtual(site);
        if (methods.value() == null || methods.value().isEmpty() && methods.truth() != Tri.TRUE) {
            // Nothing listed, and that isn't sure: the call may run what it names (an implementation the scan
            // doesn't read), or nothing.
            MethodRef named = resolved(site.target());
            direct.add(step(named, methods.withValue(named).withTruth(Tri.UNKNOWN), site, Reachability.Step.Kind.RUNS));
            return;
        }
        for (MethodRef method : methods.value()) {
            direct.add(step(method, methods.withValue(method), site, Reachability.Step.Kind.RUNS));
        }
        if (virtual && site.receiver() != CallSite.Receiver.FIELD) {
            for (Made function : lambdas(site.target())) {
                direct.add(step(function.site().target(), lambda(site, function), site, Reachability.Step.Kind.RUNS));
            }
        }
    }

    /** The class hierarchy's answer. */
    private void hierarchy(CallSite site, List<Reachability.Step> direct, List<Evidence> open) {
        MethodRef named = site.target();
        Location at = site.location();
        if (!virtual(site)) {
            MethodRef target = resolved(named);
            if (index.type(named.owner()).isEmpty()) {
                open.add(new Evidence(named.owner().binaryName() + " can't be read, so what " + Calls.render(named) + " runs isn't known", at));
            }
            direct.add(step(target, Fact.of(target), site, Reachability.Step.Kind.RUNS));
            return;
        }
        Set<MethodRef> concrete = new TreeSet<>();
        Set<MethodRef> ends = new TreeSet<>();
        Optional<MethodInfo> resolved = index.hierarchy().resolve(named.owner(), named.key());
        if (resolved.isEmpty() && index.type(named.owner()).isEmpty()) {
            open.add(new Evidence(named.owner().binaryName() + " can't be read, so what " + Calls.render(named) + " runs isn't known", at));
        }
        MethodRef endpoint = resolved.map(MethodInfo::ref).orElse(named);
        if (library(named) || index.origin(named.owner()) != Origin.APPLICATION) {
            // A library class the scan doesn't list may be the receiver.
            ends.add(endpoint);
        }
        List<TypeName> classes = new ArrayList<>();
        classes.add(named.owner());
        classes.addAll(index.hierarchy().applicationSubtypes(named.owner()));
        for (TypeName type : classes) {
            Optional<TypeInfo> info = index.type(type);
            if (info.isEmpty()) {
                if (index.origin(type) == Origin.APPLICATION) {
                    open.add(new Evidence(type.binaryName() + " can't be read, so what " + Calls.render(named) + " runs on it isn't known", at));
                }
                continue;
            }
            if (info.get().isInterface() || info.get().is(AccessFlag.ABSTRACT)) {
                continue;
            }
            Optional<MethodInfo> runs = index.hierarchy().dispatch(type, named);
            if (runs.isEmpty()) {
                if (index.origin(type) == Origin.APPLICATION && !index.hierarchy().supertypes(type).stream().allMatch(each -> index.type(each).isPresent())) {
                    open.add(new Evidence("a supertype of " + type.binaryName() + " can't be read, so what " + Calls.render(named)
                            + " runs on it isn't known", at));
                }
                continue;
            }
            if (index.origin(runs.get().ref().owner()) == Origin.APPLICATION) {
                if (runs.get().hasCode()) {
                    concrete.add(runs.get().ref());
                }
            } else {
                ends.add(runs.get().ref());
            }
        }
        List<Made> lambdas = lambdas(named);
        if (concrete.isEmpty() && ends.isEmpty() && lambdas.isEmpty()) {
            // An abstract application method nothing the scan reads implements (a generated one): the call runs an
            // implementation of it.
            ends.add(endpoint);
        }
        int options = concrete.size() + ends.size() + lambdas.size();
        Fact<Object> how = options == 1 ? Fact.of(null) : Fact.<Object>of(null).withTruth(Tri.UNKNOWN).because(new Evidence("the class hierarchy "
                + "lists " + options + " methods " + Calls.render(named) + " may run, and the receiver's class decides which", at));
        concrete.forEach(method -> direct.add(step(method, how, site, Reachability.Step.Kind.RUNS)));
        ends.forEach(method -> direct.add(step(method, how, site, Reachability.Step.Kind.RUNS)));
        for (Made function : lambdas) {
            direct.add(step(function.site().target(), options == 1 ? lambda(site, function) : how.and(lambda(site, function)), site,
                    Reachability.Step.Kind.RUNS));
        }
    }

    private static Fact<Object> lambda(CallSite site, Made function) {
        return Fact.<Object>of(null).withTruth(Tri.UNKNOWN).because(new Evidence("the receiver may be the function object "
                + Calls.render(function.site().method()) + " makes", function.site().location()));
    }

    /** Whether a call dispatches on its receiver's class. */
    private static boolean virtual(CallSite site) {
        return site.kind() == CallSite.CallKind.VIRTUAL || site.kind() == CallSite.CallKind.INTERFACE;
    }

    private boolean library(MethodRef method) {
        return index.origin(method.owner()) != Origin.APPLICATION;
    }

    /** The method a reference names, as the JVM resolves it; a constructor is its own. */
    private MethodRef resolved(MethodRef target) {
        if (target.name().startsWith("<")) {
            return target;
        }
        return index.hierarchy().resolve(target.owner(), target.key()).map(MethodInfo::ref).orElse(target);
    }

    /** The application's overrides of {@code method}, in its owner's subtypes. */
    private List<MethodRef> overrides(MethodRef method) {
        Set<MethodRef> found = new TreeSet<>();
        for (TypeName subtype : index.hierarchy().applicationSubtypes(method.owner())) {
            index.hierarchy().dispatch(subtype, method).filter(MethodInfo::hasCode).map(MethodInfo::ref)
                    .filter(ref -> !ref.equals(method) && index.origin(ref.owner()) == Origin.APPLICATION).ifPresent(found::add);
        }
        return List.copyOf(found);
    }

    /**
     * The function objects the application makes that a call of {@code method} may run: those of an interface that is
     * {@code method}'s class or a subtype, where {@code method} is that interface's abstract method.
     */
    private List<Made> lambdas(MethodRef method) {
        Optional<MethodInfo> resolved = index.hierarchy().resolve(method.owner(), method.key());
        boolean abstractInInterface = resolved.isPresent() && resolved.get().is(AccessFlag.ABSTRACT)
                && index.type(resolved.get().ref().owner()).map(TypeInfo::isInterface).orElse(false);
        if (!abstractInInterface || isObjectMethod(method.key())) {
            return List.of();
        }
        return functionsOf(method.owner());
    }

    /** The function objects the application makes of {@code type} or a subtype. */
    private List<Made> functionsOf(TypeName type) {
        return functions.computeIfAbsent(type, key -> {
            if (made == null) {
                made = code.functions();
            }
            List<Made> found = new ArrayList<>();
            for (Made function : made) {
                if (function.interfaces().stream().anyMatch(each -> each.equals(key) || index.hierarchy().isSubtype(each, key) != Tri.FALSE)) {
                    found.add(function);
                }
            }
            return List.copyOf(found);
        });
    }

    // ---- Library code calling back ----

    /**
     * The application code library method {@code method}, run by {@code site}, may call back, each an UNKNOWN step:
     * the overrides a receiver's class has of other library methods, which code it inherits from the library may call;
     * and what an application object or function given as an argument of a library type runs for that type's methods.
     */
    private void calledBack(CallSite site, MethodRef method, List<Reachability.Step> steps) {
        Location at = site.location();
        if (virtual(site)) {
            List<TypeName> receivers = new ArrayList<>();
            receivers.add(site.target().owner());
            receivers.addAll(index.hierarchy().applicationSubtypes(site.target().owner()));
            for (TypeName type : receivers) {
                if (index.origin(type) != Origin.APPLICATION) {
                    continue;
                }
                Optional<MethodInfo> runs = index.hierarchy().dispatch(type, method);
                if (runs.isEmpty() || index.origin(runs.get().ref().owner()) == Origin.APPLICATION) {
                    continue;
                }
                for (MethodRef override : libraryOverrides(type)) {
                    if (!override.key().equals(method.key())) {
                        steps.add(step(override, callback("the library code " + type.simpleName() + " inherits for "
                                + method.name() + " may call back its override " + Calls.render(override), at), site, Reachability.Step.Kind.CALLBACK));
                    }
                }
            }
        }
        for (JvmType parameter : JvmType.parameters(method.descriptor())) {
            if (!(parameter instanceof JvmType.Reference reference) || reference.name().equals(TypeName.OBJECT)) {
                continue;
            }
            for (MethodRef callback : callbacksThrough(reference.name())) {
                steps.add(step(callback, callback(Calls.render(method) + " is given a " + reference.name().simpleName()
                        + ", and may call back what an application one runs: " + Calls.render(callback), at), site,
                        Reachability.Step.Kind.CALLBACK));
            }
            for (Made function : functionsOf(reference.name())) {
                if (index.origin(reference.name()) == Origin.APPLICATION) {
                    continue;
                }
                steps.add(step(function.site().target(), callback(Calls.render(method) + " is given a "
                        + reference.name().simpleName() + ", and may call the function object " + Calls.render(function.site().method())
                        + " makes", function.site().location()), site, Reachability.Step.Kind.CALLBACK));
            }
        }
    }

    private static Fact<Object> callback(String why, Location at) {
        return Fact.<Object>of(null).withTruth(Tri.UNKNOWN).because(new Evidence(why, at));
    }

    /**
     * What an application object of library type {@code type} runs for {@code type}'s methods (and its library
     * supertypes', not {@code Object}'s): each application subtype's code for them. None for an application type
     * (a library can't name one) or a final one. Memoised per type.
     */
    private List<MethodRef> callbacksThrough(TypeName type) {
        return callbacks.computeIfAbsent(type, key -> {
            if (index.origin(key) == Origin.APPLICATION) {
                return List.of();
            }
            Optional<TypeInfo> info = index.type(key);
            if (info.isEmpty() || info.get().is(AccessFlag.FINAL)) {
                return List.of();
            }
            Set<MethodKey> keys = new LinkedHashSet<>();
            List<TypeName> declaring = new ArrayList<>();
            declaring.add(key);
            declaring.addAll(index.hierarchy().supertypes(key));
            for (TypeName each : declaring) {
                if (each.equals(TypeName.OBJECT)) {
                    continue;
                }
                index.type(each).ifPresent(found -> found.methods().stream()
                        .filter(method -> !method.isStatic() && !method.name().startsWith("<") && !method.is(AccessFlag.PRIVATE)
                                && !method.is(AccessFlag.FINAL) && !isObjectMethod(method.key()))
                        .forEach(method -> keys.add(method.key())));
            }
            Set<MethodRef> found = new TreeSet<>();
            for (TypeName subtype : index.hierarchy().applicationSubtypes(key)) {
                for (MethodKey method : keys) {
                    index.hierarchy().dispatch(subtype, new MethodRef(key, method)).filter(MethodInfo::hasCode).map(MethodInfo::ref)
                            .filter(ref -> index.origin(ref.owner()) == Origin.APPLICATION).ifPresent(found::add);
                }
            }
            return List.copyOf(found);
        });
    }

    /** The methods application class {@code type} (or an application superclass) declares that override a library supertype's. */
    private List<MethodRef> libraryOverrides(TypeName type) {
        List<TypeInfo> library = index.hierarchy().supertypes(type).stream()
                .filter(supertype -> index.origin(supertype) != Origin.APPLICATION && !supertype.equals(TypeName.OBJECT))
                .map(index::type).flatMap(Optional::stream).toList();
        Set<MethodRef> found = new TreeSet<>();
        Optional<TypeInfo> current = index.type(type);
        while (current.isPresent() && current.get().origin() == Origin.APPLICATION) {
            for (MethodInfo declared : current.get().methods()) {
                if (declared.isStatic() || declared.is(AccessFlag.PRIVATE) || declared.name().startsWith("<") || !declared.hasCode()) {
                    continue;
                }
                if (library.stream().flatMap(supertype -> supertype.method(declared.key()).stream())
                        .anyMatch(inherited -> index.hierarchy().overrides(declared, inherited) != Tri.FALSE)) {
                    found.add(declared.ref());
                }
            }
            current = current.get().superclass().flatMap(index::type);
        }
        return List.copyOf(found);
    }

    private static boolean isObjectMethod(MethodKey key) {
        return switch (key.name()) {
            case "equals" -> key.descriptor().equals("(Ljava/lang/Object;)Z");
            case "hashCode" -> key.descriptor().equals("()I");
            case "toString" -> key.descriptor().equals("()Ljava/lang/String;");
            default -> false;
        };
    }

    // ---- Static initializers ----

    /**
     * A use of {@code type} from {@code caller} may be its first, which runs its static initializer and its application
     * superclasses': UNKNOWN steps, none where {@code caller}'s own class is {@code type} or a subtype of it (initialised
     * already).
     */
    private void initialize(MethodRef caller, TypeName type, Location at, Optional<CallSite> site, List<Reachability.Step> steps) {
        if (index.origin(type) != Origin.APPLICATION || index.hierarchy().isSubtype(caller.owner(), type) == Tri.TRUE) {
            return;
        }
        List<TypeName> classes = new ArrayList<>();
        classes.add(type);
        classes.addAll(index.hierarchy().superclasses(type));
        for (TypeName each : classes) {
            if (index.origin(each) != Origin.APPLICATION || index.hierarchy().isSubtype(caller.owner(), each) == Tri.TRUE) {
                continue;
            }
            index.type(each).flatMap(info -> info.methods().stream().filter(method -> method.name().equals("<clinit>")).findFirst())
                    .ifPresent(clinit -> steps.add(new Reachability.Step(clinit.ref(), callback("the first use of " + each.simpleName()
                            + " runs its static initializer, if nothing used it before", at), at, Reachability.Step.Kind.INITIALIZER, site)));
        }
    }

    /** The class declaring a static field an access names, where it is one. */
    private Optional<TypeName> declaredStatic(FieldAccess access) {
        Optional<Optional<TypeName>> declaring = Calls.declaring(access.field(), index, new java.util.HashSet<>());
        if (declaring.isEmpty() || declaring.get().isEmpty()) {
            return Optional.empty();
        }
        TypeName owner = declaring.get().get();
        boolean isStatic = index.type(owner).flatMap(type -> type.field(access.field().name())).map(FieldInfo::flags)
                .map(flags -> flags.contains(AccessFlag.STATIC)).orElse(false);
        return isStatic ? Optional.of(owner) : Optional.empty();
    }

    /** One step per method, the surest: a TRUE step to a method makes an UNKNOWN one to it redundant. */
    private static List<Reachability.Step> dedupe(List<Reachability.Step> steps) {
        Map<MethodRef, Reachability.Step> sure = new LinkedHashMap<>();
        Map<MethodRef, Reachability.Step> maybe = new LinkedHashMap<>();
        for (Reachability.Step step : steps) {
            (step.how().truth() == Tri.TRUE ? sure : maybe).putIfAbsent(step.to(), step);
        }
        List<Reachability.Step> out = new ArrayList<>(sure.values());
        maybe.forEach((method, step) -> {
            if (!sure.containsKey(method)) {
                out.add(step);
            }
        });
        return out;
    }
}
