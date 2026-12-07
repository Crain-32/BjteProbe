package dev.crain.bjteprobe.spring.flow;

import dev.crain.bjteprobe.code.calls.Uses;
import dev.crain.bjteprobe.code.CodeIndex;
import dev.crain.bjteprobe.code.FieldInfo;
import dev.crain.bjteprobe.code.GenericType;
import dev.crain.bjteprobe.code.JvmType;
import dev.crain.bjteprobe.code.MethodInfo;
import dev.crain.bjteprobe.code.MethodRef;
import dev.crain.bjteprobe.code.TypeInfo;
import dev.crain.bjteprobe.code.TypeName;
import dev.crain.bjteprobe.code.annotations.Annotated;
import dev.crain.bjteprobe.code.annotations.MergedAnnotations;
import dev.crain.bjteprobe.code.ir.FieldRef;
import dev.crain.bjteprobe.codequery.CodeTypes;
import dev.crain.bjteprobe.codequery.CodeUses;
import dev.crain.bjteprobe.code.calls.FieldAccess;
import dev.crain.bjteprobe.codequery.LiveCode;
import dev.crain.bjteprobe.core.Completeness;
import dev.crain.bjteprobe.core.Fact;
import dev.crain.bjteprobe.core.Location;
import dev.crain.bjteprobe.core.Symbol;
import dev.crain.bjteprobe.core.Tri;
import dev.crain.bjteprobe.dataflow.FieldWrite;
import dev.crain.bjteprobe.dataflow.Flow;
import dev.crain.bjteprobe.dataflow.Summaries;
import dev.crain.bjteprobe.dataflow.Summary;
import dev.crain.bjteprobe.dataflow.Val;
import dev.crain.bjteprobe.query.Queries;
import dev.crain.bjteprobe.query.schema.FactAccess;
import dev.crain.bjteprobe.query.schema.Rows;
import dev.crain.bjteprobe.spring.annotations.AnnotationFacts;
import dev.crain.bjteprobe.spring.annotations.SpringAnnotations;
import dev.crain.bjteprobe.spring.beans.Autowiring;
import dev.crain.bjteprobe.spring.beans.Bean;
import dev.crain.bjteprobe.spring.beans.BeanFacts;
import dev.crain.bjteprobe.spring.beans.Injection;
import dev.crain.bjteprobe.spring.vocabulary.JakartaEe;
import dev.crain.bjteprobe.spring.vocabulary.SpringFramework;
import dev.crain.bjteprobe.code.calls.CallSite;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.stream.Collectors;

/**
 * How an instance field of a bean class gets its value, which a call on it resolves through ({@code targets(c)},
 * {@code m.callers} under the spring domain, and {@code flow}). For each bean whose class is the field's owner (or a
 * subclass), in the order Spring sets it:
 *
 * <ol>
 *   <li><b>The constructor Spring calls.</b> A {@code @Bean} method's bean: the constructor of the new object it returns,
 *       given that method's arguments. Any other bean: the only constructor; else the one {@code @Autowired} (or
 *       {@code @Inject}); else the one without parameters, as Spring picks. Where that isn't settled (several
 *       {@code @Autowired} ones, or several and none without parameters) every candidate is read, and they must agree.
 *       The constructor's dataflow (field initialisers, {@code this(..)} and {@code super(..)} included, through their
 *       summaries) gives the value it stores: a parameter Spring injects (a constructor's, or the {@code @Bean} method's
 *       the argument comes from) is <em>injected</em>, as that parameter's type; {@code new X(..)} is <em>made</em>,
 *       exactly {@code X}; {@code null}, or no store, is nothing; anything else is unknown. Two stores of different
 *       values in one constructor are unknown: the heap is flow-insensitive, so which one stays isn't read.</li>
 *   <li><b>Injection after construction</b>, which replaces it: {@code @Autowired}/{@code @Inject}/{@code @Resource} on
 *       the field ({@code BeanFacts.INJECTION}, kind {@code FIELD}) is injected as the field's type; an injection method
 *       (a setter, kind {@code METHOD_PARAMETER}) that stores the field is read as a constructor is.</li>
 *   <li><b>Any other write</b> of the field in the application's code (a {@code putfield} outside the constructors of
 *       the owner's class and its superclasses and outside the injection methods) makes the field unknown: it may hold
 *       anything once that method has run. So may code the scan can't read.</li>
 * </ol>
 *
 * A new object counts as made only where the code read made it (one a called factory made is unknown);
 * {@code @Autowired(required = false)} unions with construction (a field) or makes the plain constructor a candidate
 * too; a Kotlin class's several constructors must agree; {@code @Value} is unknown; an injection setter the application
 * also calls, a {@code @Bean} method writing the field, and a full configuration's call of another {@code @Bean} method
 * are unknown.
 *
 * <p>The beans' answers are a union: each bean is an object the application has, so a call in the owner's code may run on
 * any of them, as on any class the hierarchy lists. A union with an unknown part is unknown.
 *
 * <p><b>An object the application makes itself</b>: each {@code new O(..)} in the application's code is a further path,
 * in the union with the beans', whatever the statement assumes of the beans. It is read through the constructor the
 * site calls, given the site's arguments: a {@code new X(..)} the site makes is exactly {@code X}; a parameter Spring
 * injects into the site's method gives the beans that fit; the bean's own field ({@code new O(this.port)}) gives that
 * field as it is set; anything else is unknown, with the reason. So {@code new ParcelDispatch(new BikeCarrier())} in
 * {@code ParcelDesk#byBike} adds {@code BikeCarrier} to the injected {@code TruckCarrier}. Every site counts, and under
 * {@code ignoreDeadCode} only those in code an entry point reaches; for how a {@code @Bean} method's own object is kept
 * from counting twice, see {@link #handMade}.
 */
final class BeanFields {
    /** How a field is set. */
    sealed interface Setting permits Known, Unknown {
    }

    /**
     * Known: the beans Spring injects at one of {@code injected} (its choice at each injection point,
     * {@link Autowiring}), and the classes {@code made} with new; neither, when nothing stores the field. {@code how}
     * says what was read, for evidence.
     */
    record Known(Set<Autowiring.Point> injected, Set<TypeName> made, List<String> how, Set<Later> later) implements Setting {
        static final Known NOTHING = new Known(Set.of(), Set.of(), List.of());

        Known {
            injected = Set.copyOf(new LinkedHashSet<>(injected));
            made = Set.copyOf(new LinkedHashSet<>(made));
            how = List.copyOf(how);
            later = Set.copyOf(later);
        }

        Known(Set<Autowiring.Point> injected, Set<TypeName> made, List<String> how) {
            this(injected, made, how, Set.of());
        }

        Known plus(Known other) {
            Set<Autowiring.Point> allInjected = new LinkedHashSet<>(injected);
            allInjected.addAll(other.injected);
            Set<TypeName> allMade = new LinkedHashSet<>(made);
            allMade.addAll(other.made);
            List<String> allHow = new ArrayList<>(how);
            other.how.stream().filter(line -> !allHow.contains(line)).forEach(allHow::add);
            Set<Later> allLater = new HashSet<>(later);
            allLater.addAll(other.later);
            return new Known(allInjected, allMade, allHow, allLater);
        }

        boolean sameAs(Known other) {
            return injected.equals(other.injected) && made.equals(other.made) && later.equals(other.later);
        }

        boolean nothing() {
            return injected.isEmpty() && made.isEmpty() && later.isEmpty();
        }
    }

    /**
     * A value a hand-made object is given from a field of the bean whose code makes it
     * ({@code new Dispatch(this.carrier)}): that field as it is set, read when a statement asks, under its assumptions.
     * Never in a {@link Known} {@link #setting} returns.
     */
    record Later(TypeName owner, FieldRef field) {
    }

    /** Unknown, saying why. */
    record Unknown(String why) implements Setting {
    }

    /**
     * One object the application makes itself: its answer, and the beans whose Spring-only code makes it
     * ({@code gate}: a constructor, injection method or {@code @Bean} method of theirs that the application doesn't call),
     * none of which existing under a statement's assumptions leaves it out. Empty: it may always be made.
     */
    private record Made(Setting setting, List<Bean> gate) {
    }

