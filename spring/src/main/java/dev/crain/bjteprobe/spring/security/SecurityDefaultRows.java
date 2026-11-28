package dev.crain.bjteprobe.spring.security;

import dev.crain.bjteprobe.code.TypeName;
import dev.crain.bjteprobe.codequery.CodeTypes;
import dev.crain.bjteprobe.core.Location;
import dev.crain.bjteprobe.core.Tri;
import dev.crain.bjteprobe.query.schema.Attr;
import dev.crain.bjteprobe.query.schema.Builtins;
import dev.crain.bjteprobe.query.schema.EntityType;
import dev.crain.bjteprobe.query.schema.EnumType;
import dev.crain.bjteprobe.query.schema.Prim;

/**
 * The rows of the security version facts ({@link SecurityDefaults}), and the values they share. Each says what
 * determined it ({@link Basis}): a default holds unless the application declares otherwise.
 */
public final class SecurityDefaultRows {
    private SecurityDefaultRows() {
    }

    /** What determined a version fact's row. */
    public enum Basis {
        /** The version's default, with nothing declared that could change it. */
        DEFAULT,
        /** The default, assumed because what would decide it (the servlet registrations at startup) isn't modelled. */
        ASSUMED,
        /** The application's code or config. */
        DECLARED,
        /** What is on the classpath: Spring MVC, for the matcher Security builds. */
        CLASSPATH,
        /** The only behaviour this version has. */
        VERSION
    }

    /** Which matcher Security builds for patterns given to {@code requestMatchers(String...)} and {@code securityMatcher(String...)}. */
    public enum DefaultMatcher {
        /** An {@code MvcRequestMatcher}. */
        MVC,
        /** An {@code AntPathRequestMatcher}. */
        ANT,
        /** A {@code PathPatternRequestMatcher}. */
        PATH_PATTERN,
        /** A matcher that delegates: Mvc for requests to the DispatcherServlet, Ant for the other servlets. */
        MVC_OR_ANT,
        /** None: {@code requestMatchers(String...)} throws at startup, as it can't tell which servlet a pattern is for. */
        STARTUP_ERROR,
        /** Security decides from what this doesn't model. */
        UNDETERMINED
    }

    /**
     * A row of {@code requestMatcherDefault}: which matcher Security builds for patterns given to
     * {@code requestMatchers(String...)} and {@code securityMatcher(String...)} (the {@code REQUEST} matcher kind).
     *
     * @param kind           the matcher
     * @param basis          what determined it
     * @param reason         why, in words
     * @param servletPathKey the property that maps the DispatcherServlet ({@code spring.mvc.servlet.path})
     * @param servletPath    its values in the application's config files, comma-separated; empty when none sets it
     *                       (Boot's default, {@code /})
     */
    public record RequestMatcherDefault(DefaultMatcher kind, Basis basis, String reason, String servletPathKey, String servletPath) {
        public static final EntityType<RequestMatcherDefault> TYPE = EntityType.of("RequestMatcherDefault", RequestMatcherDefault.class,
                row -> row.kind() + " (" + row.basis() + ")");
        public static final Attr<RequestMatcherDefault, DefaultMatcher> KIND = TYPE.attr("kind", EnumType.of(DefaultMatcher.class),
                RequestMatcherDefault::kind);
        public static final Attr<RequestMatcherDefault, Basis> BASIS = TYPE.attr("basis", EnumType.of(Basis.class), RequestMatcherDefault::basis);
        public static final Attr<RequestMatcherDefault, String> REASON = TYPE.attr("reason", Prim.STRING, RequestMatcherDefault::reason);
        public static final Attr<RequestMatcherDefault, String> SERVLET_PATH_KEY = TYPE.attr("servletPathKey", Prim.STRING,
                RequestMatcherDefault::servletPathKey);
        public static final Attr<RequestMatcherDefault, String> SERVLET_PATH = TYPE.attr("servletPath", Prim.STRING,
                RequestMatcherDefault::servletPath);
    }

    /**
     * A row of {@code authorizationDispatcherTypes}: whether {@code authorizeHttpRequests}' AuthorizationFilter
     * authorizes a request again on a dispatch of this type, by default.
     *
     * @param dispatcherType {@code REQUEST}, {@code FORWARD}, {@code INCLUDE}, {@code ERROR} or {@code ASYNC}
     * @param filtered       whether it authorizes that dispatch
     */
    public record DispatcherTypeDefault(String dispatcherType, boolean filtered) {
        public static final EntityType<DispatcherTypeDefault> TYPE = EntityType.of("DispatcherTypeDefault", DispatcherTypeDefault.class,
                row -> row.dispatcherType() + (row.filtered() ? " filtered" : " not filtered"));
        public static final Attr<DispatcherTypeDefault, String> DISPATCHER_TYPE = TYPE.attr("dispatcherType", Prim.STRING,
                DispatcherTypeDefault::dispatcherType);
        public static final Attr<DispatcherTypeDefault, Tri> FILTERED = TYPE.attr("filtered", Prim.BOOL, row -> Tri.of(row.filtered()));
    }

