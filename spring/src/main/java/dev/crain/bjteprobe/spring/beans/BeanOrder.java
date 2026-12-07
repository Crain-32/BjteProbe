package dev.crain.bjteprobe.spring.beans;

import dev.crain.bjteprobe.code.AnnotationValue;
import dev.crain.bjteprobe.code.CodeIndex;
import dev.crain.bjteprobe.code.FieldInfo;
import dev.crain.bjteprobe.code.GenericType;
import dev.crain.bjteprobe.code.MethodInfo;
import dev.crain.bjteprobe.code.MethodKey;
import dev.crain.bjteprobe.code.MethodRef;
import dev.crain.bjteprobe.code.TypeInfo;
import dev.crain.bjteprobe.code.TypeName;
import dev.crain.bjteprobe.code.annotations.Annotated;
import dev.crain.bjteprobe.code.annotations.Merged;
import dev.crain.bjteprobe.code.annotations.MergedAnnotations;
import dev.crain.bjteprobe.code.input.Origin;
import dev.crain.bjteprobe.code.ir.FieldRef;
import dev.crain.bjteprobe.codequery.CodeTypes;
import dev.crain.bjteprobe.core.Applicability;
import dev.crain.bjteprobe.core.Evidence;
import dev.crain.bjteprobe.core.Fact;
import dev.crain.bjteprobe.core.Location;
import dev.crain.bjteprobe.core.Symbol;
import dev.crain.bjteprobe.core.Tri;
import dev.crain.bjteprobe.core.VersionRange;
import dev.crain.bjteprobe.dataflow.CallEffect;
import dev.crain.bjteprobe.dataflow.FieldWrite;
import dev.crain.bjteprobe.dataflow.StaticType;
import dev.crain.bjteprobe.dataflow.Summaries;
import dev.crain.bjteprobe.dataflow.Summary;
import dev.crain.bjteprobe.dataflow.Val;
import dev.crain.bjteprobe.query.schema.AttrSym;
import dev.crain.bjteprobe.query.schema.FactAccess;
import dev.crain.bjteprobe.query.schema.FactStrategy;
import dev.crain.bjteprobe.spring.annotations.AnnotationFacts;
import dev.crain.bjteprobe.spring.annotations.MergedAnnotation;
import dev.crain.bjteprobe.spring.annotations.SpringAnnotations;
import dev.crain.bjteprobe.spring.platform.SpringComponents;
import dev.crain.bjteprobe.spring.vocabulary.JakartaEe;
import dev.crain.bjteprobe.spring.vocabulary.SpringFramework;
import java.lang.reflect.AccessFlag;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.ConcurrentHashMap;

/**
 * How Spring orders beans, read from the code: the ingredients ({@code getOrder(t)}, {@code defaultOrder}, the class
 * of a bean's object, {@code objectClass(b)}) and the order they give a bean: {@code priorityOrdered(b)} for a
 * {@code PriorityOrdered} bean, {@code order(b)} for any other, so {@code orderedBy priorityOrdered(b) then order(b)}
 * is Spring's order.
 *
 * <p>The precedence is Framework's, the same in spring-core and spring-beans 5.3.31, 6.2.19, 7.0.10 and 7.1.0 (javap):
 * <ul>
 *   <li>{@code OrderComparator.doCompare} puts every {@code PriorityOrdered} object first, then compares orders.</li>
 *   <li>An injected collection ({@code List<T>}, {@code T[]}, {@code ObjectProvider.orderedStream()}) is sorted with
 *       {@code DefaultListableBeanFactory$FactoryAwareOrderSourceProvider}, whose sources are the {@code @Bean}
 *       method ({@code RootBeanDefinition.getResolvedFactoryMethod()}), then the bean definition's target type when
 *       it isn't the object's own class ({@code getTargetType()}). {@code OrderComparator.getOrder(Object,
 *       OrderSourceProvider)} takes the first source with an order, and only then the object itself.</li>
 *   <li>{@code AnnotationAwareOrderComparator.findOrder} asks {@code Ordered.getOrder()} first, then
 *       {@code OrderUtils.getOrderFromAnnotations} on the element's {@code TYPE_HIERARCHY}: {@code @Order}, then
 *       {@code @Priority}. A {@code Method} or {@code Class} source is never {@code Ordered}, so only its annotations
 *       count.</li>
 *   <li>No order at all is {@code Ordered.LOWEST_PRECEDENCE}: the {@code defaultOrder} relation.</li>
 * </ul>
 * 6.2 added a bean definition attribute {@code "order"} ({@code AbstractBeanDefinition.ORDER_ATTRIBUTE}) that the
 * order source provider reads first; no annotation sets it (in spring-context 6.2.19 only
 * {@code ConfigurationClassUtils} names the constant, for its own configuration-class order), so beans defined by
 * annotations don't have it.
 */
