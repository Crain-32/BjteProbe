package dev.crain.bjteprobe.spring.vocabulary;

import static dev.crain.bjteprobe.spring.platform.SpringComponents.SERVLET_API;
import static dev.crain.bjteprobe.spring.platform.SpringComponents.SPRING_FRAMEWORK;
import static dev.crain.bjteprobe.spring.platform.SpringComponents.SPRING_SECURITY;
import static dev.crain.bjteprobe.spring.vocabulary.Spell.always;
import static dev.crain.bjteprobe.spring.vocabulary.Spell.before;
import static dev.crain.bjteprobe.spring.vocabulary.Spell.integer;
import static dev.crain.bjteprobe.spring.vocabulary.Spell.between;
import static dev.crain.bjteprobe.spring.vocabulary.Spell.moved;
import static dev.crain.bjteprobe.spring.vocabulary.Spell.since;
import static dev.crain.bjteprobe.spring.vocabulary.Spell.strings;
import static dev.crain.bjteprobe.spring.vocabulary.Spell.type;

import dev.crain.bjteprobe.core.Component;
import dev.crain.bjteprobe.core.Symbol;
import dev.crain.bjteprobe.core.Symbol.TypeSym;
import dev.crain.bjteprobe.query.schema.AttrSym;
import java.util.List;

/**
 * Java/Jakarta EE APIs Spring code uses, which moved from {@code javax.*} to {@code jakarta.*}. Each is keyed to the
 * component that reads it, and its ranges say which spellings that component honours. Servlet types follow the
 * Servlet specification (5.0 is the first jakarta one). {@code @RolesAllowed} is Spring Security's to read. The others
 * are keyed to Spring Framework: 6.0 is the first to honour {@code jakarta.*}, several {@code javax.*} spellings are
 * honoured through 6.x as well, and 7.0 drops them. Artifact names don't help: Boot 2.7 ships
 * {@code javax.validation} in {@code jakarta.validation-api} 2.0.2.
 *
 * <p>None of these types is Framework's own, so none narrows Framework's version from what application code
 * references ({@code SpringPlatform} infers versions from owned packages only). Their ranges serve prediction and the
 * range test.
 *
 * <p>A spelling Framework honoured, dropped and honoured again is listed once per range: it is expected in their union.
 * The evidence is {@code git grep} across tags in the spring-framework repository, as cited on each symbol.
 */
public final class JakartaEe {
    public static final TypeSym SERVLET_FILTER = servlet("servlet.Filter", "Filter");
    public static final TypeSym SERVLET_FILTER_CHAIN = servlet("servlet.FilterChain", "FilterChain");
    public static final TypeSym SERVLET = servlet("servlet.Servlet", "Servlet");
    public static final TypeSym SERVLET_REQUEST = servlet("servlet.ServletRequest", "ServletRequest");
    public static final TypeSym HTTP_SERVLET_REQUEST = servlet("servlet.HttpServletRequest", "http.HttpServletRequest");
    public static final TypeSym HTTP_SERVLET_RESPONSE = servlet("servlet.HttpServletResponse", "http.HttpServletResponse");
    /** A handler parameter Spring MVC resolves to the response ({@code ServletResponseMethodArgumentResolver}). */
    public static final TypeSym SERVLET_RESPONSE = servlet("servlet.ServletResponse", "ServletResponse");
    /** A handler parameter Spring MVC resolves to the session ({@code ServletRequestMethodArgumentResolver}). */
    public static final TypeSym HTTP_SESSION = servlet("servlet.HttpSession", "http.HttpSession");
    /** A multipart part: an unannotated handler parameter of this type is a request part. */
    public static final TypeSym SERVLET_PART = servlet("servlet.Part", "http.Part");
    public static final TypeSym DISPATCHER_TYPE = servlet("servlet.DispatcherType", "DispatcherType");
    /**
     * What {@code @ServletComponentScan} registers, by its handlers {@code WebServletHandler}, {@code WebFilterHandler}
     * and {@code WebListenerHandler} ({@code ldc} of the annotation in spring-boot 2.7.18's and 3.5.16's
     * {@code o.s.boot.web.servlet}, and spring-boot-web-server 4.2.0's {@code o.s.boot.web.server.servlet.context},
     * javap).
     */
    public static final TypeSym WEB_SERVLET = servlet("servlet.annotation.WebServlet", "annotation.WebServlet");
    public static final TypeSym WEB_FILTER = servlet("servlet.annotation.WebFilter", "annotation.WebFilter");
    public static final TypeSym WEB_LISTENER = servlet("servlet.annotation.WebListener", "annotation.WebListener");

