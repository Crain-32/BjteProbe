package dev.crain.bjteprobe.spring.flow;

import dev.crain.bjteprobe.code.TypeName;
import dev.crain.bjteprobe.codequery.CodeTypes;
import dev.crain.bjteprobe.core.Applicability;
import dev.crain.bjteprobe.core.Component;
import dev.crain.bjteprobe.core.Fact;
import dev.crain.bjteprobe.core.Location;
import dev.crain.bjteprobe.core.Symbol.TypeSym;
import dev.crain.bjteprobe.core.Tri;
import dev.crain.bjteprobe.core.VersionRange;
import dev.crain.bjteprobe.query.schema.Attr;
import dev.crain.bjteprobe.query.schema.Builtins;
import dev.crain.bjteprobe.query.schema.EntityType;
import dev.crain.bjteprobe.query.schema.EnumType;
import dev.crain.bjteprobe.query.schema.Extraction;
import dev.crain.bjteprobe.query.schema.FactStrategy;
import dev.crain.bjteprobe.query.schema.Prim;
import dev.crain.bjteprobe.query.schema.RelationDef;
import dev.crain.bjteprobe.spring.annotations.AnnotationFacts;
import dev.crain.bjteprobe.spring.flow.Advice.Family;
import dev.crain.bjteprobe.spring.platform.SpringComponents;
import dev.crain.bjteprobe.spring.vocabulary.JakartaEe;
import dev.crain.bjteprobe.spring.vocabulary.SpringAop;
import dev.crain.bjteprobe.spring.vocabulary.SpringSecurity;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

/**
 * The version facts behind {@code proxied(c)} and {@code advice(c)}: how Spring proxies a bean, and which advisors
 * annotations switch on, in what order, on which methods. Three relations, one per component that decides:
 *
 * <ul>
 *   <li>{@code proxyingDefault} (Boot): Boot's {@code AopAutoConfiguration} proxies classes (CGLIB) unless
 *       {@code spring.aop.proxy-target-class} or {@code spring.aop.auto} is {@code false}.</li>
 *   <li>{@code adviceDefault} (Framework): transactions, caching and {@code @Async}, each enabled by its
 *       {@code @Enable...} annotation, ordered by its {@code order} attribute; whether it reads public methods only;
 *       whether {@code @Async} goes before existing advisors and follows the global class proxying.</li>
 *   <li>{@code methodSecurityAdvice} (Security): {@code @EnableMethodSecurity}'s interceptors, each at its default order
 *       (plus {@code offset} from 6.3), and {@code @EnableGlobalMethodSecurity}'s one interceptor at its {@code order},
 *       which asks its sources in turn ({@code rank}) and applies the first that finds an annotation.</li>
 * </ul>
 *
 * <p>The evidence is javap of the jars from Maven Central (Boot autoconfigure 2.7.18, 3.4.0, 3.5.0, 3.5.16, 4.2.0;
 * Framework 5.3.31, 6.0.0–6.0.23, 6.1.0, 6.2.0–6.2.19, 7.0.0–7.0.11, 7.1.0; Security config and core 5.7.11, 5.8.x,
 * 6.0.x, 6.1.x, 6.2.0, 6.2.8, 6.3.0, 6.5.11, 7.0.0, 7.2.0).
 */
public final class ProxyDefaults {
    /**
     * What an advisor does where a method (or, failing it, its class) has several of its annotations: the method's
     * overridden methods and meta-annotations count, as Spring's merged annotations reach them.
     */
    public enum Duplicates {
        /** The first one found applies (Spring's {@code AnnotationUtils.findAnnotation}). */
        FIRST_WINS,
        /** Any two in the method's type hierarchy, or else its class's, fail every call (Security 5.6 to 6.2). */
        FAIL_ANY,
        /** Two that differ, in the method's type hierarchy or else its class's, fail every call (Security 6.3). */
        FAIL_DISTINCT,
        /**
         * Two found at the closest level, the method itself, else what it overrides in each supertype that declares one,
         * else its class, else its supertypes, fail every call, even equal ones (Security 6.4 on).
         */
        FAIL_CLOSEST
    }