public final class BeanOrder {
    /** {@code Ordered.LOWEST_PRECEDENCE} = 2147483647 in spring-core 5.3.31, 6.2.19, 7.0.10 and 7.1.0 (javap). */
    private static final long LOWEST_PRECEDENCE = Integer.MAX_VALUE;
    private static final Object GET_ORDER_MEMO = new Object();
    private static final Object OBJECT_CLASS_MEMO = new Object();

    /**
     * The default order, for the Framework versions it was checked in: the {@code defaultOrder} relation's body for
     * Framework 5.3 on. Below 5.3 (not a supported version) there is no body: no row, the relation is incomplete
     * ({@code NO_BODY}), and an unordered bean's order is undetermined there.
     */
    public static final FactStrategy DEFAULT_ORDER = FactStrategy.body("beans.default-order",
            new Applicability.InRange(SpringComponents.SPRING_FRAMEWORK, VersionRange.atLeast("5.3")), List.of(BeanFacts.DEFAULT_ORDER),
            extraction -> extraction.add(BeanFacts.DEFAULT_ORDER, Fact.of(new DefaultOrder(LOWEST_PRECEDENCE, "Ordered.LOWEST_PRECEDENCE"),
                    new Evidence("OrderComparator.getOrder(Object) returns Ordered.LOWEST_PRECEDENCE for an object with no order",
                            Location.member("org.springframework.core.OrderComparator", "getOrder(Ljava/lang/Object;)I")))));

    private BeanOrder() {
    }

    /**
     * {@code getOrder(t)}: what {@code t}'s {@code getOrder()} returns, read through dataflow. Determined when it
     * returns a constant, or a field holding one: a compile-time constant, a {@code static final} field its class
     * initialiser sets once, or an instance field every constructor of {@code t} sets to the same constant and that
     * nothing else writes (it is final, or private and no other method of its class writes it). Otherwise no value,
     * saying why. FALSE (no such value) when {@code t} isn't {@code Ordered}.
     */
    static Fact<Long> getOrder(TypeName type, FactAccess facts) {
        Map<TypeName, Fact<Long>> memo = facts.memo(GET_ORDER_MEMO, ConcurrentHashMap::new);
        return memo.computeIfAbsent(type, key -> readGetOrder(key, facts));
    }

    /**
     * {@code priorityOrdered(b)}: the order of a bean whose object is {@code PriorityOrdered}, which Spring sorts
     * before every other ({@link #orderOf} says how it is read); no value (a FALSE fact, saying why) for any other
     * bean. Undetermined when it isn't known whether the object is {@code PriorityOrdered}: its class isn't known (a
     * {@code @Bean} method declared as an interface or abstract class, returning something other than a new object),
     * or a supertype is missing.
     */
    static Fact<Long> priorityOrdered(Bean bean, FactAccess facts) {
        Fact<Tri> priority = isPriorityOrdered(bean, facts);
        return switch (priority.value()) {
            case TRUE -> orderOf(bean, facts).and(priority);
            case FALSE -> priority.<Long>withValue(null).withTruth(Tri.FALSE);
            case UNKNOWN -> priority.undetermined();
        };
    }

