package dev.crain.bjteprobe.spring.security;

import dev.crain.bjteprobe.code.CodeIndex;
import dev.crain.bjteprobe.code.TypeName;
import dev.crain.bjteprobe.core.Applicability;
import dev.crain.bjteprobe.core.Component;
import dev.crain.bjteprobe.core.Evidence;
import dev.crain.bjteprobe.core.Fact;
import dev.crain.bjteprobe.core.Location;
import dev.crain.bjteprobe.core.Symbol;
import dev.crain.bjteprobe.core.Tri;
import dev.crain.bjteprobe.core.VersionRange;
import dev.crain.bjteprobe.core.Vocabulary;
import dev.crain.bjteprobe.dataflow.Summary;
import dev.crain.bjteprobe.dataflow.Val;
import dev.crain.bjteprobe.query.schema.Extraction;
import dev.crain.bjteprobe.query.schema.FactStrategy;
import dev.crain.bjteprobe.query.schema.RelationDef;
import dev.crain.bjteprobe.spring.beans.Bean;
import dev.crain.bjteprobe.spring.beans.BeanFacts;
import dev.crain.bjteprobe.spring.beans.Enabled;
import dev.crain.bjteprobe.spring.beans.StartupRefused;
import dev.crain.bjteprobe.spring.environment.ConfigFacts;
import dev.crain.bjteprobe.spring.environment.Property;
import dev.crain.bjteprobe.spring.flow.SpringFlow;
import dev.crain.bjteprobe.spring.grammar.SecurityEffect;
import dev.crain.bjteprobe.spring.grammar.WebSecurityEffect.Mechanism;
import dev.crain.bjteprobe.spring.platform.SpringComponents;
import dev.crain.bjteprobe.spring.security.SecurityDefaultRows.Basis;
import dev.crain.bjteprobe.spring.security.SecurityDefaultRows.BootDefaultChain;
import dev.crain.bjteprobe.spring.security.SecurityDefaultRows.DefaultMatcher;
import dev.crain.bjteprobe.spring.security.SecurityDefaultRows.DispatcherTypeDefault;
import dev.crain.bjteprobe.spring.security.SecurityDefaultRows.MethodSecurityDefault;
import dev.crain.bjteprobe.spring.security.SecurityDefaultRows.RequestMatcherDefault;
import dev.crain.bjteprobe.spring.security.SecurityDefaultRows.RolePrefix;
import dev.crain.bjteprobe.spring.security.SecurityDefaultRows.TemplateDefaults;
import dev.crain.bjteprobe.spring.vocabulary.JakartaEe;
import dev.crain.bjteprobe.spring.vocabulary.SpringBoot;
import dev.crain.bjteprobe.spring.vocabulary.SpringFramework;
import dev.crain.bjteprobe.spring.vocabulary.SpringSecurity;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Consumer;
import java.util.stream.Collectors;

/**
 * What Security and Boot decide by default, by version: fact strategies, each the body of its relation for the versions
 * it was checked in with javap (the fixtures' 5.7.11, 6.5.11 and 7.2.0, and from Maven Central every 5.8 and 6.0 to
 * 6.4 release where a patch changed the behaviour, else each minor's .0 and latest patch; Boot 2.7.18, 3.0 to 3.5,
 * 4.0.0, 4.1.0 and 4.2.0). Each declares those versions ({@link FactStrategy#body}), and together a relation's bodies
 * cover every version from the first supported one (Security 5.7, Boot 2.7); the newest range is open, as the
 * vocabulary's are. A scan with Security below 5.7 (or Boot below 2.7) has no body for the name: no rows, incomplete,
 * with a {@code NO_BODY} warning; a scan without the library needs none. Where the application can declare otherwise, a
 * row says what determined it ({@link Basis}): defaults hold unless a declaration overrides them. These are
 * ingredients, not answers: which rule a request meets, or whether a method's annotation applies, is a query's to
 * say.
 */
public final class SecurityDefaults {
    public static final RelationDef<RequestMatcherDefault> REQUEST_MATCHER_DEFAULT = RelationDef.of("requestMatcherDefault",
            RequestMatcherDefault.TYPE);
    public static final RelationDef<DispatcherTypeDefault> AUTHORIZATION_DISPATCHER_TYPES = RelationDef.of("authorizationDispatcherTypes",
            DispatcherTypeDefault.TYPE);
    public static final RelationDef<MethodSecurityDefault> METHOD_SECURITY_DEFAULT = RelationDef.of("methodSecurityDefault",
            MethodSecurityDefault.TYPE);
    public static final RelationDef<RolePrefix> ROLE_PREFIX = RelationDef.of("rolePrefix", RolePrefix.TYPE);
    public static final RelationDef<TemplateDefaults> METHOD_SECURITY_TEMPLATES = RelationDef.of("methodSecurityTemplates", TemplateDefaults.TYPE);
    public static final RelationDef<BootDefaultChain> BOOT_DEFAULT_CHAIN = RelationDef.of("bootDefaultChain", BootDefaultChain.TYPE);