    /** Which class's annotation an advisor reads for a method that carries none. */
    public enum ClassLevel {
        /** The class that declares the method Spring calls (the most specific method): an inherited method reads its superclass's. */
        DECLARING_CLASS,
        /** The class of the object the proxy wraps. */
        OBJECT_CLASS
    }

    /**
     * A row of {@code proxyingDefault}: what Boot's AOP auto-configuration does when the properties don't say.
     *
     * @param classProxying whether it proxies classes (CGLIB) when {@code classKey} isn't set
     * @param autoKey       the property that switches the auto-configuration off ({@code false})
     * @param classKey      the property that asks for interface (JDK) proxies ({@code false})
     */
    public record ProxyingDefault(Tri classProxying, String autoKey, String classKey, String reason, Location source) {
        public static final EntityType<ProxyingDefault> TYPE = EntityType.of("ProxyingDefault", ProxyingDefault.class,
                row -> "classProxying " + row.classProxying());
        public static final Attr<ProxyingDefault, Tri> CLASS_PROXYING = TYPE.attr("classProxying", Prim.BOOL, ProxyingDefault::classProxying);
        public static final Attr<ProxyingDefault, String> AUTO_KEY = TYPE.attr("autoKey", Prim.STRING, ProxyingDefault::autoKey);
        public static final Attr<ProxyingDefault, String> CLASS_KEY = TYPE.attr("classKey", Prim.STRING, ProxyingDefault::classKey);
        public static final Attr<ProxyingDefault, String> REASON = TYPE.attr("reason", Prim.STRING, ProxyingDefault::reason);
        public static final Attr<ProxyingDefault, Location> SOURCE = TYPE.attr("source", Builtins.LOCATION, ProxyingDefault::source);
    }

    /**
     * A row of {@code adviceDefault} or {@code methodSecurityAdvice}: an annotation an advisor reads.
     *
     * @param family          the advisor
     * @param annotation      an annotation it reads on methods and classes
     * @param enabler         the {@code @Enable...} annotation that registers it
     * @param switchAttribute the enabler's attribute that must be true for it ({@code prePostEnabled}), or empty
     * @param order           its order when the enabler doesn't set one: {@code Integer.MAX_VALUE} for the families an
     *                        {@code order} attribute orders (its default)
     * @param orderAttribute  the enabler's attribute that sets the order ({@code order}), or that is added to it
     *                        ({@code offset}, 6.3+), or empty
     * @param rank            where one interceptor asks several attribute sources in turn and uses the first that
     *                        finds an annotation ({@code @EnableGlobalMethodSecurity}'s
     *                        {@code DelegatingMethodSecurityMetadataSource}: pre/post 1, {@code @Secured} 2, JSR-250 3),
     *                        this row's source's place in that order; 1 for an advisor that reads its annotations as one
     *                        source
     * @param duplicates      what it does where it finds several of its annotations
     * @param classLevel      which class's annotation it reads for a method that carries none
     * @param classPointcut   whether an annotation on the object's class (or a supertype) alone puts the advisor on the
     *                        bean's proxy, whatever the methods' attributes ({@code AnnotationMatchingPointcut} on the
     *                        class): FALSE where the advisor applies only to methods its attribute source finds something for
     * @param publicOnly      whether it reads public methods only
     * @param first           whether it goes before the advisors already on a proxy, whatever its order
     * @param classProxying   whether its own proxy (made when no other advisor applies) follows the global class
     *                        proxying Boot asks for; FALSE: only its enabler's {@code proxyTargetClass}
     */
    public record AdviceDefault(Family family, TypeName annotation, TypeName enabler, String switchAttribute, long order, String orderAttribute,
            long rank, Duplicates duplicates, ClassLevel classLevel, Tri classPointcut, Tri publicOnly, Tri first, Tri classProxying, String reason,
            Location source) {
        public static final EntityType<AdviceDefault> TYPE = EntityType.of("AdviceDefault", AdviceDefault.class,
                row -> row.family() + " @" + row.annotation().simpleName());
        public static final Attr<AdviceDefault, Family> FAMILY = TYPE.attr("family", EnumType.of(Family.class), AdviceDefault::family);
        public static final Attr<AdviceDefault, TypeName> ANNOTATION = TYPE.attr("annotation", CodeTypes.TYPE, AdviceDefault::annotation);
        public static final Attr<AdviceDefault, TypeName> ENABLER = TYPE.attr("enabler", CodeTypes.TYPE, AdviceDefault::enabler);
        public static final Attr<AdviceDefault, String> SWITCH = TYPE.attr("switch", Prim.STRING, AdviceDefault::switchAttribute);
        public static final Attr<AdviceDefault, Long> ORDER = TYPE.attr("order", Prim.INT, AdviceDefault::order);
        public static final Attr<AdviceDefault, String> ORDER_ATTRIBUTE = TYPE.attr("orderAttribute", Prim.STRING, AdviceDefault::orderAttribute);
        public static final Attr<AdviceDefault, Long> RANK = TYPE.attr("rank", Prim.INT, AdviceDefault::rank);
        public static final Attr<AdviceDefault, Duplicates> DUPLICATES = TYPE.attr("duplicates", EnumType.of(Duplicates.class),
                AdviceDefault::duplicates);
        public static final Attr<AdviceDefault, ClassLevel> CLASS_LEVEL = TYPE.attr("classLevel", EnumType.of(ClassLevel.class),
                AdviceDefault::classLevel);
        public static final Attr<AdviceDefault, Tri> CLASS_POINTCUT = TYPE.attr("classPointcut", Prim.BOOL, AdviceDefault::classPointcut);
        public static final Attr<AdviceDefault, Tri> PUBLIC_ONLY = TYPE.attr("publicOnly", Prim.BOOL, AdviceDefault::publicOnly);
        public static final Attr<AdviceDefault, Tri> FIRST = TYPE.attr("first", Prim.BOOL, AdviceDefault::first);
        public static final Attr<AdviceDefault, Tri> CLASS_PROXYING = TYPE.attr("classProxying", Prim.BOOL, AdviceDefault::classProxying);
        public static final Attr<AdviceDefault, String> REASON = TYPE.attr("reason", Prim.STRING, AdviceDefault::reason);
        public static final Attr<AdviceDefault, Location> SOURCE = TYPE.attr("source", Builtins.LOCATION, AdviceDefault::source);
    }