    /**
     * {@code order(b)}: the order Spring sorts a bean whose object isn't {@code PriorityOrdered} by, in an injected
     * collection ({@link #orderOf}); no value (a FALSE fact, saying why) for a {@code PriorityOrdered} one, which
     * {@link #priorityOrdered} orders. Where it isn't known whether the object is {@code PriorityOrdered}, the order
     * keeps its value, UNKNOWN, saying why.
     */
    public static Fact<Long> order(Bean bean, FactAccess facts) {
        Fact<Tri> priority = isPriorityOrdered(bean, facts);
        return switch (priority.value()) {
            case TRUE -> priority.<Long>withValue(null).withTruth(Tri.FALSE);
            case FALSE -> orderOf(bean, facts);
            case UNKNOWN -> orderOf(bean, facts).and(priority);
        };
    }

    /**
     * Whether the bean's object is {@code PriorityOrdered}, saying why: TRUE or FALSE as its class says, UNKNOWN
     * (with the truth UNKNOWN too) when its class isn't known or a supertype is missing.
     */
    private static Fact<Tri> isPriorityOrdered(Bean bean, FactAccess facts) {
        if (facts.scan().facet(CodeIndex.class).isEmpty()) {
            return Fact.of(Tri.UNKNOWN, new Evidence("the scan has no code index", bean.source())).withTruth(Tri.UNKNOWN);
        }
        Fact<TypeName> runtime = objectClass(bean, facts);
        if (runtime.value() == null) {
            return runtime.withValue(Tri.UNKNOWN).because(new Evidence("whether the object is PriorityOrdered isn't known, since its class isn't", bean.source()));
        }
        String type = runtime.value().binaryName();
        Location at = Location.type(type);
        return switch (subtype(runtime.value(), SpringFramework.PRIORITY_ORDERED, facts)) {
            case TRUE -> runtime.withValue(Tri.TRUE).because(new Evidence(type + " is PriorityOrdered, which priorityOrdered(b) orders", at));
            case FALSE -> runtime.withValue(Tri.FALSE).because(new Evidence(type + " isn't PriorityOrdered, which order(b) orders", at));
            case UNKNOWN -> runtime.withValue(Tri.UNKNOWN).withTruth(Tri.UNKNOWN)
                    .because(new Evidence("whether " + type + " is PriorityOrdered isn't known: a supertype is missing", at));
        };
    }

