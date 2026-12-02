package dev.crain.bjteprobe.query.schema;

import dev.crain.bjteprobe.core.Applicability;
import dev.crain.bjteprobe.core.Component;
import dev.crain.bjteprobe.core.Rendering;
import dev.crain.bjteprobe.core.Symbol;
import dev.crain.bjteprobe.core.Symbol.TypeSym;
import dev.crain.bjteprobe.core.Version;
import dev.crain.bjteprobe.core.VersionRange;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.ServiceLoader;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.function.Predicate;
import dev.crain.bjteprobe.query.dsl.Def;
import dev.crain.bjteprobe.query.text.Printer;
import dev.crain.bjteprobe.query.tree.Statement;

/**
 * Everything a query can name: relations and the strategies that extract them, functions, assumptions, settings,
 * value types, components and type symbols, and what {@code flow} means. Text definitions ({@code def}) are not
 * here; they belong to the document that declares them.
 *
 * <p><b>Built-ins and domains.</b> What a provider registers on the {@link Builder} itself is a built-in, in scope in
 * every query: the code built-in ({@code type}, {@code method}, {@code field}, {@code scope}) does, and nothing that
 * carries a library's knowledge should. Everything else registers under a {@link Domain} ({@link Builder#domain}),
 * and a query brings it in with {@code with domain spring { ... }}. Relations, functions and the definitions a
 * domain exports share one namespace per domain; two domains may register one name, and a query that brings in both
 * qualifies it ({@code web.covers}). Settings, assumptions and type names are unique across domains, but a query sees
 * them only once their domain is in scope. A domain's variants and families of an entity type ({@link Area#variant},
 * {@link Area#family}), and the navigations it gives another's type, are read only where it is in scope, and their
 * attributes' types are its types. Symbols, components, matchers, the typed attributes of symbols and strategies
 * belong to no domain: a value carries what they mean, and the scan picks each relation's strategies.
 *
 * <p>Every schema has the assumption {@code version("component", "3.2.0")} (or a range, {@code "[3.0,4.0)"}) for
 * each registered component: it narrows the platform before strategies are gated.
 */
public final class Schema {
    /** The name {@code config closed} is registered under. */
    public static final String CONFIG_CLOSED = "config closed";
    /** The built-in aggregate, {@code count()}: no relation, function or definition may take its name. */
    public static final String COUNT = "count";
    /**
     * The built-in setting that switches assumption configurations on for a block: {@code assumptions noTx = ...}
     * declares one, and {@code with assumptions noTx { ... }} states its assumptions for every statement in the block.
     * It is read when a query is checked.
     */
    public static final String ASSUMPTIONS = "assumptions";
    /** The name of the built-in version assumption. */
    public static final String VERSION = "version";
    /**
     * The built-in setting that brings domains into scope: {@code with domain spring { ... }}. It is read when a query
     * is checked, and a nested block adds to the domains around it; Java sets it on
     * {@link dev.crain.bjteprobe.query.dsl.Settings} like any other.
     */
    public static final SettingDef<Domains> DOMAIN = SettingDef.of("domain", Domains.TYPE, Domains.NONE, Domains::read, Domains::write);

    /**
     * The engine setting {@code ignoreDeadCode}: whether to ignore dead code, off by default, so the default is the
     * safest interpretation of the application and a user opts into a more permissive one. Off, code the analysis can't
     * show runs still counts as code that may run; on, it contributes nothing: an {@code ignoring()} in code no
     * customizer bean is known to run, and a {@code new O(..)} in code no entry point reaches. Of the kind of
     * {@code flowDepth}, needing no domain, and not an assumption: no {@code assuming} names it.
     * Text switches it on bare, {@code with ignoreDeadCode { ... }}, and off inside such a block,
     * {@code with ignoreDeadCode false { ... }}; Java, {@code Settings.inheritAndOverride().ignoreDeadCode(true)} or
     * {@code .with(Schema.IGNORE_DEAD_CODE, true)}. Defined here, where the Java {@code Settings} can name it, and
     * registered by the code built-in beside {@code flowDepth} ({@code CodeSchema}). A result computed with it on says
     * {@code under ignoreDeadCode}.
     */
    public static final SettingDef<Boolean> IGNORE_DEAD_CODE = SettingDef.flag("ignoreDeadCode");

    /**
     * The built-in setting {@code timeout}: how many seconds a statement may run, 60 by default, 0 for no limit. On the
     * deadline the statement stops at its next cancellation check site and keeps what it finished: the rows it had
     * produced, as a partial result with a {@code TIMEOUT} warning; an {@code exists} with no TRUE row by then is
     * UNKNOWN. It bounds every statement, whatever it reads, so it needs no domain: text {@code with timeout 600 { ... }},
     * Java {@code Settings.inheritAndOverride().timeout(Duration.ofMinutes(10))}. A result names it only where it
     * stopped one.
     */
    public static final SettingDef<Long> TIMEOUT = SettingDef.atLeast("timeout", 60, 0);

    /** The {@code verbosity} setting's values, as text writes them: {@code short}, {@code full}. */
    public static final EntityType<Rendering.Verbosity> VERBOSITY_TYPE = EntityType.of("Verbosity", Rendering.Verbosity.class,
            Rendering.Verbosity::word);

    /**
     * The built-in setting {@code verbosity}: how a result shows call sites and the places evidence names, {@code short}
     * by default ({@code f.r.OrderService#cached:18}, packages abbreviated as far as the result's classes allow) or
     * {@code full} (binary names and JVM descriptors). Display only: it changes no answer, and no result header names
     * it. Text {@code with verbosity full { ... }}, Java {@code Settings.inheritAndOverride().verbosity(Verbosity.FULL)};
     * a front end's own option ({@code bprobe --verbosity}) overrides it.
     */
    public static final SettingDef<Rendering.Verbosity> VERBOSITY = SettingDef.of("verbosity", VERBOSITY_TYPE,
            Rendering.Verbosity.SHORT, Schema::readVerbosity, verbosity -> new Statement.Word(verbosity.word()));