    private static final Component SECURITY = SpringComponents.SPRING_SECURITY;
    private static final Component BOOT = SpringComponents.SPRING_BOOT;
    /** {@code requestMatchers(HttpMethod, String...)}, which the other pattern forms call. */
    private static final String REQUEST_MATCHERS = "requestMatchers(Lorg/springframework/http/HttpMethod;[Ljava/lang/String;)";

    // Which matcher requestMatchers(String...) builds. AbstractRequestMatcherRegistry.requestMatchers(HttpMethod,
    // String...) changed in patch releases, so the ranges are patch-exact (javap of every 5.8.x, 6.0.x, 6.1.x release).
    /** 5.7 has neither requestMatchers(String...) nor securityMatcher (5.7.11): no pattern is Security's to build. */
    static final FactStrategy MATCHER_NONE = FactStrategy.body("security.request-matcher-default.5.7",
            new Applicability.InRange(SECURITY, VersionRange.between("5.7", "5.8")), List.of(REQUEST_MATCHER_DEFAULT), extraction -> {
            });
    /**
     * 5.8.0 to 5.8.4, 6.0.0 to 6.0.4, 6.1.0 and 6.1.1: Mvc whenever Spring MVC is on the classpath (the field
     * {@code mvcPresent}), Ant otherwise. No servlet registration is consulted, so nothing the application declares
     * changes it.
     */
    static final List<FactStrategy> MATCHER_MVC_WHEN_PRESENT = matchers("mvc-when-present", SecurityDefaults::mvcWhenPresent,
            VersionRange.between("5.8", "5.8.5"), VersionRange.between("6.0", "6.0.5"), VersionRange.between("6.1", "6.1.2"));
    /**
     * 5.8.5 to 5.8.8, 6.0.5 to 6.0.8 (the last 6.0), 6.1.2 to 6.1.5 (the fix for CVE-2023-34035): Ant without Spring MVC
     * or without a DispatcherServlet registration; Mvc when the DispatcherServlet is the only servlet registered; more
     * than one servlet and {@code requestMatchers(String...)} throws at startup.
     */
    static final List<FactStrategy> MATCHER_ONE_SERVLET = matchers("one-servlet", SecurityDefaults::oneServlet,
            VersionRange.between("5.8.5", "5.8.9"), VersionRange.between("6.0.5", "6.1"), VersionRange.between("6.1.2", "6.1.6"));
    /**
     * 5.8.9 to 5.8.16, 6.1.6 to 6.4.13: Ant without Spring MVC; with it, chosen from the servlet registrations at
     * startup ({@code resolve(..)}, deferred in a DeferredRequestMatcher): the DispatcherServlet alone at {@code /} gives
     * Mvc, beside other servlets a delegating Mvc/Ant matcher, alone at a path an Mvc matcher with that servlet path.
     */
    static final List<FactStrategy> MATCHER_RESOLVED = matchers("resolved", extraction -> resolved(extraction, false),
            VersionRange.between("5.8.9", "6.0"), VersionRange.between("6.1.6", "6.5"));
    /** 6.5 (6.5.11): as {@link #MATCHER_RESOLVED}, and PathPattern when a PathPatternRequestMatcher.Builder bean is declared. */
    static final List<FactStrategy> MATCHER_RESOLVED_OR_PATH_PATTERN = matchers("resolved-or-path-pattern", extraction -> resolved(extraction, true),
            VersionRange.between("6.5", "7.0"));
    /**
     * Security 7 always builds a PathPatternRequestMatcher (7.0.0, 7.1.0, 7.2.0: getRequestMatcherBuilder()), with a
     * declared PathPatternRequestMatcher.Builder bean when there is one ({@code getBeanProvider(Builder).getIfUnique(..)},
     * 7.0.0 to 7.2.0; so {@code request} knows when the builder isn't Security's own), else its own.
     */
    static final List<FactStrategy> MATCHER_PATH_PATTERN = matchers("path-pattern", SecurityDefaults::pathPattern, VersionRange.atLeast("7.0"));