    /**
     * The order Spring sorts the bean by in an injected collection, with evidence naming what set it, whether or
     * not it is {@code PriorityOrdered}. Undetermined, saying why, when that can't be read: {@code getOrder()} isn't a
     * constant, the object's class isn't known, an annotation can't be read, or the Framework version has no
     * {@code defaultOrder}.
     */
    private static Fact<Long> orderOf(Bean bean, FactAccess facts) {
        Optional<CodeIndex> index = facts.scan().facet(CodeIndex.class);
        if (index.isEmpty()) {
            return unknown(new Evidence("the scan has no code index", bean.source()));
        }
        // The sources the order source provider gives: the @Bean method, then the target type when the object's class differs.
        Fact<TypeName> runtime = objectClass(bean, facts);
        List<Annotated> sources = new ArrayList<>();
        bean.factoryMethod().ifPresent(method -> sources.add(new Annotated.OnMethod(method)));
        boolean proxied = bean.mode() == Bean.ConfigMode.FULL;
        boolean targetDiffers = bean.kind() == Bean.Kind.BEAN_METHOD
                ? runtime.value() == null || !runtime.value().equals(bean.beanClass())
                : proxied;
        if (targetDiffers) {
            sources.add(new Annotated.OnType(bean.beanClass()));
        }
        for (Annotated source : sources) {
            Optional<Fact<Long>> annotated = annotationOrder(source, facts);
            if (annotated.isPresent()) {
                return annotated.get();
            }
        }
        // The object itself: Ordered, then its class's annotations.
        if (runtime.value() == null) {
            return runtime.undetermined();
        }
        TypeName type = runtime.value();
        Tri ordered = subtype(type, SpringFramework.ORDERED, facts);
        if (ordered == Tri.UNKNOWN) {
            return runtime.<Long>undetermined().because(new Evidence("whether " + type.binaryName() + " is Ordered isn't known: a supertype is missing",
                    Location.type(type.binaryName())));
        }
        Optional<Fact<Long>> annotated = targetDiffers && type.equals(bean.beanClass()) ? Optional.empty()
                : annotationOrder(new Annotated.OnType(type), facts);
        if (ordered == Tri.TRUE) {
            Fact<Long> value = getOrder(type, facts).and(runtime);
            if (value.value() != null && annotated.isPresent() && annotated.get().value() != null
                    && !annotated.get().value().equals(value.value())) {
                // A proxy's class differs from the bean's, which makes the class's annotation decide instead.
                return value.and(annotated.get()).<Long>undetermined().because(new Evidence("getOrder() and the annotation disagree: Spring uses "
                        + "getOrder() for the bean itself, the annotation when the bean is proxied, which the runtime decides",
                        Location.type(type.binaryName())));
            }
            return value;
        }
        if (annotated.isPresent()) {
            return annotated.get().and(runtime);
        }
        List<Fact<DefaultOrder>> defaults = facts.rows(BeanFacts.DEFAULT_ORDER).stream().filter(row -> row.truth() != Tri.FALSE).toList();
        if (defaults.isEmpty()) {
            return runtime.<Long>undetermined().because(new Evidence("no @Order, @Priority or Ordered, and no defaultOrder for this Framework version",
                    bean.source()));
        }
        Fact<DefaultOrder> fallback = defaults.getFirst();
        return Fact.of(fallback.value().value(), new Evidence("no @Order, @Priority or Ordered: Spring's default, "
                + fallback.value().constant(), bean.source())).and(fallback).and(runtime);
    }

    /**
     * {@code registered(b)}: where Spring registers the bean's definition ({@link BeanRegistration}): its class's own, or
     * its {@code @Bean} method's place in the class that declares it, counting that class's methods in class file order,
     * then its superclasses'. Undetermined, saying why, when the method can't be found there or the scan has no code
     * index.
     */
    static Fact<BeanRegistration> registered(Bean bean, FactAccess facts) {
        if (bean.kind() != Bean.Kind.BEAN_METHOD || bean.factoryMethod().isEmpty()) {
            return Fact.of(new BeanRegistration(bean.declaredBy(), -1, ""));
        }
        MethodRef method = bean.factoryMethod().get();
        Optional<CodeIndex> index = facts.scan().facet(CodeIndex.class);
        if (index.isEmpty()) {
            return unknown(new Evidence("the scan has no code index", bean.source()));
        }
        int position = 0;
        for (TypeName type = bean.declaredBy(); type != null; ) {
            Optional<TypeInfo> info = index.get().type(type);
            if (info.isEmpty()) {
                break;
            }
            for (MethodInfo declared : info.get().methods()) {
                if (declared.ref().equals(method)) {
                    return Fact.of(new BeanRegistration(bean.declaredBy(), position, method.name()));
                }
                position++;
            }
            type = info.get().superclass().orElse(null);
        }
        return unknown(new Evidence("where " + CodeTypes.render(method) + " is declared in " + bean.declaredBy().binaryName()
                + " or its superclasses can't be read", bean.source()));
    }