    private static Rendering.Verbosity readVerbosity(Statement.SettingValue written) {
        if (written instanceof Statement.Word word) {
            for (Rendering.Verbosity verbosity : Rendering.Verbosity.values()) {
                if (verbosity.word().equals(word.word())) {
                    return verbosity;
                }
            }
        }
        throw new IllegalArgumentException("verbosity is short or full, not " + Printer.print(written));
    }

    private static volatile Schema installed;

    private final Map<String, QType<?>> types;
    private final Map<String, List<Name>> names;
    private final Set<RelationDef<?>> relations;
    private final Map<String, AssumptionDef> assumptions;
    private final Map<String, SettingDef<?>> settings;
    private final Map<RelationDef<?>, List<FactStrategy>> strategies;
    private final Set<Component> components;
    private final SymbolTable symbols;
    private final Map<List<QType<?>>, Matcher<?, ?>> matchers;
    private final Map<RelationDef<?>, List<SettingDef<?>>> relationSettings;
    private final Optional<FlowDef<?>> flow;
    private final Map<TypeSym, Map<String, AttrSym<?>>> attributes;
    /** The domain each handle was registered under: relations, functions, definitions, navigations, variants, families, settings, assumptions, flow. */
    private final Map<Object, Domain> homes;
    private final Map<Object, List<Reads>> reads;
    /** What a navigation means where a domain is in scope that reads it its own way ({@link Area#implies}), by navigation. */
    private final Map<MultiAttr<?, ?>, Map<Domain, MultiAttr<?, ?>>> implied;
    private final Map<String, Set<Domain>> typeDomains;
    private final Map<SettingDef<?>, Map<String, Domain>> words;
    private final Set<Domain> domains;
    /** What each domain declares it brings in ({@link Area#includes}), as declared (not closed). */
    private final Map<Domain, Set<Domain>> includes;

    /**
     * A name a query may write in a from clause or a call: a relation, a function, or a definition a domain exports
     * (a Java DSL {@link Def}).
     *
     * @param domain where it is registered; empty for a built-in
     * @param def    a {@link RelationDef}, a {@link FunctionDef} or a {@link Def}
     */
    public record Name(String name, Optional<Domain> domain, Object def) {
        /** {@code relation}, {@code function} or {@code definition}, for messages. */
        public String kind() {
            return def instanceof RelationDef<?> ? "relation" : def instanceof FunctionDef ? "function" : "definition";
        }

        /** As a message writes where it is: {@code spring.beans}, or {@code built in}. */
        public String where() {
            return domain.map(Domain::path).orElse("built in");
        }
    }

    /** What a name written in a query is, given the domains in scope. */
    public sealed interface Lookup permits Found, Ambiguous, OutOfScope, Missing {
    }

    /** One built-in, or one name in the domains in scope. */
    public record Found(Name name) implements Lookup {
    }

    /** Several domains in scope register it: the query qualifies it. */
    public record Ambiguous(List<Name> names) implements Lookup {
    }

    /** Registered, but by no domain in scope (or none the qualifier names is): a {@code with domain} brings it in. */
    public record OutOfScope(List<Name> names) implements Lookup {
    }

    /** Nothing registers it (or nothing the qualifier names does). */
    public record Missing() implements Lookup {
    }