    // What authorizeHttpRequests' AuthorizationFilter authorizes on each dispatch.
    /**
     * 5.7 and 5.8 (5.7.11, 5.8.0, 5.8.16): the registry's {@code shouldFilterAllDispatcherTypes} is false, and
     * AuthorizationFilter observes once per request and skips ERROR and ASYNC dispatches.
     */
    static final FactStrategy DISPATCHER_TYPES_FIVE = FactStrategy.body("security.authorization-dispatcher-types.5.7",
            new Applicability.InRange(SECURITY, VersionRange.between("5.7", "6.0")), List.of(AUTHORIZATION_DISPATCHER_TYPES),
            extraction -> dispatcherRows(extraction, Map.of("REQUEST", true, "FORWARD", false, "INCLUDE", false, "ERROR", false, "ASYNC", false),
                    "AuthorizationFilter observes once per request and skips ERROR and ASYNC dispatches by default (5.7.11, 5.8.0, 5.8.16)"));
    /**
     * 6.0 on (6.0.0 to 7.2.0): the registry's {@code shouldFilterAllDispatcherTypes} is true (6.x), or not set (7.x), and
     * AuthorizationFilter's defaults authorize every dispatch.
     */
    static final FactStrategy DISPATCHER_TYPES_SIX = FactStrategy.body("security.authorization-dispatcher-types.6.0",
            new Applicability.InRange(SECURITY, VersionRange.atLeast("6.0")), List.of(AUTHORIZATION_DISPATCHER_TYPES),
            extraction -> dispatcherRows(extraction, Map.of("REQUEST", true, "FORWARD", true, "INCLUDE", true, "ERROR", true, "ASYNC", true),
                    "AuthorizationFilter authorizes every dispatch type by default (6.0.0 to 7.2.0)"));

    // Method security.
    /** The switches' defaults (AnnotationDefault) and the families they turn on: the same in every release, 5.7.11 to 7.2.0. */
    static final FactStrategy METHOD_SECURITY = FactStrategy.body("security.method-security-defaults",
            new Applicability.InRange(SECURITY, VersionRange.atLeast("5.7")), List.of(METHOD_SECURITY_DEFAULT), SecurityDefaults::methodSecurity);

    // The role prefix.
    /**
     * {@code ROLE_}: AuthorityAuthorizationManager.ROLE_PREFIX (5.7.11, 6.5.11, 7.2.0); a GrantedAuthorityDefaults bean
     * replaces it (PrePostMethodSecurityConfiguration looks one up in every release, 5.7.11 to 7.2.0).
     */
    static final FactStrategy ROLE_PREFIXES = FactStrategy.body("security.role-prefix",
            new Applicability.InRange(SECURITY, VersionRange.atLeast("5.7")), List.of(ROLE_PREFIX), SecurityDefaults::rolePrefix);

    // Templated meta-annotations.
    /** Before 6.3 (5.7.11 to 6.2.8): neither PrePostTemplateDefaults nor AnnotationTemplateExpressionDefaults exists. */
    static final FactStrategy TEMPLATES_BEFORE = FactStrategy.body("security.method-security-templates.5.7",
            new Applicability.InRange(SECURITY, VersionRange.between("5.7", "6.3")), List.of(METHOD_SECURITY_TEMPLATES),
            SecurityDefaults::noTemplates);
    /**
     * 6.3 on: PrePostMethodSecurityConfiguration takes a PrePostTemplateDefaults bean (6.3.0 to 6.5.11) or an
     * AnnotationTemplateExpressionDefaults bean (6.4.0 to 7.2.0); without one, placeholders are left as written.
     */
    static final FactStrategy TEMPLATES = FactStrategy.body("security.method-security-templates.6.3",
            new Applicability.InRange(SECURITY, VersionRange.atLeast("6.3")), List.of(METHOD_SECURITY_TEMPLATES), SecurityDefaults::templates);

    // Boot's default chain.
    /** Boot 2.7 (2.7.18): authorizeRequests().anyRequest().authenticated(), formLogin(), httpBasic(). */
    static final FactStrategy BOOT_CHAIN_TWO = FactStrategy.body("security.boot-default-chain.2.7",
            new Applicability.InRange(BOOT, VersionRange.between("2.7", "3.0")), List.of(BOOT_DEFAULT_CHAIN),
            extraction -> bootChain(extraction, SecurityEffect.Api.EXPRESSIONS, true));
    /**
     * Boot 3 and 4 (3.0.0 to 3.5.16, each minor's .0 and latest patch; 4.0.0, 4.1.0, 4.2.0): authorizeHttpRequests with
     * anyRequest().authenticated(), formLogin and httpBasic (no-argument forms in 3.0, Customizers from 3.1).
     */
    static final FactStrategy BOOT_CHAIN_THREE = FactStrategy.body("security.boot-default-chain.3.0",
            new Applicability.InRange(BOOT, VersionRange.atLeast("3.0")), List.of(BOOT_DEFAULT_CHAIN),
            extraction -> bootChain(extraction, SecurityEffect.Api.MANAGER, false));