    /**
     * {@code objectClass(b)}: the class of the bean's object, as far as the code says: the class itself, or for a
     * {@code @Bean} method the class of the new object it returns (for a lambda, its interface, the only type its class
     * has), else the concrete class a call it returns is typed as, bound from the generic signatures
     * ({@code http.build()} is a DefaultSecurityFilterChain; see {@link #callResult}), else the class the
     * {@code builtObject} version fact gives a library builder's call ({@code ServerHttpSecurity#build()} makes a
     * MatcherSecurityWebFilterChain), else its declared return type
     * when that is a concrete class (as call resolution reads it; evidence says so). Undetermined, saying why, when the
     * method is declared as an interface or abstract class and returns something else, or the scan has no code index.
     * {@code b.class} stays the declared type.
     *
     * <p>A {@code @Bean} method's is read through dataflow once per bean, scan and version context
     * ({@link FactAccess#memo}): it depends on nothing else, and {@code priorityOrdered(b)} and {@code order(b)} each
     * ask for it.
     */
    public static Fact<TypeName> objectClass(Bean bean, FactAccess facts) {
        if (bean.kind() != Bean.Kind.BEAN_METHOD || bean.factoryMethod().isEmpty()) {
            return Fact.of(bean.beanClass());
        }
        Map<Bean, Fact<TypeName>> memo = facts.memo(OBJECT_CLASS_MEMO, ConcurrentHashMap::new);
        return memo.computeIfAbsent(bean, key -> readObjectClass(key, facts));
    }

    private static Fact<TypeName> readObjectClass(Bean bean, FactAccess facts) {
        if (facts.scan().facet(CodeIndex.class).isEmpty()) {
            return unknown(new Evidence("the scan has no code index", bean.source()));
        }
        CodeIndex index = facts.scan().require(CodeIndex.class);
        MethodRef method = bean.factoryCode(index.hierarchy()).orElseThrow();
        Location at = location(method);
        Optional<Val> returned = Summaries.of(index).summary(method).flatMap(Summary::returned);
        if (returned.orElse(null) instanceof Val.Fn lambda) {
            // A lambda's or method reference's class implements only its interface, and carries no annotations.
            return Fact.of(lambda.iface(), new Evidence("the @Bean method returns a lambda, whose class implements only "
                    + lambda.iface().binaryName(), at));
        }
        Set<TypeName> allocated = new TreeSet<>();
        if (returned.isPresent() && allocations(returned.get(), allocated)) {
            if (allocated.size() == 1) {
                TypeName type = allocated.iterator().next();
                return Fact.of(type, new Evidence("the @Bean method returns a new " + type.binaryName(), at));
            }
        }
        if (returned.orElse(null) instanceof Val.Call call) {
            Optional<Fact<TypeName>> built = callResult(call, index, at);
            if (built.isPresent()) {
                return built.get();
            }
            Optional<Fact<TypeName>> known = builtObject(call, facts, at);
            if (known.isPresent()) {
                return known.get();
            }
        }
        Optional<TypeInfo> declared = index.type(bean.beanClass());
        if (declared.isPresent() && !declared.get().isInterface() && !declared.get().is(AccessFlag.ABSTRACT)) {
            return Fact.of(bean.beanClass(), new Evidence("read as the @Bean method's declared type, " + bean.beanClass().binaryName()
                    + ", since what it returns isn't a new object", at));
        }
        String what = declared.isEmpty() ? "missing from the classpath" : declared.get().isInterface() ? "an interface" : "an abstract class";
        return unknown(new Evidence("the class of the object the @Bean method returns isn't known: it is declared as "
                + bean.beanClass().binaryName() + ", " + what, at));
    }

    /**
     * The class of what a call returns, when the type it returns, bound from the generic signatures
     * ({@link StaticType}), is a concrete class: {@code http.build()} is {@code O build()} on
     * {@code AbstractSecurityBuilder<O>}, which HttpSecurity extends as
     * {@code AbstractConfiguredSecurityBuilder<DefaultSecurityFilterChain, HttpSecurity>} (Security 5.7.11, 6.5.11 and
     * 7.2.0, javap), so a {@code SecurityFilterChain} bean returning it is a DefaultSecurityFilterChain. A concrete type
     * is read as the object's class, as a {@code @Bean} method's concrete declared type is. Empty where the type is
     * erased (nothing binds its variable), an interface or abstract class, or missing.
     */
    private static Optional<Fact<TypeName>> callResult(Val.Call call, CodeIndex index, Location at) {
        StaticType type = StaticType.returnedBy(index, call.method(), Optional.empty(), call.args());
        Optional<TypeInfo> info = index.type(type.name());
        if (type.erased() || type.name().equals(TypeName.OBJECT) || info.isEmpty() || info.get().isInterface()
                || info.get().is(AccessFlag.ABSTRACT)) {
            return Optional.empty();
        }
        Optional<GenericType> declared = index.hierarchy().resolve(call.method().owner(), call.method().key()).flatMap(MethodInfo::genericReturnType);
        String how = declared.orElse(null) instanceof GenericType.Variable variable
                ? ", declared to return " + variable.name() + ", which " + call.method().owner().simpleName() + " binds to " + type.name().binaryName()
                : ", declared to return " + type.name().binaryName();
        return Optional.of(Fact.of(type.name(), new Evidence("the @Bean method returns " + call.render() + how, at)));
    }