    private Schema(Builder builder) {
        this.flow = Optional.ofNullable(builder.flow);
        Map<TypeSym, Map<String, AttrSym<?>>> attributes = new HashMap<>();
        builder.attributes.forEach((owner, byName) -> attributes.put(owner, Collections.unmodifiableMap(new LinkedHashMap<>(byName))));
        this.attributes = Map.copyOf(attributes);
        // A narrowed row reads its own attributes and its symbol's through one name space: they mustn't clash.
        for (Matcher<?, ?> matcher : builder.matchers.values()) {
            if (matcher.narrows() && matcher.valueType() instanceof EntityType<?> rows) {
                attributes.values().stream().flatMap(byName -> byName.values().stream())
                        .filter(attribute -> rows.attribute(attribute.name()).isPresent()).findFirst().ifPresent(attribute -> {
                            throw new IllegalStateException(attribute + " has the name of " + rows.name() + "'s own attribute "
                                    + attribute.name() + "; give it another name in queries");
                        });
            }
        }
        this.matchers = Map.copyOf(builder.matchers);
        this.types = Map.copyOf(builder.types);
        Map<String, List<Name>> names = new TreeMap<>();
        builder.names.forEach((name, list) -> {
            // A built-in is in scope everywhere, so no domain may take its name; check here, whatever order providers ran in.
            if (list.stream().anyMatch(entry -> entry.domain().isEmpty()) && list.size() > 1) {
                throw new IllegalStateException(name + " is built in, so no domain may register it; "
                        + list.stream().filter(entry -> entry.domain().isPresent()).map(Name::where).toList() + " do");
            }
            names.put(name, List.copyOf(list));
        });
        this.names = Collections.unmodifiableMap(names);
        Set<RelationDef<?>> relations = Collections.newSetFromMap(new IdentityHashMap<>());
        names.values().stream().flatMap(List::stream).filter(entry -> entry.def() instanceof RelationDef<?>)
                .forEach(entry -> relations.add((RelationDef<?>) entry.def()));
        this.relations = Collections.unmodifiableSet(relations);
        this.homes = Collections.unmodifiableMap(new IdentityHashMap<>(builder.homes));
        Map<MultiAttr<?, ?>, Map<Domain, MultiAttr<?, ?>>> implied = new IdentityHashMap<>();
        builder.implied.forEach((attribute, byDomain) -> implied.put(attribute, Collections.unmodifiableMap(new TreeMap<>(byDomain))));
        this.implied = Collections.unmodifiableMap(implied);
        Map<String, Set<Domain>> typeDomains = new HashMap<>();
        builder.typeDomains.forEach((name, areas) -> {
            if (!builder.builtinTypes.contains(name)) {
                typeDomains.put(name, Collections.unmodifiableSet(new TreeSet<>(areas)));
            }
        });
        this.typeDomains = Map.copyOf(typeDomains);
        Map<SettingDef<?>, Map<String, Domain>> words = new IdentityHashMap<>();
        builder.words.forEach((setting, byWord) -> words.put(setting, Map.copyOf(byWord)));
        this.words = Collections.unmodifiableMap(words);
        Set<Domain> domains = new TreeSet<>(builder.homes.values());
        builder.typeDomains.values().forEach(domains::addAll);
        builder.words.values().forEach(byWord -> domains.addAll(byWord.values()));
        domains.addAll(builder.areas);
        this.domains = Collections.unmodifiableSet(domains);
        Map<Domain, Set<Domain>> includes = new TreeMap<>();
        builder.includes.forEach((domain, included) -> includes.put(domain, Collections.unmodifiableSet(new TreeSet<>(included))));
        this.includes = Collections.unmodifiableMap(includes);
        this.settings = Map.copyOf(builder.settings);
        this.components = Set.copyOf(builder.components);
        Map<String, AssumptionDef> assumptions = new TreeMap<>(builder.assumptions);
        assumptions.put(VERSION, version(this.components));
        this.assumptions = Map.copyOf(assumptions);
        Map<RelationDef<?>, List<FactStrategy>> byRelation = new HashMap<>();
        for (FactStrategy strategy : builder.strategies) {
            for (RelationDef<?> relation : strategy.produces()) {
                if (!relations.contains(relation)) {
                    throw new IllegalStateException("Strategy " + strategy.id() + " produces " + relation + ", which isn't registered");
                }
                byRelation.computeIfAbsent(relation, key -> new ArrayList<>()).add(strategy);
            }
        }
        byRelation.values().forEach(list -> list.sort(Comparator.comparing(FactStrategy::id)));
        this.strategies = Map.copyOf(byRelation);
        Map<RelationDef<?>, List<SettingDef<?>>> settingsByRelation = new HashMap<>();
        byRelation.forEach((relation, list) -> {
            TreeMap<String, SettingDef<?>> used = new TreeMap<>();
            for (FactStrategy strategy : list) {
                for (SettingDef<?> setting : strategy.settings()) {
                    if (settings.get(setting.name()) != setting) {
                        throw new IllegalStateException("Strategy " + strategy.id() + " depends on " + setting + ", which isn't registered");
                    }
                    used.put(setting.name(), setting);
                }
            }
            settingsByRelation.put(relation, List.copyOf(used.values()));
        });
        this.relationSettings = Map.copyOf(settingsByRelation);
        this.symbols = new SymbolTable(builder.symbols);
        Map<Object, List<Reads>> declared = new IdentityHashMap<>();
        builder.reads.forEach((handle, list) -> {
            list.forEach(each -> {
                if (!relations.contains(each.relation())) {
                    throw new IllegalStateException(handle + " declares it reads " + each.relation() + ", which isn't registered");
                }
            });
            declared.put(handle, List.copyOf(list));
        });
        this.reads = Collections.unmodifiableMap(declared);
    }

    private static AssumptionDef version(Set<Component> components) {
        return AssumptionDef.variadic(VERSION, Prim.STRING, args -> {
            if (args.size() != 2) {
                throw new IllegalArgumentException("version takes a component and a version or range: version(\"spring-boot\", \"3.2\")");
            }
            Component component = new Component(args.get(0));
            if (!components.contains(component)) {
                throw new IllegalArgumentException("There is no component " + args.get(0) + "; the components are "
                        + new TreeSet<>(components));
            }
            String text = args.get(1).strip();
            try {
                VersionRange range = text.startsWith("[") || text.startsWith("(")
                        ? VersionRange.parse(text)
                        : VersionRange.exactly(Version.parse(text));
                return new Applicability.InRange(component, range);
            } catch (IllegalArgumentException malformed) {
                throw new IllegalArgumentException("'" + text + "' is neither a version (3.2.0) nor a range ([3.0,4.0)): " + malformed.getMessage());
            }
        }, AssumptionDef.Intents.keyedBy(assumption -> VERSION + " " + ((Applicability.InRange) assumption).component()));
    }

    /** The schema of every {@link SchemaProvider} on the class path, built once. */
    public static Schema installed() {
        Schema schema = installed;
        if (schema == null) {
            synchronized (Schema.class) {
                schema = installed;
                if (schema == null) {
                    List<SchemaProvider> providers = new ArrayList<>();
                    ServiceLoader.load(SchemaProvider.class, Schema.class.getClassLoader()).forEach(providers::add);
                    schema = of(providers);
                    installed = schema;
                }
            }
        }
        return schema;
    }

    public static Schema of(Collection<? extends SchemaProvider> providers) {
        Builder builder = new Builder();
        providers.forEach(provider -> provider.contribute(builder));
        return new Schema(builder);
    }

    public Optional<QType<?>> type(String name) {
        return Optional.ofNullable(types.get(name));
    }