    private SecurityDefaults() {
    }

    public static List<FactStrategy> strategies() {
        List<FactStrategy> strategies = new ArrayList<>(List.of(MATCHER_NONE));
        strategies.addAll(MATCHER_MVC_WHEN_PRESENT);
        strategies.addAll(MATCHER_ONE_SERVLET);
        strategies.addAll(MATCHER_RESOLVED);
        strategies.addAll(MATCHER_RESOLVED_OR_PATH_PATTERN);
        strategies.addAll(MATCHER_PATH_PATTERN);
        strategies.addAll(List.of(DISPATCHER_TYPES_FIVE, DISPATCHER_TYPES_SIX, METHOD_SECURITY, ROLE_PREFIXES, TEMPLATES_BEFORE, TEMPLATES,
                BOOT_CHAIN_TWO, BOOT_CHAIN_THREE));
        return List.copyOf(strategies);
    }

    public static List<RelationDef<?>> relations() {
        return List.of(REQUEST_MATCHER_DEFAULT, AUTHORIZATION_DISPATCHER_TYPES, METHOD_SECURITY_DEFAULT, ROLE_PREFIX, METHOD_SECURITY_TEMPLATES,
                BOOT_DEFAULT_CHAIN);
    }

    /** One strategy per range, all with the same body: a behaviour some patch releases of several lines share. */
    private static List<FactStrategy> matchers(String behaviour, Consumer<Extraction> body, VersionRange... ranges) {
        List<FactStrategy> strategies = new ArrayList<>();
        for (VersionRange range : ranges) {
            strategies.add(FactStrategy.body("security.request-matcher-default." + behaviour + "." + range.lower().orElseThrow(),
                    new Applicability.InRange(SECURITY, range), List.of(REQUEST_MATCHER_DEFAULT), body::accept));
        }
        return List.copyOf(strategies);
    }

    private static void mvcWhenPresent(Extraction extraction) {
        Tri mvc = extraction.scan().vocabulary().present(SpringFramework.DISPATCHER_SERVLET);
        if (mvc == Tri.FALSE) {
            matcherRow(extraction, DefaultMatcher.ANT, Basis.CLASSPATH, "Spring MVC is not on the classpath", REQUEST_MATCHERS);
        } else {
            matcherRow(extraction, DefaultMatcher.MVC, mvc == Tri.TRUE ? Basis.CLASSPATH : Basis.ASSUMED, "Mvc whenever Spring MVC is on the "
                    + "classpath; the servlet registrations aren't consulted" + (mvc == Tri.UNKNOWN ? " (Spring MVC assumed present)" : ""),
                    REQUEST_MATCHERS);
        }
    }

    private static void oneServlet(Extraction extraction) {
        Tri mvc = extraction.scan().vocabulary().present(SpringFramework.DISPATCHER_SERVLET);
        List<Bean> servlets = beansOf(extraction, SpringBoot.SERVLET_REGISTRATION_BEAN);
        if (mvc == Tri.FALSE) {
            matcherRow(extraction, DefaultMatcher.ANT, Basis.CLASSPATH, "Spring MVC is not on the classpath", REQUEST_MATCHERS);
        } else if (!servlets.isEmpty()) {
            matcherRow(extraction, DefaultMatcher.STARTUP_ERROR, Basis.DECLARED, "servlets are registered beside the DispatcherServlet ("
                    + names(servlets) + "): requestMatchers(String...) can't tell which servlet a pattern is for, and throws", servlets.getFirst().source());
        } else {
            matcherRow(extraction, DefaultMatcher.MVC, Basis.ASSUMED, "assumed: Boot's DispatcherServlet is the only servlet registered (none is "
                    + "declared beside it); a servlet path doesn't change the matcher" + (mvc == Tri.UNKNOWN ? "; Spring MVC assumed present" : ""),
                    REQUEST_MATCHERS);
        }
    }

