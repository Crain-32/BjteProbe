package dev.crain.bjteprobe.codequery;

import dev.crain.bjteprobe.code.calls.CallSite;
import dev.crain.bjteprobe.code.calls.Uses;

import dev.crain.bjteprobe.code.CodeIndex;
import dev.crain.bjteprobe.code.MethodInfo;
import dev.crain.bjteprobe.code.MethodRef;
import dev.crain.bjteprobe.code.ResourceRef;
import dev.crain.bjteprobe.code.TypeInfo;
import dev.crain.bjteprobe.code.TypeName;
import dev.crain.bjteprobe.code.ir.Expr;
import dev.crain.bjteprobe.code.ir.Stmt;
import dev.crain.bjteprobe.code.input.Origin;
import dev.crain.bjteprobe.core.Scan;
import dev.crain.bjteprobe.core.Symbol;
import dev.crain.bjteprobe.query.Queries;
import dev.crain.bjteprobe.query.schema.Domain;
import dev.crain.bjteprobe.query.schema.Domains;
import dev.crain.bjteprobe.query.schema.FactAccess;
import dev.crain.bjteprobe.query.schema.FunctionContext;
import dev.crain.bjteprobe.query.schema.Schema;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.ServiceLoader;
import java.util.Set;

/**
 * The application's code an entry point may reach, for {@code ignoreDeadCode}: with the setting on, a domain may leave
 * out what no entry point reaches (the spring domain's {@code ignoring()} in code no customizer bean is known to run,
 * and its {@code new O(..)} in code no entry point reaches). A domain extends it ({@link LiveCodeContributor}), and the
 * engine's core knows no library.
 *
 * <p><b>The core knows plain Java only</b>: what a library calls by reflection is the library's domain's rule, not a
 * core heuristic. Its entry points are a {@code static main(String[])}, every static initializer, and every class the
 * application lists in {@code META-INF/services} (the JDK's {@code ServiceLoader} makes it by that name: every method
 * of it is reached). Everything a library starts, a domain in scope contributes: spring's provider every bean, the
 * classes Spring makes by name, the data binder's and the Boot binder's objects; jackson's the types Jackson reads and
 * writes; servlet's, validation's, jpa's and springData's theirs. A domain brings in the domains it declares
 * ({@code Schema.Area#includes}), so {@code with domain spring} runs those contributors too ({@link #active}).
 *
 * <p><b>What reaches</b>, from code reached, over code-query's call sites ({@link CodeUses#of}):
 * <ul>
 *   <li>a static, special, lambda or reference call reaches its target (as the hierarchy resolves it);</li>
 *   <li>a virtual or interface call reaches its target and every override in the application's subtypes (class
 *       hierarchy analysis);</li>
 *   <li>a {@code new X(..)} (or {@code X::new}) reaches every method of {@code X} and of its application supertypes
 *       (default methods too): the object may be given to a library that calls any of them back;</li>
 *   <li>a lambda or method reference whose functional interface is an application interface reaches that interface's
 *       default methods, and those of its application superinterfaces: the function object is an object of the
 *       interface, and Java dispatches a default method to it (the ignores fixture's {@code lambdaDefault}:
 *       {@code Hook h = () -> {}} returned as a {@code SmartInitializingSingleton}).</li>
 * </ul>
 * The core has no rule that an object a library makes counts as made, that a reached instance method reaches its
 * class's constructors, or that a reached method's parameter types and a made class's field types are made. Which
 * objects a library makes, and which of their methods it calls, is that library's domain's rule.
 *
 * <p>Where reached code can't be read, or a contributor says a class is made that it can't name, nothing is dead: every
 * site counts, as with the setting off.
 */
public final class LiveCode {
    private static final Object MEMO = new Object();
    private static final String MAIN = "([Ljava/lang/String;)V";
    private static final String SERVICES = "META-INF/services/";
    private static volatile List<LiveCodeContributor> installed;
    /**
     * The setting off: every method may be reached, so a filter by {@link #reaches} keeps everything. A memo keyed by
     * it is the default's.
     */
    public static final LiveCode OFF = new LiveCode(Set.of(), true);

    /** The methods reached; every method where {@code all}. */
    private final Set<MethodRef> live;
    private final boolean all;

    private LiveCode(Set<MethodRef> live, boolean all) {
        this.live = Set.copyOf(live);
        this.all = all;
    }

    /**
     * The code an entry point reaches for a statement under {@code ignoreDeadCode}, with the contributors of the domains
     * it has in scope; {@link #OFF} where the setting is off. It reads the setting (so the statement says it ran under
     * it), and is computed once per scan and set of contributors. A caller keys any memo of its own by the value (by
     * identity: one per scan and set of contributors).
     */
    public static LiveCode of(FactAccess facts) {
        if (!facts.setting(Schema.IGNORE_DEAD_CODE)) {
            return OFF;
        }
        Domains inScope = facts instanceof FunctionContext function ? function.domains() : Domains.NONE;
        return of(facts.scan(), active(installed(), inScope));
    }