    /**
     * The relation registered as {@code name}, whatever its domain, when one is: for Java code and messages. A query
     * resolves names through {@link #lookup}, which honours the domains in scope.
     */
    public Optional<RelationDef<?>> relation(String name) {
        List<Name> found = names.getOrDefault(name, List.of()).stream().filter(entry -> entry.def() instanceof RelationDef<?>).toList();
        return found.size() == 1 ? Optional.of((RelationDef<?>) found.getFirst().def()) : Optional.empty();
    }

    /** The function registered as {@code name}, whatever its domain, when one is; as {@link #relation(String)}. */
    public Optional<FunctionDef> function(String name) {
        List<Name> found = names.getOrDefault(name, List.of()).stream().filter(entry -> entry.def() instanceof FunctionDef).toList();
        return found.size() == 1 ? Optional.of((FunctionDef) found.getFirst().def()) : Optional.empty();
    }

    /**
     * What {@code written} means where the domains {@code inScope} accepts are in scope: a name ({@code covers}), or one
     * qualified by its domain's path or the trailing parts of it ({@code web.covers}, {@code spring.web.covers}). A
     * built-in is found by its name alone, wherever the query is.
     */
    public Lookup lookup(String written, Predicate<Domain> inScope) {
        int dot = written.lastIndexOf('.');
        String name = written.substring(dot + 1);
        List<Name> all = names.getOrDefault(name, List.of());
        if (dot < 0) {
            Optional<Name> builtin = all.stream().filter(entry -> entry.domain().isEmpty()).findFirst();
            if (builtin.isPresent()) {
                return new Found(builtin.get());
            }
        } else {
            String qualifier = written.substring(0, dot);
            all = all.stream().filter(entry -> entry.domain().filter(domain -> domain.qualifiedBy(qualifier)).isPresent()).toList();
        }
        List<Name> visible = all.stream().filter(entry -> entry.domain().filter(inScope).isPresent()).toList();
        if (visible.size() == 1) {
            return new Found(visible.getFirst());
        }
        if (visible.size() > 1) {
            return new Ambiguous(visible);
        }
        return all.isEmpty() ? new Missing() : new OutOfScope(all);
    }

    /**
     * Every name a query may write, built-in or registered by a domain, by name; a name several domains register
     * appears once per registration. For a front end listing what the installed domains export.
     */
    public List<Name> names() {
        return names.values().stream().flatMap(List::stream).toList();
    }

    /** Every type registered, built-in or a domain's, by name. */
    public List<QType<?>> types() {
        return types.values().stream().sorted(Comparator.comparing(type -> type.name())).toList();
    }

    /** Every setting registered, by name. */
    public List<SettingDef<?>> settings() {
        return settings.values().stream().sorted(Comparator.comparing(setting -> setting.name())).toList();
    }

    /** Every assumption registered, {@code version} too, by name. */
    public List<AssumptionDef> assumptions() {
        return assumptions.values().stream().sorted(Comparator.comparing(assumption -> assumption.name())).toList();
    }

    /** Every registration of {@code name}, built-in or in any domain. */
    public List<Name> registrations(String name) {
        return names.getOrDefault(name, List.of());
    }

    /** The domains providers registered names under, by path. */
    public Set<Domain> domains() {
        return domains;
    }

    /**
     * The domains {@code domain} brings in, transitively, as each including domain declared at registration
     * ({@code schema.domain("spring").includes("jackson", "servlet")}): not {@code domain} itself, unless a cycle leads
     * back to it. A domain brings in what it, or a namespace above it, declares: {@code spring.web} brings in what
     * {@code spring} includes. An inclusion is read only for {@code ignoreDeadCode}'s contributors
     * ({@code LiveCode.active}); it brings no name into scope, since no included domain registers one.
     */
    public Set<Domain> included(Domain domain) {
        Set<Domain> found = new TreeSet<>();
        Deque<Domain> work = new ArrayDeque<>();
        work.add(domain);
        Set<Domain> seen = new TreeSet<>();
        while (!work.isEmpty()) {
            Domain next = work.removeFirst();
            if (!seen.add(next)) {
                continue;
            }
            includes.forEach((declaring, included) -> {
                if (next.within(declaring.path())) {
                    for (Domain each : included) {
                        if (found.add(each)) {
                            work.add(each);
                        }
                    }
                }
            });
        }
        return Collections.unmodifiableSet(found);
    }

    /** What each domain declares it brings in, as declared at registration (not closed; see {@link #included}). */
    public Map<Domain, Set<Domain>> includes() {
        return includes;
    }

    /** Whether {@code written} is a domain a {@code with domain} block may bring in: a registered one, or a namespace above some. */
    public boolean isDomain(String written) {
        return domains.stream().anyMatch(domain -> domain.within(written));
    }

    /**
     * The domain {@code handle} was registered under: a {@link RelationDef}, {@link FunctionDef}, {@link Def},
     * navigation ({@link MultiAttr}), {@link Variant}, {@link Family}, {@link SettingDef}, {@link AssumptionDef} or
     * {@link FlowDef}. Empty for a built-in, and for what isn't registered.
     */
    public Optional<Domain> domainOf(Object handle) {
        return Optional.ofNullable(homes.get(handle));
    }

    /**
     * What {@code handle} (a {@link RelationDef}, {@link FunctionDef}, attribute, navigation, {@link Matcher} or
     * {@link FlowDef}) declares it reads of partitioned relations besides a statement's own reads ({@link Reads}); none
     * where it declares nothing.
     */
    public List<Reads> reads(Object handle) {
        return reads.getOrDefault(handle, List.of());
    }

    /**
     * The domains that read {@code navigation} their own way where they are in scope ({@link Area#implies}), each with
     * the attribute it reads instead; none for most.
     */
    public Map<Domain, MultiAttr<?, ?>> implied(MultiAttr<?, ?> navigation) {
        return implied.getOrDefault(navigation, Map.of());
    }