    public static final RelationDef<ProxyingDefault> PROXYING_DEFAULT = RelationDef.of("proxyingDefault", ProxyingDefault.TYPE);
    public static final RelationDef<AdviceDefault> ADVICE_DEFAULT = RelationDef.of("adviceDefault", AdviceDefault.TYPE);
    public static final RelationDef<AdviceDefault> METHOD_SECURITY_ADVICE = RelationDef.of("methodSecurityAdvice", AdviceDefault.TYPE);

    static final long LOWEST = Integer.MAX_VALUE;

    private static final Location BOOT_AOP = Location.member("org.springframework.boot.autoconfigure.aop.AopAutoConfiguration$ClassProxyingConfiguration",
            "<init>");
    private static final Location TX_SOURCE = Location.member("org.springframework.transaction.annotation.ProxyTransactionManagementConfiguration",
            "transactionAttributeSource");
    private static final Location TX_ADVISOR = Location.member("org.springframework.transaction.annotation.ProxyTransactionManagementConfiguration",
            "transactionAdvisor");
    private static final Location CACHE_ADVISOR = Location.member("org.springframework.cache.annotation.ProxyCachingConfiguration", "cacheAdvisor");
    private static final Location ASYNC_ADVISOR = Location.member("org.springframework.scheduling.annotation.ProxyAsyncConfiguration", "asyncAdvisor");
    private static final Location SECURITY_ORDER = Location.member(
            "org.springframework.security.authorization.method.AuthorizationInterceptorsOrder", "<clinit>");
    private static final Location GLOBAL_ORDER = Location.member(
            "org.springframework.security.config.annotation.method.configuration.MethodSecurityMetadataSourceAdvisorRegistrar", "registerBeanDefinitions");

    static final FactStrategy BOOT = FactStrategy.body("proxy.boot-aop", in(SpringComponents.SPRING_BOOT, VersionRange.atLeast("2.0")),
            List.of(PROXYING_DEFAULT), extraction -> extraction.add(PROXYING_DEFAULT, Fact.of(new ProxyingDefault(Tri.TRUE, "spring.aop.auto",
                    "spring.aop.proxy-target-class", "AopAutoConfiguration's ClassProxyingConfiguration (or CglibAutoProxyConfiguration with AspectJ) "
                            + "matches when spring.aop.proxy-target-class is true or missing, and forces the auto-proxy creator to proxy classes "
                            + "(Boot 2.7.18, 3.5.16, 4.2.0)", BOOT_AOP))));