    /**
     * The class of what a call returns, from the {@code builtObject} version fact: a library builder declared to return
     * an interface ({@code ServerHttpSecurity#build()} makes a MatcherSecurityWebFilterChain). Read only where the code
     * index can't say ({@link #callResult} is empty), so the fact's coverage matters only there. Empty when no row names
     * the call's method.
     */
    private static Optional<Fact<TypeName>> builtObject(Val.Call call, FactAccess facts, Location at) {
        if (!call.args().isEmpty()) {
            return Optional.empty();
        }
        for (Fact<BuiltObject> row : facts.rows(BeanFacts.BUILT_OBJECT)) {
            if (row.truth() != Tri.FALSE && row.value().owner().equals(call.method().owner()) && row.value().method().equals(call.method().name())) {
                return Optional.of(Fact.of(row.value().objectClass(), new Evidence("the @Bean method returns " + call.render() + ", which makes a "
                        + row.value().objectClass().binaryName() + " (builtObject)", at)).and(row));
            }
        }
        return Optional.empty();
    }

    /** Whether {@code value} is only new objects (one, or a choice of them), adding their classes. */
    private static boolean allocations(Val value, Set<TypeName> into) {
        return switch (value) {
            case Val.Obj obj -> {
                into.add(obj.type());
                yield true;
            }
            case Val.OneOf choice -> choice.options().stream().allMatch(option -> allocations(option, into));
            default -> false;
        };
    }

    /** The first {@code @Order}, else {@code @Priority}, on the element and its type hierarchy, as {@code OrderUtils} reads it. */
    private static Optional<Fact<Long>> annotationOrder(Annotated element, FactAccess facts) {
        CodeIndex index = facts.scan().require(CodeIndex.class);
        if (index.type(MergedAnnotation.owner(element)).isEmpty()) {
            return Optional.of(unknown(new Evidence(MergedAnnotation.owner(element).binaryName()
                    + " can't be read, so its annotations are unknown", MergedAnnotation.location(element))));
        }
        List<Merged> all = SpringAnnotations.of(facts).all(element, MergedAnnotations.Search.TYPE_HIERARCHY);
        for (AttrSym<Long> attribute : List.of(SpringFramework.Order.VALUE, JakartaEe.Priority.VALUE)) {
            Set<String> names = AnnotationFacts.names(attribute.owner(), facts.scan());
            for (Merged merged : all) {
                if (names.contains(merged.type().binaryName())) {
                    Location at = MergedAnnotation.location(merged.declaredOn());
                    Long value = read(merged, attribute, facts);
                    String written = "@" + merged.type().simpleName() + (value == null ? "" : "(" + value + ")") + " on "
                            + MergedAnnotation.element(merged.declaredOn());
                    return Optional.of(value == null
                            ? unknown(new Evidence(written + " has no readable value", at))
                            : Fact.of(value, new Evidence(written, at)));
                }
            }
        }
        return all.stream().filter(merged -> !merged.complete()).findFirst()
                .map(unread -> unknown(new Evidence("@" + unread.type().simpleName() + " on "
                        + MergedAnnotation.element(element) + " can't be read through: its class is missing, so it may carry @Order",
                        MergedAnnotation.location(element))));
    }