    /**
     * The code {@code contributors}' entry points and the engine's reach in {@code scan}, computed once per scan and list
     * (the contributors by identity: {@link #installed()}'s are one list per run).
     */
    public static LiveCode of(Scan scan, List<LiveCodeContributor> contributors) {
        FactAccess context = Queries.context(scan);
        List<Object> key = new ArrayList<>();
        key.add(MEMO);
        key.addAll(contributors);
        return context.memo(List.copyOf(key), () -> compute(context, contributors));
    }

    /** Every {@link LiveCodeContributor} on the class path, found once with {@link ServiceLoader}. */
    public static List<LiveCodeContributor> installed() {
        List<LiveCodeContributor> found = installed;
        if (found == null) {
            synchronized (LiveCode.class) {
                found = installed;
                if (found == null) {
                    List<LiveCodeContributor> loaded = new ArrayList<>();
                    ServiceLoader.load(LiveCodeContributor.class, LiveCodeContributor.class.getClassLoader()).forEach(loaded::add);
                    loaded.sort((a, b) -> (a.domain() + a.getClass().getName()).compareTo(b.domain() + b.getClass().getName()));
                    found = List.copyOf(loaded);
                    installed = found;
                }
            }
        }
        return found;
    }

    /**
     * The contributors a statement with {@code inScope} runs, with the installed schema's inclusions
     * ({@link #active(List, Domains, Schema)}).
     */
    public static List<LiveCodeContributor> active(List<LiveCodeContributor> contributors, Domains inScope) {
        return active(contributors, inScope, Schema.installed());
    }

    /**
     * The contributors a statement with {@code inScope} runs: those whose domain a domain in scope brings in, or is an
     * area of ({@code with domain spring.web} runs a {@code spring} contributor, as the area is part of the namespace);
     * and those whose domain one of these brings in, as {@code schema}'s registrations declare it, transitively
     * ({@code schema.domain("spring").includes("jackson", "servlet")}: {@code with domain spring} runs jackson's and
     * servlet's too, {@code with domain jackson} jackson's only).
     */
    public static List<LiveCodeContributor> active(List<LiveCodeContributor> contributors, Domains inScope, Schema schema) {
        return active(contributors, LiveCodeContributor::domain, inScope, schema);
    }

    /**
     * Of {@code extensions}, each registered for the domain {@code domain} gives, those a statement with {@code inScope}
     * runs, with the installed schema's inclusions: as {@link #active(List, Domains, Schema)} chooses contributors. For
     * any extension a domain switches on by its scope ({@link DispatchContributor} too).
     */
    public static <T> List<T> active(List<T> extensions, java.util.function.Function<T, String> domain, Domains inScope) {
        return active(extensions, domain, inScope, Schema.installed());
    }

    private static <T> List<T> active(List<T> extensions, java.util.function.Function<T, String> domainOf, Domains inScope, Schema schema) {
        Set<Domain> running = new HashSet<>();
        for (T extension : extensions) {
            if (inScope(Domain.of(domainOf.apply(extension)), inScope)) {
                running.add(Domain.of(domainOf.apply(extension)));
            }
        }
        Set<Domain> brought = new HashSet<>();
        for (Domain domain : running) {
            brought.addAll(schema.included(domain));
        }
        for (String written : inScope.written()) {
            brought.addAll(schema.included(Domain.of(written)));
        }
        return extensions.stream().filter(extension -> {
            Domain domain = Domain.of(domainOf.apply(extension));
            return inScope(domain, inScope) || brought.stream().anyMatch(each -> domain.within(each.path()));
        }).toList();
    }

    /** Whether a domain in scope brings in {@code domain}, or is an area of it. */
    private static boolean inScope(Domain domain, Domains inScope) {
        return inScope.includes(domain) || inScope.written().stream().anyMatch(written -> Domain.of(written).within(domain.path()));
    }

    /** Whether an entry point may reach {@code method}'s code. */
    public boolean reaches(MethodRef method) {
        return all || live.contains(method);
    }

    /** Whether the setting is off ({@link #OFF}). */
    public boolean off() {
        return this == OFF;
    }

    /** Whether nothing is dead: the setting is off, reached code couldn't be read, or a contributor said so. */
    public boolean all() {
        return all;
    }

    /** The methods reached, when not {@link #all()}. */
    public Set<MethodRef> reached() {
        return live;
    }