    /**
     * The servlet path's reading: a DispatcherServlet mapped at a path other than {@code /} is UNDETERMINED, since the
     * registration Security reads at startup isn't modelled. The bytecode
     * ({@code requireOnlyPathMappedDispatcherServlet}) suggests Mvc with that servlet path when it is the only servlet.
     */
    private static void resolved(Extraction extraction, boolean pathPatternBuilder) {
        Tri mvc = extraction.scan().vocabulary().present(SpringFramework.DISPATCHER_SERVLET);
        List<Bean> builders = pathPatternBuilder ? beansOf(extraction, SpringSecurity.PATH_PATTERN_REQUEST_MATCHER_BUILDER) : List.of();
        List<Bean> sure = builders.stream().filter(bean -> enabledOf(extraction, bean) == Tri.TRUE).toList();
        List<Bean> servlets = beansOf(extraction, SpringBoot.SERVLET_REGISTRATION_BEAN);
        List<String> paths = servletPaths(extraction).stream().filter(path -> !path.equals("/") && !path.isEmpty()).toList();
        if (mvc != Tri.FALSE && !sure.isEmpty()) {
            matcherRow(extraction, DefaultMatcher.PATH_PATTERN, Basis.DECLARED, "a PathPatternRequestMatcher.Builder bean is declared: "
                    + names(sure), sure.getFirst().source());
            return;
        }
        // A Builder bean whose conditions the config files don't decide: its reading, and the one without it, each UNKNOWN.
        Tri truth = builders.isEmpty() || mvc == Tri.FALSE ? Tri.TRUE : Tri.UNKNOWN;
        if (mvc != Tri.FALSE && !builders.isEmpty()) {
            matcherRow(extraction, DefaultMatcher.PATH_PATTERN, Basis.DECLARED, "a PathPatternRequestMatcher.Builder bean is declared, built only "
                    + "where its conditions hold, which the config files don't decide: " + names(builders), builders.getFirst().source(), truth);
        }
        if (mvc == Tri.FALSE) {
            matcherRow(extraction, DefaultMatcher.ANT, Basis.CLASSPATH, "Spring MVC is not on the classpath", REQUEST_MATCHERS, truth);
        } else if (!servlets.isEmpty()) {
            matcherRow(extraction, DefaultMatcher.MVC_OR_ANT, Basis.DECLARED, "servlets are registered beside the DispatcherServlet ("
                    + names(servlets) + "): Mvc for requests to the DispatcherServlet, Ant for others", servlets.getFirst().source(), truth);
        } else if (!paths.isEmpty()) {
            matcherRow(extraction, DefaultMatcher.UNDETERMINED, Basis.DECLARED, "the DispatcherServlet is not at / (" + String.join(", ", paths)
                    + "): Security decides from the servlet registrations at startup, which isn't modelled", REQUEST_MATCHERS, truth);
        } else {
            matcherRow(extraction, DefaultMatcher.MVC, Basis.ASSUMED, "assumed: Boot's single DispatcherServlet at / (no servlet path, servlet "
                    + "registration" + (pathPatternBuilder ? " or PathPatternRequestMatcher.Builder bean" : "") + " is declared)"
                    + (mvc == Tri.UNKNOWN ? "; Spring MVC assumed present" : ""), REQUEST_MATCHERS, truth);
        }
    }

    private static void pathPattern(Extraction extraction) {
        List<Bean> declared = beansOf(extraction, SpringSecurity.PATH_PATTERN_REQUEST_MATCHER_BUILDER);
        List<Bean> builders = declared.stream().filter(bean -> enabledOf(extraction, bean) == Tri.TRUE).toList();
        if (builders.isEmpty()) {
            if (declared.isEmpty()) {
                refusedBasePaths(extraction);
            }
            matcherRow(extraction, DefaultMatcher.PATH_PATTERN, Basis.VERSION, "Security 7 builds a PathPatternRequestMatcher for every pattern",
                    "getRequestMatcherBuilder()");
        } else {
            matcherRow(extraction, DefaultMatcher.PATH_PATTERN, Basis.DECLARED, "Security 7 builds a PathPatternRequestMatcher for every pattern, "
                    + "with the PathPatternRequestMatcher.Builder bean declared: " + names(builders), builders.getFirst().source());
        }
    }