    static final FactStrategy FRAMEWORK_5 = framework("5.3", VersionRange.between("5.3", "6.0"), true, false);
    static final FactStrategy FRAMEWORK_6 = framework("6.0", VersionRange.between("6.0", "7.0.2"), false, false);
    static final FactStrategy FRAMEWORK_7 = framework("7.0.2", VersionRange.atLeast("7.0.2"), false, true);
    static final FactStrategy SECURITY_5 = security("5.6", VersionRange.between("5.6", "6.3"), "5.6", false, Duplicates.FAIL_ANY,
            ClassLevel.DECLARING_CLASS);
    static final FactStrategy SECURITY_6 = security("6.3", VersionRange.between("6.3", "6.3.2"), "6.3", true, Duplicates.FAIL_DISTINCT,
            ClassLevel.OBJECT_CLASS);
    static final FactStrategy SECURITY_6_3_2 = security("6.3.2", VersionRange.between("6.3.2", "6.4"), "6.3", true, Duplicates.FAIL_DISTINCT,
            ClassLevel.DECLARING_CLASS);
    static final FactStrategy SECURITY_6_4 = security("6.4", VersionRange.atLeast("6.4"), "6.3", true, Duplicates.FAIL_CLOSEST,
            ClassLevel.DECLARING_CLASS);

    private ProxyDefaults() {
    }

    public static List<RelationDef<?>> relations() {
        return List.of(PROXYING_DEFAULT, ADVICE_DEFAULT, METHOD_SECURITY_ADVICE);
    }

    public static List<FactStrategy> strategies() {
        return List.of(BOOT, FRAMEWORK_5, FRAMEWORK_6, FRAMEWORK_7, SECURITY_5, SECURITY_6, SECURITY_6_3_2, SECURITY_6_4);
    }

    private static Applicability.InRange in(Component component, VersionRange range) {
        return new Applicability.InRange(component, range);
    }

    /**
     * @param publicOnly    5.3's attribute sources read public methods only ({@code new AnnotationTransactionAttributeSource()},
     *                      {@code new AnnotationCacheOperationSource()}); 6.0.0 passes {@code false}
     * @param classProxying from 7.0.2 {@code ProxyAsyncConfiguration} sets {@code proxyTargetClass} only when true, so the
     *                      default {@code ProxyConfig} Boot's class proxying registers (7.0.0) reaches {@code @Async}'s proxy
     */
    private static FactStrategy framework(String id, VersionRange range, boolean publicOnly, boolean classProxying) {
        Applicability.InRange versions = in(SpringComponents.SPRING_FRAMEWORK, range);
        return FactStrategy.body("proxy.advice." + id, versions, List.of(ADVICE_DEFAULT), extraction -> {
            String visibility = publicOnly ? "public methods only (" + id + ": the no-argument constructor)" : "any method a proxy can call (6.0.0 on: "
                    + "constructed with publicMethodsOnly false)";
            add(versions, extraction, ADVICE_DEFAULT, Family.TRANSACTION, SpringAop.TRANSACTIONAL, SpringAop.ENABLE_TRANSACTION_MANAGEMENT, "", LOWEST, "order",
                    publicOnly, false, false, "BeanFactoryTransactionAttributeSourceAdvisor, ordered by @EnableTransactionManagement's order; "
                            + "AnnotationTransactionAttributeSource reads " + visibility, publicOnly ? TX_SOURCE : TX_ADVISOR);
            add(versions, extraction, ADVICE_DEFAULT, Family.TRANSACTION, SpringAop.JTA_TRANSACTIONAL, SpringAop.ENABLE_TRANSACTION_MANAGEMENT, "", LOWEST,
                    "order", publicOnly, false, false, "JtaTransactionAnnotationParser, when the class is present: the same advisor", TX_SOURCE);
            for (TypeSym cache : List.of(SpringAop.CACHEABLE, SpringAop.CACHE_PUT, SpringAop.CACHE_EVICT, SpringAop.CACHING)) {
                add(versions, extraction, ADVICE_DEFAULT, Family.CACHE, cache, SpringAop.ENABLE_CACHING, "", LOWEST, "order", publicOnly, false, false,
                        "BeanFactoryCacheOperationSourceAdvisor, ordered by @EnableCaching's order; AnnotationCacheOperationSource reads "
                                + visibility, CACHE_ADVISOR);
            }
            add(versions, extraction, ADVICE_DEFAULT, Family.ASYNC, SpringAop.ASYNC, SpringAop.ENABLE_ASYNC, "", LOWEST, "order", false, true, classProxying,
                    "AsyncAnnotationBeanPostProcessor: setBeforeExistingAdvisors(true), so on an existing proxy its advisor goes first; on a "
                            + "bean nothing else proxies it makes its own proxy, with " + (classProxying ? "@EnableAsync's proxyTargetClass or the "
                            + "global class proxying (7.0.2 on)" : "@EnableAsync's proxyTargetClass only"), ASYNC_ADVISOR);
        });
    }