    /** One bean's answer. */
    private record Path(Bean bean, Setting setting) {
    }

    /**
     * Every bean's answer for one field, every object of the owner's class the application makes itself
     * ({@code made}), or why none counts (a write outside construction).
     */
    private record Read(List<Path> paths, List<Made> made, Optional<String> outside) {
        Read(List<Path> paths, Optional<String> outside) {
            this(paths, List.of(), outside);
        }
    }

    private static final Object MEMO = new Object();
    private static final Object DEAD_CODE_MEMO = new Object();

    private final FactAccess facts;
    private final CodeIndex index;
    private final Summaries summaries;
    private final List<Bean> beans;
    private final MergedAnnotations annotations;
    private final Set<String> autowired;
    /** The provider types Spring injects (ObjectProvider, JSR-330's Provider). */
    private final Set<String> providerTypes;
    private final Map<List<Object>, Read> read = new HashMap<>();
    /** The application's creation calls, read on first use. */
    private List<Creation> creations;
    /** The fields being resolved through a hand-made object's {@link Later}, against a cycle. */
    private final Set<List<Object>> resolving = new HashSet<>();
    private final List<Injection> injections;
    /** Where each {@code @Bean} method is: its parameters are injection points too, but it isn't a setter. */
    private final Set<Location> factories;
    /** Under {@code ignoreDeadCode}, the code an entry point reaches, where a hand-made site counts; else null. */
    private final LiveCode live;
    /** Spring's choice of injected bean at a point. */
    private final Autowiring autowiring;

    private BeanFields(FactAccess facts, LiveCode live) {
        this.facts = facts;
        this.live = live.off() ? null : live;
        this.index = facts.scan().require(CodeIndex.class);
        this.summaries = Summaries.of(index);
        this.beans = facts.rows(BeanFacts.BEAN).stream().filter(fact -> fact.truth() != Tri.FALSE).map(Fact::value).toList();
        this.annotations = SpringAnnotations.of(facts);
        Set<String> names = new HashSet<>(AnnotationFacts.names(SpringFramework.AUTOWIRED, facts.scan()));
        // The @Inject family the version's AutowiredAnnotationBeanPostProcessor reads (or may), not every one present.
        names.addAll(dev.crain.bjteprobe.spring.beans.Enabled.processed(facts.scan(), Tri.TRUE, JakartaEe.INJECT));
        names.addAll(dev.crain.bjteprobe.spring.beans.Enabled.processed(facts.scan(), Tri.UNKNOWN, JakartaEe.INJECT));
        this.autowired = Set.copyOf(names);
        Set<String> provided = new HashSet<>(AnnotationFacts.names(SpringFramework.OBJECT_PROVIDER, facts.scan()));
        provided.addAll(AnnotationFacts.names(JakartaEe.PROVIDER, facts.scan()));
        this.providerTypes = Set.copyOf(provided);
        this.injections = facts.rows(BeanFacts.INJECTION).stream().filter(fact -> fact.truth() != Tri.FALSE).map(Fact::value).toList();
        Set<Location> made = new HashSet<>();
        beans.forEach(bean -> bean.factoryCode(index.hierarchy()).ifPresent(method -> made.add(location(method))));
        this.factories = Set.copyOf(made);
        this.autowiring = Autowiring.of(facts);
    }

    /** The scan's, built once ({@link FactAccess#memo}): what it reads doesn't depend on a statement's assumptions. */
    static BeanFields of(FactAccess facts) {
        return of(facts, LiveCode.OFF);
    }

    /**
     * The scan's, built once per {@code ignoreDeadCode}: with it on, a hand-made site counts only in code an entry
     * point reaches ({@link LiveCode}). The caller reads the setting ({@link LiveCode#of(FactAccess)}, which reads the
     * domains in scope too) and keys any memo of its own by it.
     */
    static BeanFields of(FactAccess facts, LiveCode live) {
        // The scan's own facts, not the caller's (a strategy's extraction may still be reading the injections): the
        // memoised model outlives it, as Flows' search does.
        FactAccess scan = Queries.context(facts.scan());
        return live.off() ? scan.memo(MEMO, () -> new BeanFields(scan, LiveCode.OFF)) : scan.memo(List.of(DEAD_CODE_MEMO, live), () -> new BeanFields(scan, live));
    }

    /**
     * How {@code field} of an object of {@code owner} is set, over the beans of {@code owner} (or a subclass) that
     * {@code exists} keeps. Empty where no such bean is kept, so the caller reads the field by its declared type alone.
     */
    synchronized Optional<Setting> setting(TypeName owner, FieldRef field, Predicate<Bean> exists) {
        String name = owner.simpleName() + "." + field.name();
        List<Object> key = List.of(owner, field.name());
        Read found = read.get(key);
        if (found == null) {
            found = read(owner, field, name);
            read.put(key, found);
        }
        if (found.outside().isPresent()) {
            return Optional.of(new Unknown(found.outside().get()));
        }
        Known all = null;
        for (Path path : found.paths()) {
            if (!exists.test(path.bean())) {
                continue;
            }
            switch (path.setting()) {
                case Unknown unknown -> {
                    return Optional.of(unknown);
                }
                case Known known -> all = all == null ? known : all.plus(known);
            }
        }
        // Each object of the class the application makes itself is a further path, whatever the statement assumes of
        // the beans: union, as the beans'.
        for (Made each : found.made()) {
            if (!each.gate().isEmpty() && each.gate().stream().noneMatch(exists)) {
                // Made only by code Spring runs for beans the statement's assumptions remove.
                continue;
            }
            switch (each.setting()) {
                case Unknown unknown -> {
                    return Optional.of(unknown);
                }
                case Known known -> all = all == null ? known : all.plus(known);
            }
        }
        if (all == null) {
            return Optional.empty();
        }
        if (!all.later().isEmpty()) {
            Setting resolved = resolve(all, name, key, exists);
            if (resolved instanceof Unknown unknown) {
                return Optional.of(unknown);
            }
            all = (Known) resolved;
        }
        if (all.nothing()) {
            Optional<String> ignored = ignored(owner, field);
            if (ignored.isPresent()) {
                // The other family's @Resource or @Inject: Spring injects nothing there.
                Autowiring.Point point = typeOnly(owner, field, field.type() instanceof JvmType.Reference reference ? reference.name() : TypeName.OBJECT);
                return Optional.of(new Known(Set.of(new Autowiring.Point(point.owner(), point.element(), point.method(), point.type(), point.name(),
                        false, point.label(), point.at(), point.resource(), ignored)), Set.of(), List.of()));
            }
            return Optional.of(new Unknown(name + " is set by nothing the analysis reads: no injection, and the constructor Spring calls "
                    + "doesn't assign it"));
        }
        return Optional.of(all);
    }

    /**
     * Why Spring leaves {@code field} alone though it is annotated to be injected, on the field or a method that writes
     * it: an {@code @Resource} or {@code @Inject} of the family the version doesn't process.
     */
    private Optional<String> ignored(TypeName owner, FieldRef field) {
        Optional<FieldRef> declared = declared(owner, field.name());
        if (declared.isEmpty()) {
            return Optional.empty();
        }
        Optional<String> onField = autowiring.unprocessed(new Annotated.OnField(declared.get().owner(), field.name()));
        if (onField.isPresent()) {
            return onField;
        }
        for (FieldAccess write : writes(declared.get()).found()) {
            Optional<String> onMethod = autowiring.unprocessed(new Annotated.OnMethod(write.method()));
            if (onMethod.isPresent()) {
                return Optional.of(onMethod.get().replaceFirst("^its ", CodeTypes.render(write.method()) + "'s "));
            }
        }
        return Optional.empty();
    }

    /**
     * Whether a field declared in {@code owner} is one Spring sets as a bean's: {@code owner} is a bean's class, or an
     * application class one extends (a field or {@code @Resource} setter of an abstract superclass). {@code targets(c)}
     * and {@code flow} read a call on such a field by Spring's choice.
     */
    boolean holds(TypeName owner) {
        if (beans.stream().anyMatch(bean -> bean.beanClass().equals(owner))) {
            return true;
        }
        return index.type(owner).filter(type -> type.origin() == dev.crain.bjteprobe.code.input.Origin.APPLICATION && !type.isInterface()).isPresent()
                && beans.stream().anyMatch(bean -> index.hierarchy().isSubtype(bean.beanClass(), owner) == Tri.TRUE);
    }