    /**
     * Where the application declares no PathPatternRequestMatcher.Builder, Boot 4 makes one with the servlet path as
     * its {@code basePath}, which Security 7 refuses when it ends with a slash ({@code spring.mvc.servlet.path=/sv/}:
     * "basePath must not end with a slash"), and the application doesn't start ({@code STARTUP_REFUSED}). For sure in
     * a document every profile reads, maybe in a profile-specific one.
     */
    private static void refusedBasePaths(Extraction extraction) {
        List<String> keys = List.copyOf(extraction.scan().vocabulary().resolve(SpringBoot.MVC_SERVLET_PATH).names());
        for (Property property : extraction.rows(ConfigFacts.PROPERTY).stream().map(Fact::value).filter(property -> keys.contains(property.key())).toList()) {
            String value = property.value().trim();
            if (value.length() > 1 && value.endsWith("/") && !value.contains("*")) {
                StartupRefused.of(property.document().profileSpecific() ? Tri.UNKNOWN : Tri.TRUE, property.key() + "=" + property.value() + " in "
                        + property.document().render(), "Boot gives it to the PathPatternRequestMatcher.Builder it makes as its basePath, which "
                        + "Security 7 refuses with a trailing slash (IllegalArgumentException: basePath must not end with a slash)",
                        "if that document applies", property.source()).ifPresent(extraction::diagnose);
            }
        }
    }

    private static void matcherRow(Extraction extraction, DefaultMatcher kind, Basis basis, String reason, String member) {
        matcherRow(extraction, kind, basis, reason, member, Tri.TRUE);
    }

    private static void matcherRow(Extraction extraction, DefaultMatcher kind, Basis basis, String reason, String member, Tri truth) {
        matcherRow(extraction, kind, basis, reason, at(extraction, SpringSecurity.REQUEST_MATCHER_REGISTRY, member), truth);
    }

    private static void matcherRow(Extraction extraction, DefaultMatcher kind, Basis basis, String reason, Location location) {
        matcherRow(extraction, kind, basis, reason, location, Tri.TRUE);
    }

    private static void matcherRow(Extraction extraction, DefaultMatcher kind, Basis basis, String reason, Location location, Tri truth) {
        String key = String.join(", ", extraction.scan().vocabulary().resolve(SpringBoot.MVC_SERVLET_PATH).names());
        extraction.add(REQUEST_MATCHER_DEFAULT, Fact.of(new RequestMatcherDefault(kind, basis, reason, key,
                String.join(", ", servletPaths(extraction))), new Evidence(reason, location)).withTruth(truth));
    }

    /** The values the application's config files give {@code spring.mvc.servlet.path}, in any profile. */
    private static List<String> servletPaths(Extraction extraction) {
        List<String> keys = List.copyOf(extraction.scan().vocabulary().resolve(SpringBoot.MVC_SERVLET_PATH).names());
        return extraction.rows(ConfigFacts.PROPERTY).stream().map(Fact::value).filter(property -> keys.contains(property.key()))
                .map(Property::value).distinct().toList();
    }

    private static void dispatcherRows(Extraction extraction, Map<String, Boolean> filtered, String why) {
        Location filter = at(extraction, SpringSecurity.AUTHORIZATION_FILTER, null);
        for (String type : List.of("REQUEST", "FORWARD", "INCLUDE", "ERROR", "ASYNC")) {
            extraction.add(AUTHORIZATION_DISPATCHER_TYPES, Fact.of(new DispatcherTypeDefault(type, filtered.get(type)), new Evidence(why, filter)));
        }
    }

    private record Switch(Symbol.TypeSym enabler, String attribute, boolean byDefault, List<Symbol.TypeSym> governs) {
    }

    private static void methodSecurity(Extraction extraction) {
        List<Symbol.TypeSym> prePost = List.of(SpringSecurity.PRE_AUTHORIZE, SpringSecurity.POST_AUTHORIZE, SpringSecurity.PRE_FILTER,
                SpringSecurity.POST_FILTER);
        List<Symbol.TypeSym> secured = List.of(SpringSecurity.SECURED);
        List<Symbol.TypeSym> jsr250 = List.of(JakartaEe.ROLES_ALLOWED, JakartaEe.PERMIT_ALL, JakartaEe.DENY_ALL);
        List<Switch> switches = List.of(
                new Switch(SpringSecurity.ENABLE_METHOD_SECURITY, "prePostEnabled", true, prePost),
                new Switch(SpringSecurity.ENABLE_METHOD_SECURITY, "securedEnabled", false, secured),
                new Switch(SpringSecurity.ENABLE_METHOD_SECURITY, "jsr250Enabled", false, jsr250),
                new Switch(SpringSecurity.ENABLE_GLOBAL_METHOD_SECURITY, "prePostEnabled", false, prePost),
                new Switch(SpringSecurity.ENABLE_GLOBAL_METHOD_SECURITY, "securedEnabled", false, secured),
                new Switch(SpringSecurity.ENABLE_GLOBAL_METHOD_SECURITY, "jsr250Enabled", false, jsr250));
        Vocabulary vocabulary = extraction.scan().vocabulary();
        for (Switch flag : switches) {
            for (String enabler : vocabulary.resolve(flag.enabler()).names()) {
                for (Symbol.TypeSym family : flag.governs()) {
                    for (String governed : vocabulary.resolve(family).names()) {
                        extraction.add(METHOD_SECURITY_DEFAULT, Fact.of(new MethodSecurityDefault(TypeName.of(enabler), flag.attribute(),
                                flag.byDefault(), TypeName.of(governed)), new Evidence(flag.attribute() + "() defaults to " + flag.byDefault(),
                                Location.member(enabler, flag.attribute() + "()"))));
                    }
                }
            }
        }
    }