    /**
     * @param orders     the release whose {@code AuthorizationInterceptorsOrder} the orders are
     * @param offset     whether {@code @EnableMethodSecurity(offset)} is added to each interceptor's order (6.3.0 on)
     * @param duplicates what {@code @EnableMethodSecurity}'s interceptors do with several of their annotations on one
     *                   method: {@code AuthorizationAnnotationUtils.findUniqueAnnotation} counts every one in the type
     *                   hierarchy (5.6 to 6.2), only distinct ones (6.3); {@code UniqueSecurityAnnotationScanner} the
     *                   closest ones (6.4 on). {@code @EnableGlobalMethodSecurity} takes the first.
     * @param classLevel which class {@code @EnableMethodSecurity}'s interceptors read for a method with no annotation: the
     *                   most specific method's declaring class, but 6.3.0 and 6.3.1, which read the target class (the object's);
     *                   their pointcut matches the object's class's annotation in every version. {@code @EnableGlobalMethodSecurity}'s
     *                   sources read the declaring class, and its pointcut is their attributes.
     */
    private static FactStrategy security(String id, VersionRange range, String orders, boolean offset, Duplicates duplicates, ClassLevel classLevel) {
        Applicability.InRange versions = in(SpringComponents.SPRING_SECURITY, range);
        return FactStrategy.body("proxy.method-security." + id, versions, List.of(METHOD_SECURITY_ADVICE), extraction -> {
                    String orderAttribute = offset ? "offset" : "";
                    String why = "AuthorizationInterceptorsOrder (" + orders + (offset ? ", plus @EnableMethodSecurity's offset" : "") + ")";
                    TypeSym enable = SpringSecurity.ENABLE_METHOD_SECURITY;
                    add(versions, extraction, METHOD_SECURITY_ADVICE, Family.PRE_FILTER, SpringSecurity.PRE_FILTER, enable, "prePostEnabled", 100, orderAttribute,
                            1, duplicates, classLevel, true, false, false, false, why, SECURITY_ORDER);
                    add(versions, extraction, METHOD_SECURITY_ADVICE, Family.PRE_AUTHORIZE, SpringSecurity.PRE_AUTHORIZE, enable, "prePostEnabled", 200,
                            orderAttribute, 1, duplicates, classLevel, true, false, false, false, why, SECURITY_ORDER);
                    add(versions, extraction, METHOD_SECURITY_ADVICE, Family.SECURED, SpringSecurity.SECURED, enable, "securedEnabled", 300, orderAttribute,
                            1, duplicates, classLevel, true, false, false, false, why, SECURITY_ORDER);
                    for (TypeSym jsr250 : List.of(JakartaEe.ROLES_ALLOWED, JakartaEe.PERMIT_ALL, JakartaEe.DENY_ALL)) {
                        add(versions, extraction, METHOD_SECURITY_ADVICE, Family.JSR250, jsr250, enable, "jsr250Enabled", 400, orderAttribute, 1, duplicates,
                                classLevel, true, false, false, false, why, SECURITY_ORDER);
                    }
                    add(versions, extraction, METHOD_SECURITY_ADVICE, Family.POST_AUTHORIZE, SpringSecurity.POST_AUTHORIZE, enable, "prePostEnabled", 500,
                            orderAttribute, 1, duplicates, classLevel, true, false, false, false, why, SECURITY_ORDER);
                    add(versions, extraction, METHOD_SECURITY_ADVICE, Family.POST_FILTER, SpringSecurity.POST_FILTER, enable, "prePostEnabled", 600,
                            orderAttribute, 1, duplicates, classLevel, true, false, false, false, why, SECURITY_ORDER);
                    TypeSym global = SpringSecurity.ENABLE_GLOBAL_METHOD_SECURITY;
                    String legacy = "MethodSecurityMetadataSourceAdvisor, one interceptor ordered by @EnableGlobalMethodSecurity's order";
                    for (TypeSym prePost : List.of(SpringSecurity.PRE_FILTER, SpringSecurity.PRE_AUTHORIZE, SpringSecurity.POST_AUTHORIZE,
                            SpringSecurity.POST_FILTER)) {
                        add(versions, extraction, METHOD_SECURITY_ADVICE, Family.GLOBAL_METHOD_SECURITY, prePost, global, "prePostEnabled", LOWEST, "order", 1,
                                Duplicates.FIRST_WINS, ClassLevel.DECLARING_CLASS, false, false, false, false, legacy, GLOBAL_ORDER);
                    }
                    add(versions, extraction, METHOD_SECURITY_ADVICE, Family.GLOBAL_METHOD_SECURITY, SpringSecurity.SECURED, global, "securedEnabled", LOWEST,
                            "order", 2, Duplicates.FIRST_WINS, ClassLevel.DECLARING_CLASS, false, false, false, false, legacy, GLOBAL_ORDER);
                    for (TypeSym jsr250 : List.of(JakartaEe.ROLES_ALLOWED, JakartaEe.PERMIT_ALL, JakartaEe.DENY_ALL)) {
                        add(versions, extraction, METHOD_SECURITY_ADVICE, Family.GLOBAL_METHOD_SECURITY, jsr250, global, "jsr250Enabled", LOWEST, "order", 3,
                                Duplicates.FIRST_WINS, ClassLevel.DECLARING_CLASS, false, false, false, false, legacy, GLOBAL_ORDER);
                    }
                });
    }

