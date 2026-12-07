package dev.crain.bjteprobe.spring.beans;

import dev.crain.bjteprobe.code.AnnotationValue;
import dev.crain.bjteprobe.code.CodeIndex;
import dev.crain.bjteprobe.code.GenericType;
import dev.crain.bjteprobe.code.JvmType;
import dev.crain.bjteprobe.code.MethodInfo;
import dev.crain.bjteprobe.code.MethodRef;
import dev.crain.bjteprobe.code.ParamInfo;
import dev.crain.bjteprobe.code.TypeInfo;
import dev.crain.bjteprobe.code.TypeName;
import dev.crain.bjteprobe.code.annotations.Annotated;
import dev.crain.bjteprobe.code.annotations.Merged;
import dev.crain.bjteprobe.code.annotations.MergedAnnotations;
import dev.crain.bjteprobe.code.annotations.MergedAnnotations.Search;
import dev.crain.bjteprobe.code.input.Origin;
import dev.crain.bjteprobe.codequery.CodeTypes;
import dev.crain.bjteprobe.core.Evidence;
import dev.crain.bjteprobe.core.Fact;
import dev.crain.bjteprobe.core.Location;
import dev.crain.bjteprobe.core.Tri;
import dev.crain.bjteprobe.query.Queries;
import dev.crain.bjteprobe.query.schema.FactAccess;
import dev.crain.bjteprobe.query.schema.Fn1;
import dev.crain.bjteprobe.query.schema.FunctionContext;
import dev.crain.bjteprobe.query.schema.ListType;
import dev.crain.bjteprobe.spring.annotations.AnnotationFacts;
import dev.crain.bjteprobe.spring.annotations.SpringAnnotations;
import dev.crain.bjteprobe.spring.beans.AutowireRule.Step;
import dev.crain.bjteprobe.spring.vocabulary.JakartaEe;
import dev.crain.bjteprobe.spring.vocabulary.SpringFramework;
import dev.crain.bjteprobe.spring.web.Bindings;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Spring's choice of the bean it injects at an injection point, as
 * {@code DefaultListableBeanFactory.findAutowireCandidates} and {@code determineAutowireCandidate} and
 * {@code QualifierAnnotationAutowireCandidateResolver} make it, by Framework version (the {@code autowireRule}
 * relation, {@link AutowireRule}). In order:
 *
 * <ol>
 *   <li><b>The candidates:</b> the application's beans that {@code enabled(b)} doesn't make FALSE, whose class is the
 *       point's type or a subtype, by their generic type arguments in Spring's two passes: the strict match first; a
 *       bean whose type arguments Spring can't resolve (a raw type, a type variable) only in the fallback pass, where
 *       the strict one found none; a bounded wildcard by its bound; a bean whose match isn't read makes the choice
 *       UNKNOWN where it could change it;</li>
 *   <li>without a {@code @Bean(autowireCandidate = false)} one;</li>
 *   <li>whose qualifiers match the point's: each qualifier annotation on the point (Spring's {@code @Qualifier}, JSR-330's
 *       {@code @Named}, or any annotation meta-annotated with either kind) is matched by the same annotation, attributes
 *       included, on the bean's {@code @Bean} method or else its class, or, for a {@code value} alone, by the bean's name
 *       or an alias; a custom annotation that doesn't match falls back to its meta-{@code @Qualifier}'s value;</li>
 *   <li>without a {@code @Bean(defaultCandidate = false)} one where the point has no qualifier (6.2 on);</li>
 *   <li>without the bean the point belongs to, or one its own {@code @Bean} method makes (a self reference), unless
 *       nothing else is left (the third pass).</li>
 * </ol>
 *
 * A {@code @Resource} point is looked up by its name first, and only a default name no bean has falls back to the above
 * ({@code CommonAnnotationBeanPostProcessor.autowireResource}); JNDI, {@code type} and placeholders are UNKNOWN, saying
 * why.
 *
 * Where several are left, Spring takes one by the version's steps ({@code @Primary}, {@code @Fallback},
 * {@code @Priority}, the field's or parameter's name, the qualifier's value as a name, the only default candidate), or
 * fails to start. Which candidates are registered depends on their conditions, so each combination of the conditional
 * ones is a configuration, read on its own: the beans Spring injects are those chosen in some configuration. Where it
 * fails to start in a configuration in which some candidate is always registered, the choice is UNKNOWN, saying so;
 * where every candidate is conditional, such configurations are left out, and each candidate chosen in another is one
 * the call may run (a {@linkplain Choice#branch branch}). What isn't read is UNKNOWN, with the reason, never a guess.
 *
 * <p>{@code Optional<T>}, {@code ObjectProvider<T>} and JSR-330's {@code Provider<T>}, and the arrays, collections and
 * maps the version's {@code resolveMultipleBeans} unwraps (its {@code MULTIPLE_*} rows: an array and a
 * {@code Map<String, T>} always; every {@code Collection} interface to 6.0; {@code Collection}, {@code Set} and
 * {@code List} from 6.1, and the other {@code Collection} and {@code Map} interfaces where no bean is of the type
 * itself; never an {@code Iterable}), are what {@code candidates(i)} unwraps: an {@code Optional} is the choice for
 * {@code T}, or nothing; an array, a collection or a map is every candidate; a provider is UNKNOWN, since which of its
 * methods the code calls decides. Any other type is a single bean of that type. A field that holds one of them holds
 * that object, not a bean, so {@code targets(c)} doesn't unwrap it. Where Spring's choice is empty, {@code targets(c)}
 * has no target, UNKNOWN, saying so ({@link Choice#none}).
 *
 * <p>Each of the following rules is read in 5.3.31, 6.2.19 and 7.1.0's sources and checked in real Spring: an
 * {@code Optional}'s or a provider's type argument is resolved as Spring's nested descriptor is, so an array,
 * collection or map inside one is unwrapped ({@code Optional<List<T>>}: every candidate); a bounded wildcard element
 * ({@code List<? extends T>}) by its bound; a {@code SortedSet} or {@code NavigableSet} of beans that aren't
 * {@code Comparable} fails to start (a {@code TreeSet}); a required collection, map or array with nothing to collect
 * fails to start; the other family's {@code @Resource} and {@code @Inject} (javax on 7.x, jakarta on 5.3) is no
 * injection point ({@link #unprocessed}); an {@code @Autowired(required = false)} method's parameters, and a
 * {@code @Nullable} point, are optional, and such a method isn't called where one of its parameters gets nothing
 * ({@code NULLABLE_ARGUMENT_KEEPS_CALL} from 6.1); a raw class inside a type argument doesn't match in the strict pass.
 * {@link Choice#none} also says why an {@code Optional}, a provider or a collection holds no bean, which
 * {@code targets(c)} gives for a call through its value.
 *
 * <p>Each combination of conditional candidates is read as a configuration of its own: conditions that move together,
 * such as two beans under one profile, are read as if independent, which may add a configuration that can't happen (a
 * further "may", or an UNKNOWN). Past {@value #MAX_CONDITIONAL} conditional candidates the choice is UNKNOWN.
 */
public final class Autowiring {
    /**
     * {@code candidates(i)}: the beans Spring injects at an injection point, under the statement's assumptions. TRUE with
     * one bean that is always registered; with several, TRUE with an {@code AMBIGUOUS} note where each is the one in
     * some configuration; UNKNOWN, saying why, where Spring's choice isn't read or depends on a conditional bean.
     */
    public static final Fn1<Injection, List<Bean>> CANDIDATES = Fn1.of("candidates", ListType.of(Bean.TYPE), "injection", Injection.TYPE,
            Autowiring::candidates);

    /** Past this many conditional candidates, the configurations aren't enumerated. */
    static final int MAX_CONDITIONAL = 10;

    private static final Object MEMO = new Object();
    /** JDK types, not Spring's: {@code @Inherited}, which carries a class's annotation to its subclasses. */
    private static final TypeName INHERITED = TypeName.of("java.lang.annotation.Inherited");
    /** JDK types: the interfaces {@code resolveMultipleBeans} tests a point's type against, by the version's rows. */
    private static final TypeName COLLECTION = TypeName.of("java.util.Collection");
    private static final TypeName MAP = TypeName.of("java.util.Map");
    private static final TypeName STRING = TypeName.of("java.lang.String");
    /** The collection and map interfaces Spring's {@code CollectionFactory} makes, which the collected beans are converted to. */
    private static final Set<TypeName> CONVERTIBLE = Set.of(TypeName.of("java.util.Collection"), TypeName.of("java.util.List"),
            TypeName.of("java.util.Set"), TypeName.of("java.util.SortedSet"), TypeName.of("java.util.NavigableSet"), TypeName.of("java.util.Map"),
            TypeName.of("java.util.SortedMap"), TypeName.of("java.util.NavigableMap"));
    private static final Set<TypeName> STANDARD_COLLECTIONS = Set.of(COLLECTION, TypeName.of("java.util.Set"), TypeName.of("java.util.List"));
    /**
     * JDK types: the interfaces Spring's {@code CollectionFactory.createCollection} makes a
     * {@code TreeSet} for (5.3.31, 6.2.19, 7.1.0 alike), which holds only {@code Comparable} elements.
     */
    private static final Set<TypeName> SORTED_SETS = Set.of(TypeName.of("java.util.SortedSet"), TypeName.of("java.util.NavigableSet"));
    private static final TypeName COMPARABLE = TypeName.of("java.lang.Comparable");

    /**
     * An injection point as Spring's {@code DependencyDescriptor} sees it.
     *
     * @param owner   the bean it injects into, for the self-reference rule; empty where none is known
     * @param element the field or parameter, whose annotations are its qualifiers
     * @param method  the method or constructor of a parameter, whose own annotations are qualifiers too where it is a
     *                constructor or returns {@code void}
     * @param type    its generic type
     * @param name    its name where Spring can read it (a field's always; a parameter's as {@code parameterNameDiscovery} says)
     * @param label   what evidence calls it, {@code Owner.field} or {@code parameter 0 of Owner#new(..)}
     * @param ignored where Spring injects nothing at all there, why: an annotation of the family the version's
     *                post-processor doesn't read ({@link #unprocessed})
     */
    public record Point(Optional<Bean> owner, Annotated element, Optional<MethodRef> method, GenericType type, Optional<String> name,
            boolean required, String label, Location at, Optional<Resource> resource, Optional<String> ignored) {
        public Point(Optional<Bean> owner, Annotated element, Optional<MethodRef> method, GenericType type, Optional<String> name,
                boolean required, String label, Location at, Optional<Resource> resource) {
            this(owner, element, method, type, name, required, label, at, resource, Optional.empty());
        }
    }

    /**
     * A {@code @Resource} point: the bean name Spring looks up first, whether it is the default (the field's
     * name, or the setter's property's), which alone falls back to the type, and, where Spring doesn't resolve it as a bean
     * by name and type ({@code lookup}, {@code mappedName}, {@code type}, a placeholder), why it isn't read.
     */
    public record Resource(String name, boolean defaultName, Optional<String> unread) {
    }

    /**
     * What Spring injects: the beans, and, where the choice isn't known, why ({@code undecided}). {@code branch}:
     * several, each injected in some configuration. {@code how}: what made the choice, for evidence. {@code wrapped}:
     * the point holds an {@code Optional}, a provider or a collection of them, not a bean. {@code none}: where Spring's
     * choice is known and empty, why no bean is injected (no bean qualifies, or none is of the type and the point is
     * optional), which {@code targets(c)} gives as its reason instead of the class hierarchy's list; empty where a
     * library's bean of the type may be injected in the application's place (a required point no application bean is of
     * the type). Also where an {@code Optional} is empty, a provider gives no bean, a collection or array is null
     * (optional, nothing to collect), or an optional method isn't called.
     */
    public record Choice(List<Bean> beans, Optional<String> undecided, boolean branch, List<String> how, boolean wrapped,
            Optional<String> none) {
        public Choice {
            beans = List.copyOf(beans);
            how = List.copyOf(how);
        }

        Choice(List<Bean> beans, Optional<String> undecided, boolean branch, List<String> how, boolean wrapped) {
            this(beans, undecided, branch, how, wrapped, Optional.empty());
        }
    }

    private enum Shape { SINGLE, OPTIONAL, MULTIPLE, PROVIDER }

    private final FactAccess facts;
    private final CodeIndex index;
    private final MergedAnnotations annotations;
    private final List<Bean> beans;
    private final Set<String> qualifierTypes;
    private final Set<String> primary;
    private final Set<String> fallback;
    private final Set<String> beanAnnotation;
    private final Set<String> priority;
    private final Set<String> optional;
    private final Set<String> providers;
    private final Set<String> factoryBeans;
    private final Set<String> lazy;
    private final Set<String> resourceTypes;
    /** The {@code @Resource} spellings Spring may process, where the Framework version isn't known. */
    private final Set<String> maybeResourceTypes;
    private final Set<String> autowired;
    /** The {@code @Inject} spellings the version processes; and those on the classpath it doesn't, with their reader. */
    private final Set<String> injectTypes;
    private final Set<String> resourceFamily;
    private final Map<String, String> unprocessed = new java.util.HashMap<>();
    private final Set<String> values;
    private final List<Fact<AutowireRule>> rules;
    /** The version's steps, filters and matching rules ({@code autowireRule}). */
    private final Set<Step> steps;
    private final Set<ParamInfo.NameSource> nameSources = new HashSet<>();
    private final Map<Bean, Fact<Optional<Long>>> priorities = new ConcurrentHashMap<>();
    private final Map<List<Object>, Choice> chosen = new ConcurrentHashMap<>();

    private Autowiring(FactAccess facts) {
        this.facts = facts;
        this.index = facts.scan().require(CodeIndex.class);
        this.annotations = SpringAnnotations.of(facts);
        this.beans = facts.rows(BeanFacts.BEAN).stream().filter(fact -> fact.truth() != Tri.FALSE).map(Fact::value).toList();
        this.qualifierTypes = Enabled.names(facts.scan(), SpringFramework.QUALIFIER, JakartaEe.INJECT_QUALIFIER);
        this.primary = Enabled.names(facts.scan(), SpringFramework.PRIMARY);
        this.fallback = Enabled.names(facts.scan(), SpringFramework.FALLBACK);
        this.beanAnnotation = Enabled.names(facts.scan(), SpringFramework.BEAN);
        this.priority = Enabled.names(facts.scan(), JakartaEe.PRIORITY);
        this.optional = Set.of("java.util.Optional");
        this.providers = Enabled.names(facts.scan(), SpringFramework.OBJECT_PROVIDER, JakartaEe.PROVIDER);
        this.factoryBeans = Enabled.names(facts.scan(), SpringFramework.FACTORY_BEAN);
        this.lazy = Enabled.names(facts.scan(), SpringFramework.LAZY);
        // The family the version's CommonAnnotationBeanPostProcessor processes, not every one present.
        this.resourceTypes = Enabled.processed(facts.scan(), Tri.TRUE, JakartaEe.RESOURCE);
        Set<String> maybe = new java.util.TreeSet<>(Enabled.processed(facts.scan(), Tri.UNKNOWN, JakartaEe.RESOURCE));
        maybe.removeAll(resourceTypes);
        this.maybeResourceTypes = Set.copyOf(maybe);
        this.autowired = Enabled.names(facts.scan(), SpringFramework.AUTOWIRED);
        this.injectTypes = Enabled.processed(facts.scan(), Tri.TRUE, JakartaEe.INJECT);
        this.resourceFamily = Enabled.names(facts.scan(), JakartaEe.RESOURCE);
        Set<String> maybeInject = Enabled.processed(facts.scan(), Tri.UNKNOWN, JakartaEe.INJECT);
        resourceFamily.stream().filter(name -> !resourceTypes.contains(name) && !maybeResourceTypes.contains(name))
                .forEach(name -> unprocessed.put(name, "CommonAnnotationBeanPostProcessor"));
        Enabled.names(facts.scan(), JakartaEe.INJECT).stream().filter(name -> !injectTypes.contains(name) && !maybeInject.contains(name))
                .forEach(name -> unprocessed.put(name, "AutowiredAnnotationBeanPostProcessor"));
        this.values = Enabled.names(facts.scan(), SpringFramework.VALUE);
        // What resolveMultipleBeans unwraps, and how candidates are found, are the version's autowireRule rows.
        this.rules = facts.rows(BeanFacts.AUTOWIRE_RULE).stream().filter(fact -> fact.truth() != Tri.FALSE)
                .sorted(Comparator.comparingLong(fact -> fact.value().position())).toList();
        this.steps = rules.stream().map(rule -> rule.value().step()).collect(Collectors.toCollection(() -> java.util.EnumSet.noneOf(Step.class)));
        facts.rows(Bindings.PARAMETER_NAME_DISCOVERY).stream().filter(fact -> fact.truth() == Tri.TRUE)
                .forEach(fact -> nameSources.add(fact.value().from()));
    }

    /** The scan's, built once: what it reads doesn't depend on a statement's assumptions, which the caller passes. */
    public static Autowiring of(FactAccess facts) {
        FactAccess scan = Queries.context(facts.scan());
        return scan.memo(MEMO, () -> new Autowiring(scan));
    }

    private static Fact<List<Bean>> candidates(Injection injection, FunctionContext context) {
        Autowiring autowiring = of(context);
        Map<Bean, Fact<Tri>> enabled = new ConcurrentHashMap<>();
        Function<Bean, Fact<Tri>> on = bean -> enabled.computeIfAbsent(bean, key -> Enabled.of(key, context, context.assumptions()));
        Optional<Point> point = autowiring.point(injection);
        if (point.isEmpty()) {
            return Fact.<List<Bean>>of(List.of()).withTruth(Tri.UNKNOWN).because(new Evidence("the injection point " + injection.member()
                    + " can't be found in the code", injection.source()));
        }
        if (injection.value().isPresent()) {
            // Spring injects what a @Value expression gives, not a bean by type.
            return Fact.<List<Bean>>of(List.of()).withTruth(Tri.UNKNOWN).because(new Evidence(point.get().label() + " is injected with @Value(\""
                    + injection.value().get() + "\"): Spring injects the value of its expression, not a bean by type, which resolve(i.value) "
                    + "and evaluate(i.value) read", injection.source()));
        }
        Choice choice = autowiring.choose(point.get(), bean -> on.apply(bean).value(), true);
        if (autowiring.lazy(point.get()) && choice.beans().isEmpty() && (choice.undecided().isPresent() || point.get().required())) {
            // ContextAnnotationAutowireCandidateResolver injects a proxy that resolves the point when first used: Spring
            // starts, and a point no bean fits fails at that use.
            return Fact.<List<Bean>>of(List.of()).withTruth(Tri.UNKNOWN).because(new Evidence(point.get().label() + " is @Lazy: Spring injects a "
                    + "lazy-resolution proxy and starts; the proxy looks the bean up when it is first used, which "
                    + choice.undecided().map(why -> "isn't read here (" + why + ")")
                            .orElse("fails (NoSuchBeanDefinitionException), as no application bean fits, unless a bean the scan doesn't read "
                                    + "(a library's) does"), point.get().at()));
        }
        return autowiring.fact(choice, point.get(), on);
    }

    /**
     * Whether Spring injects a lazy-resolution proxy at {@code point} ({@code ContextAnnotationAutowireCandidateResolver
     * .isLazy}): {@code @Lazy} (or an annotation meta-annotated with it) with {@code value} true on the field or
     * parameter, or on a constructor or void method whose parameter it is.
     */
    boolean lazy(Point point) {
        List<Annotated> elements = new ArrayList<>(List.of(point.element()));
        point.method().filter(method -> method.name().equals("<init>") || method.descriptor().endsWith(")V"))
                .ifPresent(method -> elements.add(new Annotated.OnMethod(method)));
        return elements.stream().anyMatch(element -> annotations.findAny(element, lazy, Search.DIRECT)
                .map(merged -> merged.bool("value").orElse(true)).orElse(false));
    }

    /** A choice as a fact: its beans, UNKNOWN where undecided, a branch TRUE with its note, one or every bean as sure as it is registered. */
    public Fact<List<Bean>> fact(Choice choice, Point point, Function<Bean, Fact<Tri>> enabled) {
        Fact<List<Bean>> result = Fact.of(choice.beans());
        for (String line : choice.how()) {
            result = result.because(new Evidence(line, point.at()));
        }
        if (choice.undecided().isPresent()) {
            return result.withTruth(Tri.UNKNOWN).because(new Evidence(choice.undecided().get(), point.at()));
        }
        if (choice.beans().isEmpty() && !choice.wrapped() && point.required()) {
            return result.withTruth(Tri.UNKNOWN).because(new Evidence("no application bean can be injected into " + point.label()
                    + ": Spring fails to start unless a bean the scan doesn't read (a library's) fits", point.at()));
        }
        if (choice.branch()) {
            return result.because(new Evidence(ambiguous(choice.beans(), point.label(), Optional.empty()), point.at()));
        }
        for (Bean bean : choice.beans()) {
            Fact<Tri> on = enabled.apply(bean);
            if (on.value() != Tri.TRUE) {
                result = result.and(on.withValue(result.value()));
            }
        }
        return result;
    }

    /**
     * The note a call through a point with several possible beans carries: an
     * {@linkplain dev.crain.bjteprobe.core.Evidence#ambiguous ambiguity}. Where they are a branch, which one serves
     * the call depends on their conditions; else on what {@code undecided} says.
     */
    public static String ambiguous(List<Bean> candidates, String label, Optional<String> undecided) {
        return Evidence.AMBIGUOUS + candidates.size() + " beans could be injected into " + label + " ("
                + candidates.stream().map(Bean::name).collect(Collectors.joining(", ")) + "); which one serves the call depends on "
                + undecided.orElse("their conditions");
    }

    // ---- Points ----

    /** An {@code injection} row's point. */
    public Optional<Point> point(Injection injection) {
        if (!(injection.source() instanceof Location.InCode at)) {
            return Optional.empty();
        }
        TypeName owner = TypeName.of(at.className());
        if (injection.kind() == Injection.Kind.FIELD) {
            return Optional.of(field(Optional.of(injection.bean()), owner, injection.member(), injection.type(), injection.required()));
        }
        Optional<MethodInfo> method = index.type(owner).flatMap(type -> type.methods().stream()
                .filter(each -> each.key().render().equals(at.member())).findFirst());
        return method.map(found -> parameter(Optional.of(injection.bean()), found.ref(), injection.index(), injection.required()));
    }

    /** A field's point. */
    public Point field(Optional<Bean> owner, TypeName declaring, String name, GenericType type, boolean required) {
        Annotated element = new Annotated.OnField(declaring, name);
        return new Point(owner, element, Optional.empty(), type, Optional.of(name), required, declaring.simpleName() + "." + name,
                Location.member(declaring.binaryName(), name), resource(element, name));
    }

    /** A parameter's point, its name as {@code parameterNameDiscovery} says Spring reads it. */
    public Point parameter(Optional<Bean> owner, MethodRef method, int position, boolean required) {
        Optional<MethodInfo> info = index.type(method.owner()).flatMap(type -> type.method(method.key()));
        Optional<ParamInfo> param = info.filter(found -> position < found.params().size()).map(found -> found.params().get(position));
        GenericType type = param.map(found -> found.genericType().orElse(raw(found.type()))).orElseGet(() -> {
            List<JvmType> types = JvmType.parameters(method.descriptor());
            return position < types.size() ? raw(types.get(position)) : GenericType.raw(TypeName.OBJECT);
        });
        Optional<String> name = param.filter(found -> nameSources.contains(found.nameSource())).flatMap(ParamInfo::name);
        // A @Resource method's one parameter (CommonAnnotationBeanPostProcessor.buildResourceMetadata): looked up by the
        // method's name, or a setter's property's, as Introspector.decapitalize (5.3) and uncapitalizeAsProperty (6.x) make it.
        String property = method.name().startsWith("set") && method.name().length() > 3 ? decapitalize(method.name().substring(3)) : method.name();
        Optional<Resource> resource = position == 0 && !method.name().equals("<init>") && info.map(found -> found.params().size() == 1
                && !found.isStatic()).orElse(false) ? resource(new Annotated.OnMethod(method), property) : Optional.empty();
        return new Point(owner, new Annotated.OnParameter(method, position), Optional.of(method), type, name, required,
                "parameter " + position + " of " + CodeTypes.render(method), Location.member(method.owner().binaryName(), method.key().render()),
                resource);
    }

    /**
     * The {@code @Resource} on a field or method ({@code CommonAnnotationBeanPostProcessor.ResourceElement}):
     * its {@code name}, else {@code fallback}; what Spring doesn't look up as a bean by name and type is unread, saying why.
     */
    private Optional<Resource> resource(Annotated element, String fallback) {
        if (resourceTypes.isEmpty() && maybeResourceTypes.isEmpty()) {
            return Optional.empty();
        }
        Set<String> types = new java.util.TreeSet<>(resourceTypes);
        types.addAll(maybeResourceTypes);
        return annotations.findAny(element, types, Search.DIRECT).map(merged -> {
            String given = merged.string("name").orElse("");
            boolean defaultName = given.isEmpty();
            String name = defaultName ? fallback : given;
            String lookup = merged.string("lookup").filter(text -> !text.isEmpty()).or(() -> merged.string("mappedName")
                    .filter(text -> !text.isEmpty())).orElse("");
            Optional<String> unread = Optional.empty();
            if (!lookup.isEmpty()) {
                unread = Optional.of("@Resource(" + (merged.string("lookup").filter(text -> !text.isEmpty()).isPresent() ? "lookup" : "mappedName")
                        + " = \"" + lookup + "\") is looked up in JNDI, which isn't read");
            } else if (merged.value("type").orElse(null) instanceof AnnotationValue.ClassLit literal && literal.type() instanceof JvmType.Reference type
                    && !type.name().equals(TypeName.OBJECT)) {
                unread = Optional.of("@Resource(type = " + type.name().binaryName() + ".class) names the type to look up, which isn't read");
            } else if (name.contains("${")) {
                unread = Optional.of("@Resource(name = \"" + name + "\") holds a placeholder, which isn't resolved here");
            }
            if (!resourceTypes.contains(merged.type().binaryName())) {
                // Which family CommonAnnotationBeanPostProcessor processes is the version's.
                unread = Optional.of("@" + merged.type().binaryName() + " is processed only by some Framework versions, and the scan's "
                        + "isn't known");
            }
            return new Resource(name, defaultName, unread);
        });
    }

    /** {@code java.beans.Introspector.decapitalize}: the first letter lower case, unless the first two are both upper case. */
    private static String decapitalize(String name) {
        if (name.isEmpty() || name.length() > 1 && Character.isUpperCase(name.charAt(0)) && Character.isUpperCase(name.charAt(1))) {
            return name;
        }
        return Character.toLowerCase(name.charAt(0)) + name.substring(1);
    }

    /**
     * An {@code @Resource} or {@code @Inject} on {@code element} of the family the scan's Framework version doesn't
     * process (on the classpath, outside the version's range): Spring leaves it alone, so the element is no injection
     * point. Empty where there is none, or the version may process it.
     */
    public Optional<String> unprocessed(Annotated element) {
        for (Merged merged : annotations.all(element, Search.DIRECT)) {
            String type = merged.type().binaryName();
            if (merged.distance() == 0 && unprocessed.containsKey(type)) {
                return Optional.of("its @" + type + " isn't processed by this Framework version, whose " + unprocessed.get(type)
                        + " reads only " + processedFamily(type).stream().map(name -> "@" + name).collect(Collectors.joining(" and ")));
            }
        }
        return Optional.empty();
    }

    private List<String> processedFamily(String type) {
        // Every spelling in the version's range, on the classpath or not.
        dev.crain.bjteprobe.core.Symbol symbol = resourceFamily.contains(type) ? JakartaEe.RESOURCE : JakartaEe.INJECT;
        return symbol.candidates().stream().filter(candidate -> facts.scan().platform().in(candidate.component(), candidate.expected()) == Tri.TRUE)
                .map(dev.crain.bjteprobe.core.Candidate::name).distinct().sorted().toList();
    }

    /** The point a field of a bean class has, where no {@code injection} row names it: its type, unannotated. */
    public Point typeOnly(TypeName owner, String field, TypeName type) {
        return new Point(Optional.empty(), new Annotated.OnField(owner, field), Optional.empty(), GenericType.raw(type), Optional.empty(), true,
                owner.simpleName() + "." + field, Location.member(owner.binaryName(), field), Optional.empty());
    }

    private static GenericType raw(JvmType type) {
        return switch (type) {
            case JvmType.Reference reference -> GenericType.raw(reference.name());
            case JvmType.Array array -> new GenericType.ArrayOf(raw(array.component()));
            case JvmType.Primitive primitive -> new GenericType.Primitive(primitive);
        };
    }

    // ---- The choice ----

    /**
     * The beans Spring injects at {@code point}, given whether each is registered ({@code enabled}). With
     * {@code unwrap}, an {@code Optional}, provider, array, collection or map is read for the beans it holds; without,
     * the point is read as holding a bean of its own type ({@code targets(c)}: a call on the field runs on that object).
     */
    public Choice choose(Point point, Function<Bean, Tri> enabledness, boolean unwrap) {
        Map<Bean, Tri> known = new java.util.HashMap<>();
        Function<Bean, Tri> enabled = bean -> known.computeIfAbsent(bean, enabledness);
        // Memoised per point, unwrapping, and whether each bean of the point's class may exist: what the choice reads of
        // the statement's assumptions. A @Resource point's by-name lookup reads every bean.
        TypeName erasure = point.type().erasure().orElse(TypeName.OBJECT);
        List<Object> key = new ArrayList<>(List.of(point, unwrap));
        for (Bean bean : beans) {
            if (unwrap || point.resource().isPresent() || index.hierarchy().isSubtype(bean.beanClass(), erasure) == Tri.TRUE) {
                key.add(enabled.apply(bean));
            }
        }
        Choice found = chosen.get(key);
        if (found == null) {
            // Not computeIfAbsent: an optional method's point reads its siblings' choices, which may be memoised too.
            found = compute(point, enabled, unwrap, true);
            Choice raced = chosen.putIfAbsent(key, found);
            found = raced != null ? raced : found;
        }
        return found;
    }

    private Choice compute(Point point, Function<Bean, Tri> enabled, boolean unwrap, boolean siblings) {
        List<String> how = new ArrayList<>();
        if (point.ignored().isPresent()) {
            return new Choice(List.of(), Optional.empty(), false, how, false, Optional.of("Spring injects nothing into " + point.label() + ": "
                    + point.ignored().get() + ", so it stays as construction leaves it (null), and the call runs nothing, unless a bean the "
                    + "scan doesn't read (a library's) fits"));
        }
        if (point.element() instanceof Annotated.OnField field && index.type(field.owner()).flatMap(type -> type.fields().stream()
                .filter(each -> each.name().equals(field.name())).findFirst()).map(found -> found.flags().contains(java.lang.reflect.AccessFlag.STATIC))
                .orElse(false)) {
            // AutowiredAnnotationBeanPostProcessor skips a static field (it stays as the class sets
            // it); CommonAnnotationBeanPostProcessor refuses a static @Resource field (Spring fails to start).
            return new Choice(List.of(), Optional.of(point.resource().isPresent()
                    ? point.label() + " is a static field: @Resource isn't supported there, so Spring fails to start"
                    : point.label() + " is a static field, which Spring doesn't inject: it holds what the class stores in it"), false, how, false);
        }
        if (siblings) {
            Optional<Choice> skipped = skipped(point, enabled).or(() -> unusedConstructor(point, enabled));
            if (skipped.isPresent()) {
                return skipped.get();
            }
        }
        if (point.resource().isPresent()) {
            Optional<Choice> byName = byName(point, point.resource().get(), enabled, unwrap, how);
            if (byName.isPresent()) {
                return byName.get();
            }
        }
        return byType(point, enabled, unwrap, how);
    }

    /**
     * {@code AutowiredMethodElement.resolveMethodArguments} calls an {@code @Autowired(required = false)} method only
     * where every parameter gets a value: where another parameter gets none ({@code null}: no bean, for certain),
     * Spring doesn't call it, so this one gets nothing either. From 6.1 a parameter that is itself optional
     * ({@code @Nullable}) gets {@code null} without that ({@code NULLABLE_ARGUMENT_KEEPS_CALL}). Empty where Spring may
     * call the method; UNKNOWN, saying why, where whether it does isn't read.
     */
    private Optional<Choice> skipped(Point point, Function<Bean, Tri> enabled) {
        if (!(point.element() instanceof Annotated.OnParameter parameter) || point.method().isEmpty() || point.method().get().name().equals("<init>")) {
            return Optional.empty();
        }
        MethodRef method = point.method().get();
        boolean optionalMethod = annotations.findAny(new Annotated.OnMethod(method), autowired, Search.DIRECT)
                .flatMap(merged -> merged.bool("required")).orElse(true) == Boolean.FALSE;
        Optional<MethodInfo> info = index.type(method.owner()).flatMap(type -> type.method(method.key()));
        if (!optionalMethod || info.isEmpty() || info.get().params().size() < 2) {
            return Optional.empty();
        }
        for (int other = 0; other < info.get().params().size(); other++) {
            if (other == parameter.index()) {
                continue;
            }
            Point sibling = parameter(point.owner(), method, other, false);
            if (sibling.type().erasure().map(type -> optional.contains(type.binaryName()) || providers.contains(type.binaryName())).orElse(false)
                    || steps.contains(Step.NULLABLE_ARGUMENT_KEEPS_CALL) && nullable(sibling.element())
                    || annotations.findAny(sibling.element(), values, Search.DIRECT).isPresent()) {
                // An Optional or a provider is never null; a @Nullable parameter's null doesn't stop the call from 6.1; a
                // @Value parameter gets its expression's value, not read here (and not a bean).
                continue;
            }
            Choice choice = compute(sibling, enabled, true, false);
            String label = sibling.label();
            if (choice.undecided().isPresent()) {
                return Optional.of(new Choice(List.of(), Optional.of("whether Spring calls " + CodeTypes.render(method) + " isn't known: it is "
                        + "@Autowired(required = false), so Spring calls it only where every parameter gets a bean, and what " + label
                        + " gets isn't known (" + choice.undecided().get() + ")"), false, List.of(), false));
            }
            if (choice.beans().isEmpty()) {
                return Optional.of(new Choice(List.of(), Optional.empty(), false, List.of(), false, Optional.of("Spring injects nothing into "
                        + point.label() + ": it doesn't call " + CodeTypes.render(method) + ", which is @Autowired(required = false), as " + label
                        + " gets no bean" + choice.none().map(why -> " (" + why + ")").orElse("") + "; what it would set keeps the value "
                        + "construction gave it, unless a bean the scan doesn't read (a library's) fits")));
            }
            if (choice.beans().stream().allMatch(bean -> enabled.apply(bean) != Tri.TRUE)) {
                return Optional.of(new Choice(List.of(), Optional.of("whether Spring calls " + CodeTypes.render(method) + " depends on whether "
                        + names(choice.beans()) + ", which " + label + " gets, is registered: it is @Autowired(required = false), so Spring "
                        + "calls it only where every parameter gets a bean"), false, List.of(), false));
            }
        }
        return Optional.empty();
    }

    /**
     * Of several {@code @Autowired(required = false)} constructors, Spring uses one: {@code ConstructorResolver
     * .autowireConstructor} tries them public first, then those with more parameters first
     * ({@code AutowireUtils.sortConstructors}), and takes the first whose every parameter it can satisfy. A point of a
     * constructor Spring doesn't use gets nothing: one it tries first takes more parameters and is satisfied, or another
     * parameter of this one gets no bean. UNKNOWN, saying why, where that isn't read, or where two constructors it may
     * satisfy take as many parameters (Spring then compares their type difference weights). Empty where Spring uses this
     * constructor, or where it isn't one of several optional ones.
     */
    private Optional<Choice> unusedConstructor(Point point, Function<Bean, Tri> enabled) {
        if (!(point.element() instanceof Annotated.OnParameter parameter) || point.method().isEmpty()
                || !point.method().get().name().equals("<init>")) {
            return Optional.empty();
        }
        MethodRef constructor = point.method().get();
        List<MethodInfo> candidates = index.type(constructor.owner()).map(type -> type.methods().stream()
                .filter(method -> method.isConstructor() && !method.isSynthetic())
                .filter(method -> annotations.findAny(new Annotated.OnMethod(method.ref()), autowired, Search.DIRECT).isPresent()).toList())
                .orElse(List.of());
        boolean optionalCandidates = candidates.size() > 1 && candidates.stream().allMatch(method -> annotations
                .findAny(new Annotated.OnMethod(method.ref()), autowired, Search.DIRECT).flatMap(merged -> merged.bool("required")).orElse(true)
                == Boolean.FALSE);
        Optional<MethodInfo> own = candidates.stream().filter(method -> method.ref().equals(constructor)).findFirst();
        if (!optionalCandidates || own.isEmpty()) {
            return Optional.empty();
        }
        List<MethodInfo> order = new ArrayList<>(candidates);
        order.sort(Comparator.comparing((MethodInfo method) -> !method.is(java.lang.reflect.AccessFlag.PUBLIC))
                .thenComparing(method -> -method.params().size()));
        String rendered = CodeTypes.render(constructor);
        int count = own.get().params().size();
        boolean before = true;
        for (MethodInfo other : order) {
            if (other.ref().equals(constructor)) {
                before = false;
                continue;
            }
            if (!before && other.params().size() < count) {
                continue;
            }
            Satisfied satisfied = satisfied(point.owner(), other, enabled);
            String name = CodeTypes.render(other.ref());
            if (satisfied.answer() == Tri.UNKNOWN) {
                return Optional.of(new Choice(List.of(), Optional.of("which of " + point.owner().map(Bean::name).orElse("the bean") + "'s "
                        + "@Autowired(required = false) constructors Spring uses isn't known: it takes the greediest it can satisfy, and whether "
                        + "it can satisfy " + name + " isn't known (" + satisfied.why() + ")"), false, List.of(), false));
            }
            if (satisfied.answer() == Tri.TRUE) {
                if (before && other.params().size() > count) {
                    return Optional.of(new Choice(List.of(), Optional.empty(), false, List.of(), false, Optional.of("Spring injects nothing into "
                            + point.label() + ": of the @Autowired(required = false) constructors it uses " + name + ", which it tries first "
                            + "(more parameters) and can satisfy, not " + rendered)));
                }
                return Optional.of(new Choice(List.of(), Optional.of("whether Spring uses " + rendered + " or " + name + " isn't known: it "
                        + "may satisfy both, and compares their parameters' type difference weights"), false, List.of(), false));
            }
        }
        Satisfied rest = satisfied(point.owner(), own.get(), enabled, parameter.index());
        if (rest.answer() == Tri.UNKNOWN) {
            return Optional.of(new Choice(List.of(), Optional.of("whether Spring uses " + rendered + " isn't known: it is one of several "
                    + "@Autowired(required = false) constructors, used only where Spring can satisfy each parameter (" + rest.why() + ")"), false,
                    List.of(), false));
        }
        if (rest.answer() == Tri.FALSE) {
            return Optional.of(new Choice(List.of(), Optional.empty(), false, List.of(), false, Optional.of("Spring injects nothing into "
                    + point.label() + ": it doesn't use " + rendered + ", one of several @Autowired(required = false) constructors, as "
                    + rest.why() + ", unless a bean the scan doesn't read (a library's) fits")));
        }
        return Optional.empty();
    }

    /** Whether Spring can satisfy every parameter of a constructor (but {@code skip}), and why not. */
    private record Satisfied(Tri answer, String why) {
    }

    private Satisfied satisfied(Optional<Bean> owner, MethodInfo constructor, Function<Bean, Tri> enabled) {
        return satisfied(owner, constructor, enabled, -1);
    }

    private Satisfied satisfied(Optional<Bean> owner, MethodInfo constructor, Function<Bean, Tri> enabled, int skip) {
        Satisfied answer = new Satisfied(Tri.TRUE, "");
        for (int each = 0; each < constructor.params().size(); each++) {
            if (each == skip) {
                continue;
            }
            Point sibling = parameter(owner, constructor.ref(), each, false);
            if (sibling.type().erasure().map(type -> optional.contains(type.binaryName()) || providers.contains(type.binaryName())).orElse(false)
                    || steps.contains(Step.NULLABLE_ARGUMENT_KEEPS_CALL) && nullable(sibling.element())
                    || annotations.findAny(sibling.element(), values, Search.DIRECT).isPresent()) {
                continue;
            }
            Choice choice = compute(sibling, enabled, true, false);
            if (choice.undecided().isPresent()) {
                answer = new Satisfied(Tri.UNKNOWN, "what " + sibling.label() + " gets isn't known: " + choice.undecided().get());
            } else if (choice.beans().isEmpty()) {
                return new Satisfied(Tri.FALSE, sibling.label() + " gets no bean");
            } else if (answer.answer() == Tri.TRUE && choice.beans().stream().allMatch(bean -> enabled.apply(bean) != Tri.TRUE)) {
                answer = new Satisfied(Tri.UNKNOWN, "whether " + names(choice.beans()) + ", which " + sibling.label() + " gets, is registered "
                        + "isn't known");
            }
        }
        return answer;
    }

    private boolean nullable(Annotated element) {
        return nullable(index, element);
    }

    /**
     * {@code DependencyDescriptor.isRequired} and {@code MethodParameter.isOptional}'s {@code hasNullableAnnotation}:
     * an annotation named {@code Nullable}, of any package, written on the field or parameter, read by reflection (so
     * Spring's own {@code org.springframework.lang.Nullable} too, which its merged annotations filter out), makes the
     * point optional (5.3.31, 6.2.19). 7.1.0's {@code Nullness} reads the same, and a JSpecify type-use
     * {@code @Nullable} besides. Not handled: a type-use {@code @Nullable}, which the code model doesn't read.
     */
    public static boolean nullable(CodeIndex index, Annotated element) {
        List<dev.crain.bjteprobe.code.AnnotationInfo> written = switch (element) {
            case Annotated.OnField field -> index.type(field.owner()).flatMap(type -> type.field(field.name()))
                    .map(dev.crain.bjteprobe.code.FieldInfo::annotations).orElse(List.of());
            case Annotated.OnParameter parameter -> index.type(parameter.method().owner()).flatMap(type -> type.method(parameter.method().key()))
                    .filter(method -> parameter.index() < method.params().size()).map(method -> method.params().get(parameter.index()).annotations())
                    .orElse(List.of());
            default -> List.of();
        };
        return written.stream().anyMatch(annotation -> annotation.runtimeVisible() && annotation.type().simpleName().equals("Nullable"));
    }

    /**
     * {@code @Resource}: {@code CommonAnnotationBeanPostProcessor.autowireResource} looks the name up as a bean name
     * first ({@code resolveBeanByName}, which reads neither qualifiers nor {@code @Primary}), and only a default name
     * no bean has falls back to the type ({@code resolveDependency}). Empty where it falls back; UNKNOWN, saying why,
     * where what it does isn't read (JNDI, {@code type}, a placeholder, a version with no {@code RESOURCE_BY_NAME}
     * row).
     */
    private Optional<Choice> byName(Point point, Resource resource, Function<Bean, Tri> enabled, boolean unwrap, List<String> how) {
        if (!steps.contains(Step.RESOURCE_BY_NAME)) {
            return Optional.of(new Choice(List.of(), Optional.of("how Spring resolves the @Resource on " + point.label()
                    + " isn't known for this Framework version (no autowireRule)"), false, how, false));
        }
        if (resource.unread().isPresent()) {
            return Optional.of(new Choice(List.of(), Optional.of(point.label() + "'s " + resource.unread().get()), false, how, false));
        }
        String name = resource.name();
        List<Bean> named = beans.stream().filter(bean -> enabled.apply(bean) != Tri.FALSE && names(bean).contains(name)).toList();
        if (named.size() > 1) {
            return Optional.of(new Choice(named, Optional.of(named.size() + " beans are named " + name + " (" + named.stream()
                    .map(bean -> bean.declaredBy().simpleName()).collect(Collectors.joining(", ")) + "), and which one Spring registers isn't read"),
                    false, how, false));
        }
        if (named.isEmpty()) {
            if (!resource.defaultName()) {
                return Optional.of(new Choice(List.of(), Optional.of("no application bean is named " + name + ": Spring fails to start unless a "
                        + "bean the scan doesn't read has that name (@Resource looks a name it is given up by name only)"), false, how, false));
            }
            how.add("no bean is named " + name + ", so Spring injects " + point.label() + " by type (@Resource's fallback)");
            return Optional.empty();
        }
        Bean bean = named.getFirst();
        GenericType.Declared wanted = point.type() instanceof GenericType.Declared declared ? declared : null;
        Tri fits = wanted == null ? Tri.UNKNOWN : index.hierarchy().isSubtype(bean.beanClass(), wanted.name());
        if (fits != Tri.TRUE && wanted != null && bean.kind() == Bean.Kind.BEAN_METHOD) {
            // Spring checks the object (getBean(name, type)), which may be a subclass of a @Bean method's declared type.
            Fact<TypeName> made = BeanOrder.objectClass(bean, facts);
            fits = made.truth() == Tri.TRUE && made.value() != null ? index.hierarchy().isSubtype(made.value(), wanted.name()) : Tri.UNKNOWN;
        }
        if (fits == Tri.FALSE) {
            return Optional.of(new Choice(List.of(), Optional.of("the bean named " + name + " isn't a " + point.type().render() + ": Spring fails to "
                    + "start (@Resource looks " + point.label() + " up by name, and the bean isn't of its type)"), false, how, false));
        }
        if (fits == Tri.UNKNOWN) {
            return Optional.of(new Choice(List.of(bean), Optional.of("whether the bean named " + name + " is a " + point.type().render()
                    + " isn't known, and Spring fails to start where it isn't (@Resource looks " + point.label() + " up by name)"), false, how, false));
        }
        how.add("Spring injects " + bean.name() + " into " + point.label() + " by name: @Resource looks " + (resource.defaultName() ? point.method().isPresent() ? "its method's property name" : "its name"
                : "the name it is given") + ", " + name + ", up as a bean name first");
        if (!resource.defaultName() || enabled.apply(bean) == Tri.TRUE) {
            // A conditional bean looked up by a name given: where it isn't registered Spring fails to start, so the bean is
            // injected as surely as it is registered (its condition the evidence, as for a lone candidate).
            return Optional.of(new Choice(List.of(bean), Optional.empty(), false, how, false));
        }
        // A conditional bean by the default name: it where it is registered, else Spring's choice by type.
        Choice typed = byType(point, enabled, unwrap, new ArrayList<>(how));
        Set<Bean> either = new LinkedHashSet<>(List.of(bean));
        either.addAll(typed.beans());
        return Optional.of(new Choice(List.copyOf(either), Optional.of("whether bean " + name + " is registered decides " + point.label()
                + "'s bean: by name where it is, by type where it isn't"), false, typed.how(), typed.wrapped()));
    }

    /** {@code resolveDependency}: Spring's choice by the point's type, its qualifiers and the version's steps. */
    private Choice byType(Point point, Function<Bean, Tri> enabled, boolean unwrap, List<String> how) {
        return byType(point, enabled, unwrap, Shape.SINGLE, how);
    }

    /**
     * {@code outer}: {@code SINGLE} for the point itself; {@code OPTIONAL} or {@code PROVIDER} for what an
     * {@code Optional} or a provider holds ({@code createOptionalDependency} and {@code DependencyObjectProvider}
     * resolve a nested, optional descriptor through {@code doResolveDependency}, which unwraps an array, collection or
     * map there as at the point itself: {@code Optional<List<T>>} is every candidate).
     */
    private Choice byType(Point point, Function<Bean, Tri> enabled, boolean unwrap, Shape outer, List<String> how) {
        Shape shape = Shape.SINGLE;
        GenericType element = point.type();
        List<String> undecided = new ArrayList<>();
        if (unwrap) {
            switch (element) {
                case GenericType.ArrayOf array -> {
                    if (steps.contains(Step.MULTIPLE_ARRAY)) {
                        shape = Shape.MULTIPLE;
                        element = array.component();
                    } else {
                        undecided.add("whether Spring unwraps " + point.label() + "'s array isn't known for this Framework version (no autowireRule)");
                    }
                }
                case GenericType.Declared declared when outer == Shape.SINGLE && (optional.contains(declared.name().binaryName())
                        || providers.contains(declared.name().binaryName()))
                        // A provider's nested Optional (DependencyObjectProvider's optional flag) is an Optional too.
                        || outer == Shape.PROVIDER && optional.contains(declared.name().binaryName()) -> {
                    Shape holder = optional.contains(declared.name().binaryName()) ? Shape.OPTIONAL : Shape.PROVIDER;
                    Point inner = new Point(point.owner(), point.element(), point.method(), argument(declared, 0), point.name(), false, point.label(),
                            point.at(), Optional.empty());
                    return held(point, holder, byType(inner, enabled, true, holder, how));
                }
                case GenericType.Declared declared -> {
                    Optional<GenericType> unwrapped = multiple(point, declared, enabled, how, undecided);
                    if (unwrapped.isPresent()) {
                        shape = Shape.MULTIPLE;
                        element = unwrapped.get();
                    }
                }
                default -> {
                }
            }
        }
        if (shape == Shape.MULTIPLE && element instanceof GenericType.Wildcard wildcard && wildcard.bound() == GenericType.Wildcard.Bound.EXTENDS
                && wildcard.type().orElse(null) instanceof GenericType.Declared bound) {
            // resolveMultipleBeans resolves List<? extends F>'s element to its bound, F, and a
            // MultiElementDescriptor matches each bean against the wildcard, so by its bound.
            element = bound;
        }
        if (shape == Shape.MULTIPLE && steps.contains(Step.NAME_SHORTCUT) && undecided.isEmpty()) {
            Optional<Choice> shortcut = shortcut(point, enabled, how);
            if (shortcut.isPresent()) {
                return shortcut.get();
            }
        }
        boolean wrapped = shape != Shape.SINGLE;
        if (element instanceof GenericType.ArrayOf array && shape == Shape.SINGLE && undecided.isEmpty()
                && array.component().erasure().flatMap(index::type).filter(type -> type.origin() == dev.crain.bjteprobe.code.input.Origin.APPLICATION).isPresent()
                && beans.stream().noneMatch(bean -> bean.type().orElse(null) instanceof GenericType.ArrayOf)) {
            // An array matched as a type itself (after no bean was an element): no bean is an array.
            return new Choice(List.of(), Optional.empty(), false, how, wrapped, Optional.of(nothing(point, outer, "no application bean is a "
                    + point.type().render())));
        }
        if (!(element instanceof GenericType.Declared declared)) {
            return new Choice(List.of(), Optional.of(point.label() + "'s type " + point.type().render() + " doesn't name a class Spring "
                    + "matches beans to, which isn't read"), false, how, wrapped);
        }
        // findAutowireCandidates: the beans of the type, with generics (strictly, else in the fallback pass), that are
        // autowire candidates and qualify.
        List<Bean> typed = new ArrayList<>();
        Map<Bean, Generics> generic = new java.util.HashMap<>();
        boolean ofType = false;
        for (Bean bean : beans) {
            if (enabled.apply(bean) == Tri.FALSE) {
                continue;
            }
            Generics match;
            if (index.hierarchy().isSubtype(bean.beanClass(), declared.name()) == Tri.TRUE) {
                match = generics(bean, declared);
            } else {
                // A FactoryBean is a bean of its product's type too, under its own name (getBeanNamesForType); a
                // @Bean method's object, of its class once created.
                Optional<Generics> product = product(bean, declared, how).or(() -> created(bean, declared));
                if (product.isEmpty()) {
                    continue;
                }
                match = product.get();
            }
            ofType = true;
            if (match.strict() == Tri.FALSE && match.fallback() == Tri.FALSE) {
                how.add("bean " + bean.name() + " isn't a " + declared.render() + ": its type arguments differ");
                continue;
            }
            generic.put(bean, match);
            typed.add(bean);
        }
        // The point's own qualifiers, and a constructor's or void method's: 5.3 to 6.1 check both; 6.2 on, the method's only
        // where the point has none (QualifierAnnotationAutowireCandidateResolver.isAutowireCandidate).
        List<Merged> own = qualifiers(written(point.element()));
        boolean methodToo = point.method().map(method -> method.name().equals("<init>") || method.descriptor().endsWith(")V")).orElse(false);
        List<Merged> onMethod = methodToo ? qualifiers(written(new Annotated.OnMethod(point.method().get()))) : List.of();
        boolean methodOnlyIfUnqualified = steps.contains(Step.METHOD_QUALIFIERS_IF_UNQUALIFIED);
        List<Merged> qualifiers = new ArrayList<>(methodOnlyIfUnqualified && !own.isEmpty() ? own : concat(own, onMethod));
        List<Bean> matching = new ArrayList<>();
        Set<Bean> maybeQualified = new LinkedHashSet<>();
        boolean excluded = false;
        for (Bean bean : typed) {
            Optional<Merged> beanMethod = beanAnnotation(bean);
            if (beanMethod.flatMap(merged -> merged.bool("autowireCandidate")).orElse(true) == Boolean.FALSE) {
                how.add("bean " + bean.name() + " is @Bean(autowireCandidate = false), never injected by type");
                excluded = true;
                continue;
            }
            Tri qualifies;
            if (methodOnlyIfUnqualified) {
                qualifies = qualifiers.isEmpty() ? Tri.TRUE : qualifies(bean, qualifiers, undecided);
            } else {
                qualifies = (own.isEmpty() ? Tri.TRUE : qualifies(bean, own, undecided)).and(onMethod.isEmpty() ? Tri.TRUE : qualifies(bean, onMethod, undecided));
            }
            if (qualifies == Tri.FALSE) {
                excluded = true;
                continue;
            }
            if (qualifies == Tri.UNKNOWN) {
                maybeQualified.add(bean);
            }
            if (qualifiers.isEmpty() && steps.contains(Step.NOT_DEFAULT_ONLY_QUALIFIED)
                    && beanMethod.flatMap(merged -> merged.bool("defaultCandidate")).orElse(true) == Boolean.FALSE) {
                how.add("bean " + bean.name() + " is @Bean(defaultCandidate = false), injected only where a qualifier selects it");
                excluded = true;
                continue;
            }
            matching.add(bean);
        }
        String qualifiedLine = null;
        if (!qualifiers.isEmpty()) {
            List<String> sure = matching.stream().filter(bean -> !maybeQualified.contains(bean)).map(Bean::name).toList();
            List<String> maybe = matching.stream().filter(maybeQualified::contains).map(Bean::name).toList();
            qualifiedLine = "qualified " + qualifiers.stream().map(Autowiring::written).collect(Collectors.joining(" ")) + ": "
                    + (matching.isEmpty() ? "no bean matches" : (sure.isEmpty() ? "" : "it matches " + String.join(", ", sure))
                            + (sure.isEmpty() || maybe.isEmpty() ? "" : "; ") + (maybe.isEmpty() ? "" : "it may match " + String.join(", ", maybe)));
            how.add(point.label() + " is " + qualifiedLine);
        }
        // findAutowireCandidates' passes: the strict generic match without self references; else the fallback pass,
        // which also takes a bean whose type arguments Spring can't resolve; else the self references
        // (isSelfReference). A collection never holds the bean it is injected into.
        matching = passes(point, declared, shape, matching, generic, how, undecided);
        if (!undecided.isEmpty()) {
            return new Choice(matching, Optional.of(undecided.getFirst()), false, how, wrapped);
        }
        String why = qualifiedLine != null ? "it is " + qualifiedLine
                : !ofType ? "no application bean is a " + declared.render() : excluded ? "no application bean of its type is a candidate"
                        : "no application bean of its type matches its type arguments";
        if (shape == Shape.MULTIPLE) {
            if (matching.isEmpty()) {
                // With no element bean, resolveMultipleBeans gives null, and Spring matches beans of
                // the point's own type (a collection bean), as for any other point.
                Choice direct = byType(point, enabled, false, outer, new ArrayList<>(how));
                if (!direct.beans().isEmpty() || direct.undecided().isPresent()) {
                    List<String> lines = new ArrayList<>(direct.how());
                    lines.add("no bean is an element of " + point.label() + ", so Spring injects a bean of its type " + point.type().render() + " itself");
                    return new Choice(direct.beans(), direct.undecided(), direct.branch(), lines, false, direct.none());
                }
                if (outer == Shape.SINGLE && point.required() && emptyFallback(point)) {
                    // ConstructorResolver.resolveAutowiredArgument, for the only constructor or factory method,
                    // catches the failure and injects an empty collection, map or array (5.3.31, 6.2.19, 7.1.0).
                    return new Choice(List.of(), Optional.empty(), false, how, wrapped, Optional.of(nothing(point, outer, why + " to collect")
                            .replace("Spring fails to start", "Spring injects an empty " + point.type().render() + ", as it is a parameter of the only "
                                    + "constructor or factory method")));
                }
                if (outer == Shape.SINGLE && point.required()) {
                    // Nothing to collect and no bean of the type itself: a required point fails
                    // (NoSuchBeanDefinitionException), unless a library's bean, which the scan doesn't read, fits.
                    return new Choice(List.of(), Optional.of("no application bean can be injected into " + point.label() + ": " + why
                            + " to collect, nor a " + point.type().render() + " itself, so Spring fails to start (NoSuchBeanDefinitionException) "
                            + "unless a bean the scan doesn't read (a library's) fits"), false, how, wrapped);
                }
                return new Choice(List.of(), Optional.empty(), false, how, wrapped, Optional.of(nothing(point, outer, why + " to collect")));
            }
            Optional<String> unsorted = sorted(point, matching);
            if (unsorted.isPresent()) {
                return new Choice(unsorted.get().startsWith("whether") ? matching : List.of(), unsorted, false, how, wrapped);
            }
            return new Choice(matching, Optional.empty(), false, how, wrapped);
        }
        if (matching.isEmpty() && (ofType || !point.required())) {
            // Spring's choice is empty. Beans of the type existed and none qualifies, or the point is optional: Spring
            // injects nothing (or fails to start), and only a bean the scan doesn't read could change that. Inside an
            // Optional or a provider too.
            return new Choice(List.of(), Optional.empty(), false, how, wrapped, Optional.of(nothing(point, outer, why)));
        }
        if (outer == Shape.PROVIDER) {
            // A provider gives the one Spring would choose (getIfAvailable) or each (stream): every candidate, UNKNOWN (held).
            return new Choice(matching, Optional.empty(), false, how, wrapped);
        }
        return single(point, matching, enabled, how, wrapped);
    }

    /**
     * Whether {@code point} is a parameter of a bean's only constructor or of a {@code @Bean} method (one of that name),
     * where {@code ConstructorResolver} injects an empty collection for a required one with nothing to collect.
     */
    private boolean emptyFallback(Point point) {
        if (point.method().isEmpty()) {
            return false;
        }
        MethodRef method = point.method().get();
        Optional<TypeInfo> type = index.type(method.owner());
        if (type.isEmpty()) {
            return false;
        }
        if (method.name().equals("<init>")) {
            return type.get().methods().stream().filter(MethodInfo::isConstructor).filter(each -> !each.isSynthetic()).count() == 1;
        }
        boolean factory = beans.stream().anyMatch(bean -> bean.factoryMethod().filter(method::equals).isPresent());
        return factory && type.get().methods().stream().filter(each -> each.name().equals(method.name())).count() == 1;
    }

    /**
     * Whether Spring may skip the {@code @Autowired(required = false)} {@code method} (a parameter
     * that gets {@code null} and isn't itself excused): never where every parameter is an {@code Optional} or a
     * provider, or, from 6.1 ({@code NULLABLE_ARGUMENT_KEEPS_CALL}), {@code @Nullable}.
     */
    public boolean maySkip(MethodRef method) {
        Optional<MethodInfo> info = index.type(method.owner()).flatMap(type -> type.method(method.key()));
        if (info.isEmpty()) {
            return true;
        }
        for (int i = 0; i < info.get().params().size(); i++) {
            Point point = parameter(Optional.empty(), method, i, false);
            boolean holder = point.type().erasure().map(type -> optional.contains(type.binaryName()) || providers.contains(type.binaryName())).orElse(false);
            if (!holder && !(steps.contains(Step.NULLABLE_ARGUMENT_KEEPS_CALL) && nullable(point.element()))) {
                return true;
            }
        }
        return false;
    }

    /**
     * What an {@code Optional} or a provider holds, from the choice for its type argument. An
     * {@code Optional} is that choice (none: empty); a provider is UNKNOWN where it may give a bean, since which of its
     * methods the code calls decides, and gives none where the choice is known and empty.
     */
    private Choice held(Point point, Shape holder, Choice inner) {
        if (holder == Shape.PROVIDER && (!inner.beans().isEmpty() || inner.undecided().isPresent())) {
            return new Choice(inner.beans(), inner.undecided().or(() -> Optional.of(point.label() + " is a " + point.type().render()
                    + ": which beans it gives depends on which of its methods the code calls (one, if unique, or each), which isn't read")),
                    false, inner.how(), true);
        }
        return new Choice(inner.beans(), inner.undecided(), inner.branch(), inner.how(), true, inner.none());
    }

    /**
     * Why Spring injects nothing into {@code point} (also an optional method's parameter, an {@code Optional}'s, a
     * provider's or a collection's), which {@code targets(c)} gives for a call on it, or through its value, as its
     * reason.
     */
    private String nothing(Point point, Shape outer, String why) {
        boolean setter = point.method().isPresent() && !point.method().get().name().equals("<init>");
        boolean skips = setter && annotations.findAny(new Annotated.OnMethod(point.method().get()), autowired, Search.DIRECT)
                .flatMap(merged -> merged.bool("required")).orElse(true) == Boolean.FALSE;
        String result = switch (outer) {
            case OPTIONAL -> "it holds an empty Optional, so a call on what it holds runs nothing";
            case PROVIDER -> "it holds a provider that gives no bean (null, or a failure), so a call on what it gives runs nothing";
            default -> point.required() ? "Spring fails to start"
                    : skips ? "it is optional, so Spring doesn't call " + CodeTypes.render(point.method().get()) + ", and what it would set keeps "
                            + "the value construction gave it"
                            : setter ? "it is optional (@Nullable), so Spring calls " + CodeTypes.render(point.method().get()) + " with null for it"
                            : "the field stays null, so the call runs nothing";
        };
        return "Spring injects nothing into " + point.label() + ": " + why + "; " + result + ", unless a bean the scan doesn't read (a library's) fits";
    }

    /**
     * Spring converts the beans it collects for a {@code SortedSet} or {@code NavigableSet} into a
     * {@code TreeSet} ({@code CollectionFactory.createCollection}, under Boot's conversion service and without), which
     * fails on a bean that isn't {@code Comparable}: Spring fails to start ({@code ClassCastException}). Empty where every
     * bean's class is {@code Comparable}; else why not, or (starting "whether") why it isn't known.
     */
    private Optional<String> sorted(Point point, List<Bean> matching) {
        Optional<TypeName> container = point.type().erasure();
        if (container.isEmpty() || !SORTED_SETS.contains(container.get())) {
            return Optional.empty();
        }
        List<String> unknown = new ArrayList<>();
        for (Bean bean : matching) {
            TypeName type = bean.beanClass();
            Tri comparable = index.hierarchy().isSubtype(type, COMPARABLE);
            if (comparable != Tri.TRUE && bean.kind() == Bean.Kind.BEAN_METHOD) {
                // A @Bean method's object may be a subclass of its declared type: read the object's class where it is known.
                Fact<TypeName> made = BeanOrder.objectClass(bean, facts);
                comparable = made.truth() == Tri.TRUE && made.value() != null ? index.hierarchy().isSubtype(made.value(), COMPARABLE) : Tri.UNKNOWN;
                type = made.truth() == Tri.TRUE && made.value() != null ? made.value() : type;
            }
            if (comparable == Tri.FALSE) {
                return Optional.of("Spring collects " + names(matching) + " for " + point.label() + ", then converts them to a TreeSet for its "
                        + container.get().binaryName() + " (CollectionFactory), and bean " + bean.name() + "'s " + type.simpleName()
                        + " isn't Comparable: Spring fails to start (ClassCastException)");
            }
            if (comparable == Tri.UNKNOWN) {
                unknown.add(bean.name());
            }
        }
        if (!unknown.isEmpty()) {
            return Optional.of("whether " + String.join(", ", unknown) + " " + (unknown.size() == 1 ? "is" : "are") + " Comparable isn't known, "
                    + "and Spring converts the beans it collects for " + point.label() + " to a TreeSet, which fails to start on one that isn't");
        }
        if (matching.size() > 1) {
            // The TreeSet compares them with each other's compareTo, which may fail (Comparable<A> against a B) or
            // find two equal and keep one: their code isn't read.
            return Optional.of("whether the TreeSet Spring makes for " + point.label() + " keeps each of " + names(matching) + " depends on their "
                    + "compareTo, which may fail on one another (Spring fails to start) or find two equal (it keeps one), and isn't read");
        }
        return Optional.empty();
    }

    /**
     * What {@code resolveMultipleBeans} unwraps of a class-typed point, by the version's rows (exactly what each
     * version unwraps): the element type where it unwraps it; empty where the point is a single bean of its own type (a
     * reason in {@code how}), or isn't read ({@code undecided}).
     */
    private Optional<GenericType> multiple(Point point, GenericType.Declared declared, Function<Bean, Tri> enabled, List<String> how,
            List<String> undecided) {
        TypeName type = declared.name();
        Optional<TypeInfo> info = index.type(type);
        boolean isInterface = info.map(TypeInfo::isInterface).orElse(false);
        boolean isMap = isInterface && (type.equals(MAP) || index.hierarchy().isSubtype(type, MAP) == Tri.TRUE);
        boolean isCollection = isInterface && !isMap && (type.equals(COLLECTION) || index.hierarchy().isSubtype(type, COLLECTION) == Tri.TRUE);
        String notUnwrapped = "Spring doesn't unwrap " + point.label() + "'s type " + declared.render() + " (resolveMultipleBeans): it injects one bean of "
                + "that type";
        if (!isMap && !isCollection) {
            TypeName iterable = TypeName.of("java.lang.Iterable");
            if (isInterface && (type.equals(iterable) || index.hierarchy().isSubtype(type, iterable) == Tri.TRUE)) {
                how.add(notUnwrapped);
            }
            return Optional.empty();
        }
        boolean fallback = false;
        boolean unwraps;
        if (isMap) {
            unwraps = type.equals(MAP) && steps.contains(Step.MULTIPLE_STRING_MAP);
            if (!unwraps && steps.contains(Step.MULTIPLE_FALLBACK)) {
                unwraps = true;
                fallback = true;
            }
        } else if (steps.contains(Step.MULTIPLE_COLLECTION_INTERFACES)) {
            unwraps = true;
        } else if (STANDARD_COLLECTIONS.contains(type) && steps.contains(Step.MULTIPLE_STANDARD_COLLECTIONS)) {
            unwraps = true;
        } else {
            unwraps = steps.contains(Step.MULTIPLE_FALLBACK);
            fallback = unwraps;
        }
        if (!unwraps) {
            if (rules.isEmpty()) {
                undecided.add("which types Spring unwraps into several beans isn't known for this Framework version (no autowireRule)");
            } else {
                how.add(notUnwrapped);
            }
            return Optional.empty();
        }
        if (declared.arguments().isEmpty()) {
            // Raw: Spring resolves no element type (resolveGeneric() is null), so it injects one bean of the type.
            how.add(notUnwrapped + ", as it is raw");
            return Optional.empty();
        }
        Optional<GenericType> element = argumentAs(declared, isMap ? MAP : COLLECTION, isMap ? 1 : 0);
        if (isMap) {
            Optional<GenericType> keys = argumentAs(declared, MAP, 0);
            boolean strings = keys.orElse(null) instanceof GenericType.Declared key && key.name().equals(STRING)
                    || keys.orElse(null) instanceof GenericType.Wildcard wildcard && wildcard.bound() == GenericType.Wildcard.Bound.EXTENDS
                            && wildcard.type().orElse(null) instanceof GenericType.Declared bound && bound.name().equals(STRING);
            if (keys.isEmpty() || keys.get() instanceof GenericType.Variable) {
                undecided.add("whether " + point.label() + "'s keys are Strings, which Spring unwraps a Map for, isn't read");
                return Optional.empty();
            }
            if (!strings) {
                how.add(notUnwrapped + ", as its keys aren't Strings");
                return Optional.empty();
            }
        }
        if (element.isEmpty()) {
            undecided.add("which element type Spring resolves for " + point.label() + "'s " + declared.render() + " isn't read");
            return Optional.empty();
        }
        if (!CONVERTIBLE.contains(type)) {
            // Spring collects the beans, then converts them (convertIfNecessary), and
            // CollectionFactory makes only these interfaces: another one (Deque, Queue, ConcurrentMap) fails to start.
            undecided.add("Spring collects the beans for " + point.label() + ", then converts them to a " + type.binaryName()
                    + ", which its type converter makes only for some interfaces (not read): Spring may fail to start");
        }
        if (fallback) {
            // doResolveDependency's step 4b before 4c: Spring's direct match of the point's type itself
            // (findAutowireCandidates, qualifiers and generics included); only where it finds none does Spring collect.
            Choice direct = byType(point, enabled, false, new ArrayList<>());
            if (!direct.beans().isEmpty() || direct.undecided().isPresent()) {
                how.add("a bean of the type " + type.binaryName() + " itself" + (direct.beans().isEmpty() ? "" : " (" + names(direct.beans()) + ")")
                        + " is injected into " + point.label() + " before Spring's fallback for other Collection and Map interfaces");
                if (direct.beans().isEmpty() || direct.beans().stream().anyMatch(bean -> enabled.apply(bean) != Tri.TRUE)) {
                    undecided.add("whether a bean of the type " + type.binaryName() + " itself is injected decides whether Spring collects "
                            + "every bean into " + point.label() + " (resolveMultipleBeansFallback)" + direct.undecided().map(why -> ": " + why).orElse(""));
                }
                return Optional.empty();
            }
            how.add("no bean is of the type " + type.binaryName() + " itself, so Spring collects every candidate into " + point.label()
                    + " (resolveMultipleBeansFallback)");
        }
        return element;
    }

    /**
     * 6.2's {@code doResolveDependency} step 3 for a collection, map or array point: a bean named as the dependency, or
     * its qualifier's value, of the point's own type and an autowire candidate, is injected itself, before the beans
     * are collected. Empty where no such bean is; UNKNOWN, saying why, where whether it applies isn't read.
     */
    private Optional<Choice> shortcut(Point point, Function<Bean, Tri> enabled, List<String> how) {
        List<String> names = new ArrayList<>();
        point.name().ifPresent(names::add);
        suggested(point).ifPresent(names::add);
        GenericType.Declared container = point.type() instanceof GenericType.Declared declared ? declared : null;
        for (String name : names) {
            List<Bean> named = beans.stream().filter(bean -> enabled.apply(bean) != Tri.FALSE && names(bean).contains(name)).toList();
            if (named.isEmpty()) {
                continue;
            }
            Bean bean = named.getFirst();
            Tri fits = container == null ? Tri.UNKNOWN : index.hierarchy().isSubtype(bean.beanClass(), container.name());
            if (fits == Tri.FALSE) {
                return Optional.empty();
            }
            Choice direct = byType(point, enabled, false, new ArrayList<>(how));
            if (fits == Tri.TRUE && named.size() == 1 && direct.undecided().isEmpty() && direct.beans().equals(List.of(bean))
                    && enabled.apply(bean) == Tri.TRUE) {
                List<String> lines = new ArrayList<>(direct.how());
                lines.add("Spring injects " + bean.name() + " itself into " + point.label() + ": it is named " + name + " and is a "
                        + point.type().render() + " (6.2's shortcut for the dependency's name, before collecting the beans)");
                return Optional.of(new Choice(List.of(bean), Optional.empty(), false, lines, false));
            }
            if (direct.beans().contains(bean) || direct.undecided().isPresent() || fits == Tri.UNKNOWN) {
                return Optional.of(new Choice(List.of(bean), Optional.of("bean " + bean.name() + " is named " + name + " as " + point.label()
                        + " is, and whether Spring injects it itself (6.2's shortcut for the dependency's name) or collects the beans isn't read"),
                        false, how, false));
            }
            return Optional.empty();
        }
        return Optional.empty();
    }

    /** {@code declared}'s type argument at {@code position} as its supertype {@code generic} (a Collection's, a Map's) has it. */
    private Optional<GenericType> argumentAs(GenericType.Declared declared, TypeName generic, int position) {
        if (declared.name().equals(generic)) {
            return position < declared.arguments().size() ? Optional.of(declared.arguments().get(position)) : Optional.empty();
        }
        Optional<GenericType.Declared> supertype = index.hierarchy().supertype(declared.name(), generic);
        Optional<TypeInfo> info = index.type(declared.name());
        if (supertype.isEmpty() || info.isEmpty() || position >= supertype.get().arguments().size()) {
            return Optional.empty();
        }
        Map<String, GenericType> bindings = new java.util.HashMap<>();
        List<GenericType.Parameter> parameters = info.get().typeParameters();
        if (parameters.size() == declared.arguments().size()) {
            for (int i = 0; i < parameters.size(); i++) {
                bindings.put(parameters.get(i).name(), declared.arguments().get(i));
            }
        }
        GenericType argument = supertype.get().arguments().get(position).substitute(bindings);
        return argument instanceof GenericType.Variable ? Optional.empty() : Optional.of(argument);
    }

    /**
     * {@code findAutowireCandidates}' passes over the candidates that qualify: the strict generic match, without self
     * references; where it finds none, the fallback pass, which also matches a bean whose type arguments Spring can't
     * resolve; where that finds none, the self references (a collection's never the bean itself). A bean whose match
     * isn't read makes the choice UNKNOWN where it could change which pass decides.
     */
    private List<Bean> passes(Point point, GenericType.Declared declared, Shape shape, List<Bean> matching, Map<Bean, Generics> generic,
            List<String> how, List<String> undecided) {
        boolean twoPasses = steps.contains(Step.STRICT_GENERICS_FIRST);
        Optional<Bean> owner = point.owner();
        List<Bean> others = owner.map(self -> matching.stream().filter(bean -> !self(self, bean)).toList()).orElse(matching);
        List<Bean> sure = others.stream().filter(bean -> generic.get(bean).strict() == Tri.TRUE).toList();
        List<Bean> maybe = others.stream().filter(bean -> generic.get(bean).strict() == Tri.UNKNOWN).toList();
        List<Bean> fallbackOnly = others.stream().filter(bean -> generic.get(bean).strict() == Tri.FALSE).toList();
        if (!twoPasses && !fallbackOnly.isEmpty()) {
            undecided.add("how Spring matches " + names(fallbackOnly) + ", whose type arguments it can't resolve, isn't known for this Framework "
                    + "version (no autowireRule)");
            return others;
        }
        List<Bean> found;
        if (!sure.isEmpty()) {
            found = concat(sure, maybe, matching);
            for (Bean bean : fallbackOnly) {
                how.add(generic.get(bean).why() + ", which Spring matches only in its fallback pass, and its strict pass finds " + names(sure));
            }
            maybe.forEach(bean -> undecided.add(generic.get(bean).why() + ", so whether Spring's strict pass finds it isn't known"));
        } else if (!maybe.isEmpty()) {
            found = concat(maybe, fallbackOnly, matching);
            if (!fallbackOnly.isEmpty() || maybe.stream().anyMatch(bean -> generic.get(bean).fallback() != Tri.TRUE)) {
                undecided.add(generic.get(maybe.getFirst()).why() + ", so whether Spring's strict pass finds a bean, and its fallback pass "
                        + "runs, isn't known");
            }
        } else if (!fallbackOnly.isEmpty()) {
            found = fallbackOnly;
            how.add("no bean is a " + declared.render() + " by its type arguments, so Spring's fallback pass takes " + names(fallbackOnly)
                    + ", whose type arguments it can't resolve");
            fallbackOnly.stream().filter(bean -> generic.get(bean).fallback() != Tri.TRUE)
                    .forEach(bean -> undecided.add(generic.get(bean).why() + ", so whether Spring's fallback pass takes it isn't known"));
            if (shape == Shape.SINGLE && multipleType(point.type())) {
                undecided.add("Spring's fallback pass for " + point.label() + ", an array, Collection or Map, takes a bean only by its name or a "
                        + "qualifier, which isn't read");
            }
        } else {
            // The self references: a collection never holds the bean itself, only one its own @Bean method makes.
            found = owner.map(self -> matching.stream().filter(bean -> shape != Shape.MULTIPLE || !bean.equals(self))
                    .filter(bean -> generic.get(bean).strict() != Tri.FALSE || generic.get(bean).fallback() != Tri.FALSE).toList()).orElse(List.of());
        }
        if (owner.isPresent() && found.size() < matching.size() && matching.stream().anyMatch(bean -> self(owner.get(), bean) && !found.contains(bean))) {
            how.add("the bean " + owner.get().name() + " itself isn't injected into " + point.label() + " (a self reference)");
        }
        return found;
    }

    private static List<Bean> concat(List<Bean> first, List<Bean> second, List<Bean> order) {
        Set<Bean> all = new java.util.HashSet<>(first);
        all.addAll(second);
        return order.stream().filter(all::contains).toList();
    }

    private static String names(List<Bean> beans) {
        return beans.stream().map(Bean::name).collect(Collectors.joining(", "));
    }

    /** {@code indicatesArrayCollectionOrMap}: an array, or a Collection or Map interface. */
    private boolean multipleType(GenericType type) {
        if (type instanceof GenericType.ArrayOf) {
            return true;
        }
        return type instanceof GenericType.Declared declared && index.type(declared.name()).map(TypeInfo::isInterface).orElse(false)
                && (index.hierarchy().isSubtype(declared.name(), COLLECTION) == Tri.TRUE || index.hierarchy().isSubtype(declared.name(), MAP) == Tri.TRUE
                        || declared.name().equals(COLLECTION) || declared.name().equals(MAP));
    }

    /** One bean: each configuration of the conditional candidates, read for the one Spring takes. */
    private Choice single(Point point, List<Bean> matching, Function<Bean, Tri> enabled, List<String> how, boolean wrapped) {
        if (matching.size() <= 1) {
            return new Choice(matching, Optional.empty(), false, how, wrapped);
        }
        List<Bean> always = matching.stream().filter(bean -> enabled.apply(bean) == Tri.TRUE).toList();
        List<Bean> maybe = matching.stream().filter(bean -> enabled.apply(bean) != Tri.TRUE).toList();
        if (maybe.size() > MAX_CONDITIONAL) {
            return new Choice(matching, Optional.of(maybe.size() + " conditional beans could be injected into " + point.label()
                    + ", more than the " + MAX_CONDITIONAL + " whose configurations are read one by one"), false, how, wrapped);
        }
        if (rules.isEmpty()) {
            return new Choice(matching, Optional.of("how Spring chooses among them isn't known for this Framework version (no autowireRule)"),
                    false, how, wrapped);
        }
        Set<Bean> chosen = new LinkedHashSet<>();
        Set<String> decisions = new LinkedHashSet<>();
        Optional<String> failing = Optional.empty();
        for (int mask = 0; mask < 1 << maybe.size(); mask++) {
            List<Bean> world = new ArrayList<>(always);
            for (int i = 0; i < maybe.size(); i++) {
                if ((mask & 1 << i) != 0) {
                    world.add(maybe.get(i));
                }
            }
            world.sort(Comparator.comparingInt(matching::indexOf));
            if (world.isEmpty()) {
                continue;
            }
            if (world.size() == 1) {
                chosen.add(world.getFirst());
                continue;
            }
            Decision decision = decide(point, world);
            switch (decision) {
                case Decision.Takes takes -> {
                    chosen.add(takes.bean());
                    decisions.add(takes.why());
                }
                case Decision.Fails fails -> {
                    if (failing.isEmpty()) {
                        failing = Optional.of(fails.why());
                    }
                }
                case Decision.Unread unread -> {
                    return new Choice(matching, Optional.of(unread.why()), false, how, wrapped);
                }
            }
        }
        List<String> lines = new ArrayList<>(how);
        lines.addAll(decisions);
        List<Bean> result = matching.stream().filter(chosen::contains).toList();
        if (failing.isPresent() && !always.isEmpty()) {
            // A candidate is always there: where Spring can't choose, it fails to start, unless what isn't read decides.
            return new Choice(matching, Optional.of(failing.get() + ", where " + String.join(", ", always.stream().map(Bean::name).toList())
                    + (always.size() == 1 ? " is" : " are") + " always registered: Spring fails to start there unless something the scan "
                    + "doesn't read decides"), false, lines, wrapped);
        }
        if (result.isEmpty()) {
            return new Choice(matching, Optional.of(failing.orElse("Spring's choice among them isn't known")), false, lines, wrapped);
        }
        return new Choice(result, Optional.empty(), result.size() > 1, lines, wrapped);
    }

    /** What Spring does with several candidates that are all registered. */
    private sealed interface Decision {
        record Takes(Bean bean, String why) implements Decision {
        }

        record Fails(String why) implements Decision {
        }

        record Unread(String why) implements Decision {
        }
    }

    private Decision decide(Point point, List<Bean> world) {
        String among = world.stream().map(Bean::name).collect(Collectors.joining(", "));
        for (Fact<AutowireRule> rule : rules) {
            Step step = rule.value().step();
            switch (step) {
                case PRIMARY -> {
                    List<Bean> primaries = world.stream().filter(bean -> marked(bean, primary)).toList();
                    if (primaries.size() == 1) {
                        return new Decision.Takes(primaries.getFirst(), "Spring injects " + primaries.getFirst().name() + " into " + point.label()
                                + ", the @Primary one among " + among);
                    }
                    if (primaries.size() > 1) {
                        return new Decision.Fails("more than one @Primary bean (" + primaries.stream().map(Bean::name).collect(Collectors.joining(", "))
                                + ") could be injected into " + point.label());
                    }
                }
                case NON_FALLBACK -> {
                    List<Bean> regular = world.stream().filter(bean -> !marked(bean, fallback)).toList();
                    if (regular.size() == 1) {
                        return new Decision.Takes(regular.getFirst(), "Spring injects " + regular.getFirst().name() + " into " + point.label()
                                + ", the only one among " + among + " that isn't @Fallback");
                    }
                }
                case DEPENDENCY_NAME -> {
                    if (point.name().isPresent()) {
                        Optional<Bean> named = world.stream().filter(bean -> names(bean).contains(point.name().get())).findFirst();
                        if (named.isPresent()) {
                            return new Decision.Takes(named.get(), "Spring injects " + named.get().name() + " into " + point.label()
                                    + ", the one among " + among + " named " + point.name().get() + " as the " + (point.method().isPresent()
                                    ? "parameter" : "field") + " is");
                        }
                    }
                }
                case QUALIFIER_NAME -> {
                    Optional<String> suggested = suggested(point);
                    if (suggested.isPresent()) {
                        Optional<Bean> named = world.stream().filter(bean -> names(bean).contains(suggested.get())).findFirst();
                        if (named.isPresent()) {
                            return new Decision.Takes(named.get(), "Spring injects " + named.get().name() + " into " + point.label()
                                    + ", the one among " + among + " named as its qualifier's value, \"" + suggested.get() + "\"");
                        }
                    }
                }
                case PRIORITY_FIRST_TIE -> {
                    Decision decision = firstTie(point, world, among);
                    if (decision != null) {
                        return decision;
                    }
                }
                case PRIORITY -> {
                    Bean best = null;
                    Long lowest = null;
                    boolean tie = false;
                    for (Bean bean : world) {
                        Fact<Optional<Long>> read = priority(bean);
                        if (read.truth() != Tri.TRUE) {
                            return new Decision.Unread(read.evidence().isEmpty() ? "bean " + bean.name() + "'s @Priority isn't known"
                                    : read.evidence().getFirst().fact());
                        }
                        if (read.value().isEmpty()) {
                            continue;
                        }
                        long value = read.value().get();
                        if (lowest == null || value < lowest) {
                            best = bean;
                            lowest = value;
                            tie = false;
                        } else if (value == lowest) {
                            tie = true;
                        }
                    }
                    if (tie) {
                        return new Decision.Fails("several beans with the same highest @Priority (" + lowest + ") could be injected into " + point.label());
                    }
                    if (best != null) {
                        return new Decision.Takes(best, "Spring injects " + best.name() + " into " + point.label() + ", the one among " + among
                                + " of highest @Priority (" + lowest + ")");
                    }
                }
                case DEFAULT_CANDIDATE -> {
                    List<Bean> defaults = world.stream().filter(bean -> beanAnnotation(bean).flatMap(merged -> merged.bool("defaultCandidate"))
                            .orElse(true)).toList();
                    if (defaults.size() == 1) {
                        return new Decision.Takes(defaults.getFirst(), "Spring injects " + defaults.getFirst().name() + " into " + point.label()
                                + ", the only default candidate among " + among);
                    }
                }
                default -> {
                    // A filter or matching rule: read before the choice.
                }
            }
        }
        return new Decision.Fails(world.size() + " beans (" + among + ") could be injected into " + point.label() + ", and "
                + "no " + rules.stream().filter(rule -> !rule.value().step().isFilter()).map(rule -> describe(rule.value().step()))
                        .collect(Collectors.joining(", ")) + " decides among them");
    }

    /**
     * {@code determineHighestPriorityCandidate} as 5.3 to 6.1.14 write it (each generation's tie rule is a version
     * fact): it walks the candidates in the order Spring registered them and fails at the first one whose
     * {@code @Priority} equals the lowest met so far. A tie at the lowest value fails whatever the order; a tie at a
     * higher one fails only where both come before every lower one, which depends on the registration order, not read:
     * UNKNOWN, saying so. Null where no candidate has a {@code @Priority}.
     */
    private Decision firstTie(Point point, List<Bean> world, String among) {
        Map<Long, List<Bean>> byValue = new java.util.TreeMap<>();
        for (Bean bean : world) {
            Fact<Optional<Long>> read = priority(bean);
            if (read.truth() != Tri.TRUE) {
                return new Decision.Unread(read.evidence().isEmpty() ? "bean " + bean.name() + "'s @Priority isn't known" : read.evidence().getFirst().fact());
            }
            read.value().ifPresent(value -> byValue.computeIfAbsent(value, ignored -> new ArrayList<>()).add(bean));
        }
        if (byValue.isEmpty()) {
            return null;
        }
        Map.Entry<Long, List<Bean>> lowest = byValue.entrySet().iterator().next();
        if (lowest.getValue().size() > 1) {
            return new Decision.Fails("several beans with the same highest @Priority (" + lowest.getKey() + ") could be injected into " + point.label());
        }
        List<String> ties = byValue.entrySet().stream().filter(entry -> entry.getValue().size() > 1)
                .map(entry -> names(entry.getValue()) + " share @Priority(" + entry.getKey() + ")").toList();
        if (!ties.isEmpty()) {
            return new Decision.Unread("Spring 5.3 fails to start on equal priorities: " + String.join("; ", ties).replace(", ", " and ")
                    + ", and determineHighestPriorityCandidate fails at the first tie it meets, unless it met " + lowest.getValue().getFirst().name()
                    + "'s lower @Priority(" + lowest.getKey() + ") first, which depends on the order Spring registers them, which isn't read");
        }
        Bean best = lowest.getValue().getFirst();
        return new Decision.Takes(best, "Spring injects " + best.name() + " into " + point.label() + ", the one among " + among
                + " of highest @Priority (" + lowest.getKey() + ")");
    }

    private static String describe(Step step) {
        return switch (step) {
            case PRIMARY -> "@Primary";
            case NON_FALLBACK -> "@Fallback";
            case DEPENDENCY_NAME -> "bean name";
            case QUALIFIER_NAME -> "qualifier's name";
            case PRIORITY, PRIORITY_FIRST_TIE -> "@Priority";
            case DEFAULT_CANDIDATE -> "default candidate";
            default -> "";
        };
    }

    // ---- Beans: their names, annotations and priority ----

    /** The bean's name and its aliases: a {@code @Bean} method's further names. */
    public List<String> names(Bean bean) {
        List<String> names = new ArrayList<>(List.of(bean.name()));
        beanAnnotation(bean).ifPresent(merged -> {
            List<String> written = merged.strings("name").isEmpty() ? merged.strings("value") : merged.strings("name");
            written.stream().filter(name -> !names.contains(name)).forEach(names::add);
        });
        return names;
    }

    private Optional<Merged> beanAnnotation(Bean bean) {
        return bean.factoryMethod().flatMap(method -> annotations.findAny(new Annotated.OnMethod(method), beanAnnotation, Search.DIRECT));
    }

    /** Where Spring reads a bean's {@code @Primary} and {@code @Fallback}: its {@code @Bean} method, else its class. */
    private Annotated definition(Bean bean) {
        return bean.factoryMethod().<Annotated>map(Annotated.OnMethod::new).orElseGet(() -> new Annotated.OnType(bean.beanClass()));
    }

    private boolean marked(Bean bean, Set<String> types) {
        return !types.isEmpty() && annotations.findAny(definition(bean), types, Search.DIRECT).isPresent();
    }

    /**
     * {@code @Priority} on the class of the bean's object and its supertypes ({@code OrderUtils.getPriority}), empty
     * where there is none; undetermined where the object's class isn't known.
     */
    private Fact<Optional<Long>> priority(Bean bean) {
        return priorities.computeIfAbsent(bean, key -> {
            TypeName type = key.beanClass();
            if (key.kind() == Bean.Kind.BEAN_METHOD) {
                Fact<TypeName> made = BeanOrder.objectClass(key, facts);
                if (made.truth() != Tri.TRUE || made.value() == null) {
                    Optional<Long> declared = priorityOf(type);
                    return Fact.<Optional<Long>>of(declared).withTruth(Tri.UNKNOWN).because(new Evidence("the class of bean " + key.name()
                            + "'s object isn't known, so neither is its @Priority, which Spring reads there", key.source()));
                }
                if (!made.value().equals(type) && !priorityOf(made.value()).equals(priorityOf(type))) {
                    // Spring reads getType, the declared type until the bean is made, then its object's class.
                    return Fact.<Optional<Long>>of(Optional.empty()).withTruth(Tri.UNKNOWN).because(new Evidence("bean " + key.name()
                            + "'s @Priority is read on its declared type " + type.simpleName() + " until the bean is made, then on its object's "
                            + "class " + made.value().simpleName() + ", and the two differ, so which Spring reads isn't known", key.source()));
                }
                type = made.value();
            }
            if (index.type(type).isEmpty()) {
                return Fact.<Optional<Long>>of(Optional.empty()).withTruth(Tri.UNKNOWN).because(new Evidence(type.simpleName()
                        + " can't be read, so its @Priority isn't known", key.source()));
            }
            return Fact.of(priorityOf(type));
        });
    }

    private Optional<Long> priorityOf(TypeName type) {
        if (priority.isEmpty()) {
            return Optional.empty();
        }
        return annotations.findAny(new Annotated.OnType(type), priority, Search.TYPE_HIERARCHY).flatMap(merged -> merged.value("value"))
                .filter(AnnotationValue.Prim.class::isInstance).map(value -> ((AnnotationValue.Prim) value).value())
                .filter(Number.class::isInstance).map(value -> ((Number) value).longValue());
    }

    /**
     * Whether {@code candidate} is {@code owner} itself, or made by one of {@code owner}'s own instance {@code @Bean}
     * methods (its factory bean; a static one has none).
     */
    private boolean self(Bean owner, Bean candidate) {
        return candidate.equals(owner) || candidate.kind() == Bean.Kind.BEAN_METHOD && candidate.declaredBy().equals(owner.beanClass())
                && owner.kind() != Bean.Kind.BEAN_METHOD && candidate.factoryMethod().flatMap(method -> index.type(method.owner())
                        .flatMap(type -> type.method(method.key()))).map(method -> !method.isStatic()).orElse(true);
    }

    // ---- Objects matched once created ----

    /**
     * A {@code @Bean} method declared as a type the point's isn't, whose object is of the point's type
     * ({@code @Bean Step declared() { return new Impl(); }} for an {@code Impl} point): Spring predicts the bean's type
     * from the declared return type until it has created the bean, and matches it by the object's class after
     * ({@code AbstractBeanFactory.isTypeMatch} on the singleton). Whether it is a candidate depends on the order Spring
     * creates the beans in, which isn't read: UNKNOWN, saying so. Empty for any other bean.
     */
    private Optional<Generics> created(Bean bean, GenericType.Declared point) {
        if (bean.kind() != Bean.Kind.BEAN_METHOD) {
            return Optional.empty();
        }
        boolean mayHold = bean.beanClass().equals(TypeName.OBJECT) || index.hierarchy().isSubtype(point.name(), bean.beanClass()) == Tri.TRUE
                || index.type(bean.beanClass()).map(TypeInfo::isInterface).orElse(false);
        if (!mayHold) {
            return Optional.empty();
        }
        Fact<TypeName> made = BeanOrder.objectClass(bean, facts);
        if (made.truth() != Tri.TRUE || made.value() == null || index.hierarchy().isSubtype(made.value(), point.name()) != Tri.TRUE) {
            return Optional.empty();
        }
        return Optional.of(new Generics(Tri.UNKNOWN, Tri.UNKNOWN, "bean " + bean.name() + " is declared as " + bean.beanClass().simpleName()
                + " but the object its @Bean method returns is of class " + made.value().simpleName() + ": Spring matches it as a " + point.render() + " only once "
                + "it has created it, so whether it is a candidate depends on the order Spring creates the beans in, which isn't read"));
    }

    // ---- FactoryBean products ----

    /**
     * How a {@code FactoryBean} bean's product matches {@code point}: Spring's {@code getBeanNamesForType} matches a
     * factory bean by the type of the object it makes, read from its {@code FactoryBean<T>} (the class's, or a
     * {@code @Bean} method's declared {@code FactoryBean<T>}), else from {@code getObjectType()} on an early instance.
     * TRUE where the product's type is a {@code point}; UNKNOWN where it isn't read from the generics, or its type
     * arguments aren't compared; empty where the bean isn't a factory bean, or its product isn't a {@code point}.
     */
    private Optional<Generics> product(Bean bean, GenericType.Declared point, List<String> how) {
        Optional<String> factory = factoryBeans.stream().filter(name -> index.hierarchy().isSubtype(bean.beanClass(), TypeName.of(name)) == Tri.TRUE)
                .findFirst();
        if (factory.isEmpty()) {
            return Optional.empty();
        }
        TypeName factoryType = TypeName.of(factory.get());
        Optional<GenericType> made = bean.type().orElse(null) instanceof GenericType.Declared declared && declared.name().equals(factoryType)
                ? declared.arguments().stream().findFirst()
                : index.hierarchy().supertype(bean.beanClass(), factoryType).flatMap(supertype -> supertype.arguments().stream().findFirst());
        if (!(made.orElse(null) instanceof GenericType.Declared product)) {
            String why = "bean " + bean.name() + " is a FactoryBean whose product's type isn't in its generics: Spring reads it from "
                    + "getObjectType() at runtime, so whether it makes a " + point.render() + " isn't known";
            return Optional.of(new Generics(Tri.UNKNOWN, Tri.UNKNOWN, why));
        }
        if (index.hierarchy().isSubtype(product.name(), point.name()) != Tri.TRUE) {
            return Optional.empty();
        }
        how.add("bean " + bean.name() + " is a FactoryBean making a " + product.render() + ", a candidate as that");
        if (point.arguments().isEmpty()) {
            return Optional.of(Generics.MATCH);
        }
        return Optional.of(new Generics(Tri.UNKNOWN, Tri.UNKNOWN, "whether the " + product.render() + " FactoryBean " + bean.name() + " makes is a "
                + point.render() + " by its type arguments isn't read"));
    }

    // ---- Generics ----

    /**
     * How a bean matches a generic point in each of {@code findAutowireCandidates}' passes: {@code strict} in the first
     * ({@code checkGenericTypeMatch}'s full {@code isAssignableFrom}), {@code fallback} in the fallback pass, which
     * also accepts a bean whose type arguments Spring can't resolve (a raw type, a type variable). {@code why} says
     * what was read, or wasn't.
     */
    private record Generics(Tri strict, Tri fallback, String why) {
        static final Generics MATCH = new Generics(Tri.TRUE, Tri.TRUE, "");
    }

    /** How the bean matches {@code point} by its type arguments, in each pass. */
    private Generics generics(Bean bean, GenericType.Declared point) {
        if (point.arguments().isEmpty()) {
            return Generics.MATCH;
        }
        List<GenericType> arguments;
        if (bean.type().orElse(null) instanceof GenericType.Declared declared && declared.name().equals(point.name())) {
            arguments = declared.arguments();
        } else if (bean.kind() == Bean.Kind.BEAN_METHOD && bean.type().orElse(null) instanceof GenericType.Declared declared
                && !declared.arguments().isEmpty()) {
            // A @Bean method's generic return type reaching the point's type through its own supertypes: not followed.
            String why = "whether bean " + bean.name() + " is a " + point.render() + " by its type arguments isn't read (its @Bean method's "
                    + declared.render() + " reaches it through supertypes not followed)";
            return new Generics(Tri.UNKNOWN, Tri.UNKNOWN, why);
        } else {
            Optional<GenericType.Declared> supertype = index.hierarchy().supertype(bean.beanClass(), point.name());
            if (supertype.isEmpty()) {
                return new Generics(Tri.UNKNOWN, Tri.UNKNOWN, "whether bean " + bean.name() + " is a " + point.render()
                        + " by its type arguments isn't read (a class between them can't be read)");
            }
            arguments = supertype.get().arguments();
        }
        if (arguments.isEmpty()) {
            // A raw type: strict, no match; the fallback pass takes it (hasUnresolvableGenerics).
            return new Generics(Tri.FALSE, Tri.TRUE, "bean " + bean.name() + " is a raw " + point.name().binaryName());
        }
        if (arguments.size() != point.arguments().size()) {
            return new Generics(Tri.UNKNOWN, Tri.UNKNOWN, "whether bean " + bean.name() + " is a " + point.render()
                    + " by its type arguments isn't read");
        }
        Tri resolved = Tri.TRUE;
        boolean unresolved = false;
        boolean strictUnread = false;
        boolean rawNested = false;
        for (int i = 0; i < point.arguments().size(); i++) {
            GenericType wanted = point.arguments().get(i);
            GenericType given = arguments.get(i);
            if (wanted instanceof GenericType.Wildcard wildcard && wildcard.bound() == GenericType.Wildcard.Bound.UNBOUNDED) {
                continue;
            }
            if (given instanceof GenericType.Variable variable) {
                // A type variable of the bean's class Spring can't resolve: no strict match, unless its bounds make it one
                // (not read), and the fallback pass takes it.
                unresolved = true;
                boolean unbounded = index.type(bean.beanClass()).flatMap(type -> type.typeParameters().stream()
                        .filter(parameter -> parameter.name().equals(variable.name())).findFirst())
                        .map(parameter -> parameter.bounds().stream().allMatch(bound -> bound instanceof GenericType.Declared declared
                                && declared.name().equals(TypeName.OBJECT))).orElse(false);
                // A @Bean method's own type variables (<T extends X> Box<T> m()) aren't the class's: their bounds aren't read.
                if (!unbounded || bean.kind() == Bean.Kind.BEAN_METHOD
                        || wanted instanceof GenericType.Declared declared && declared.name().equals(TypeName.OBJECT)) {
                    strictUnread = true;
                }
                continue;
            }
            if (rawNested(wanted, given)) {
                // A raw class inside a type argument (Box<List> for a Box<List<Apple>> point): Spring's strict pass
                // doesn't match it (5.3.31, 6.2.19, 7.1.0, checked in real Spring), its fallback pass reads it as
                // unresolved; which that takes isn't read.
                unresolved = true;
                rawNested = true;
                continue;
            }
            resolved = resolved.and(sameArgument(wanted, given));
        }
        if (!unresolved) {
            String why = resolved == Tri.UNKNOWN ? "whether bean " + bean.name() + " is a " + point.render() + " by its type arguments isn't read" : "";
            return new Generics(resolved, resolved, why);
        }
        // Partly unresolvable: Spring 5.3's fallback pass takes it whatever the rest; 6.2's (isAssignableFromResolvedPart)
        // only where the resolved arguments match. Where they don't, which applies isn't read.
        String why = "bean " + bean.name() + "'s type arguments for " + point.name().binaryName() + " aren't all resolved ("
                + arguments.stream().map(GenericType::render).collect(Collectors.joining(", ")) + ")";
        return new Generics(strictUnread ? Tri.UNKNOWN : Tri.FALSE, resolved == Tri.TRUE && !rawNested ? Tri.TRUE : Tri.UNKNOWN, why);
    }

    /**
     * Whether {@code given} has a raw class where {@code wanted} has type arguments that aren't all unbounded wildcards,
     * at any depth below the top ({@code List} for {@code List<Apple>}; not for {@code List<?>}, which Spring matches).
     */
    private static boolean rawNested(GenericType wanted, GenericType given) {
        if (!(wanted instanceof GenericType.Declared left) || !(given instanceof GenericType.Declared right) || !left.name().equals(right.name())) {
            return false;
        }
        if (right.arguments().isEmpty()) {
            return !left.arguments().isEmpty() && !left.arguments().stream().allMatch(argument -> argument instanceof GenericType.Wildcard wildcard
                    && wildcard.bound() == GenericType.Wildcard.Bound.UNBOUNDED);
        }
        if (left.arguments().size() != right.arguments().size()) {
            return false;
        }
        for (int i = 0; i < left.arguments().size(); i++) {
            if (rawNested(left.arguments().get(i), right.arguments().get(i))) {
                return true;
            }
        }
        return false;
    }

    /**
     * Whether {@code given} is {@code wanted} as a type argument: the same class (and arguments); within a bounded
     * wildcard's bound ({@code ? extends Number} holds {@code Integer}, not {@code String}).
     */
    private Tri sameArgument(GenericType wanted, GenericType given) {
        if (wanted instanceof GenericType.Wildcard wildcard) {
            if (wildcard.bound() == GenericType.Wildcard.Bound.UNBOUNDED) {
                return Tri.TRUE;
            }
            if (given instanceof GenericType.Declared right && wildcard.type().orElse(null) instanceof GenericType.Declared bound) {
                Tri within = wildcard.bound() == GenericType.Wildcard.Bound.EXTENDS ? index.hierarchy().isSubtype(right.name(), bound.name())
                        : index.hierarchy().isSubtype(bound.name(), right.name());
                if (right.name().equals(bound.name())) {
                    within = Tri.TRUE;
                }
                // The bound's own arguments aren't compared: a match within the bound's class only where it has none.
                return within == Tri.FALSE ? Tri.FALSE : within == Tri.TRUE && bound.arguments().isEmpty() ? Tri.TRUE : Tri.UNKNOWN;
            }
            return Tri.UNKNOWN;
        }
        if (wanted instanceof GenericType.Declared left && given instanceof GenericType.Declared right) {
            if (!left.name().equals(right.name())) {
                return Tri.FALSE;
            }
            if (left.arguments().isEmpty() || right.arguments().isEmpty()) {
                // A raw class for unbounded wildcards (List for List<?>) matches.
                boolean wildcards = right.arguments().isEmpty() && left.arguments().stream().allMatch(argument -> argument instanceof GenericType.Wildcard
                        wildcard && wildcard.bound() == GenericType.Wildcard.Bound.UNBOUNDED);
                return left.arguments().size() == right.arguments().size() || wildcards ? Tri.TRUE : Tri.UNKNOWN;
            }
            if (left.arguments().size() != right.arguments().size()) {
                return Tri.UNKNOWN;
            }
            Tri all = Tri.TRUE;
            for (int i = 0; i < left.arguments().size(); i++) {
                all = all.and(sameArgument(left.arguments().get(i), right.arguments().get(i)));
            }
            return all;
        }
        return Tri.UNKNOWN;
    }

    private static List<Merged> concat(List<Merged> first, List<Merged> second) {
        List<Merged> all = new ArrayList<>(first);
        all.addAll(second);
        return all;
    }

    private static GenericType argument(GenericType.Declared declared, int position) {
        return position < declared.arguments().size() ? declared.arguments().get(position) : new GenericType.Variable("?");
    }

    // ---- Qualifiers ----

    /**
     * The annotations Spring checks as qualifiers among those written on an element ({@code descriptor.getAnnotations()},
     * or a constructor's or {@code void} method's own): every one, as {@code checkQualifiers} checks each and its
     * meta-annotations. Only those that are qualifiers or carry one matter; the rest are dropped.
     */
    private List<Merged> qualifiers(List<Merged> written) {
        return written.stream().filter(merged -> isQualifier(merged.type()) || !metaQualifiers(merged).isEmpty()).toList();
    }

    /** The annotations written on an element (distance 0), skipping {@code java.*} ones, as Spring does. */
    private List<Merged> written(Annotated element) {
        return annotations.all(element, Search.DIRECT).stream().filter(merged -> merged.distance() == 0)
                .filter(merged -> !merged.type().binaryName().startsWith("java.")).toList();
    }

    /** {@code isQualifier}: a qualifier type itself, or an annotation type annotated with one. */
    private boolean isQualifier(TypeName type) {
        return qualifierTypes.contains(type.binaryName())
                || written(new Annotated.OnType(type)).stream().anyMatch(meta -> qualifierTypes.contains(meta.type().binaryName()));
    }

    /**
     * The qualifiers written on {@code merged}'s annotation type, as {@code type.getAnnotations()} gives them: raw, so a
     * custom annotation's {@code @AliasFor} doesn't carry its value into its meta-{@code @Qualifier}.
     */
    private List<Merged> metaQualifiers(Merged merged) {
        return written(new Annotated.OnType(merged.type())).stream().filter(meta -> isQualifier(meta.type())).toList();
    }

    /**
     * {@code checkQualifiers} for one bean: FALSE where some qualifier doesn't match, TRUE where they all do; UNKNOWN, with
     * the reason in {@code undecided}, where an annotation can't be read.
     */
    private Tri qualifies(Bean bean, List<Merged> qualifiers, List<String> undecided) {
        for (Merged annotation : qualifiers) {
            boolean checkMeta = true;
            boolean fallbackToMeta = false;
            if (isQualifier(annotation.type())) {
                Tri checked = checkQualifier(bean, annotation, undecided);
                if (checked == Tri.UNKNOWN) {
                    return Tri.UNKNOWN;
                }
                if (checked == Tri.TRUE) {
                    checkMeta = false;
                } else {
                    fallbackToMeta = true;
                }
            }
            if (checkMeta) {
                boolean foundMeta = false;
                for (Merged meta : metaQualifiers(annotation)) {
                    foundMeta = true;
                    boolean empty = meta.strings("value").stream().allMatch(String::isEmpty);
                    if (fallbackToMeta && empty) {
                        return Tri.FALSE;
                    }
                    Tri checked = checkQualifier(bean, meta, undecided);
                    if (checked != Tri.TRUE) {
                        return checked;
                    }
                }
                if (fallbackToMeta && !foundMeta) {
                    return Tri.FALSE;
                }
            }
        }
        return Tri.TRUE;
    }

    /**
     * {@code checkQualifier}: the same annotation, attributes included, on the bean's {@code @Bean} method, else on the
     * class of its object; else, where its only attribute is a {@code value} naming the bean (or an alias), TRUE.
     */
    private Tri checkQualifier(Bean bean, Merged annotation, List<String> undecided) {
        if (!annotation.complete()) {
            undecided.add("the qualifier " + written(annotation) + " can't be read through, as its class is missing");
            return Tri.UNKNOWN;
        }
        // The same annotation on the bean: its @Bean method's, else its class's. For a @Bean bean, Spring reads the class
        // getType gives: the declared type until the bean is made, then its object's class.
        Tri target = Tri.FALSE;
        Optional<String> unread = Optional.empty();
        Optional<Merged> onMethod = bean.factoryMethod().flatMap(method -> annotations.find(new Annotated.OnMethod(method), annotation.type(),
                Search.DIRECT));
        if (onMethod.isPresent()) {
            target = Tri.of(onMethod.get().values().equals(annotation.values()));
        } else {
            Tri declared = equal(onClass(bean.beanClass(), annotation.type()), annotation);
            target = declared;
            if (bean.kind() == Bean.Kind.BEAN_METHOD) {
                Fact<TypeName> made = BeanOrder.objectClass(bean, facts);
                if (made.truth() != Tri.TRUE || made.value() == null) {
                    target = declared == Tri.TRUE ? Tri.TRUE : Tri.UNKNOWN;
                    unread = Optional.of("whether bean " + bean.name() + " carries " + written(annotation) + " depends on the class of its object, "
                            + "which isn't known");
                } else if (!made.value().equals(bean.beanClass()) && equal(onClass(made.value(), annotation.type()), annotation) != declared) {
                    target = Tri.UNKNOWN;
                    unread = Optional.of("whether bean " + bean.name() + " carries " + written(annotation) + " depends on whether Spring reads its "
                            + "declared type " + bean.beanClass().simpleName() + " or its object's class " + made.value().simpleName()
                            + ", which isn't read");
                }
            }
        }
        if (target == Tri.TRUE) {
            return Tri.TRUE;
        }
        Map<String, AnnotationValue> attributes = annotation.values();
        boolean byName = !attributes.isEmpty() && attributes.entrySet().stream().allMatch(attribute -> attribute.getKey().equals("value")
                && attribute.getValue() instanceof AnnotationValue.Str name && names(bean).contains(name.value()));
        if (byName) {
            return Tri.TRUE;
        }
        if (target == Tri.UNKNOWN) {
            undecided.add(unread.orElseThrow());
            return Tri.UNKNOWN;
        }
        return Tri.FALSE;
    }

    private static Tri equal(Optional<Merged> found, Merged annotation) {
        return Tri.of(found.isPresent() && found.get().values().equals(annotation.values()));
    }

    /**
     * {@code AnnotationUtils.getAnnotation(beanClass, type)}: on the class, or meta-present there, or on a superclass
     * when the annotation is {@code @Inherited} (Spring's {@code @Qualifier} is; a custom one on a superclass is read
     * only if it is).
     */
    private Optional<Merged> onClass(TypeName type, TypeName annotation) {
        Optional<TypeName> current = Optional.of(type);
        for (int guard = 0; current.isPresent() && guard < 32; guard++) {
            Optional<TypeInfo> info = index.type(current.get());
            if (info.isEmpty() || info.get().origin() != Origin.APPLICATION) {
                return Optional.empty();
            }
            Optional<Merged> found = annotations.find(new Annotated.OnType(current.get()), annotation, Search.DIRECT);
            if (found.isPresent()) {
                return found;
            }
            if (!inherited(annotation)) {
                return Optional.empty();
            }
            current = info.get().superclass();
        }
        return Optional.empty();
    }

    private boolean inherited(TypeName annotation) {
        return index.type(annotation).map(info -> info.annotations().stream().anyMatch(written -> written.type().equals(INHERITED))).orElse(false);
    }

    /** {@code getSuggestedName}: the {@code value} of the first qualifier written on the field or parameter, if it is text. */
    private Optional<String> suggested(Point point) {
        for (Merged merged : written(point.element())) {
            if (isQualifier(merged.type())) {
                Optional<AnnotationValue> value = merged.value("value");
                if (value.isPresent() && value.get() instanceof AnnotationValue.Str text) {
                    return Optional.of(text.value());
                }
            }
        }
        return Optional.empty();
    }

    private static String written(Merged merged) {
        String values = merged.values().entrySet().stream()
                .map(entry -> (entry.getKey().equals("value") ? "" : entry.getKey() + " = ") + entry.getValue().render())
                .collect(Collectors.joining(", "));
        return "@" + merged.type().simpleName() + (values.isEmpty() ? "" : "(" + values + ")");
    }

}