    private static void rolePrefix(Extraction extraction) {
        Location constant = at(extraction, SpringSecurity.AUTHORITY_AUTHORIZATION_MANAGER, "ROLE_PREFIX");
        extraction.add(ROLE_PREFIX, Fact.of(new RolePrefix("ROLE_", Basis.DEFAULT, "", constant),
                new Evidence("Security's role prefix, unless a GrantedAuthorityDefaults bean replaces it", constant)));
        for (Bean bean : beansOf(extraction, SpringSecurity.GRANTED_AUTHORITY_DEFAULTS)) {
            if (enabledOf(extraction, bean) == Tri.UNKNOWN) {
                // Spring may or may not build it: its prefix may or may not apply, so the prefix isn't known.
                extraction.add(ROLE_PREFIX, Fact.of(new RolePrefix("", Basis.DECLARED, bean.name(), bean.source())).withTruth(Tri.UNKNOWN)
                        .because(new Evidence("the GrantedAuthorityDefaults bean " + bean.name() + " is built only where its conditions hold, which "
                                + "the config files don't decide", bean.source())));
                continue;
            }
            // The code Spring runs to make it: an override of the @Bean method, where the configuration class has one.
            Optional<Val> returned = bean.factoryCode(extraction.scan().require(CodeIndex.class).hierarchy())
                    .flatMap(method -> SpringFlow.summaries(extraction).summary(method)).flatMap(Summary::returned);
            if (returned.orElse(null) instanceof Val.Obj obj && obj.args().size() == 1 && obj.args().getFirst() instanceof Val.Const text
                    && text.value() instanceof String prefix) {
                extraction.add(ROLE_PREFIX, Fact.of(new RolePrefix(prefix, Basis.DECLARED, bean.name(), bean.source()),
                        new Evidence("the bean " + bean.name() + " is new GrantedAuthorityDefaults(\"" + prefix + "\")", bean.source())));
            } else {
                // The row is there, its prefix isn't known: an empty prefix labelled UNKNOWN, with the reason.
                extraction.add(ROLE_PREFIX, Fact.of(new RolePrefix("", Basis.DECLARED, bean.name(), bean.source())).withTruth(Tri.UNKNOWN)
                        .because(new Evidence("the prefix the GrantedAuthorityDefaults bean " + bean.name()
                                + " is built with isn't a constant the code shows", bean.source())));
            }
        }
    }

    private static void noTemplates(Extraction extraction) {
        Location configuration = at(extraction, SpringSecurity.PRE_POST_METHOD_SECURITY_CONFIGURATION, null);
        extraction.add(METHOD_SECURITY_TEMPLATES, Fact.of(new TemplateDefaults(false, Basis.VERSION, "", null, configuration),
                new Evidence("no template support before 6.3: PrePostTemplateDefaults and AnnotationTemplateExpressionDefaults are absent "
                        + "(6.2.8)", configuration)));
    }

    private static void templates(Extraction extraction) {
        Location configuration = at(extraction, SpringSecurity.PRE_POST_METHOD_SECURITY_CONFIGURATION, null);
        List<Bean> beans = new ArrayList<>(beansOf(extraction, SpringSecurity.ANNOTATION_TEMPLATE_EXPRESSION_DEFAULTS));
        beans.addAll(beansOf(extraction, SpringSecurity.PRE_POST_TEMPLATE_DEFAULTS));
        extraction.add(METHOD_SECURITY_TEMPLATES, Fact.of(new TemplateDefaults(false, Basis.DEFAULT, "", null, configuration),
                new Evidence("without a template defaults bean, placeholders in meta-annotations are left as written", configuration)));
        for (Bean bean : beans) {
            extraction.add(METHOD_SECURITY_TEMPLATES, Fact.of(new TemplateDefaults(true, Basis.DECLARED, bean.name(), bean.beanClass(),
                    bean.source()), new Evidence("the bean " + bean.name() + " turns template expansion on", bean.source())));
        }
    }