    /**
     * A row of {@code methodSecurityDefault}: an enabling annotation's switch, its default, and an annotation family it
     * turns on. Whether a switch is on in the application is the enabling annotation's typed attribute
     * ({@code a.@EnableMethodSecurity.securedEnabled}, merged with this default): an ingredient, not a computed answer.
     *
     * @param enabler          {@code @EnableMethodSecurity} or {@code @EnableGlobalMethodSecurity}
     * @param attribute        {@code prePostEnabled}, {@code securedEnabled} or {@code jsr250Enabled}
     * @param enabledByDefault the switch's default
     * @param governs          an annotation the switch turns on ({@code @PreAuthorize}, {@code @Secured}, {@code @RolesAllowed}, ...)
     */
    public record MethodSecurityDefault(TypeName enabler, String attribute, boolean enabledByDefault, TypeName governs) {
        public static final EntityType<MethodSecurityDefault> TYPE = EntityType.of("MethodSecurityDefault", MethodSecurityDefault.class,
                row -> "@" + row.enabler().simpleName() + "." + row.attribute() + " = " + row.enabledByDefault() + " -> @" + row.governs().simpleName());
        public static final Attr<MethodSecurityDefault, TypeName> ENABLER = TYPE.attr("enabler", CodeTypes.TYPE, MethodSecurityDefault::enabler);
        public static final Attr<MethodSecurityDefault, String> ATTRIBUTE = TYPE.attr("attribute", Prim.STRING, MethodSecurityDefault::attribute);
        public static final Attr<MethodSecurityDefault, Tri> ENABLED_BY_DEFAULT = TYPE.attr("enabledByDefault", Prim.BOOL,
                row -> Tri.of(row.enabledByDefault()));
        public static final Attr<MethodSecurityDefault, TypeName> GOVERNS = TYPE.attr("governs", CodeTypes.TYPE, MethodSecurityDefault::governs);
    }

    /**
     * A row of {@code rolePrefix}: the prefix {@code hasRole("X")} and the role annotations add. One {@code DEFAULT} row
     * (Security's {@code ROLE_}), and one {@code DECLARED} row per {@code GrantedAuthorityDefaults} bean, whose
     * constructor argument is read through dataflow (an UNKNOWN row when it isn't a constant). A declaration overrides
     * the default.
     *
     * @param bean   the bean's name; empty for the default
     * @param source where the bean is defined, or the Security member the default is read from
     */
    public record RolePrefix(String prefix, Basis basis, String bean, Location source) {
        public static final EntityType<RolePrefix> TYPE = EntityType.of("RolePrefix", RolePrefix.class,
                row -> "\"" + row.prefix() + "\" (" + row.basis() + ")");
        public static final Attr<RolePrefix, String> PREFIX = TYPE.attr("prefix", Prim.STRING, RolePrefix::prefix);
        public static final Attr<RolePrefix, Basis> BASIS = TYPE.attr("basis", EnumType.of(Basis.class), RolePrefix::basis);
        public static final Attr<RolePrefix, String> BEAN = TYPE.attr("bean", Prim.STRING, RolePrefix::bean);
        public static final Attr<RolePrefix, Location> SOURCE = TYPE.attr("source", Builtins.LOCATION, RolePrefix::source);
    }

    /**
     * A row of {@code methodSecurityTemplates}: whether {@code {placeholder}}s in method-security meta-annotations are
     * replaced by the composed annotation's attributes. One {@code DEFAULT} (or {@code VERSION}) row, and one
     * {@code DECLARED} row per {@code AnnotationTemplateExpressionDefaults} or {@code PrePostTemplateDefaults} bean.
     *
     * @param bean the bean's name; empty for the default
     * @param type the bean's class; no value for the default
     */
    public record TemplateDefaults(boolean expanded, Basis basis, String bean, TypeName type, Location source) {
        public static final EntityType<TemplateDefaults> TYPE = EntityType.of("TemplateDefaults", TemplateDefaults.class,
                row -> (row.expanded() ? "expanded" : "not expanded") + " (" + row.basis() + ")");
        public static final Attr<TemplateDefaults, Tri> EXPANDED = TYPE.attr("expanded", Prim.BOOL, row -> Tri.of(row.expanded()));
        public static final Attr<TemplateDefaults, Basis> BASIS = TYPE.attr("basis", EnumType.of(Basis.class), TemplateDefaults::basis);
        public static final Attr<TemplateDefaults, String> BEAN = TYPE.attr("bean", Prim.STRING, TemplateDefaults::bean);
        public static final Attr<TemplateDefaults, TypeName> BEAN_TYPE = TYPE.attr("type", CodeTypes.TYPE, TemplateDefaults::type);
        public static final Attr<TemplateDefaults, Location> SOURCE = TYPE.attr("source", Builtins.LOCATION, TemplateDefaults::source);
    }

    /**
     * A row of {@code bootDefaultChain}: one effect of the filter chain Boot defines when the application declares
     * none, in Boot's order, rendered as the {@code httpSecurity} grammar renders effects.
     *
     * @param configuration Boot's configuration class that defines it
     * @param applies       whether the application leaves it in place: no {@code SecurityFilterChain} bean (nor, in
     *                      2.7, a {@code WebSecurityConfigurerAdapter} bean)
     */
    public record BootDefaultChain(TypeName configuration, long index, String kind, String effect, Tri applies) {
        public static final EntityType<BootDefaultChain> TYPE = EntityType.of("BootDefaultChain", BootDefaultChain.class, BootDefaultChain::effect);
        public static final Attr<BootDefaultChain, TypeName> CONFIGURATION = TYPE.attr("configuration", CodeTypes.TYPE,
                BootDefaultChain::configuration);
        public static final Attr<BootDefaultChain, Long> INDEX = TYPE.attr("index", Prim.INT, BootDefaultChain::index);
        public static final Attr<BootDefaultChain, String> KIND = TYPE.attr("kind", Prim.STRING, BootDefaultChain::kind);
        public static final Attr<BootDefaultChain, String> EFFECT = TYPE.attr("effect", Prim.STRING, BootDefaultChain::effect);
        public static final Attr<BootDefaultChain, Tri> APPLIES = TYPE.attr("applies", Prim.BOOL, BootDefaultChain::applies);
    }
}