    private static LiveCode compute(FactAccess facts, List<LiveCodeContributor> contributors) {
        CodeIndex index = facts.scan().require(CodeIndex.class);
        Walk walk = new Walk(index, facts);
        for (TypeInfo type : index.applicationTypes()) {
            for (MethodInfo method : type.methods()) {
                if (method.name().equals("<clinit>") || method.isStatic() && method.name().equals("main") && method.ref().descriptor().equals(MAIN)) {
                    walk.reach(method.ref());
                }
            }
        }
        for (ResourceRef services : index.resourcesUnder(SERVICES, Origin.APPLICATION)) {
            String text = new String(index.read(services).orElse(new byte[0]), StandardCharsets.UTF_8);
            for (String line : text.split("\\R")) {
                int comment = line.indexOf('#');
                String name = (comment < 0 ? line : line.substring(0, comment)).strip();
                if (!name.isEmpty()) {
                    walk.instantiated(TypeName.of(name));
                }
            }
        }
        Map<LiveCodeContributor, int[]> seen = new IdentityHashMap<>();
        contributors.forEach(contributor -> seen.put(contributor, new int[2]));
        boolean first = true;
        while (true) {
            walk.run();
            if (walk.everything.isPresent()) {
                break;
            }
            int before = walk.order.size() + walk.classes.size() + walk.work.size();
            for (LiveCodeContributor contributor : contributors) {
                int[] cursor = seen.get(contributor);
                Round round = new Round(walk, first, cursor[0], walk.order.size(), cursor[1], walk.classes.size());
                cursor[0] = walk.order.size();
                cursor[1] = walk.classes.size();
                contributor.contribute(round);
                if (walk.everything.isPresent()) {
                    break;
                }
            }
            first = false;
            if (walk.everything.isPresent() || walk.work.isEmpty() && walk.order.size() + walk.classes.size() == before) {
                break;
            }
        }
        return new LiveCode(walk.live, walk.everything.isPresent());
    }

    /**
     * What a {@link LiveCodeContributor} is given, and adds through: one call's view of the walk. The methods and
     * classes reached since the contributor's last call, up to this call, are new to it; what it adds the walk follows
     * once every contributor has been called, and what that reaches is new to it at its next call.
     */
    public static final class Round {
        private final Walk walk;
        private final boolean first;
        private final int methodsFrom;
        private final int methodsTo;
        private final int classesFrom;
        private final int classesTo;

        private Round(Walk walk, boolean first, int methodsFrom, int methodsTo, int classesFrom, int classesTo) {
            this.walk = walk;
            this.first = first;
            this.methodsFrom = methodsFrom;
            this.methodsTo = methodsTo;
            this.classesFrom = classesFrom;
            this.classesTo = classesTo;
        }

        /** The scan's facts (no statement's settings or assumptions: what is reached is the scan's). */
        public FactAccess facts() {
            return walk.facts;
        }

        public CodeIndex index() {
            return walk.index;
        }

        /** Whether this is the contributor's first call in this walk: where it adds what it knows without reading code. */
        public boolean first() {
            return first;
        }

        /** The application methods reached since the contributor's last call, in the order reached. */
        public List<MethodRef> reachedSince() {
            return List.copyOf(walk.order.subList(methodsFrom, methodsTo));
        }

        /**
         * The application classes first reached since the contributor's last call, in order: each the owner of a method
         * reached, or a class made.
         */
        public List<TypeName> classesSince() {
            return List.copyOf(walk.classes.subList(classesFrom, classesTo));
        }

        /**
         * The names {@code symbol} has on the scan's classpath (its candidates' where the vocabulary resolves none), for a
         * contributor that reads an annotation or a call by its vocabulary symbol, never by a literal name.
         */
        public Set<String> names(Symbol symbol) {
            Set<String> names = new java.util.TreeSet<>(walk.facts.scan().vocabulary().resolve(symbol).names());
            if (names.isEmpty()) {
                symbol.candidates().forEach(candidate -> names.add(candidate.name()));
            }
            return names;
        }

        /** Whether the walk has reached {@code method} so far. */
        public boolean reached(MethodRef method) {
            return walk.live.contains(method);
        }

        /** An entry point: the walk reaches it, and what it reaches. A method outside the application is ignored. */
        public void entry(MethodRef method) {
            walk.reach(method);
        }

        /** A class something makes (or may call back): every method of it and of its application supertypes is reached. */
        public void made(TypeName type) {
            walk.instantiated(type);
        }

        /** Nothing is dead, for {@code reason} (a class made by a name that isn't constant): every site counts. */
        public void everything(String reason) {
            if (walk.everything.isEmpty()) {
                walk.everything = Optional.of(reason);
            }
        }
    }