    /**
     * The domains that register the type {@code name}, which a definition's parameter may name only where one of
     * them is in scope; empty for a built-in type (and for one nothing registers).
     */
    public Set<Domain> domainsOf(QType<?> type) {
        return typeDomains.getOrDefault(type.name(), Set.of());
    }

    /** The domain that predefines {@code word} as a value of {@code setting} ({@code Beans} for {@code scope}), if one does. */
    public Optional<Domain> domainOf(SettingDef<?> setting, String word) {
        return Optional.ofNullable(words.getOrDefault(setting, Map.of()).get(word));
    }

    /**
     * How a Java DSL query writes a relation, function or definition: by its name, qualified by its domain where
     * another domain registers the same name ({@code web.covers}), so the text means it whatever else is in scope.
     */
    public String written(Object def) {
        String name = switch (def) {
            case RelationDef<?> relation -> relation.name();
            case FunctionDef function -> function.name();
            case Def definition -> definition.name();
            default -> throw new IllegalArgumentException("Not a relation, function or definition: " + def);
        };
        Domain home = homes.get(def);
        List<Name> same = names.getOrDefault(name, List.of());
        if (home == null || same.size() < 2) {
            return name;
        }
        List<Domain> others = same.stream().flatMap(entry -> entry.domain().stream()).filter(domain -> !domain.equals(home)).toList();
        return home.qualifier(others) + "." + name;
    }

    public Optional<AssumptionDef> assumption(String name) {
        return Optional.ofNullable(assumptions.get(name));
    }

    public Optional<SettingDef<?>> setting(String name) {
        return Optional.ofNullable(settings.get(name));
    }

    /** The strategies that extract {@code relation}, by id. */
    public List<FactStrategy> strategies(RelationDef<?> relation) {
        return strategies.getOrDefault(relation, List.of());
    }

    /** The settings any of {@code relation}'s strategies depends on, by name: its rows are kept once per value of these. */
    public List<SettingDef<?>> settings(RelationDef<?> relation) {
        return relationSettings.getOrDefault(relation, List.of());
    }

    public Set<Component> components() {
        return components;
    }

    public SymbolTable symbols() {
        return symbols;
    }

    /** What {@code flow} means, if a provider says. */
    public Optional<FlowDef<?>> flow() {
        return flow;
    }

    /** What {@code ==} and {@code ===} mean between a {@code value} and a {@code symbol} of these types, if anything. */
    public Optional<Matcher<?, ?>> matcher(QType<?> value, QType<?> symbol) {
        return Optional.ofNullable(matchers.get(List.of(value, symbol)));
    }

    /**
     * The narrowing matcher for values of type {@code value}, if one is registered: comparing a variable of that type
     * with one of its symbols narrows the variable, so the symbol's typed attributes can be read.
     */
    public Optional<Matcher<?, ?>> narrowing(QType<?> value) {
        return matchers.values().stream().filter(matcher -> matcher.valueType() == value && matcher.narrows()).findFirst();
    }

    /** {@code symbol}'s typed attribute written {@code name}, if it has one. */
    public Optional<AttrSym<?>> attribute(TypeSym symbol, String name) {
        return Optional.ofNullable(attributes.getOrDefault(symbol, Map.of()).get(name));
    }

    /** {@code symbol}'s typed attributes, in the order they were registered. */
    public List<AttrSym<?>> attributes(TypeSym symbol) {
        return List.copyOf(attributes.getOrDefault(symbol, Map.of()).values());
    }

    /** The symbols with a typed attribute written {@code name}, by id: for a message that says which to narrow to. */
    public List<TypeSym> owners(String name) {
        return attributes.entrySet().stream().filter(entry -> entry.getValue().containsKey(name)).map(Map.Entry::getKey)
                .sorted(Comparator.comparing(TypeSym::id)).toList();
    }

    /** The matchers whose values are of type {@code value}, for the Java DSL to choose how to write a symbol. */
    public List<Matcher<?, ?>> matchers(QType<?> value) {
        return matchers.values().stream().filter(matcher -> matcher.valueType() == value)
                .sorted(Comparator.comparing(matcher -> matcher.symbolType().name())).toList();
    }

    /**
     * What providers register. Registrations on the builder itself are built-ins, in scope in every query; a domain's
     * go through {@link #domain}. One built-in or domain may not register two relations, functions or definitions
     * with one name, and no domain may register a built-in's.
     */
    public static final class Builder {
        private final Map<String, QType<?>> types = new TreeMap<>();
        private final Map<String, List<Name>> names = new TreeMap<>();
        private final Map<String, AssumptionDef> assumptions = new TreeMap<>();
        private final Map<String, SettingDef<?>> settings = new TreeMap<>();
        private final List<FactStrategy> strategies = new ArrayList<>();
        private final Set<String> strategyIds = new TreeSet<>();
        private final Set<Component> components = new TreeSet<>();
        private final List<TypeSym> symbols = new ArrayList<>();
        private final Map<List<QType<?>>, Matcher<?, ?>> matchers = new HashMap<>();
        private final Map<TypeSym, Map<String, AttrSym<?>>> attributes = new HashMap<>();
        private final Map<Object, Domain> homes = new IdentityHashMap<>();
        private final Map<Object, List<Reads>> reads = new IdentityHashMap<>();
        private final Map<MultiAttr<?, ?>, Map<Domain, MultiAttr<?, ?>>> implied = new IdentityHashMap<>();
        private final Set<String> builtinTypes = new TreeSet<>();
        private final Map<String, Set<Domain>> typeDomains = new TreeMap<>();
        private final Map<SettingDef<?>, Map<String, Domain>> words = new IdentityHashMap<>();
        private final Set<Domain> areas = new TreeSet<>();
        private final Map<Domain, Set<Domain>> includes = new TreeMap<>();
        private final Set<Object> variants = Collections.newSetFromMap(new IdentityHashMap<>());
        private FlowDef<?> flow;