    private static Long read(Merged merged, AttrSym<Long> attribute, FactAccess facts) {
        Set<String> spellings = AnnotationFacts.names(attribute.spellings(), facts.scan());
        for (String name : spellings) {
            Optional<AnnotationValue> value = merged.value(name);
            if (value.isPresent()) {
                return attribute.decode(value.get());
            }
        }
        return null;
    }

    /** {@code type} is a subtype of one of {@code symbol}'s spellings. */
    private static Tri subtype(TypeName type, Symbol symbol, FactAccess facts) {
        CodeIndex index = facts.scan().require(CodeIndex.class);
        Tri any = Tri.FALSE;
        for (String name : AnnotationFacts.names(symbol, facts.scan())) {
            any = any.or(index.hierarchy().isSubtype(type, TypeName.of(name)));
        }
        return any;
    }

    private static Fact<Long> readGetOrder(TypeName type, FactAccess facts) {
        Location at = Location.type(type.binaryName());
        Optional<CodeIndex> found = facts.scan().facet(CodeIndex.class);
        if (found.isEmpty()) {
            return unknown(new Evidence("the scan has no code index", at));
        }
        CodeIndex index = found.get();
        Tri ordered = subtype(type, SpringFramework.ORDERED, facts);
        if (ordered == Tri.FALSE) {
            return Fact.<Long>of(null).withTruth(Tri.FALSE).because(new Evidence(type.binaryName() + " isn't Ordered", at));
        }
        if (ordered == Tri.UNKNOWN) {
            return unknown(new Evidence("whether " + type.binaryName() + " is Ordered isn't known: "
                    + "a supertype is missing", at));
        }
        String name = AnnotationFacts.names(SpringFramework.GET_ORDER, facts.scan()).stream().findFirst()
                .orElse(SpringFramework.GET_ORDER.candidates().getFirst().name());
        Optional<MethodInfo> implementation = index.hierarchy().dispatch(type, new MethodRef(type, new MethodKey(name, "()I")));
        if (implementation.isEmpty()) {
            return unknown(new Evidence(type.binaryName() + " has no concrete getOrder(): it is abstract, "
                    + "or a supertype is missing", at));
        }
        MethodRef method = implementation.get().ref();
        Location where = location(method);
        if (index.origin(method.owner()) != Origin.APPLICATION) {
            return unknown(new Evidence("getOrder() is " + method.owner().binaryName()
                    + "'s, library code the analysis doesn't read", where));
        }
        Summaries summaries = Summaries.of(index);
        Optional<Val> returned = summaries.summary(method).flatMap(Summary::returned);
        if (returned.isEmpty()) {
            return unknown(new Evidence(CodeTypes.render(method) + " couldn't be analysed", where));
        }
        Reading reading = constant(returned.get(), type, index, summaries);
        String prefix = method.owner().simpleName() + ".getOrder() returns ";
        return reading.value() != null
                ? Fact.of(reading.value(), new Evidence(prefix + reading.value() + reading.how(), where))
                : unknown(new Evidence(prefix + returned.get().render() + ", " + reading.how(), where));
    }

    /** A constant's value and how it was read, or no value and why not. */
    private record Reading(Long value, String how) {
        static Reading unknown(String why) {
            return new Reading(null, why);
        }
    }

    private static Reading constant(Val value, TypeName type, CodeIndex index, Summaries summaries) {
        return switch (value) {
            case Val.Const constant when constant.value() instanceof Integer number -> new Reading((long) number, "");
            case Val.Static read -> staticField(read.field(), index, summaries);
            case Val.Field read when read.base() instanceof Val.This -> instanceField(read.field(), type, index, summaries);
            case Val.OneOf choice -> {
                Set<Long> values = new TreeSet<>();
                for (Val option : choice.options()) {
                    Reading reading = constant(option, type, index, summaries);
                    if (reading.value() == null) {
                        yield Reading.unknown("one of several values, not all constants");
                    }
                    values.add(reading.value());
                }
                yield values.size() == 1 ? new Reading(values.iterator().next(), " on every path")
                        : Reading.unknown("one of " + values + " depending on the path taken");
            }
            default -> Reading.unknown("which isn't a constant");
        };
    }