    /** A worklist over the application's methods. */
    private static final class Walk {
        private final CodeIndex index;
        private final FactAccess facts;
        private final Set<MethodRef> live = new HashSet<>();
        private final List<MethodRef> order = new ArrayList<>();
        private final Set<TypeName> touched = new LinkedHashSet<>();
        private final List<TypeName> classes = new ArrayList<>();
        private final Set<TypeName> made = new HashSet<>();
        private final Set<TypeName> defaults = new HashSet<>();
        private final Deque<MethodRef> work = new ArrayDeque<>();
        private Optional<String> everything = Optional.empty();

        Walk(CodeIndex index, FactAccess facts) {
            this.index = index;
            this.facts = facts;
        }

        void run() {
            while (!work.isEmpty() && everything.isEmpty()) {
                // A cancellation check site: each method of the walk, which is a memo's compute, so a cancel stores
                // nothing.
                dev.crain.bjteprobe.core.Cancellation.check();
                MethodRef method = work.pop();
                Uses uses = CodeUses.of(method, facts);
                if (uses.problem().isPresent()) {
                    everything = Optional.of(uses.problem().get().message());
                    break;
                }
                boolean functions = false;
                for (CallSite site : uses.calls()) {
                    follow(site);
                    functions |= site.kind() == CallSite.CallKind.LAMBDA || site.kind() == CallSite.CallKind.REFERENCE;
                }
                if (functions) {
                    functionObjects(method);
                }
            }
        }

        private void follow(CallSite site) {
            MethodRef target = site.target();
            switch (site.kind()) {
                case NEW -> {
                    instantiated(target.owner());
                    reach(target);
                }
                case REFERENCE -> {
                    if (target.name().equals("<init>")) {
                        instantiated(target.owner());
                    }
                    reach(resolved(target));
                }
                case VIRTUAL, INTERFACE -> {
                    reach(resolved(target));
                    for (TypeName subtype : index.hierarchy().applicationSubtypes(target.owner())) {
                        index.hierarchy().dispatch(subtype, target.key()).map(MethodInfo::ref).ifPresent(this::reach);
                    }
                }
                case STATIC, SPECIAL, LAMBDA -> reach(resolved(target));
            }
        }

        /**
         * A lambda or method reference {@code method} makes: an object of its functional interface, so where that is an
         * application interface, its default methods (and its application superinterfaces') may be called on it.
         */
        private void functionObjects(MethodRef method) {
            index.body(method).ifPresent(body -> body.blocks().forEach(block -> block.statements().forEach(statement -> {
                Expr expr = statement instanceof Stmt.Assign assign ? assign.expr() : statement instanceof Stmt.Eval eval ? eval.expr() : null;
                if (expr instanceof Expr.FnRef function) {
                    defaultsOf(function.iface());
                    function.markers().forEach(this::defaultsOf);
                }
            })));
        }

        private void defaultsOf(TypeName iface) {
            if (index.origin(iface) != Origin.APPLICATION || !defaults.add(iface)) {
                return;
            }
            List<TypeName> all = new ArrayList<>();
            all.add(iface);
            all.addAll(index.hierarchy().supertypes(iface));
            for (TypeName each : all) {
                if (index.origin(each) != Origin.APPLICATION) {
                    continue;
                }
                index.type(each).filter(TypeInfo::isInterface).ifPresent(found -> found.methods().stream()
                        .filter(info -> info.hasCode() && !info.isStatic() && !info.name().startsWith("<"))
                        .forEach(info -> reach(info.ref())));
            }
        }

        private MethodRef resolved(MethodRef target) {
            if (target.name().startsWith("<")) {
                return target;
            }
            return index.hierarchy().resolve(target.owner(), target.key()).map(MethodInfo::ref).orElse(target);
        }

        /**
         * Every method of {@code type} and of its application supertypes, superclasses and interfaces (a default method
         * is a method of the object too, which a framework or the JDK may call back: {@code InitializingBean}'s
         * {@code afterPropertiesSet}, {@code Runnable}'s {@code run}): an object of it may be called back.
         */
        void instantiated(TypeName type) {
            if (index.origin(type) != Origin.APPLICATION || !made.add(type)) {
                return;
            }
            touch(type);
            index.type(type).ifPresent(found -> found.methods().forEach(method -> reach(method.ref())));
            for (TypeName supertype : index.hierarchy().supertypes(type)) {
                if (index.origin(supertype) == Origin.APPLICATION && made.add(supertype)) {
                    touch(supertype);
                    index.type(supertype).ifPresent(found -> found.methods().forEach(method -> reach(method.ref())));
                }
            }
        }

        void reach(MethodRef method) {
            if (index.origin(method.owner()) == Origin.APPLICATION && live.add(method)) {
                order.add(method);
                touch(method.owner());
                work.push(method);
            }
        }

        private void touch(TypeName type) {
            if (touched.add(type)) {
                classes.add(type);
            }
        }
    }
}