        Builder() {
            type(Prim.STRING);
            type(Prim.INT);
            type(Prim.BOOL);
            type(Builtins.ANNOTATION);
            type(Builtins.TYPE_REF);
            type(Builtins.METHOD_REF);
            type(Builtins.FIELD_REF);
            type(Builtins.LOCATION);
            // Built in, but no query names its type.
            settings.put(DOMAIN.name(), DOMAIN);
            settings.put(VERBOSITY.name(), VERBOSITY);
            setting(TIMEOUT);
        }

        /**
         * The area {@code path} ({@code spring.beans}), to register a domain's names under: a query sees them only
         * where a {@code with domain} block brings that domain in.
         */
        public Area domain(String path) {
            Domain domain = Domain.of(path);
            areas.add(domain);
            return new Area(this, domain);
        }

        /**
         * What comparing an entity with a symbol means; one matcher per pair of types, and at most one narrowing
         * matcher per value type.
         */
        public Builder matcher(Matcher<?, ?> matcher) {
            return matcher(matcher, null);
        }

        Builder matcher(Matcher<?, ?> matcher, Domain domain) {
            if (matcher.valueType() == matcher.symbolType()) {
                throw new IllegalStateException("A matcher relates two different types, not " + matcher);
            }
            if (matcher.narrows() && matchers.values().stream().anyMatch(other -> other.narrows() && other.valueType() == matcher.valueType())) {
                throw new IllegalStateException("Two narrowing matchers for " + matcher.valueType());
            }
            if (matchers.putIfAbsent(List.of(matcher.valueType(), matcher.symbolType()), matcher) != null) {
                throw new IllegalStateException("Two matchers for " + matcher);
            }
            type(matcher.valueType(), domain);
            return type(matcher.symbolType(), domain);
        }

        /** What {@code flow} means; one provider gives it. */
        public Builder flow(FlowDef<?> flow) {
            return flow(flow, null);
        }

        Builder flow(FlowDef<?> flow, Domain domain) {
            if (this.flow != null) {
                throw new IllegalStateException("Two providers define flow: " + this.flow + " and " + flow);
            }
            this.flow = flow;
            home(flow, domain);
            type(flow.row(), domain);
            return type(flow.methods(), domain);
        }

        /**
         * Typed attributes of symbols ({@code @PreAuthorize}'s {@code value}), which a row narrowed to the symbol may
         * read. A symbol's attributes have distinct names.
         */
        public Builder attributes(Collection<? extends AttrSym<?>> more) {
            return attributes(more, null);
        }

        Builder attributes(Collection<? extends AttrSym<?>> more, Domain domain) {
            for (AttrSym<?> attribute : more) {
                if (attributes.computeIfAbsent(attribute.owner(), owner -> new LinkedHashMap<>()).putIfAbsent(attribute.name(), attribute) != null) {
                    throw new IllegalStateException(attribute.owner().id() + " has two attributes named " + attribute.name());
                }
                type(attribute.type(), domain);
            }
            return this;
        }

        /** A type queries may name; a union registers its members, and a list its element type, since text can't write either. */
        public Builder type(QType<?> type) {
            return type(type, null);
        }

        Builder type(QType<?> type, Domain domain) {
            if (type instanceof UnionType union) {
                union.memberList().forEach(member -> type(member, domain));
                return this;
            }
            if (type instanceof ListType<?> list) {
                return type(list.element(), domain);
            }
            QType<?> previous = types.putIfAbsent(type.name(), type);
            if (previous != null && previous != type) {
                throw new IllegalStateException("Two types are named " + type.name());
            }
            if (domain == null) {
                builtinTypes.add(type.name());
            } else {
                typeDomains.computeIfAbsent(type.name(), name -> new TreeSet<>()).add(domain);
            }
            return this;
        }

        public Builder relation(RelationDef<?> relation) {
            return relation(relation, null);
        }

        Builder relation(RelationDef<?> relation, Domain domain) {
            name(relation.name(), domain, relation);
            return type(relation.type(), domain);
        }

        public Builder function(FunctionDef function) {
            return function(function, null);
        }

        Builder function(FunctionDef function, Domain domain) {
            if (Builtins.Function.named(function.name()).isPresent()) {
                throw new IllegalStateException(function.name() + " is a built-in function");
            }
            name(function.name(), domain, function);
            function.params().forEach(param -> type(param.type(), domain));
            return type(function.result(), domain);
        }

        public Builder function(Fn1<?, ?> function) {
            return function(function.def());
        }

        public Builder function(Fn2<?, ?, ?> function) {
            return function(function.def());
        }

        /**
         * A definition written with the Java DSL that queries may call by name, as they call a function: text
         * {@code from handlers(x) h}, and a Java query prints the call rather than the definition. Its body is checked
         * where it is called, with the domains its names come from.
         */
        public Builder definition(Def definition) {
            return definition(definition, null);
        }

        Builder definition(Def definition, Domain domain) {
            if (Builtins.Function.named(definition.name()).isPresent()) {
                throw new IllegalStateException(definition.name() + " is a built-in function");
            }
            name(definition.name(), domain, definition);
            return this;
        }

        /** A strategy for the relations it produces, which must be registered too (by any provider). */
        public Builder strategy(FactStrategy strategy) {
            if (!strategyIds.add(strategy.id())) {
                throw new IllegalStateException("Two strategies have the id " + strategy.id());
            }
            strategies.add(strategy);
            return this;
        }