    /**
     * A call through the value of a bean's field, not on it: an element of the array, collection, map or
     * {@code Optional} it holds ({@code this.opt.[]}: {@code opt.get()}, {@code list.get(0)}, a for-each), or what its
     * provider gives (a call without arguments that returns its object: {@code getIfAvailable()},
     * {@code getIfUnique()}, {@code getObject()}, JSR-330's {@code get()}).
     * Where Spring's choice at every point that sets the field (read as {@code candidates(i)} reads it) is settled and
     * injects no bean (null, an empty {@code Optional}, a provider with none), and nothing else sets it, the call runs
     * nothing: that choice, with its reason ({@link Chosen#none}). Empty otherwise: the caller reads the call as it
     * reads any other.
     */
    Optional<Chosen> through(Val receiver, Predicate<Bean> exists, Function<Bean, Tri> enabled) {
        Optional<Val.Field> holder = switch (receiver) {
            case Val.Field element when element.field().equals(dev.crain.bjteprobe.dataflow.Containers.ELEMENTS)
                    && element.base() instanceof Val.Field field -> Optional.of(field);
            case Val.Call call when call.args().isEmpty() && call.method().descriptor().equals("()Ljava/lang/Object;")
                    && call.receiver().orElse(null) instanceof Val.Field field && provider(field) -> Optional.of(field);
            case Val.Opaque opaque when opaque.why().equals("array element") && opaque.sources().size() == 1
                    && opaque.sources().first() instanceof dev.crain.bjteprobe.dataflow.Source.Path path
                    && path.root() instanceof dev.crain.bjteprobe.dataflow.Source.This && path.fields().size() == 1 && !path.cut() ->
                    Optional.of(new Val.Field(new Val.This(), path.fields().getFirst()));
            case null, default -> Optional.empty();
        };
        if (holder.isEmpty() || !holds(holder.get().field().owner())) {
            return Optional.empty();
        }
        FieldRef field = holder.get().field();
        Optional<Setting> setting = setting(field.owner(), field, exists);
        if (!(setting.orElse(null) instanceof Known known) || !known.made().isEmpty() || known.injected().isEmpty()) {
            return Optional.empty();
        }
        List<String> how = new ArrayList<>();
        Optional<String> none = Optional.empty();
        for (Autowiring.Point point : known.injected().stream().sorted(Comparator.comparing(Autowiring.Point::label)).toList()) {
            Autowiring.Choice choice = autowiring.choose(point, enabled, true);
            if (!choice.beans().isEmpty() || choice.undecided().isPresent() || choice.none().isEmpty()) {
                return Optional.empty();
            }
            choice.how().stream().filter(line -> !how.contains(line)).forEach(how::add);
            none = none.or(choice::none);
        }
        return Optional.of(new Chosen(List.of(), Optional.empty(), false, how, none));
    }

    /** Whether a field's declared type is one Spring injects as a provider ({@code ObjectProvider}, JSR-330's {@code Provider}), as {@link Autowiring} reads it. */
    private boolean provider(Val.Field field) {
        return field.field().type() instanceof JvmType.Reference reference && providerTypes.contains(reference.name().binaryName());
    }

    private Read read(TypeName owner, FieldRef field, String name) {
        Optional<FieldRef> declared = declared(owner, field.name());
        if (declared.isEmpty()) {
            return new Read(List.of(), Optional.of("the class declaring " + name + " can't be read"));
        }
        List<Bean> mine = beans.stream().filter(bean -> bean.beanClass().equals(owner)
                || index.hierarchy().isSubtype(bean.beanClass(), owner) == Tri.TRUE && concrete(bean.beanClass())).toList();
        Set<Location> setters = new HashSet<>();
        for (Injection injection : injections()) {
            if (injection.kind() == Injection.Kind.METHOD_PARAMETER && mine.contains(injection.bean()) && !factories.contains(injection.source())) {
                setters.add(injection.source());
            }
        }
        Writes writes = writes(declared.get());
        for (FieldAccess write : writes.found()) {
            MethodRef method = write.method();
            if (!setters.contains(location(method)) && autowiring.unprocessed(new Annotated.OnMethod(method)).isPresent() && springOnly(method)) {
                // A method with the other family's @Resource or @Inject, which the application never calls: Spring
                // doesn't either, so it writes nothing.
                continue;
            }
            boolean construction = method.name().equals("<init>") && (method.owner().equals(owner)
                    || index.hierarchy().isSubtype(owner, method.owner()) == Tri.TRUE || index.hierarchy().isSubtype(method.owner(), owner) == Tri.TRUE);
            if (!construction && !setters.contains(location(method))) {
                return new Read(List.of(), Optional.of(name + " is written outside the constructor, in " + CodeTypes.render(method)
                        + ", so what it holds when the call runs isn't known"));
            }
            if (!construction) {
                // An injection method the application's code also calls may store anything there, after Spring.
                Rows<dev.crain.bjteprobe.code.calls.CallSite> calls = CodeUses.callersOf(method, facts);
                if (!calls.values().isEmpty() || calls.completeness() != Completeness.COMPLETE) {
                    return new Read(List.of(), Optional.of(name + " is written by the injection method " + CodeTypes.render(method)
                            + ", which the application's code calls too" + (calls.values().isEmpty() ? " (some of its code can't be read)"
                                    : ", in " + CodeTypes.render(calls.values().getFirst().method())) + ", so what it holds when the call runs isn't known"));
                }
            }
            if (construction && storesElsewhere(method, declared.get())) {
                // A constructor storing the field of another object (other.field = ..) sets it outside that object's construction.
                return new Read(List.of(), Optional.of(name + " is written on another object in " + CodeTypes.render(method)
                        + ", so what it holds when the call runs isn't known"));
            }
        }
        if (!writes.complete()) {
            return new Read(List.of(), Optional.of(name + " may be written in application code the scan can't read"));
        }
        List<Path> paths = new ArrayList<>();
        for (Bean bean : mine) {
            paths.add(new Path(bean, path(bean, declared.get(), name, setters)));
        }
        return new Read(paths, handMade(owner, declared.get(), name, mine), Optional.empty());
    }

    /**
     * The fields {@code all} is given from, each as it is set under the statement's assumptions, in the union. A field
     * already being read further up (a {@code Loop} whose {@code again()} makes {@code new Loop(this.port)}) adds
     * nothing: its value is the union of the rest, the least solution of {@code port = injected ∪ port}, since each
     * object is made from one that already exists.
     */
    private Setting resolve(Known all, String name, List<Object> key, Predicate<Bean> exists) {
        resolving.add(key);
        try {
            Known done = new Known(all.injected(), all.made(), all.how());
            for (Later later : all.later().stream().sorted(Comparator.comparing((Later each) -> each.owner().binaryName())
                    .thenComparing(each -> each.field().name())).toList()) {
                if (resolving.contains(List.of(later.owner(), later.field().name()))) {
                    continue;
                }
                String source = later.owner().simpleName() + "." + later.field().name();
                Optional<Setting> found = setting(later.owner(), later.field(), exists);
                if (found.isEmpty()) {
                    return new Unknown(name + " is given " + source + " by an object the application makes itself, and no bean of "
                            + later.owner().simpleName() + " is left to say how " + source + " is set");
                }
                if (found.get() instanceof Unknown unknown) {
                    return new Unknown(name + " is given " + source + " by an object the application makes itself, and " + unknown.why());
                }
                done = done.plus((Known) found.get());
            }
            return done;
        } finally {
            resolving.remove(key);
        }
    }

