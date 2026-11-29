package dev.crain.bjteprobe.codequery;

import dev.crain.bjteprobe.code.CodeIndex;
import dev.crain.bjteprobe.code.MethodInfo;
import dev.crain.bjteprobe.code.MethodKey;
import dev.crain.bjteprobe.code.MethodRef;
import dev.crain.bjteprobe.code.TypeInfo;
import dev.crain.bjteprobe.code.TypeName;
import dev.crain.bjteprobe.code.ir.Block;
import dev.crain.bjteprobe.code.ir.Body;
import dev.crain.bjteprobe.code.ir.Expr;
import dev.crain.bjteprobe.code.ir.FieldRef;
import dev.crain.bjteprobe.code.ir.Phi;
import dev.crain.bjteprobe.code.ir.Stmt;
import dev.crain.bjteprobe.code.ir.Var;
import dev.crain.bjteprobe.codequery.CallSite.CallKind;
import dev.crain.bjteprobe.codequery.CallSite.Receiver;
import dev.crain.bjteprobe.codequery.FieldAccess.AccessKind;
import dev.crain.bjteprobe.core.Completeness;
import dev.crain.bjteprobe.core.Diagnostic;
import dev.crain.bjteprobe.core.Fact;
import dev.crain.bjteprobe.core.Location;
import dev.crain.bjteprobe.core.Tri;
import dev.crain.bjteprobe.query.schema.FactAccess;
import dev.crain.bjteprobe.query.schema.Rows;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Call sites and field accesses, read from methods' code as the IR lifts it ({@link CodeIndex#body}), only when a query
 * asks: nothing here runs while a scan loads.
 *
 * <ul>
 *   <li>A method's own sites ({@code m.calls}, {@code m.enclosing}) lift that method, or its class's, and are kept per
 *       scan.</li>
 *   <li>The sites that name a method or field ({@code m.callers}, {@code f.reads}, {@code f.writes}) are looked up in
 *       an index of every method's code in the application's classes, whatever the {@code scope} (as {@code flow}
 *       analyses the application's code whatever the scope), built the first time one is read and kept per scan.</li>
 * </ul>
 *
 * <p>The IR normalises what javac varies (see the lifter): a {@code StringBuilder} chain is a concatenation, not
 * calls, and a pre-Java-11 {@code access$NNN} accessor's call is the field access or call it makes. Code that isn't
 * reachable isn't lifted, so has no sites.
 */
public final class CodeUses {
    /**
     * One method's call sites and field accesses, each in bytecode order; {@code problem} says why they may be missing
     * some (its class can't be read, or its code can't be lifted).
     */
    public record Uses(List<CallSite> calls, List<FieldAccess> accesses, List<Made> functions, Optional<Diagnostic> problem) {
        public Uses {
            calls = List.copyOf(calls);
            accesses = List.copyOf(accesses);
            functions = List.copyOf(functions);
        }

        public Uses(List<CallSite> calls, List<FieldAccess> accesses, Optional<Diagnostic> problem) {
            this(calls, accesses, List.of(), problem);
        }

        static final Uses NONE = new Uses(List.of(), List.of(), Optional.empty());
    }

    /**
     * A function object the code makes (a lambda or method reference, the call site of kind {@code LAMBDA} or
     * {@code REFERENCE}): an object of {@code iface}, and of each of {@code markers}, whose functional method runs
     * {@code site}'s target.
     */
    public record Made(CallSite site, TypeName iface, List<TypeName> markers) {
        public Made {
            markers = List.copyOf(markers);
        }

        /** Every interface the object is one of. */
        public List<TypeName> interfaces() {
            List<TypeName> all = new ArrayList<>();
            all.add(iface);
            all.addAll(markers);
            return all;
        }
    }

    /** Every site in the application's code, by the name of what it names, and why some may be missing. */
    private record Index(Map<MethodKey, List<CallSite>> calls, Map<String, List<FieldAccess>> accesses, List<Diagnostic> problems,
            List<CallSite> all, List<Made> functions) {
    }

    private static final Object INDEX = new Object();
    private static final Object USES = new Object();
    private static final Object LAMBDAS = new Object();
    private static final String DESERIALIZE_LAMBDA = "$deserializeLambda$";

    private CodeUses() {
    }

    /** A method's call sites and field accesses, lifted once per scan. None, and no problem, for a method without code. */
    public static Uses of(MethodRef method, FactAccess facts) {
        Optional<CodeIndex> index = facts.scan().facet(CodeIndex.class);
        if (index.isEmpty()) {
            return new Uses(List.of(), List.of(), Optional.of(noIndex()));
        }
        Map<MethodRef, Uses> all = facts.memo(USES, ConcurrentHashMap::new);
        Uses known = all.get(method);
        if (known == null) {
            known = read(method, index.get());
            all.put(method, known);
        }
        return known;
    }

    /** {@code m.calls}: the method's call sites, in bytecode order. */
    static Rows<CallSite> calls(MethodRef method, FactAccess facts) {
        Uses uses = of(method, facts);
        return rows(uses.calls(), uses.problem().stream().toList());
    }

    /**
     * {@code m.callers}: the call sites in the application's code whose instruction names {@code method}, or names it
     * through a subtype that inherits it ({@code sub.save(..)} naming {@code Sub#save}, which resolves to
     * {@code Base#save}, as the JVM resolves a call's symbolic reference); not those naming an override, which only
     * dispatch reaches.
     */
    static Rows<CallSite> callers(MethodRef method, FactAccess facts) {
        Optional<CodeIndex> code = facts.scan().facet(CodeIndex.class);
        if (code.isEmpty()) {
            return rows(List.of(), List.of(noIndex()));
        }
        Index index = index(facts, code.get());
        List<Diagnostic> problems = new ArrayList<>(index.problems());
        List<CallSite> found = new ArrayList<>();
        boolean special = method.name().startsWith("<");
        for (CallSite site : index.calls().getOrDefault(method.key(), List.of())) {
            MethodRef target = site.target();
            if (target.equals(method)) {
                found.add(site);
                continue;
            }
            if (special || target.owner().equals(method.owner())) {
                continue;
            }
            Tri inherits = code.get().hierarchy().isSubtype(target.owner(), method.owner());
            if (inherits == Tri.UNKNOWN) {
                problems.add(unresolved(target.owner(), CodeTypes.render(target)));
            } else if (inherits == Tri.TRUE) {
                Optional<MethodInfo> resolved = code.get().hierarchy().resolve(target.owner(), target.key());
                if (resolved.isEmpty() && !readable(target.owner(), code.get())) {
                    problems.add(unresolved(target.owner(), CodeTypes.render(target)));
                } else if (resolved.isPresent() && resolved.get().ref().equals(method)) {
                    found.add(site);
                }
            }
        }
        return rows(found, problems);
    }

    /**
     * Every call site in the application's code, class by class and method by method in bytecode order (the sites
     * {@code m.callers} looks among), partial where some code can't be read: for a domain that reads {@code m.callers}
     * its own way (the spring domain's, which follows {@code targets(c)}). Built once per scan, with {@code m.callers}'
     * index.
     */
    public static Rows<CallSite> applicationCalls(FactAccess facts) {
        Optional<CodeIndex> code = facts.scan().facet(CodeIndex.class);
        if (code.isEmpty()) {
            return rows(List.of(), List.of(noIndex()));
        }
        Index index = index(facts, code.get());
        return rows(index.all(), index.problems());
    }

    /**
     * Every function object the application's code makes (its lambdas and method references, each with its interfaces),
     * in the order {@link #applicationCalls} lists their sites, partial where some code can't be read: what a call of a
     * functional interface's method may run. Built once per scan, with {@code m.callers}' index.
     */
    public static Rows<Made> applicationFunctions(FactAccess facts) {
        Optional<CodeIndex> code = facts.scan().facet(CodeIndex.class);
        if (code.isEmpty()) {
            return rows(List.of(), List.of(noIndex()));
        }
        Index index = index(facts, code.get());
        return rows(index.functions(), index.problems());
    }

    /**
     * {@code f.reads}, {@code f.writes}: the accesses in the application's code whose instruction names {@code field}, or
     * names it through a subtype ({@code getfield Sub.x} for {@code x} declared in {@code Sub}'s superclass), as the
     * JVM resolves a field reference.
     */
    static Rows<FieldAccess> accesses(FieldRef field, AccessKind kind, FactAccess facts) {
        Optional<CodeIndex> code = facts.scan().facet(CodeIndex.class);
        if (code.isEmpty()) {
            return rows(List.of(), List.of(noIndex()));
        }
        Index index = index(facts, code.get());
        List<Diagnostic> problems = new ArrayList<>(index.problems());
        List<FieldAccess> found = new ArrayList<>();
        for (FieldAccess access : index.accesses().getOrDefault(field.name(), List.of())) {
            FieldRef named = access.field();
            if (access.kind() != kind || !named.type().equals(field.type())) {
                continue;
            }
            if (named.owner().equals(field.owner())) {
                found.add(access);
                continue;
            }
            Tri inherits = code.get().hierarchy().isSubtype(named.owner(), field.owner());
            if (inherits == Tri.UNKNOWN) {
                problems.add(unresolved(named.owner(), named.render()));
            } else if (inherits == Tri.TRUE) {
                Optional<Optional<TypeName>> declaring = declaring(named, code.get(), new HashSet<>());
                if (declaring.isEmpty()) {
                    problems.add(unresolved(named.owner(), named.render()));
                } else if (declaring.get().filter(field.owner()::equals).isPresent()) {
                    found.add(access);
                }
            }
        }
        return rows(found, problems);
    }

    /**
     * {@code f.writes} for a domain that reads how a field is set (the spring domain's call resolution through a bean's
     * fields): every {@code putfield} or {@code putstatic} in the application's code that names {@code field}, as
     * {@link #accesses} finds them, partial where some code can't be read.
     */
    public static Rows<FieldAccess> writes(FieldRef field, FactAccess facts) {
        return accesses(field, AccessKind.WRITE, facts);
    }

    /** {@code m.callers}, the declared graph's, for a domain that reads whether the application calls a method. */
    public static Rows<CallSite> callersOf(MethodRef method, FactAccess facts) {
        return callers(method, facts);
    }

    /**
     * {@code m.enclosing}: for a lambda's body (a synthetic method an {@code invokedynamic} of its class makes a
     * function of), the method whose code makes it; nothing for any other method. A lambda inside a lambda's body
     * is that body's.
     */
    static Rows<MethodRef> enclosing(MethodRef method, FactAccess facts) {
        Optional<CodeIndex> code = facts.scan().facet(CodeIndex.class);
        if (code.isEmpty()) {
            return rows(List.of(), List.of(noIndex()));
        }
        Optional<TypeInfo> owner = code.get().type(method.owner());
        if (owner.isEmpty()) {
            return rows(List.of(), List.of(unreadable(method.owner())));
        }
        if (owner.get().method(method.key()).filter(MethodInfo::isSynthetic).isEmpty()) {
            return rows(List.of(), List.of());
        }
        Map<TypeName, Lambdas> all = facts.memo(LAMBDAS, ConcurrentHashMap::new);
        Lambdas lambdas = all.get(method.owner());
        if (lambdas == null) {
            lambdas = lambdas(owner.get(), facts);
            all.put(method.owner(), lambdas);
        }
        return rows(lambdas.creators().getOrDefault(method, List.of()), lambdas.problems());
    }

    /** The lambda bodies a class's methods make functions of, and the methods that make each. */
    private record Lambdas(Map<MethodRef, List<MethodRef>> creators, List<Diagnostic> problems) {
    }

    private static Lambdas lambdas(TypeInfo owner, FactAccess facts) {
        Map<MethodRef, List<MethodRef>> creators = new HashMap<>();
        List<Diagnostic> problems = new ArrayList<>();
        for (MethodInfo method : owner.methods()) {
            if (method.name().equals(DESERIALIZE_LAMBDA)) {
                // It remakes serializable lambdas, so it would be every one's creator.
                continue;
            }
            Uses uses = of(method.ref(), facts);
            uses.problem().ifPresent(problems::add);
            for (CallSite site : uses.calls()) {
                if (site.kind() == CallKind.LAMBDA) {
                    List<MethodRef> list = creators.computeIfAbsent(site.target(), key -> new ArrayList<>());
                    if (!list.contains(method.ref())) {
                        list.add(method.ref());
                    }
                }
            }
        }
        return new Lambdas(creators, problems);
    }

    // ---- The application's index ----

    private static Index index(FactAccess facts, CodeIndex code) {
        return facts.memo(INDEX, () -> build(code, facts));
    }

    /**
     * Every method's sites in the application's classes, compiler-made methods (lambda bodies, bridges) included. It
     * reads the application's classes only: {@code applicationTypes()} (cached, and already read by a Spring scan's
     * extraction) by {@code applicationNames()}, in the order {@code classes()} gives, so building the index never
     * lists the libraries.
     */
    private static Index build(CodeIndex code, FactAccess facts) {
        Map<MethodKey, List<CallSite>> calls = new HashMap<>();
        Map<String, List<FieldAccess>> accesses = new HashMap<>();
        List<CallSite> all = new ArrayList<>();
        List<Made> functions = new ArrayList<>();
        List<Diagnostic> problems = new ArrayList<>();
        List<String> unlifted = new ArrayList<>();
        List<TypeName> unreadable = new ArrayList<>();
        Map<TypeName, TypeInfo> read = new HashMap<>();
        code.applicationTypes().forEach(type -> read.put(type.name(), type));
        for (TypeName name : code.applicationNames()) {
            TypeInfo type = read.get(name);
            if (type == null) {
                unreadable.add(name);
                continue;
            }
            for (MethodInfo method : type.methods()) {
                Uses uses = of(method.ref(), facts);
                if (uses.problem().isPresent()) {
                    unlifted.add(CodeTypes.render(method.ref()));
                }
                uses.calls().forEach(site -> calls.computeIfAbsent(site.target().key(), key -> new ArrayList<>()).add(site));
                all.addAll(uses.calls());
                functions.addAll(uses.functions());
                uses.accesses().forEach(access -> accesses.computeIfAbsent(access.field().name(), key -> new ArrayList<>()).add(access));
            }
        }
        if (!unreadable.isEmpty()) {
            problems.add(Diagnostic.warning("UNREADABLE_CLASSES", unreadable.size() + " of the application's classes can't be read, so the calls "
                    + "and field accesses in their code are missing; the first is " + unreadable.getFirst(), Location.NOWHERE));
        }
        if (!unlifted.isEmpty()) {
            problems.add(Diagnostic.warning("UNREADABLE_CODE", unlifted.size() + " of the application's methods have code that can't be read, so "
                    + "their calls and field accesses are missing; the first is " + unlifted.getFirst(), Location.NOWHERE));
        }
        return new Index(calls, accesses, problems, all, functions);
    }

    /**
     * The class that declares the field an instruction names, as the JVM resolves it (JVMS 5.4.3.2): the named class,
     * then its superinterfaces, then its superclass. Empty when a class on the way can't be read; an empty optional
     * inside when no class declares it.
     */
    static Optional<Optional<TypeName>> declaring(FieldRef field, CodeIndex code, Set<TypeName> seen) {
        TypeName type = field.owner();
        if (!seen.add(type)) {
            return Optional.of(Optional.empty());
        }
        Optional<TypeInfo> info = code.type(type);
        if (info.isEmpty()) {
            return Optional.empty();
        }
        if (info.get().field(field.name()).filter(declared -> declared.type().equals(field.type())).isPresent()) {
            return Optional.of(Optional.of(type));
        }
        List<TypeName> next = new ArrayList<>(info.get().interfaces());
        info.get().superclass().ifPresent(next::add);
        for (TypeName supertype : next) {
            Optional<Optional<TypeName>> found = declaring(new FieldRef(supertype, field.name(), field.type()), code, seen);
            if (found.isEmpty() || found.get().isPresent()) {
                return found;
            }
        }
        return Optional.of(Optional.empty());
    }

    // ---- One method's code ----

    /**
     * The code of the method a reference names: declared in its class, or else (an instruction's {@code Sub#save} for
     * a method {@code Sub} inherits) the one the JVM resolves it to.
     */
    private static Uses read(MethodRef method, CodeIndex code) {
        Optional<TypeInfo> owner = code.type(method.owner());
        if (owner.isEmpty()) {
            return new Uses(List.of(), List.of(), Optional.of(unreadable(method.owner())));
        }
        Optional<MethodInfo> info = owner.get().method(method.key());
        if (info.isEmpty() && !method.name().startsWith("<")) {
            Optional<MethodInfo> resolved = code.hierarchy().resolve(method.owner(), method.key());
            if (resolved.isPresent()) {
                return read(resolved.get().ref(), code);
            }
            if (!readable(method.owner(), code)) {
                return new Uses(List.of(), List.of(), Optional.of(unresolved(method.owner(), CodeTypes.render(method))));
            }
        }
        if (info.isEmpty() || !info.get().hasCode()) {
            return Uses.NONE;
        }
        Optional<Body> body = code.body(method);
        if (body.isEmpty()) {
            return new Uses(List.of(), List.of(), Optional.of(Diagnostic.warning("UNREADABLE_CODE", CodeTypes.render(method)
                    + "'s code can't be read, so its calls and field accesses are missing", Location.member(method.owner().binaryName(),
                    method.key().render()))));
        }
        return new Reader(body.get(), owner.get(), info.get().isStatic()).read();
    }

    /** Reads one lifted body's sites, following each call's receiver back through the SSA definitions. */
    private static final class Reader {
        private final Body body;
        private final TypeInfo owner;
        private final boolean isStatic;
        private final Map<Var, Expr> definitions = new HashMap<>();
        private final Map<Var, Phi> phis = new HashMap<>();

        /** A site before it is numbered: a call or a field access. */
        private sealed interface Site permits Call, Access {
        }

        /** A call before it is numbered; {@code function} for a lambda or method reference, the object it makes. */
        private record Call(CallKind kind, MethodRef target, Provenance receiver, Expr.FnRef function) implements Site {
            Call(CallKind kind, MethodRef target, Provenance receiver) {
                this(kind, target, receiver, null);
            }
        }

        /** An access before it is numbered. */
        private record Access(AccessKind kind, FieldRef field) implements Site {
        }

        /** Where in the code a site is, and what it is. */
        private record Found(int bci, int line, int order, Site site) {
        }

        /** Where a receiver came from, with the field or parameter for {@code FIELD} and {@code PARAM}. */
        private record Provenance(Receiver receiver, Optional<FieldRef> field, int param) {
            static Provenance of(Receiver receiver) {
                return new Provenance(receiver, Optional.empty(), -1);
            }
        }

        Reader(Body body, TypeInfo owner, boolean isStatic) {
            this.body = body;
            this.owner = owner;
            this.isStatic = isStatic;
            for (Block block : body.blocks()) {
                block.phis().forEach(phi -> phis.put(phi.target(), phi));
                for (Stmt statement : block.statements()) {
                    if (statement instanceof Stmt.Assign assign) {
                        definitions.put(assign.target(), assign.expr());
                    }
                }
            }
        }

        Uses read() {
            List<Found> found = new ArrayList<>();
            for (Block block : body.blocks()) {
                for (Stmt statement : block.statements()) {
                    Site site = switch (statement) {
                        case Stmt.Assign assign -> site(assign.expr());
                        case Stmt.Eval eval -> site(eval.expr());
                        case Stmt.PutField put -> new Access(AccessKind.WRITE, put.field());
                        case Stmt.PutStatic put -> new Access(AccessKind.WRITE, put.field());
                        case Stmt.ArrayPut ignored -> null;
                    };
                    if (site != null) {
                        found.add(new Found(statement.bci(), statement.line(), found.size(), site));
                    }
                }
            }
            found.sort(Comparator.comparingInt(Found::bci).thenComparingInt(Found::order));
            MethodRef method = body.method();
            List<CallSite> calls = new ArrayList<>();
            List<FieldAccess> accesses = new ArrayList<>();
            List<Made> functions = new ArrayList<>();
            for (Found each : found) {
                Location at = Location.code(method.owner().binaryName(), method.key().render(), each.line(), each.bci());
                switch (each.site()) {
                    case Call call -> {
                        CallSite site = new CallSite(method, calls.size(), call.kind(), call.target(), call.receiver().receiver(),
                                call.receiver().field(), call.receiver().param(), at);
                        calls.add(site);
                        if (call.function() != null) {
                            functions.add(new Made(site, call.function().iface(), call.function().markers()));
                        }
                    }
                    case Access access -> accesses.add(new FieldAccess(method, accesses.size(), access.kind(), access.field(), at));
                }
            }
            return new Uses(calls, accesses, functions, Optional.empty());
        }

        /** The site an expression is, if any: a call, a {@code new}, a function made, a field read. */
        private Site site(Expr expr) {
            return switch (expr) {
                case Expr.Invoke invoke -> new Call(kind(invoke.kind()), invoke.method(),
                        invoke.receiver().map(receiver -> provenance(receiver, new HashSet<>())).orElse(Provenance.of(Receiver.STATIC)));
                case Expr.New created -> new Call(CallKind.NEW, new MethodRef(created.type(), created.constructor()), Provenance.of(Receiver.NEW));
                case Expr.FnRef function -> new Call(lambda(function.impl()) ? CallKind.LAMBDA : CallKind.REFERENCE, function.impl(),
                        bound(function) ? provenance(function.captured().getFirst(), new HashSet<>()) : Provenance.of(Receiver.STATIC), function);
                case Expr.GetField get -> new Access(AccessKind.READ, get.field());
                case Expr.GetStatic get -> new Access(AccessKind.READ, get.field());
                default -> null;
            };
        }

        private static CallKind kind(Expr.InvokeKind kind) {
            return switch (kind) {
                case VIRTUAL -> CallKind.VIRTUAL;
                case INTERFACE -> CallKind.INTERFACE;
                case SPECIAL -> CallKind.SPECIAL;
                case STATIC -> CallKind.STATIC;
            };
        }

        /** A lambda's body: a synthetic method of this class (javac writes each lambda's body as one). */
        private boolean lambda(MethodRef impl) {
            return impl.owner().equals(owner.name()) && owner.method(impl.key()).filter(MethodInfo::isSynthetic).isPresent();
        }

        /** Whether the function binds its target's receiver: an instance method with captured values, the first its receiver. */
        private static boolean bound(Expr.FnRef function) {
            return switch (function.kind()) {
                case VIRTUAL, INTERFACE, SPECIAL -> !function.captured().isEmpty();
                case STATIC, CONSTRUCTOR, OTHER -> false;
            };
        }

        /**
         * Where a value came from: {@code this}, a parameter, a field, a {@code new}, a call's result, or anything else
         * ({@code LOCAL}), looking through casts, and through a phi whose inputs agree ({@code seen} stops at a loop).
         */
        private Provenance provenance(Var value, Set<Var> seen) {
            List<Var> params = body.params();
            if (!isStatic && !params.isEmpty() && params.getFirst().equals(value)) {
                return Provenance.of(Receiver.THIS);
            }
            int param = params.indexOf(value);
            if (param >= 0) {
                return new Provenance(Receiver.PARAM, Optional.empty(), isStatic ? param : param - 1);
            }
            Expr definition = definitions.get(value);
            if (definition != null) {
                return switch (definition) {
                    case Expr.GetField get -> new Provenance(Receiver.FIELD, Optional.of(get.field()), -1);
                    case Expr.GetStatic get -> new Provenance(Receiver.FIELD, Optional.of(get.field()), -1);
                    case Expr.New ignored -> Provenance.of(Receiver.NEW);
                    case Expr.Invoke ignored -> Provenance.of(Receiver.RESULT);
                    case Expr.Cast cast -> seen.add(value) ? provenance(cast.value(), seen) : Provenance.of(Receiver.LOCAL);
                    default -> Provenance.of(Receiver.LOCAL);
                };
            }
            Phi phi = phis.get(value);
            if (phi == null || !seen.add(value)) {
                return Provenance.of(Receiver.LOCAL);
            }
            // A phi whose inputs all come from one place is that place; a loop's own value back into it adds nothing.
            Set<Provenance> inputs = new LinkedHashSet<>();
            for (Var input : new TreeSet<>(phi.inputs().values())) {
                if (!input.equals(value) && !seen.contains(input)) {
                    inputs.add(provenance(input, seen));
                }
            }
            if (inputs.size() == 1) {
                return inputs.iterator().next();
            }
            Set<Receiver> receivers = new LinkedHashSet<>();
            inputs.forEach(input -> receivers.add(input.receiver()));
            return receivers.size() == 1 ? Provenance.of(receivers.iterator().next()) : Provenance.of(Receiver.LOCAL);
        }
    }

    // ---- Rows and diagnostics ----

    /** Whether the class and every supertype of it can be read, so what it inherits is known. */
    private static boolean readable(TypeName type, CodeIndex code) {
        return code.type(type).isPresent() && code.hierarchy().supertypes(type).stream().allMatch(supertype -> code.type(supertype).isPresent());
    }

    /** The rows found, each TRUE; partial, saying why, when some may be missing. */
    private static <T> Rows<T> rows(List<T> values, List<Diagnostic> problems) {
        return new Rows<>(values.stream().map(Fact::of).toList(), problems.isEmpty() ? Completeness.COMPLETE : Completeness.PARTIAL,
                problems, List.of());
    }

    private static Diagnostic noIndex() {
        return Diagnostic.warning("NO_CODE_INDEX", "The scan has no code index, so it lists no code", Location.NOWHERE);
    }

    private static Diagnostic unreadable(TypeName type) {
        return Diagnostic.warning("UNREADABLE_CLASSES", type.binaryName() + " can't be read, so the code of its methods is unknown",
                Location.type(type.binaryName()));
    }

    private static Diagnostic unresolved(TypeName type, String named) {
        return Diagnostic.warning("UNREADABLE_CLASSES", "a supertype of " + type.binaryName() + " can't be read, so what " + named
                + " names is unknown", Location.type(type.binaryName()));
    }
}