        /** A component a query may assume a version of. */
        public Builder component(Component component) {
            components.add(component);
            return this;
        }

        public Builder assumption(AssumptionDef assumption) {
            return assumption(assumption, null);
        }

        Builder assumption(AssumptionDef assumption, Domain domain) {
            if (assumption.name().equals(VERSION) || assumptions.putIfAbsent(assumption.name(), assumption) != null) {
                throw new IllegalStateException("Two assumptions are named " + assumption.name());
            }
            home(assumption, domain);
            return this;
        }

        public Builder setting(SettingDef<?> setting) {
            return setting(setting, null);
        }

        Builder setting(SettingDef<?> setting, Domain domain) {
            if (settings.putIfAbsent(setting.name(), setting) != null) {
                throw new IllegalStateException("Two settings are named " + setting.name());
            }
            home(setting, domain);
            return type(setting.type(), domain);
        }

        /** Type symbols text may name; other kinds of symbol are ignored. */
        public Builder symbols(Collection<? extends Symbol> more) {
            more.stream().filter(TypeSym.class::isInstance).map(TypeSym.class::cast).forEach(symbols::add);
            return this;
        }

        /**
         * A variant of an entity type ({@link EntityType#variant}): the rows a where clause narrows a variable to
         * ({@code s.grammar == "httpSecurity"}), and the attributes it declares for them. Its attributes' types are
         * registered with it, so a definition may name them ({@code MatcherKind}). A variant nothing registers is read
         * wherever its type is, as a built-in's; a domain's ({@link Area#variant}) only where that domain is in scope.
         * Register a variant once its attributes are declared: from where its class has been initialised.
         */
        public Builder variant(Variant<?> variant) {
            return variant(variant, null);
        }

        Builder variant(Variant<?> variant, Domain domain) {
            return variantOrFamily(variant, variant.ownAttributes(), domain);
        }

        /**
         * A family of variants ({@link EntityType#family}) and the attributes it aligns across them; as
         * {@link #variant}, a domain's family is read only where that domain is in scope.
         */
        public Builder family(Family<?> family) {
            return family(family, null);
        }

        Builder family(Family<?> family, Domain domain) {
            return variantOrFamily(family, family.ownAttributes(), domain);
        }

        private Builder variantOrFamily(Object handle, List<? extends Attr<?, ?>> attributes, Domain domain) {
            if (!variants.add(handle)) {
                throw new IllegalStateException(handle + " is registered twice");
            }
            home(handle, domain);
            attributes.forEach(attribute -> type(attribute.type(), domain));
            return this;
        }

        /**
         * Declares what {@code handle} reads of partitioned relations besides a statement's own reads ({@link Reads}):
         * a relation, function ({@link FunctionDef}, {@link Fn1}, {@link Fn2}), attribute, navigation, matcher or flow.
         * A statement that uses it shows the problems about those partitions.
         */
        public Builder reads(Object handle, Reads... more) {
            Object unwrapped = switch (handle) {
                case Fn1<?, ?> function -> function.def();
                case Fn2<?, ?, ?> function -> function.def();
                case RelationDef<?> ignored -> handle;
                case FunctionDef ignored -> handle;
                case Attr<?, ?> ignored -> handle;
                case MultiAttr<?, ?> ignored -> handle;
                case Matcher<?, ?> ignored -> handle;
                case FlowDef<?> ignored -> handle;
                default -> throw new IllegalArgumentException(handle + " is no relation, function, attribute, navigation, matcher or flow");
            };
            if (more.length == 0) {
                throw new IllegalArgumentException(handle + " declares no read");
            }
            reads.computeIfAbsent(unwrapped, ignored -> new ArrayList<>()).addAll(List.of(more));
            return this;
        }

        Builder navigation(MultiAttr<?, ?> attribute, Domain domain) {
            home(attribute, domain);
            return type(attribute.element(), domain);
        }

        Builder word(SettingDef<?> setting, String word, Domain domain) {
            Domain previous = words.computeIfAbsent(setting, key -> new TreeMap<>()).putIfAbsent(word, domain);
            if (previous != null) {
                throw new IllegalStateException(word + " is predefined for " + setting.name() + " by " + previous + " and " + domain);
            }
            return this;
        }

        private void home(Object handle, Domain domain) {
            if (domain != null) {
                homes.put(handle, domain);
            }
        }

        private void name(String name, Domain domain, Object def) {
            if (name.equals(COUNT)) {
                throw new IllegalStateException(COUNT + " is the built-in aggregate");
            }
            List<Name> same = names.computeIfAbsent(name, key -> new ArrayList<>());
            Optional<Domain> where = Optional.ofNullable(domain);
            if (same.stream().anyMatch(entry -> entry.domain().equals(where))) {
                throw new IllegalStateException("Two relations, functions or definitions are named " + name
                        + where.map(area -> " in domain " + area).orElse(" among the built-ins"));
            }
            same.add(new Name(name, where, def));
            home(def, domain);
        }
    }

    /**
     * One area of a domain, which a provider registers names under: {@code schema.domain("spring.beans").relation(BEAN)}.
     * A query sees them only where {@code with domain} brings the area in ({@code with domain spring}, or
     * {@code with domain spring.beans}). What belongs to no domain (strategies, matchers, symbols' typed attributes,
     * symbols, components) registers as on the builder.
     */
    public static final class Area {
        private final Builder builder;
        private final Domain domain;
        /** The relation, function, navigation or flow this area registered last, which {@link #reads(Reads...)} is about. */
        private Object last;

        Area(Builder builder, Domain domain) {
            this.builder = builder;
            this.domain = domain;
        }

        public Domain domain() {
            return domain;
        }