    /**
     * Every object of {@code owner}'s class (or a concrete subclass) the application's code makes with {@code new}, as
     * code-query's call sites index them ({@link CodeUses#callersOf} of each constructor, kind {@code NEW}), read
     * through the constructor the site calls, given the site's arguments ({@link #argument}). Which sites count: every
     * one by default, and under {@code ignoreDeadCode} only those in code an entry point reaches.
     * <ul>
     *   <li>Every {@code new} in the application's code, in any method: a bean's, a plain class's, a static one, a
     *       lambda's body. Not the tests', which aren't scanned.</li>
     *   <li>Not the new object a {@code @Bean} method of one of {@code owner}'s beans returns, where only Spring calls
     *       that method: that bean's path already reads it ({@code @Bean Dispatch dispatch() { return new
     *       Dispatch(..); }} counts once). Where the application calls it too (a lite configuration's
     *       {@code config.dispatch(new BikeCarrier())}), it is a site as any other, whose parameters aren't Spring's
     *       alone.</li>
     *   <li>A site in code Spring alone runs for some beans (their constructor or injection method with injection
     *       points, or their {@code @Bean} method, which the application doesn't call) counts only where one of those
     *       beans may exist under the statement's assumptions.</li>
     *   <li>The new object a {@code @Bean} method returns for a bean declared as another type
     *       ({@code @Bean Api api() { return new Dispatch(..); }}) is unknown: Spring injects into it as a bean of that
     *       type, which isn't read.</li>
     *   <li>A constructor reference ({@code Dispatch::new}) is unknown: what it is given isn't read.</li>
     *   <li>Code the scan can't read may make one, so then the field is unknown.</li>
     * </ul>
     * Every {@code new} in any application method counts (the default is the safest reading), unless the statement runs
     * under {@code ignoreDeadCode}, where only sites in code an entry point reaches ({@link LiveCode}) count:
     * {@code RelayMaker#relayFor}, which nothing calls, then makes nothing. The same filter applies to the creation
     * calls ({@link #creations}): one in code no entry point reaches makes nothing.
     */
    private List<Made> handMade(TypeName owner, FieldRef field, String name, List<Bean> mine) {
        Set<TypeName> classes = new java.util.TreeSet<>(Comparator.comparing(TypeName::binaryName));
        if (concrete(owner)) {
            classes.add(owner);
        }
        index.hierarchy().applicationSubtypes(owner).stream().filter(this::concrete).forEach(classes::add);
        List<Made> made = new ArrayList<>();
        // An object made where the NEW index doesn't look, by reflection or the bean factory.
        for (Creation creation : creations()) {
            if (live != null && !live.reaches(creation.in())) {
                // Under ignoreDeadCode: code no entry point reaches makes nothing, by reflection or the bean factory as
                // by new.
                continue;
            }
            Optional<TypeName> which = creation.type();
            // getBean and getObject resolve any bean assignable to the class they're given.
            if (which.isEmpty() || classes.contains(which.get())
                    || creation.assignable() && classes.stream().anyMatch(type -> index.hierarchy().isSubtype(type, which.get()) == Tri.TRUE)) {
                made.add(new Made(new Unknown(CodeTypes.render(creation.in()) + " makes " + which.map(type -> "a " + type.simpleName())
                        .orElse("an object of a class the analysis doesn't follow (it may be a " + owner.simpleName() + ")") + " with "
                        + creation.call() + ", " + creation.why() + ", so how it sets " + name + " isn't known"), gate(creation.in())));
            }
        }
        for (TypeName type : classes) {
            for (MethodInfo constructor : index.type(type).map(TypeInfo::methods).orElse(List.of())) {
                if (!constructor.isConstructor()) {
                    continue;
                }
                Rows<CallSite> sites = CodeUses.callersOf(constructor.ref(), facts);
                if (sites.completeness() != Completeness.COMPLETE) {
                    return List.of(new Made(new Unknown("the application may make a " + type.simpleName() + " itself in code the scan "
                            + "can't read, so how that object sets " + name + " isn't known"), List.of()));
                }
                for (CallSite site : sites.values()) {
                    if (live != null && !live.reaches(site.method())) {
                        // Under ignoreDeadCode: code no entry point reaches makes nothing.
                        continue;
                    }
                    if (site.kind() == CallSite.CallKind.REFERENCE) {
                        made.add(new Made(new Unknown(CodeTypes.render(site.method()) + " makes a " + type.simpleName() + " itself, with the "
                                + "constructor reference " + type.simpleName() + "::new, whose arguments aren't read, so how it sets " + name
                                + " isn't known"), gate(site.method())));
                    } else if (site.kind() == CallSite.CallKind.NEW) {
                        Optional<Setting> each = site(site, constructor.ref(), field, name, mine);
                        each.ifPresent(setting -> made.add(new Made(setting, gate(site.method()))));
                    }
                }
            }
        }
        return made;
    }

    /**
     * A call in the application's code that makes an object of a class the code names, where code-query's {@code NEW}
     * index doesn't see it: {@code type} is the class, empty where the class isn't followed to a literal.
     */
    private record Creation(MethodRef in, String call, Optional<TypeName> type, String why, boolean assignable) {
    }

    /**
     * Every creation call in the application's code, read once per scan: {@code Class.newInstance()},
     * {@code Constructor.newInstance(..)} (a constructor from {@code getDeclaredConstructor}/{@code getConstructor}),
     * {@code BeanUtils.instantiateClass(..)}, {@code AutowireCapableBeanFactory.createBean}/{@code autowire},
     * {@code BeanFactory.getBean(Class, Object...)} and {@code ObjectProvider.getObject(Object...)} (any bean of a
     * class assignable to the one given), and {@code getBean(String, Object...)} (the bean of that name), each with the
     * class it makes where a class literal (or a name) says (through the method's dataflow; an
     * {@code ObjectProvider<O>}'s from its declared type or {@code getBeanProvider(O.class)}). {@code getBean(Class)}
     * and {@code getObject()} without arguments give the bean, which its path already reads. A call whose class isn't
     * followed to a literal may make any class, so it makes every bean field it could be unknown (the sound reading, as
     * for code the scan can't read); a {@code clone()} copies an existing object's fields, so it adds no value;
     * deserialization and bean definitions with explicit constructor arguments aren't read (a limit).
     */
    private List<Creation> creations() {
        if (creations == null) {
            creations = readCreations();
        }
        return creations;
    }