    /**
     * Framework decides: {@code ValidationAnnotationUtils.determineValidationHints} (spring-context) names
     * "javax.validation.Valid" in 5.3.31 and "jakarta.validation.Valid" in 6.2.19 and 7.1.0, and no other spelling
     * (javap). It also takes any annotation whose simple name starts with "Valid" as a hint, whatever its package,
     * which this symbol doesn't model. 6.0 as the switch is Framework's Jakarta EE 9 baseline; no 6.0 or 6.1 jar was
     * checked.
     */
    public static final TypeSym VALID = framework("validation.Valid", "validation.Valid");

    /**
     * javax until 7.0. 6.0.0's {@code AnnotationConfigUtils} registers "javax.annotation.PostConstruct" and
     * "javax.annotation.PreDestroy" as init and destroy annotations when they are present, and
     * {@code CommonAnnotationBeanPostProcessor} adds both itself in 6.0.23, 6.1.0, 6.2.0 and 6.2.19; 7.0.0-M1 and
     * 7.0.0 name only the jakarta ones. 5.3.39 imports the javax types.
     */
    public static final TypeSym POST_CONSTRUCT = type("jakarta.annotation.PostConstruct",
            before("javax.annotation.PostConstruct", SPRING_FRAMEWORK, "7.0"),
            since("jakarta.annotation.PostConstruct", SPRING_FRAMEWORK, "6.0"));
    /** As {@link #POST_CONSTRUCT}: the same classes register both. */
    public static final TypeSym PRE_DESTROY = type("jakarta.annotation.PreDestroy",
            before("javax.annotation.PreDestroy", SPRING_FRAMEWORK, "7.0"),
            since("jakarta.annotation.PreDestroy", SPRING_FRAMEWORK, "6.0"));
    /**
     * javax before 6.0, then again from 6.0.11 until 7.0. {@code CommonAnnotationBeanPostProcessor} imports only
     * {@code jakarta.annotation.Resource} in 6.0.0 to 6.0.10; from 6.0.11 it also loads "javax.annotation.Resource"
     * (6.0.23, 6.1.0, 6.2.0, 6.2.19); 7.0.0 loads only "jakarta.annotation.Resource". 5.3.39 imports the javax type.
     */
    public static final TypeSym RESOURCE = type("jakarta.annotation.Resource",
            before("javax.annotation.Resource", SPRING_FRAMEWORK, "6.0"),
            between("javax.annotation.Resource", SPRING_FRAMEWORK, "6.0.11", "7.0"),
            since("jakarta.annotation.Resource", SPRING_FRAMEWORK, "6.0"));
    /**
     * Spring Security decides which {@code @RolesAllowed} it reads (its JSR-250 support), not Framework. In
     * spring-security-core 5.7.11, {@code Jsr250AuthorizationManager}'s registry and
     * {@code Jsr250MethodSecurityMetadataSource} reference only {@code javax.annotation.security.RolesAllowed}; in
     * 6.5.11 both reference only the jakarta one; in 7.1.2 and 7.2.0 the registry does, and the metadata source has
     * left the jar (javap; no jar in the 5.7.11, 6.5.11, 7.1.2 or 7.2.0 core and config jars names the other
     * spelling). Range-checked: javax through 5.8.16, jakarta from 6.0.0 (Jsr250AuthorizationManager and its
     * registry, 5.8.0, 5.8.16, 6.0.0, 6.3.10, 6.4.0).
     */
    public static final TypeSym ROLES_ALLOWED = security("annotation.security.RolesAllowed", "annotation.security.RolesAllowed");

    /**
     * {@code @RolesAllowed}'s typed attribute: {@code String[] value()}, the roles, as a list, in javax.annotation-api
     * 1.3.2 and jakarta.annotation-api 1.3.5, 2.1.1 and 3.0.0 (javap). Keyed to Security, as the annotation is.
     */
    public static final class RolesAllowed {
        public static final AttrSym<List<String>> VALUE = strings(ROLES_ALLOWED, "value", always("value", SPRING_SECURITY));