    private static void add(Applicability.InRange versions, Extraction extraction, RelationDef<AdviceDefault> relation, Family family, TypeSym annotation, TypeSym enabler,
            String switchAttribute, long order, String orderAttribute, boolean publicOnly, boolean first, boolean classProxying, String reason,
            Location source) {
        boolean async = family == Family.ASYNC;
        add(versions, extraction, relation, family, annotation, enabler, switchAttribute, order, orderAttribute, 1, Duplicates.FIRST_WINS,
                async ? ClassLevel.OBJECT_CLASS : ClassLevel.DECLARING_CLASS, async, publicOnly, first, classProxying, reason, source);
    }

    private static void add(Applicability.InRange versions, Extraction extraction, RelationDef<AdviceDefault> relation, Family family, TypeSym annotation, TypeSym enabler,
            String switchAttribute, long order, String orderAttribute, long rank, Duplicates duplicates, ClassLevel classLevel, boolean classPointcut,
            boolean publicOnly, boolean first, boolean classProxying, String reason, Location source) {
        List<String> enablers = List.copyOf(AnnotationFacts.names(enabler, extraction.scan()));
        if (enablers.isEmpty()) {
            return;
        }
        // An annotation missing from the classpath (JTA's) is still read by its name: the spelling for the strategy's versions.
        Set<String> names = new TreeSet<>(extraction.scan().vocabulary().resolve(annotation).names());
        if (names.isEmpty()) {
            annotation.candidates().stream().filter(candidate -> !candidate.component().equals(versions.component())
                    || !candidate.expected().isDisjointFrom(versions.range())).forEach(candidate -> names.add(candidate.name()));
        }
        for (String name : names) {
            extraction.add(relation, Fact.of(new AdviceDefault(family, TypeName.of(name), TypeName.of(enablers.getFirst()), switchAttribute, order,
                    orderAttribute, rank, duplicates, classLevel, Tri.of(classPointcut), Tri.of(publicOnly), Tri.of(first), Tri.of(classProxying), reason,
                    source)));
        }
    }
}