    private List<Creation> readCreations() {
        Map<String, Set<String>> owners = new HashMap<>();
        for (Map.Entry<Symbol.MethodSym, Symbol.TypeSym> entry : Map.of(SpringFramework.CLASS_NEW_INSTANCE, SpringFramework.JAVA_CLASS,
                SpringFramework.CONSTRUCTOR_NEW_INSTANCE, SpringFramework.JAVA_CONSTRUCTOR, SpringFramework.INSTANTIATE_CLASS, SpringFramework.BEAN_UTILS,
                SpringFramework.CREATE_BEAN, SpringFramework.AUTOWIRE_CAPABLE_BEAN_FACTORY, SpringFramework.GET_BEAN, SpringFramework.BEAN_FACTORY,
                SpringFramework.GET_OBJECT, SpringFramework.OBJECT_PROVIDER).entrySet()) {
            Set<String> types = AnnotationFacts.names(entry.getValue(), facts.scan());
            for (String method : AnnotationFacts.names(entry.getKey(), facts.scan())) {
                owners.computeIfAbsent(method, key -> new HashSet<>()).addAll(types);
            }
        }
        List<Creation> found = new ArrayList<>();
        for (CallSite site : CodeUses.applicationCalls(facts).values()) {
            MethodRef target = site.target();
            Set<String> types = owners.get(target.name());
            if (types == null || types.stream().noneMatch(type -> target.owner().binaryName().equals(type)
                    || index.hierarchy().isSubtype(target.owner(), TypeName.of(type)) == Tri.TRUE)) {
                continue;
            }
            String descriptor = target.descriptor();
            boolean withArgs = descriptor.contains("[Ljava/lang/Object;");
            String call = target.owner().simpleName() + "." + target.name();
            int offset = site.location() instanceof Location.InCode code ? code.offset() : -1;
            Optional<dev.crain.bjteprobe.dataflow.Invocation> invocation = summaries.analyze(site.method()).stream()
                    .flatMap(flow -> flow.calls().stream()).map(dev.crain.bjteprobe.dataflow.CallFact::invocation)
                    .filter(each -> each.site().method().equals(site.method()) && each.site().bci() == offset).findFirst();
            List<Val> args = invocation.map(dev.crain.bjteprobe.dataflow.Invocation::args).orElse(List.of());
            Optional<Val> receiver = invocation.flatMap(dev.crain.bjteprobe.dataflow.Invocation::receiver);
            switch (target.name()) {
                case "newInstance" -> {
                    // Class.newInstance() on a class; Constructor.newInstance(..) on a constructor the class gave.
                    Val of = receiver.orElse(null);
                    if (descriptor.startsWith("([Ljava/lang/Object;)")) {
                        of = of instanceof Val.Call constructor && constructor.method().name().contains("Constructor") ? constructor.receiver().orElse(null) : null;
                    }
                    add(found, site.method(), call, classes(of), "whose constructor arguments aren't read", false);
                }
                case "instantiateClass" -> {
                    Val of = args.isEmpty() ? null : args.getFirst();
                    if (descriptor.startsWith("(Ljava/lang/reflect/Constructor;")) {
                        of = of instanceof Val.Call constructor && constructor.method().name().contains("Constructor") ? constructor.receiver().orElse(null) : null;
                    }
                    add(found, site.method(), call, classes(of), "whose constructor arguments aren't read", false);
                }
                case "createBean", "autowire" -> {
                    if (descriptor.startsWith("(Ljava/lang/Class;")) {
                        add(found, site.method(), call, classes(args.isEmpty() ? null : args.getFirst()), "which Spring injects as it makes it, which "
                                + "isn't read for an object that isn't a bean", false);
                    }
                }
                case "getBean" -> {
                    if (withArgs && descriptor.startsWith("(Ljava/lang/Class;")) {
                        add(found, site.method(), call, classes(args.isEmpty() ? null : args.getFirst()), "given explicit constructor arguments, "
                                + "which aren't read", true);
                    } else if (withArgs && descriptor.startsWith("(Ljava/lang/String;")) {
                        // getBean(name, args) makes the bean of that name with explicit arguments.
                        add(found, site.method(), call, named(args.isEmpty() ? null : args.getFirst()), "given explicit constructor arguments, "
                                + "which aren't read", true);
                    }
                }
                case "getObject" -> {
                    if (withArgs) {
                        add(found, site.method(), call, provided(receiver.orElse(null), site.method()), "given explicit constructor arguments, "
                                + "which aren't read", true);
                    }
                }
                default -> {
                }
            }
        }
        return List.copyOf(found);
    }

    private static void add(List<Creation> found, MethodRef in, String call, Optional<Set<TypeName>> classes, String why, boolean assignable) {
        if (classes.isEmpty()) {
            found.add(new Creation(in, call, Optional.empty(), why, assignable));
        } else {
            classes.get().forEach(type -> found.add(new Creation(in, call, Optional.of(type), why, assignable)));
        }
    }

    /**
     * The classes of the beans a name names (a text constant, or a choice of them), each a bean's declared class; empty
     * where the name isn't a constant. A name no application bean has makes nothing the rule reads.
     */
    private Optional<Set<TypeName>> named(Val value) {
        List<Val> options = value instanceof Val.OneOf choice ? List.copyOf(choice.options()) : value == null ? List.of() : List.of(value);
        Set<TypeName> found = new LinkedHashSet<>();
        for (Val option : options) {
            if (!(option instanceof Val.Const constant && constant.value() instanceof String name)) {
                return Optional.empty();
            }
            Autowiring autowire = autowiring;
            beans.stream().filter(bean -> autowire.names(bean).contains(name)).forEach(bean -> found.add(bean.beanClass()));
        }
        return options.isEmpty() ? Optional.empty() : Optional.of(found);
    }

    /** The classes a value names as literals ({@code O.class}, or a choice of them); empty where it isn't one. */
    private static Optional<Set<TypeName>> classes(Val value) {
        Set<TypeName> found = new LinkedHashSet<>();
        List<Val> options = value instanceof Val.OneOf choice ? List.copyOf(choice.options()) : value == null ? List.of() : List.of(value);
        for (Val option : options) {
            if (option instanceof Val.ClassLit literal && literal.type() instanceof JvmType.Reference reference) {
                found.add(reference.name());
            } else {
                return Optional.empty();
            }
        }
        return found.isEmpty() ? Optional.empty() : Optional.of(found);
    }

    /** The class an {@code ObjectProvider} gives: its field's or parameter's {@code ObjectProvider<O>}, or {@code getBeanProvider(O.class)}'s. */
    private Optional<Set<TypeName>> provided(Val provider, MethodRef in) {
        Optional<GenericType> type = switch (provider) {
            case Val.Field read -> index.type(read.field().owner()).flatMap(info -> info.field(read.field().name())).flatMap(FieldInfo::genericType);
            case Val.Param param -> index.type(in.owner()).flatMap(info -> info.method(in.key()))
                    .filter(method -> param.index() < method.params().size()).flatMap(method -> method.params().get(param.index()).genericType());
            case Val.Call call when call.method().name().equals("getBeanProvider") && !call.args().isEmpty() -> {
                Optional<Set<TypeName>> named = classes(call.args().getFirst());
                yield named.filter(set -> set.size() == 1).map(set -> new GenericType.Declared(TypeName.OBJECT, List.of(GenericType.raw(set.iterator().next()))));
            }
            case null, default -> Optional.empty();
        };
        if (type.orElse(null) instanceof GenericType.Declared declared && declared.arguments().size() == 1
                && declared.arguments().getFirst() instanceof GenericType.Declared argument) {
            return Optional.of(Set.of(argument.name()));
        }
        return Optional.empty();
    }

    /** One {@code new} of the owner's class: what the constructor it calls stores, given the site's arguments. */
    private Optional<Setting> site(CallSite site, MethodRef constructor, FieldRef field, String name, List<Bean> mine) {
        MethodRef where = site.method();
        String type = constructor.owner().simpleName();
        int offset = site.location() instanceof Location.InCode code ? code.offset() : -1;
        Optional<Val.Obj> object = summaries.analyze(where).stream().flatMap(flow -> flow.values().values().stream())
                .filter(value -> value instanceof Val.Obj made && made.site().method().equals(where) && made.site().bci() == offset
                        && made.type().equals(constructor.owner()))
                .map(Val.Obj.class::cast).findFirst();
        if (object.isEmpty()) {
            return Optional.of(new Unknown(CodeTypes.render(where) + " makes a " + type + " itself, with new, and what it gives the "
                    + "constructor isn't read, so how it sets " + name + " isn't known"));
        }
        Optional<Bean> bean = beanOf(object.get());
        boolean springOnly = bean.isPresent() && springOnly(where);
        if (springOnly && mine.contains(bean.get())) {
            // That bean's own object: its path reads it. Where the application calls the @Bean method too, each call
            // makes one more, read below as any other site (its parameters then aren't Spring's alone: unknown).
            return Optional.empty();
        }
        if (springOnly) {
            return Optional.of(new Unknown("bean " + bean.get().name() + "'s @Bean method " + CodeTypes.render(where) + " returns a new " + type
                    + " as a " + bean.get().beanClass().simpleName() + ", into which Spring may inject what isn't read, so how it sets " + name
                    + " isn't known"));
        }
        String made = ", which makes a " + type + " itself, with new";
        List<Val> args = object.get().args();
        return Optional.of(fromConstructor(constructor, field, name, value -> classify(value, name, constructor, param -> param.index() < args.size()
                ? argument(args.get(param.index()), name, where, made)
                : new Unknown(name + " is assigned a parameter " + CodeTypes.render(where) + " doesn't pass" + made))));
    }

    /** Whether only Spring calls {@code method}: the application's code (all of it read) never does. */
    private boolean springOnly(MethodRef method) {
        Rows<CallSite> calls = CodeUses.callersOf(method, facts);
        return calls.values().isEmpty() && calls.completeness() == Completeness.COMPLETE;
    }