        private RolesAllowed() {
        }
    }

    /** {@code @PermitAll} and {@code @DenyAll}: read by the same Security classes as {@code @RolesAllowed}, with the same switch (range-checked). */
    public static final TypeSym PERMIT_ALL = security("annotation.security.PermitAll", "annotation.security.PermitAll");
    public static final TypeSym DENY_ALL = security("annotation.security.DenyAll", "annotation.security.DenyAll");
    /**
     * javax until 7.0. {@code AutowiredAnnotationBeanPostProcessor} loads "javax.inject.Inject" in 5.3.39, and
     * alongside "jakarta.inject.Inject" in 6.0.0, 6.0.23, 6.1.0, 6.2.0 and 6.2.19; 7.0.0-M1 and 7.0.0 load only
     * "jakarta.inject.Inject".
     */
    public static final TypeSym INJECT = type("jakarta.inject.Inject",
            before("javax.inject.Inject", SPRING_FRAMEWORK, "7.0"),
            since("jakarta.inject.Inject", SPRING_FRAMEWORK, "6.0"));
    /**
     * {@code @Named} as a component: scanned, and named by its value, like {@code @Component}. javax before 6.0, then
     * again from 6.1 until 7.0. {@code ClassPathScanningCandidateComponentProvider} and
     * {@code AnnotationBeanNameGenerator} name "javax.inject.Named" in 5.3.39; only "jakarta.inject.Named" in 6.0.0,
     * 6.0.11, 6.0.23 and 6.1.0-M4; both from 6.1.0-M5 (6.1.0, 6.2.0, 6.2.19); only jakarta in 7.0.0.
     */
    public static final TypeSym NAMED = type("jakarta.inject.Named",
            before("javax.inject.Named", SPRING_FRAMEWORK, "6.0"),
            between("javax.inject.Named", SPRING_FRAMEWORK, "6.1", "7.0"),
            since("jakarta.inject.Named", SPRING_FRAMEWORK, "6.0"));
    /**
     * {@code @Named} as a qualifier on an injection point, which it is because {@code javax.inject.Qualifier} (or
     * the jakarta one) meta-annotates it and {@code QualifierAnnotationAutowireCandidateResolver} registers that type.
     * The javax one is registered in 5.3.39; not in 6.0.0, 6.0.23, 6.1.0 or 6.1.11; again from 6.1.12 ("Reinstate
     * qualifier support for JSR-330 @javax.inject.Named", bcffa15c7d) through 6.2.19; not in 7.0.0. 6.2.0-M1 to M6
     * predate that commit, but the range reads every 6.2 pre-release as 6.2.0.
     */
    public static final TypeSym NAMED_QUALIFIER = type("jakarta.inject.NamedQualifier",
            before("javax.inject.Named", SPRING_FRAMEWORK, "6.0"),
            between("javax.inject.Named", SPRING_FRAMEWORK, "6.1.12", "7.0"),
            since("jakarta.inject.Named", SPRING_FRAMEWORK, "6.0"));
    /**
     * The JSR-330 meta-annotation that makes an annotation a qualifier ({@code @Named} is one), which
     * {@code QualifierAnnotationAutowireCandidateResolver} registers beside Spring's {@code @Qualifier}: its constructor
     * loads "javax.inject.Qualifier" in 5.3.31, "jakarta.inject.Qualifier" in 6.1.0, both in 6.2.0 and 6.2.19, and only
     * "jakarta.inject.Qualifier" in 7.0.9 and 7.1.0 (sources jars). The same ranges as
     * {@link #NAMED_QUALIFIER}, whose evidence dates the javax one's return (6.1.12).
     */
    public static final TypeSym INJECT_QUALIFIER = type("jakarta.inject.Qualifier",
            before("javax.inject.Qualifier", SPRING_FRAMEWORK, "6.0"),
            between("javax.inject.Qualifier", SPRING_FRAMEWORK, "6.1.12", "7.0"),
            since("jakarta.inject.Qualifier", SPRING_FRAMEWORK, "6.0"));
    /**
     * A JSR-330 {@code Provider<T>} injection point: {@code DefaultListableBeanFactory} loads "javax.inject.Provider" in
     * 5.3.31 and "jakarta.inject.Provider" in 6.1.0, 6.2.0, 6.2.19, 7.0.9 and 7.1.0 (sources jars).
     */
    public static final TypeSym PROVIDER = framework("inject.Provider", "inject.Provider");
    /**
     * {@code @Priority}, which Framework's {@code OrderUtils} reads as an order where a class or {@code @Bean} method
     * has no {@code @Order}. Its constant {@code JAVAX_PRIORITY_ANNOTATION} is "javax.annotation.Priority" in
     * spring-core 5.3.31; {@code JAKARTA_PRIORITY_ANNOTATION} is "jakarta.annotation.Priority" in 6.2.19, 7.0.10 and
     * 7.1.0, and OrderUtils names no other spelling (javap). 6.0 as the switch is Framework's Jakarta EE 9 baseline;
     * no 6.0 or 6.1 jar was checked.
     */
    public static final TypeSym PRIORITY = framework("annotation.Priority", "annotation.Priority");