    private static Reading staticField(FieldRef field, CodeIndex index, Summaries summaries) {
        Optional<FieldInfo> info = index.type(field.owner()).flatMap(owner -> owner.field(field.name()));
        String name = field.owner().simpleName() + "." + field.name();
        if (info.isEmpty()) {
            return Reading.unknown(name + " can't be read");
        }
        if (info.get().constantValue().orElse(null) instanceof Integer number) {
            return new Reading((long) number, " (" + name + ")");
        }
        if (!info.get().is(AccessFlag.FINAL)) {
            return Reading.unknown("a static field that isn't final");
        }
        Optional<MethodRef> initialiser = index.type(field.owner()).flatMap(owner -> owner.methods().stream()
                .filter(method -> method.name().equals("<clinit>")).findFirst()).map(MethodInfo::ref);
        List<Val> written = initialiser.flatMap(summaries::analyze).map(flow -> flow.writes().stream()
                .filter(write -> write.base().isEmpty() && write.field().name().equals(field.name()) && write.field().owner().equals(field.owner()))
                .map(FieldWrite::value).toList()).orElse(List.of());
        if (written.size() == 1 && written.getFirst() instanceof Val.Const constant && constant.value() instanceof Integer number) {
            return new Reading((long) number, " (" + name + ", set by its class initialiser)");
        }
        return Reading.unknown("a static field its class initialiser doesn't set to one constant");
    }

    private static Reading instanceField(FieldRef field, TypeName type, CodeIndex index, Summaries summaries) {
        Optional<TypeInfo> owner = index.type(field.owner());
        Optional<FieldInfo> info = owner.flatMap(found -> found.field(field.name()));
        String name = field.owner().simpleName() + "." + field.name();
        if (info.isEmpty()) {
            return Reading.unknown(name + " can't be read");
        }
        if (!info.get().is(AccessFlag.FINAL)) {
            if (!info.get().is(AccessFlag.PRIVATE)) {
                return Reading.unknown("a field that is neither final nor private, so other classes may change it");
            }
            for (MethodInfo method : owner.get().methods()) {
                if (method.isConstructor() || method.isStatic() || !method.hasCode()) {
                    continue;
                }
                boolean writes = summaries.summary(method.ref()).map(summary -> summary.writes().stream()
                        .anyMatch(write -> write.base() instanceof Val.This && write.field().name().equals(field.name()))).orElse(false);
                if (writes) {
                    return Reading.unknown(CodeTypes.name(method.ref()) + "() also writes " + field.name());
                }
            }
        }
        Set<Long> values = new TreeSet<>();
        List<MethodInfo> constructors = index.type(type).map(found -> found.methods().stream().filter(MethodInfo::isConstructor).toList())
                .orElse(List.of());
        if (constructors.isEmpty()) {
            return Reading.unknown(type.binaryName() + " has no constructor to read");
        }
        for (MethodInfo constructor : constructors) {
            Val stored = null;
            for (CallEffect.Write write : summaries.summary(constructor.ref()).map(Summary::writes).orElse(List.of())) {
                if (write.base() instanceof Val.This && write.field().name().equals(field.name())) {
                    stored = write.value();
                }
            }
            if (!(stored instanceof Val.Const constant) || !(constant.value() instanceof Integer number)) {
                return Reading.unknown("a field " + CodeTypes.render(constructor.ref()) + " doesn't set to a constant");
            }
            values.add((long) number);
        }
        return values.size() == 1 ? new Reading(values.iterator().next(), " (" + name + ", set by every constructor)")
                : Reading.unknown("a field the constructors set to " + values);
    }

    /** No value, UNKNOWN, because of {@code why}. */
    private static <T> Fact<T> unknown(Evidence why) {
        return Fact.<T>of(null).<T>undetermined().because(why);
    }

    private static Location location(MethodRef method) {
        return Location.member(method.owner().binaryName(), method.key().render());
    }
}