    /**
     * The beans whose Spring-only code {@code where} is (a constructor or injection method with their injection points,
     * or their {@code @Bean} method), which then runs only if one of them exists; empty for any other code.
     */
    private List<Bean> gate(MethodRef where) {
        Location at = location(where);
        Set<Bean> gate = new LinkedHashSet<>();
        injections().stream().filter(injection -> injection.kind() != Injection.Kind.FIELD && injection.source().equals(at))
                .forEach(injection -> gate.add(injection.bean()));
        beans.stream().filter(bean -> bean.factoryCode(index.hierarchy()).filter(where::equals).isPresent()).forEach(gate::add);
        return gate.isEmpty() || !springOnly(where) ? List.of() : List.copyOf(gate);
    }

    /** The bean whose {@code @Bean} method returns {@code object}, if one does. */
    private Optional<Bean> beanOf(Val.Obj object) {
        for (Bean bean : beans) {
            if (bean.factoryCode(index.hierarchy()).filter(object.site().method()::equals).isEmpty()) {
                continue;
            }
            Optional<Val> returned = summaries.summary(object.site().method()).flatMap(Summary::returned);
            if (returned.isPresent() && returns(returned.get(), object.site())) {
                return Optional.of(bean);
            }
        }
        return Optional.empty();
    }

    /**
     * What a site that makes the owner's class gives its constructor: a new object it makes, exactly that class; a
     * parameter Spring injects into the method (a bean's constructor, injection method or {@code @Bean} method, which
     * the application's code doesn't call too), that bean's candidates; a field of the bean whose code it is (not in a
     * constructor), that field as it is set; anything else unknown, with the reason.
     */
    private Setting argument(Val value, String name, MethodRef where, String made) {
        return switch (value) {
            case Val.Field read when read.base() instanceof Val.This && !where.name().equals("<init>") && beanClass(where.owner()) ->
                    new Known(Set.of(), Set.of(), List.of(name + " is given " + where.owner().simpleName() + "." + read.field().name() + " in "
                            + CodeTypes.render(where) + made), Set.of(new Later(where.owner(), read.field())));
            case Val.OneOf choice -> {
                Known all = Known.NOTHING;
                for (Val option : choice.options()) {
                    Setting each = argument(option, name, where, made);
                    if (each instanceof Unknown) {
                        yield each;
                    }
                    all = all.plus((Known) each);
                }
                yield all;
            }
            default -> switch (classify(value, name, where, param -> injectedInto(where, param, name, made))) {
                case Unknown unknown -> unknown.why().contains(made) ? unknown : new Unknown(unknown.why() + made);
                case Known known -> new Known(known.injected(), known.made(), known.how().stream()
                        .map(line -> line.contains(made) ? line : line + made).toList(), known.later());
            };
        };
    }

    /**
     * A parameter of the method that makes the owner's class: injected only where Spring alone calls that method (it has
     * injection points, and the application's code doesn't call it), and then Spring's choice there, its qualifier read
     * ({@link Autowiring}), as on the owner's own points.
     */
    private Setting injectedInto(MethodRef where, Val.Param param, String name, String made) {
        Location at = location(where);
        List<Injection> points = injections().stream().filter(injection -> injection.kind() != Injection.Kind.FIELD && injection.source().equals(at))
                .toList();
        if (points.isEmpty()) {
            return new Unknown(name + " is assigned parameter " + param.index() + " of " + CodeTypes.render(where) + made
                    + ", and what its callers pass isn't followed");
        }
        Rows<CallSite> calls = CodeUses.callersOf(where, facts);
        if (!calls.values().isEmpty() || calls.completeness() != Completeness.COMPLETE) {
            return new Unknown(name + " is assigned parameter " + param.index() + " of " + CodeTypes.render(where) + made
                    + ", which Spring injects but the application's code calls too" + (calls.values().isEmpty() ? " (some of its code can't be read)"
                            : ", in " + CodeTypes.render(calls.values().getFirst().method())) + ", so what it is given isn't known");
        }
        Optional<Injection> point = points.stream().filter(injection -> injection.index() == param.index()).findFirst();
        if (point.flatMap(Injection::value).isPresent()) {
            return new Unknown(name + " is assigned parameter " + param.index() + " of " + CodeTypes.render(where) + made + ", injected with @Value(\""
                    + point.get().value().get() + "\"), which the call resolution doesn't evaluate");
        }
        // A qualifier on the parameter is read as Spring reads it (Autowiring), as on the owner's own points.
        return injected(point.map(Injection::bean).orElse(points.getFirst().bean()), where, param, name);
    }

    /** Whether some bean's class is {@code type} or a subclass of it: then a {@code this} in its code is one of them. */
    private boolean beanClass(TypeName type) {
        return beans.stream().anyMatch(bean -> bean.beanClass().equals(type) || index.hierarchy().isSubtype(bean.beanClass(), type) == Tri.TRUE);
    }

    /** One bean's value of the field: injected after construction, else what the constructor Spring calls stores. */
    private Setting path(Bean bean, FieldRef field, String name, Set<Location> setters) {
        for (Injection injection : injections()) {
            if (injection.bean().equals(bean) && injection.kind() == Injection.Kind.FIELD && injection.member().equals(field.name())
                    && injection.source().equals(Location.member(field.owner().binaryName(), field.name()))) {
                if (injection.value().isPresent()) {
                    return new Unknown(name + " is injected with @Value(\"" + injection.value().get() + "\"), which the call resolution doesn't evaluate");
                }
                if (field.type() instanceof JvmType.Primitive) {
                    // An array is an object too (a call through its element).
                    return new Unknown(name + " is injected as a " + field.type() + ", not an object");
                }
                Known injected = new Known(Set.of(autowiring.field(Optional.of(bean), field.owner(), field.name(), injection.type(), injection.required())),
                        Set.of(), List.of(name + " is injected into the field"));
                if (injection.required()) {
                    return injected;
                }
                // Optional: with no bean to inject, the field keeps what construction stored.
                Setting constructed = construction(bean, field, name);
                return constructed instanceof Known known ? injected.plus(known) : constructed;
            }
        }
        // An injection method (a setter) that stores the field runs after the constructor, and replaces its value.
        for (MethodRef method : methods(bean.beanClass())) {
            if (!setters.contains(location(method))) {
                continue;
            }
            List<Val> stored = stored(method, field);
            if (!stored.isEmpty()) {
                Setting set = one(stored, name, method, value -> classify(value, name, method, param -> injected(bean, method, param, name)));
                Location at = location(method);
                boolean optional = injections().stream().anyMatch(injection -> injection.bean().equals(bean) && injection.kind() == Injection.Kind.METHOD_PARAMETER
                        && injection.source().equals(at)) && annotations.findAny(new Annotated.OnMethod(method), autowired, MergedAnnotations.Search.DIRECT)
                        .flatMap(merged -> merged.bool("required")).orElse(true) == Boolean.FALSE;
                if (optional && set instanceof Known known && autowiring.maySkip(method)) {
                    // An optional setter Spring may not call: the field keeps what construction stored, as an optional
                    // field does.
                    Setting constructed = construction(bean, field, name);
                    return constructed instanceof Known made ? known.plus(made) : constructed;
                }
                return set;
            }
        }
        return construction(bean, field, name);
    }

    private Setting construction(Bean bean, FieldRef field, String name) {
        return bean.kind() == Bean.Kind.BEAN_METHOD && bean.factoryMethod().isPresent() ? fromBeanMethod(bean, field, name)
                : fromConstructors(bean, field, name);
    }