        /**
         * The domains this one brings in, declared by the including domain at registration:
         * {@code schema.domain("spring").includes("jackson", "servlet")}, so that
         * {@code with domain spring, ignoreDeadCode { .. }} runs jackson's and servlet's {@code LiveCodeContributor}s
         * too, and {@code with domain jackson} jackson's only. Inclusion is transitive ({@link Schema#included}). A
         * domain no provider registers brings nothing in.
         */
        public Area includes(String... paths) {
            Set<Domain> included = builder.includes.computeIfAbsent(domain, key -> new TreeSet<>());
            for (String path : paths) {
                Domain other = Domain.of(path);
                if (other.equals(domain)) {
                    throw new IllegalArgumentException(domain + " can't include itself");
                }
                included.add(other);
            }
            return this;
        }

        public Area relation(RelationDef<?> relation) {
            builder.relation(relation, domain);
            last = relation;
            return this;
        }

        public Area function(FunctionDef function) {
            builder.function(function, domain);
            last = function;
            return this;
        }

        public Area function(Fn1<?, ?> function) {
            return function(function.def());
        }

        public Area function(Fn2<?, ?, ?> function) {
            return function(function.def());
        }

        /** A Java DSL definition this domain exports, called by name; see {@link Builder#definition}. */
        public Area definition(Def definition) {
            builder.definition(definition, domain);
            return this;
        }

        public Area assumption(AssumptionDef assumption) {
            builder.assumption(assumption, domain);
            return this;
        }

        public Area setting(SettingDef<?> setting) {
            builder.setting(setting, domain);
            return this;
        }

        /** What {@code flow} means; a query sees it where this domain is in scope. */
        public Area flow(FlowDef<?> flow) {
            builder.flow(flow, domain);
            last = flow;
            return this;
        }

        public Area type(QType<?> type) {
            builder.type(type, domain);
            return this;
        }

        /**
         * A multi-valued attribute this domain gives a type it doesn't own ({@code annotation} on the code built-in's
         * {@code Type}): a query binds it only where this domain is in scope. One declared on the domain's own types
         * needs no registration, since only a query that has their values can read it.
         */
        public Area navigation(MultiAttr<?, ?> attribute) {
            builder.navigation(attribute, domain);
            last = attribute;
            return this;
        }

        /**
         * Declares what the relation, function, navigation or flow registered just before reads of partitioned
         * relations besides a statement's own reads ({@link Reads}): {@code security.function(Roles.ROLE).reads(..)}. A
         * statement that uses it shows the problems about those partitions, and the test build fails where a reader
         * reads one it doesn't declare ({@link ReadCheck}).
         */
        public Area reads(Reads... reads) {
            if (last == null) {
                throw new IllegalStateException("reads(..) follows the relation, function, navigation or flow it is about");
            }
            builder.reads(last, reads);
            return this;
        }

        /** The same for {@code handle}, registered anywhere: an attribute of a family or variant ({@code request}), say. */
        public Area reads(Object handle, Reads... reads) {
            builder.reads(handle, reads);
            return this;
        }

        /**
         * What another's navigation means where this domain is in scope: {@code m.callers} written under
         * {@code with domain spring} reads {@code under} (the call sites whose {@code targets(c)} reach {@code m}), and
         * outside it the built-in's. One text, read in two scopes, so the query says which by its {@code with} block;
         * {@code under} is {@code attribute} read by another getter ({@link MultiAttr#readBy}), not a navigation of its own.
         */
        public <T, E> Area implies(MultiAttr<T, E> attribute, MultiAttr<T, E> under) {
            if (under.owner() != attribute.owner() || !under.name().equals(attribute.name()) || under.element() != attribute.element()) {
                throw new IllegalArgumentException(under + " isn't " + attribute + " read another way");
            }
            if (builder.implied.computeIfAbsent(attribute, key -> new TreeMap<>()).putIfAbsent(domain, under) != null) {
                throw new IllegalStateException(domain + " implies " + attribute + " twice");
            }
            return this;
        }

        /**
         * That this domain shapes what another's navigation reads where it is in scope, through an SPI rather than a
         * getter of its own ({@code m.callers} follows the call graph, whose dispatch the spring domain contributes):
         * the navigation is read as it is, and a print of a query that uses it names this domain, so the text runs
         * with the same domains as the query.
         */
        public <T, E> Area shapes(MultiAttr<T, E> attribute) {
            return implies(attribute, attribute);
        }

        /** A word this domain predefines as a value of another's {@code setting} ({@code Beans} for {@code scope}). */
        public Area word(SettingDef<?> setting, String word) {
            builder.word(setting, word, domain);
            return this;
        }

        /**
         * A variant of an entity type, this domain's or another's ({@code httpSecurity} of {@code trace}'s steps): a
         * query narrows to it, qualifies by it and reads its attributes only where this domain is in scope. See
         * {@link Builder#variant}.
         */
        public Area variant(Variant<?> variant) {
            builder.variant(variant, domain);
            return this;
        }

        /** A family of variants, whose attributes a query reads only where this domain is in scope; see {@link Builder#family}. */
        public Area family(Family<?> family) {
            builder.family(family, domain);
            return this;
        }

        public Area strategy(FactStrategy strategy) {
            builder.strategy(strategy);
            return this;
        }

        public Area matcher(Matcher<?, ?> matcher) {
            builder.matcher(matcher, domain);
            return this;
        }

        public Area attributes(Collection<? extends AttrSym<?>> attributes) {
            builder.attributes(attributes, domain);
            return this;
        }

        public Area symbols(Collection<? extends Symbol> symbols) {
            builder.symbols(symbols);
            return this;
        }

        public Area component(Component component) {
            builder.component(component);
            return this;
        }
    }
}