    /**
     * {@code @Priority}'s typed attributes: {@code int value()}, with no default, in jakarta.annotation-api 1.3.5
     * (javax), 2.1.1 and 3.0.0 (javap).
     */
    public static final class Priority {
        public static final AttrSym<Long> VALUE = integer(PRIORITY, "value", always("value", SPRING_FRAMEWORK));

        private Priority() {
        }
    }

    /**
     * Keyed to Framework, whose spring-orm scans for it: {@code PersistenceManagedTypesScanner} and
     * {@code orm.hibernate5.LocalSessionFactoryBuilder} name "jakarta.persistence.Entity" in spring-orm 6.2.19, 7.0.9
     * and 7.0.10, and no javax spelling (javap). The JPA provider reads it too (hibernate-core 6.6 and 7.4 name only
     * the jakarta one), and so does Spring Data JPA (3.5.13 and 4.1, only the jakarta one); they move with Framework's
     * generation, since spring-orm 6 links against JPA 3. No 5.3 spring-orm jar was checked; the javax side is
     * Framework 5.3's JPA 2 baseline.
     */
    public static final TypeSym ENTITY = framework("persistence.Entity", "persistence.Entity");

    private JakartaEe() {
    }

    public static List<Symbol> symbols() {
        return List.of(SERVLET_FILTER, SERVLET_FILTER_CHAIN, SERVLET, SERVLET_REQUEST, HTTP_SERVLET_REQUEST, HTTP_SERVLET_RESPONSE,
                SERVLET_RESPONSE, HTTP_SESSION, SERVLET_PART, DISPATCHER_TYPE, VALID, POST_CONSTRUCT, PRE_DESTROY, RESOURCE, ROLES_ALLOWED, PERMIT_ALL, DENY_ALL, INJECT, NAMED, NAMED_QUALIFIER, INJECT_QUALIFIER, PROVIDER, PRIORITY,
                Priority.VALUE.spellings(), RolesAllowed.VALUE.spellings(), ENTITY, WEB_SERVLET, WEB_FILTER, WEB_LISTENER);
    }

    /** The typed attributes of these annotations. */
    public static List<AttrSym<?>> attributes() {
        return List.of(Priority.VALUE, RolesAllowed.VALUE);
    }

    private static TypeSym servlet(String id, String suffix) {
        return namespace(id, "servlet." + suffix, SERVLET_API, "5.0");
    }

    /** javax before Framework 6.0, jakarta from it: the evidence is on each symbol. */
    private static TypeSym framework(String id, String suffix) {
        return namespace(id, suffix, SPRING_FRAMEWORK, "6.0");
    }

    /** javax before Security 6.0, jakarta from it: the evidence is on each symbol. */
    private static TypeSym security(String id, String suffix) {
        return namespace(id, suffix, SPRING_SECURITY, "6.0");
    }

    private static TypeSym namespace(String id, String suffix, Component component, String jakartaSince) {
        return moved("jakarta." + id, component, jakartaSince, "javax." + suffix, "jakarta." + suffix);
    }
}