    /** A class bean: the constructor Spring calls, as it picks one. */
    private Setting fromConstructors(Bean bean, FieldRef field, String name) {
        Optional<TypeInfo> type = index.type(bean.beanClass());
        if (type.isEmpty()) {
            return new Unknown(bean.beanClass().simpleName() + " can't be read, so how it sets " + name + " isn't known");
        }
        List<MethodInfo> constructors = type.get().methods().stream().filter(MethodInfo::isConstructor).filter(method -> !method.isSynthetic()).toList();
        List<MethodInfo> annotated = constructors.stream().filter(method -> annotations.findAny(new Annotated.OnMethod(method.ref()), autowired,
                MergedAnnotations.Search.DIRECT).isPresent()).toList();
        List<MethodInfo> called;
        String undecided = null;
        List<MethodInfo> plainOnes = constructors.stream().filter(method -> method.params().isEmpty()).toList();
        boolean optional = annotated.size() == 1 && annotations.findAny(new Annotated.OnMethod(annotated.getFirst().ref()), autowired,
                MergedAnnotations.Search.DIRECT).flatMap(merged -> merged.bool("required")).orElse(true) == Boolean.FALSE;
        if (type.get().language() == TypeInfo.Language.KOTLIN && constructors.size() > 1) {
            // Spring takes a Kotlin class's primary constructor, with the default one, the greediest it can satisfy: not read.
            called = constructors;
            undecided = bean.beanClass().simpleName() + " is a Kotlin class with several constructors, among which Spring's choice (its "
                    + "primary constructor, or the default one) isn't read";
        } else if (optional && !plainOnes.isEmpty() && !plainOnes.contains(annotated.getFirst())) {
            called = List.of(annotated.getFirst(), plainOnes.getFirst());
            undecided = "Spring calls the @Autowired(required = false) constructor of " + bean.beanClass().simpleName()
                    + " where it can satisfy it, else the one without parameters, which isn't read";
        } else if (annotated.size() == 1) {
            called = annotated;
        } else if (annotated.size() > 1) {
            called = annotated;
            undecided = "Spring calls the @Autowired constructor of " + bean.beanClass().simpleName() + " whose parameters it can satisfy best, "
                    + "which isn't read";
        } else if (constructors.size() == 1) {
            called = constructors;
        } else {
            List<MethodInfo> plain = constructors.stream().filter(method -> method.params().isEmpty()).toList();
            called = plain.isEmpty() ? constructors : plain;
            if (plain.isEmpty()) {
                undecided = bean.beanClass().simpleName() + " has several constructors, none @Autowired and none without parameters, which "
                        + "Spring can't choose among";
            }
        }
        if (called.isEmpty()) {
            return new Unknown(bean.beanClass().simpleName() + " has no constructor the scan reads");
        }
        Setting first = null;
        for (MethodInfo constructor : called) {
            MethodRef ref = constructor.ref();
            Setting each = fromConstructor(ref, field, name, value -> classify(value, name, ref, param -> injected(bean, ref, param, name)));
            if (each instanceof Unknown) {
                return each;
            }
            if (first == null) {
                first = each;
            } else if (!((Known) first).sameAs((Known) each)) {
                return new Unknown(undecided + ", and its constructors set " + name + " differently");
            }
        }
        return first;
    }

    /** A {@code @Bean} method's bean: the constructor of the new object it returns, given the method's arguments. */
    private Setting fromBeanMethod(Bean bean, FieldRef field, String name) {
        MethodRef factory = bean.factoryCode(index.hierarchy()).orElseThrow();
        Optional<Val> returned = summaries.summary(factory).flatMap(Summary::returned);
        List<Val.Obj> objects = new ArrayList<>();
        if (returned.isEmpty() || !objects(returned.get(), objects)) {
            return new Unknown("bean " + bean.name() + "'s @Bean method " + CodeTypes.render(factory) + " returns "
                    + returned.map(Val::render).orElse("nothing the analysis reads") + ", not a new object, so how it sets " + name + " isn't known");
        }
        Optional<MethodRef> beanCall = beanMethodCall(bean, factory);
        if (beanCall.isPresent()) {
            return new Unknown("bean " + bean.name() + "'s @Bean method " + CodeTypes.render(factory) + " calls the @Bean method "
                    + CodeTypes.render(beanCall.get()) + ", which a @Configuration class's proxy answers with that bean, so how it sets " + name
                    + " isn't known");
        }
        Known all = null;
        for (Val.Obj object : objects) {
            MethodRef constructor = new MethodRef(object.type(), object.constructor());
            Setting each = fromConstructor(constructor, field, name, value -> classify(value, name, constructor, param -> {
                if (param.index() >= object.args().size()) {
                    return new Unknown(name + " is assigned a parameter " + CodeTypes.render(factory) + " doesn't pass");
                }
                return classify(object.args().get(param.index()), name, factory, factoryParam -> injected(bean, factory, factoryParam, name));
            }));
            if (each instanceof Unknown) {
                return each;
            }
            all = all == null ? (Known) each : all.plus((Known) each);
        }
        return all;
    }

    /**
     * A {@code @Bean} method of a full {@code @Configuration} class that calls another {@code @Bean} method: the call
     * goes through the configuration's proxy, which returns the bean (perhaps a proxy of it), not the new object the
     * method's code makes, so the dataflow's value for it doesn't say what the argument is. In a lite configuration the
     * call runs the method's code.
     */
    private Optional<MethodRef> beanMethodCall(Bean bean, MethodRef factory) {
        boolean full = beans.stream().noneMatch(owner -> owner.beanClass().equals(bean.declaredBy()) && owner.mode() != Bean.ConfigMode.FULL);
        if (!full) {
            return Optional.empty();
        }
        Set<MethodRef> factories = new HashSet<>();
        beans.forEach(other -> other.factoryCode(index.hierarchy()).ifPresent(factories::add));
        return summaries.analyze(factory).stream().flatMap(flow -> flow.calls().stream()).map(call -> call.invocation().method())
                .filter(method -> factories.stream().anyMatch(known -> known.key().equals(method.key()) && (known.owner().equals(method.owner())
                        || index.hierarchy().isSubtype(method.owner(), known.owner()) == Tri.TRUE)))
                .findFirst();
    }

    /** What one constructor stores in the field, each value read by {@code classify}. */
    private Setting fromConstructor(MethodRef constructor, FieldRef field, String name, Function<Val, Setting> classify) {
        if (index.body(constructor).filter(body -> !body.blocks().isEmpty()).isEmpty()) {
            return new Unknown(CodeTypes.render(constructor) + " has no code the analysis reads, so how it sets " + name + " isn't known");
        }
        List<Val> stored = stored(constructor, field);
        if (stored.isEmpty()) {
            return Known.NOTHING;
        }
        return one(stored, name, constructor, classify);
    }

    /** One stored value, read; several different ones are unknown, as which one stays isn't read. */
    private Setting one(List<Val> stored, String name, MethodRef method, Function<Val, Setting> classify) {
        if (stored.size() > 1) {
            return new Unknown(CodeTypes.render(method) + " assigns " + name + " more than once (" + stored.stream().map(Val::render)
                    .collect(Collectors.joining(", ")) + "), and which value stays isn't read");
        }
        return classify.apply(stored.getFirst());
    }

    /** The distinct values {@code method}'s dataflow stores in {@code this.field}, through the calls it makes too. */
    private List<Val> stored(MethodRef method, FieldRef field) {
        Optional<Flow> flow = summaries.analyze(method);
        Set<Val> values = new LinkedHashSet<>();
        flow.ifPresent(found -> {
            for (FieldWrite write : found.writes()) {
                if (write.base().orElse(null) instanceof Val.This && write.field().name().equals(field.name())) {
                    values.add(write.value());
                }
            }
        });
        return List.copyOf(values);
    }

    /** The writes of a field in the application's code, and whether the code they may be in was all read. */
    private record Writes(List<FieldAccess> found, boolean complete) {
    }

    /**
     * Every {@code putfield} of {@code field}. A private field can only be written by its own class and the classes
     * nested with it (nestmates, from Java 11; older class files go through an accessor in the class itself), so only
     * those are read; any other field needs the application's whole index ({@code f.writes}), which {@code flow}
     * wouldn't otherwise build.
     */
    private Writes writes(FieldRef field) {
        Optional<FieldInfo> info = index.type(field.owner()).flatMap(type -> type.field(field.name()));
        if (info.isEmpty() || !info.get().is(java.lang.reflect.AccessFlag.PRIVATE)) {
            Rows<FieldAccess> rows = CodeUses.writes(field, facts);
            return new Writes(rows.values(), rows.completeness() == Completeness.COMPLETE);
        }
        String top = field.owner().binaryName();
        int nested = top.indexOf('$', top.lastIndexOf('.') + 1);
        String outer = nested > 0 ? top.substring(0, nested) : top;
        List<FieldAccess> found = new ArrayList<>();
        boolean complete = true;
        for (TypeName name : index.applicationNames()) {
            String binary = name.binaryName();
            if (!binary.equals(outer) && !binary.startsWith(outer + "$")) {
                continue;
            }
            Optional<TypeInfo> type = index.type(name);
            if (type.isEmpty()) {
                complete = false;
                continue;
            }
            for (MethodInfo method : type.get().methods()) {
                Uses uses = CodeUses.of(method.ref(), facts);
                complete &= uses.problem().isEmpty();
                for (FieldAccess access : uses.accesses()) {
                    if (access.kind() == FieldAccess.AccessKind.WRITE && access.field().name().equals(field.name())
                            && access.field().owner().equals(field.owner())) {
                        found.add(access);
                    }
                }
            }
        }
        return new Writes(found, complete);
    }