    private static void bootChain(Extraction extraction, SecurityEffect.Api api, boolean adapters) {
        Vocabulary vocabulary = extraction.scan().vocabulary();
        if (vocabulary.present(SpringSecurity.SECURITY_FILTER_CHAIN) == Tri.FALSE) {
            // Boot defines the chain only when Security's web classes are there.
            return;
        }
        List<Bean> chains = new ArrayList<>(beansOf(extraction, SpringSecurity.SECURITY_FILTER_CHAIN));
        if (adapters) {
            chains.addAll(beansOf(extraction, SpringSecurity.WEB_SECURITY_CONFIGURER_ADAPTER));
        }
        // A chain whose conditions may be off leaves Boot's in doubt; one surely built replaces it.
        Tri applies = chains.isEmpty() ? Tri.TRUE : chains.stream().anyMatch(chain -> enabledOf(extraction, chain) == Tri.TRUE) ? Tri.FALSE
                : Tri.UNKNOWN;
        List<SecurityEffect> effects = List.of(new SecurityEffect.Authorize(api), new SecurityEffect.AnyRequest(),
                new SecurityEffect.Access("authenticated", List.of()), new SecurityEffect.Authentication(Mechanism.FORM_LOGIN),
                new SecurityEffect.Authentication(Mechanism.HTTP_BASIC));
        String why = chains.isEmpty() ? "the application declares no SecurityFilterChain bean" + (adapters ? " nor WebSecurityConfigurerAdapter" : "")
                + " that Spring may build" : applies == Tri.FALSE ? "the application's " + names(chains) + " replace it"
                : "the application's " + names(chains) + " replace it where their conditions hold, which the config files don't decide";
        for (String configuration : vocabulary.resolve(SpringBoot.DEFAULT_SECURITY_FILTER_CHAIN_CONFIGURATION).names()) {
            Location location = Location.member(configuration, "defaultSecurityFilterChain");
            for (int i = 0; i < effects.size(); i++) {
                extraction.add(BOOT_DEFAULT_CHAIN, Fact.of(new BootDefaultChain(TypeName.of(configuration), i, effects.get(i).kind(),
                        effects.get(i).render(), applies), new Evidence("Boot's default chain; " + why, location)));
            }
        }
    }

    /** Where a Security class (or one of its members) is, by the name this scan's vocabulary gives it. */
    private static Location at(Extraction extraction, Symbol.TypeSym type, String member) {
        String name = extraction.scan().vocabulary().resolve(type).names().stream().findFirst()
                .orElse(type.candidates().getFirst().name());
        return member == null ? Location.type(name) : Location.member(name, member);
    }

    /**
     * The application's beans whose class is {@code type} or a subtype, and that Spring may build: a bean whose class can't
     * be told counts when it may be, and one whose conditions are off ({@code enabled(b)} FALSE as the config files decide
     * them, with no assumption) doesn't count.
     */
    static List<Bean> beansOf(Extraction extraction, Symbol.TypeSym type) {
        return candidatesOf(extraction, type).stream().filter(bean -> enabledOf(extraction, bean) != Tri.FALSE).toList();
    }

    /** Whether Spring builds a bean, as its conditions decide with no assumption: UNKNOWN where they don't. */
    static Tri enabledOf(Extraction extraction, Bean bean) {
        return Enabled.of(bean, extraction, List.of()).value();
    }

    private static List<Bean> candidatesOf(Extraction extraction, Symbol.TypeSym type) {
        List<String> names = List.copyOf(extraction.scan().vocabulary().resolve(type).names());
        if (names.isEmpty()) {
            return List.of();
        }
        Optional<CodeIndex> index = extraction.scan().facet(CodeIndex.class);
        return extraction.rows(BeanFacts.BEAN).stream().filter(row -> row.truth() != Tri.FALSE).map(Fact::value).filter(bean -> names.stream()
                .anyMatch(name -> bean.beanClass().binaryName().equals(name) || index.map(code -> code.hierarchy()
                        .isSubtype(bean.beanClass(), TypeName.of(name)) == Tri.TRUE).orElse(false))).toList();
    }

    static String names(List<Bean> beans) {
        return beans.stream().map(Bean::name).collect(Collectors.joining(", "));
    }
}