    /** Whether {@code constructor}'s code stores {@code field} on an object other than the one it builds. */
    private boolean storesElsewhere(MethodRef constructor, FieldRef field) {
        return summaries.analyze(constructor).map(flow -> flow.writes().stream().anyMatch(write -> write.field().name().equals(field.name())
                && (write.field().owner().equals(field.owner()) || index.hierarchy().isSubtype(write.field().owner(), field.owner()) == Tri.TRUE)
                && !(write.base().orElse(null) instanceof Val.This))).orElse(true);
    }

    /** A stored value: a new object, null, a parameter ({@code params} says what it is), or unknown. */
    private Setting classify(Val value, String name, MethodRef where, Function<Val.Param, Setting> params) {
        return switch (value) {
            case Val.Obj object when madeHere(object, where) -> new Known(Set.of(), Set.of(object.type()), List.of(name + " is assigned a new "
                    + object.type().simpleName() + " in " + CodeTypes.render(where)));
            case Val.Obj object -> new Unknown(name + " is assigned a " + object.type().simpleName() + " that " + CodeTypes.render(object.site().method())
                    + " makes, which " + CodeTypes.render(where) + " calls: what that call returns isn't known for sure");
            case Val.Const constant when constant.value() == null -> Known.NOTHING;
            case Val.Param param -> params.apply(param);
            case Val.OneOf choice -> {
                Known all = Known.NOTHING;
                for (Val option : choice.options()) {
                    Setting each = classify(option, name, where, params);
                    if (each instanceof Unknown) {
                        yield each;
                    }
                    all = all.plus((Known) each);
                }
                yield all;
            }
            default -> new Unknown(name + " is assigned " + value.render() + " in " + CodeTypes.render(where)
                    + ", which the analysis doesn't follow to a class");
        };
    }

    /**
     * Whether a new object was made by the code read itself: {@code where}, or a constructor of its class's hierarchy
     * ({@code this(..)}, {@code super(..)}, field initialisers). One made by another method a call ran (a factory's
     * summary) is that call's result, which another implementation, or a proxy, may give instead.
     */
    private boolean madeHere(Val.Obj object, MethodRef where) {
        MethodRef site = object.site().method();
        return site.equals(where) || site.name().equals("<init>") && where.name().equals("<init>") && (site.owner().equals(where.owner())
                || index.hierarchy().isSubtype(where.owner(), site.owner()) == Tri.TRUE);
    }

    /**
     * A parameter Spring injects into {@code method} (a constructor it calls, an injection method or a {@code @Bean}
     * method) of {@code owner}: its injection point, where Spring's choice is read.
     */
    private Setting injected(Bean owner, MethodRef method, Val.Param param, String name) {
        List<JvmType> types = JvmType.parameters(method.descriptor());
        if (param.index() >= types.size() || !(types.get(param.index()) instanceof JvmType.Reference)) {
            return new Unknown(name + " is assigned parameter " + param.index() + " of " + CodeTypes.render(method) + ", not an object");
        }
        Location at = location(method);
        boolean required = injections().stream().filter(injection -> injection.kind() != Injection.Kind.FIELD && injection.source().equals(at)
                && injection.index() == param.index() && injection.bean().equals(owner)).findFirst().map(Injection::required).orElse(true);
        return new Known(Set.of(autowiring.parameter(Optional.of(owner), method, param.index(), required)), Set.of(),
                List.of(name + " is injected through parameter " + param.index() + " of " + CodeTypes.render(method)));
    }

    /**
     * Spring's choice at each point a setting is injected from, under {@code enabled}: the union of the beans; the
     * first point's reason where one isn't settled; a branch where one is ({@link Autowiring.Choice}). {@code none}:
     * where Spring injects nothing at every point, settled, why ({@link Autowiring.Choice#none}).
     */
    record Chosen(List<Bean> beans, Optional<String> undecided, boolean branch, List<String> how, Optional<String> none) {
    }

    Chosen chosen(Set<Autowiring.Point> points, Function<Bean, Tri> enabled) {
        Set<Bean> all = new LinkedHashSet<>();
        Optional<String> undecided = Optional.empty();
        boolean branch = false;
        List<String> how = new ArrayList<>();
        Optional<String> none = Optional.empty();
        boolean empty = true;
        for (Autowiring.Point point : points.stream().sorted(Comparator.comparing(Autowiring.Point::label)
                .thenComparing(point -> point.owner().map(Bean::name).orElse(""))).toList()) {
            Autowiring.Choice choice = autowiring.choose(point, enabled, false);
            all.addAll(choice.beans());
            if (undecided.isEmpty()) {
                undecided = choice.undecided();
            }
            branch |= choice.branch();
            choice.how().stream().filter(line -> !how.contains(line)).forEach(how::add);
            empty &= choice.none().isPresent();
            if (none.isEmpty()) {
                none = choice.none();
            }
        }
        return new Chosen(beans.stream().filter(all::contains).toList(), undecided, branch, how,
                empty && all.isEmpty() && undecided.isEmpty() ? none : Optional.empty());
    }

    /** The point of a bean's field no setting reads (no bean of its class is left): injected as its declared type. */
    Autowiring.Point typeOnly(TypeName owner, FieldRef field, TypeName declared) {
        return autowiring.typeOnly(owner, field.name(), declared);
    }

    /** Whether a returned value is (or may be, as one option of a choice) the new object made at {@code site}. */
    private static boolean returns(Val value, dev.crain.bjteprobe.dataflow.Site site) {
        return switch (value) {
            case Val.Obj object -> object.site().equals(site);
            case Val.OneOf choice -> choice.options().stream().anyMatch(option -> returns(option, site));
            default -> false;
        };
    }

    /** Whether a value is only new objects (one, or a choice of them), adding them. */
    private static boolean objects(Val value, List<Val.Obj> into) {
        return switch (value) {
            case Val.Obj object -> into.add(object);
            case Val.OneOf choice -> choice.options().stream().allMatch(option -> objects(option, into));
            default -> false;
        };
    }

    /** The field an instruction naming {@code owner}'s {@code name} resolves to: the class that declares it. */
    private Optional<FieldRef> declared(TypeName owner, String name) {
        Optional<TypeName> current = Optional.of(owner);
        for (int guard = 0; current.isPresent() && guard < 32; guard++) {
            Optional<TypeInfo> info = index.type(current.get());
            if (info.isEmpty()) {
                return Optional.empty();
            }
            Optional<FieldInfo> field = info.get().field(name);
            if (field.isPresent()) {
                return Optional.of(new FieldRef(current.get(), name, field.get().type()));
            }
            current = info.get().superclass();
        }
        return Optional.empty();
    }

    /** The methods of {@code type} and its readable superclasses. */
    private List<MethodRef> methods(TypeName type) {
        List<MethodRef> all = new ArrayList<>();
        Optional<TypeName> current = Optional.of(type);
        for (int guard = 0; current.isPresent() && !current.get().equals(TypeName.OBJECT) && guard < 32; guard++) {
            Optional<TypeInfo> info = index.type(current.get());
            if (info.isEmpty()) {
                break;
            }
            info.get().methods().forEach(method -> all.add(method.ref()));
            current = info.get().superclass();
        }
        return all;
    }

    private boolean concrete(TypeName type) {
        return index.type(type).filter(info -> !info.isInterface() && !info.is(java.lang.reflect.AccessFlag.ABSTRACT)).isPresent();
    }

    /** Where an injection point's method is, as {@code Injection#source} names it. */
    private static Location location(MethodRef method) {
        return Location.member(method.owner().binaryName(), method.key().render());
    }

    private List<Injection> injections() {
        return injections;
    }
}
