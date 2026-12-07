package dev.crain.bjteprobe.spring.vocabulary;

import static dev.crain.bjteprobe.spring.platform.SpringComponents.SPRING_SECURITY;
import static dev.crain.bjteprobe.spring.vocabulary.Spell.always;
import static dev.crain.bjteprobe.spring.vocabulary.Spell.before;
import static dev.crain.bjteprobe.spring.vocabulary.Spell.between;
import static dev.crain.bjteprobe.spring.vocabulary.Spell.bool;
import static dev.crain.bjteprobe.spring.vocabulary.Spell.method;
import static dev.crain.bjteprobe.spring.vocabulary.Spell.since;
import static dev.crain.bjteprobe.spring.vocabulary.Spell.spel;
import static dev.crain.bjteprobe.spring.vocabulary.Spell.strings;
import static dev.crain.bjteprobe.spring.vocabulary.Spell.text;
import static dev.crain.bjteprobe.spring.vocabulary.Spell.type;

import dev.crain.bjteprobe.core.Symbol;
import dev.crain.bjteprobe.core.Symbol.MethodSym;
import dev.crain.bjteprobe.core.Symbol.TypeSym;
import dev.crain.bjteprobe.core.Tri;
import dev.crain.bjteprobe.query.schema.AttrSym;
import dev.crain.bjteprobe.spring.spel.Spel;
import java.util.List;

/**
 * Spring Security types and the configuration DSL's methods, which changed shape in 5.x → 6.0 → 7.0. Version facts
 * here were checked against Security 5.7.11, 6.5.11 and 7.2.0 (the fixtures' jars), and, where a comment says
 * "range-checked", against the latest patch of 5.8 and of 6.0 to 6.4, 7.0.0 and 7.1.0 as well (javap; jars from Maven
 * Central, 5.8.16, 6.0.8, 6.1.9, 6.2.8, 6.3.10, 6.4.13, with each minor's .0 release to confirm a first release).
 */
public final class SpringSecurity {
    public static final TypeSym ENABLE_WEB_SECURITY = stable("config.annotation.web.configuration.EnableWebSecurity");
    public static final TypeSym WEB_SECURITY_CONFIGURER_ADAPTER = type("WebSecurityConfigurerAdapter",
            before("org.springframework.security.config.annotation.web.configuration.WebSecurityConfigurerAdapter", SPRING_SECURITY, "6.0"));
    public static final TypeSym SECURITY_FILTER_CHAIN = type("SecurityFilterChain",
            since("org.springframework.security.web.SecurityFilterChain", SPRING_SECURITY, "5.4"));
    /** The chain HttpSecurity builds, and one an application may build itself: in 5.7.11 to 7.2.0 (same package). */
    public static final TypeSym DEFAULT_SECURITY_FILTER_CHAIN = stable("web.DefaultSecurityFilterChain");
    public static final TypeSym HTTP_SECURITY = stable("config.annotation.web.builders.HttpSecurity");
    public static final TypeSym REQUEST_MATCHER_REGISTRY = stable("config.annotation.web.AbstractRequestMatcherRegistry");
    public static final TypeSym CUSTOMIZER = stable("config.Customizer");
    public static final TypeSym ENABLE_METHOD_SECURITY = type("EnableMethodSecurity",
            since("org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity", SPRING_SECURITY, "5.6"));
    /** Deprecated since 5.8 and still present in 7.2. */
    public static final TypeSym ENABLE_GLOBAL_METHOD_SECURITY = stable("config.annotation.method.configuration.EnableGlobalMethodSecurity");
    public static final TypeSym ENABLE_REACTIVE_METHOD_SECURITY = stable("config.annotation.method.configuration.EnableReactiveMethodSecurity");
    public static final TypeSym PRE_AUTHORIZE = stable("access.prepost.PreAuthorize");
    public static final TypeSym POST_AUTHORIZE = stable("access.prepost.PostAuthorize");

    /**
     * {@code @PreAuthorize}'s typed attributes. {@code value()} is its only attribute in spring-security-core 5.7.11,
     * 6.5.11 and 7.2.0 (javap), parsed as one expression ({@link Spel.Reading#EXPRESSION}).
     */
    public static final class PreAuthorize {
        public static final AttrSym<Spel> VALUE = spel(PRE_AUTHORIZE, "value", Spel.Reading.EXPRESSION, always("value", SPRING_SECURITY));

        private PreAuthorize() {
        }
    }

    /** {@code @PostAuthorize}'s typed attributes: as {@link PreAuthorize}, checked the same way. */
    public static final class PostAuthorize {
        public static final AttrSym<Spel> VALUE = spel(POST_AUTHORIZE, "value", Spel.Reading.EXPRESSION, always("value", SPRING_SECURITY));

        private PostAuthorize() {
        }
    }
    public static final TypeSym SECURED = stable("access.annotation.Secured");
    /** {@code @PreFilter} and {@code @PostFilter}: range-checked, in every release. */
    public static final TypeSym PRE_FILTER = stable("access.prepost.PreFilter");
    public static final TypeSym POST_FILTER = stable("access.prepost.PostFilter");

    /**
     * {@code @PreFilter}'s typed attributes: {@code String value()}, an expression over {@code filterObject}, and
     * {@code String filterTarget()}, the parameter to filter (empty: the only collection parameter); the same in
     * spring-security-core 5.7.11, 6.0.0, 6.5.11 and 7.2.0 (javap).
     */
    public static final class PreFilter {
        public static final AttrSym<Spel> VALUE = spel(PRE_FILTER, "value", Spel.Reading.EXPRESSION, always("value", SPRING_SECURITY));
        public static final AttrSym<String> FILTER_TARGET = text(PRE_FILTER, "filterTarget", always("filterTarget", SPRING_SECURITY));

        private PreFilter() {
        }
    }

    /** {@code @PostFilter}'s typed attribute: {@code String value()}, an expression over {@code filterObject}; checked as {@link PreFilter}. */
    public static final class PostFilter {
        public static final AttrSym<Spel> VALUE = spel(POST_FILTER, "value", Spel.Reading.EXPRESSION, always("value", SPRING_SECURITY));

        private PostFilter() {
        }
    }

    /** {@code @Secured}'s typed attribute: {@code String[] value()}, the authorities, as a list; checked as {@link PreFilter}. */
    public static final class Secured {
        public static final AttrSym<List<String>> VALUE = strings(SECURED, "value", always("value", SPRING_SECURITY));

        private Secured() {
        }
    }

    /**
     * {@code @EnableMethodSecurity}'s switches: {@code boolean prePostEnabled()}, {@code securedEnabled()} and
     * {@code jsr250Enabled()}, in spring-security-config 5.7.11, 6.0.0, 6.5.11 and 7.2.0 (javap). A row's value is
     * the merged one, the default included when the application doesn't write it ({@code methodSecurityDefault} lists
     * the defaults).
     */
    public static final class EnableMethodSecurity {
        public static final AttrSym<Tri> PRE_POST_ENABLED = bool(ENABLE_METHOD_SECURITY, "prePostEnabled", always("prePostEnabled", SPRING_SECURITY));
        public static final AttrSym<Tri> SECURED_ENABLED = bool(ENABLE_METHOD_SECURITY, "securedEnabled", always("securedEnabled", SPRING_SECURITY));
        public static final AttrSym<Tri> JSR250_ENABLED = bool(ENABLE_METHOD_SECURITY, "jsr250Enabled", always("jsr250Enabled", SPRING_SECURITY));

        private EnableMethodSecurity() {
        }
    }

    /** {@code @EnableGlobalMethodSecurity}'s switches: as {@link EnableMethodSecurity}'s, checked the same way. */
    public static final class EnableGlobalMethodSecurity {
        public static final AttrSym<Tri> PRE_POST_ENABLED = bool(ENABLE_GLOBAL_METHOD_SECURITY, "prePostEnabled",
                always("prePostEnabled", SPRING_SECURITY));
        public static final AttrSym<Tri> SECURED_ENABLED = bool(ENABLE_GLOBAL_METHOD_SECURITY, "securedEnabled",
                always("securedEnabled", SPRING_SECURITY));
        public static final AttrSym<Tri> JSR250_ENABLED = bool(ENABLE_GLOBAL_METHOD_SECURITY, "jsr250Enabled",
                always("jsr250Enabled", SPRING_SECURITY));

        private EnableGlobalMethodSecurity() {
        }
    }
    /**
     * A bean whose constructor argument replaces the {@code ROLE_} prefix in hasRole and the method-security annotations:
     * constructor {@code (String rolePrefix)}, range-checked, in every release.
     */
    public static final TypeSym GRANTED_AUTHORITY_DEFAULTS = stable("config.core.GrantedAuthorityDefaults");
    /** A bean that turns on {@code {placeholder}} templates in method-security meta-annotations: range-checked, first in 6.4.0. */
    public static final TypeSym ANNOTATION_TEMPLATE_EXPRESSION_DEFAULTS = type("AnnotationTemplateExpressionDefaults",
            since("org.springframework.security.core.annotation.AnnotationTemplateExpressionDefaults", SPRING_SECURITY, "6.4"));
    /** Its predecessor: range-checked, first in 6.3.0, last in 6.5.11 (7.0.0 lacks it). */
    public static final TypeSym PRE_POST_TEMPLATE_DEFAULTS = type("PrePostTemplateDefaults",
            between("org.springframework.security.authorization.method.PrePostTemplateDefaults", SPRING_SECURITY, "6.3", "7.0"));
    /** What authorizeHttpRequests installs; its constructor sets which dispatches it authorizes. Range-checked, in every release. */
    public static final TypeSym AUTHORIZATION_FILTER = stable("web.access.intercept.AuthorizationFilter");
    /** authorizeHttpRequests' manager over the rules: in every release (same package). */
    public static final TypeSym REQUEST_MATCHER_DELEGATING_AUTHORIZATION_MANAGER = stable(
            "web.access.intercept.RequestMatcherDelegatingAuthorizationManager");
    /** authorizeRequests' interceptor: until 7.0 (7.0.0 lacks it; javap). */
    public static final TypeSym FILTER_SECURITY_INTERCEPTOR = type("FilterSecurityInterceptor",
            before("org.springframework.security.web.access.intercept.FilterSecurityInterceptor", SPRING_SECURITY, "7.0"));
    /** Reads the method-security beans (GrantedAuthorityDefaults, the template defaults): range-checked, in every release. */
    public static final TypeSym PRE_POST_METHOD_SECURITY_CONFIGURATION = stable(
            "config.annotation.method.configuration.PrePostMethodSecurityConfiguration");
    public static final TypeSym ANT_PATH_REQUEST_MATCHER = type("AntPathRequestMatcher",
            before("org.springframework.security.web.util.matcher.AntPathRequestMatcher", SPRING_SECURITY, "7.0"));
    public static final TypeSym MVC_REQUEST_MATCHER = type("MvcRequestMatcher",
            before("org.springframework.security.web.servlet.util.matcher.MvcRequestMatcher", SPRING_SECURITY, "7.0"));
    /** Range-checked: first in 6.5 (6.4.13 lacks it), in 7.2.0. */
    public static final TypeSym PATH_PATTERN_REQUEST_MATCHER = type("PathPatternRequestMatcher",
            since("org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher", SPRING_SECURITY, "6.5"));
    /** Moved to the separate spring-security-access artifact in 7.0 (same package), so often absent from 7 classpaths. */
    public static final TypeSym ACCESS_DECISION_MANAGER = stable("access.AccessDecisionManager");

    public static final MethodSym AUTHORIZE_REQUESTS = method("HttpSecurity.authorizeRequests", HTTP_SECURITY,
            before("authorizeRequests", SPRING_SECURITY, "7.0"));
    public static final MethodSym AUTHORIZE_HTTP_REQUESTS = method("HttpSecurity.authorizeHttpRequests", HTTP_SECURITY,
            since("authorizeHttpRequests", SPRING_SECURITY, "5.5"));
    /** Range-checked: first in 5.8.0 (5.7.11 lacks it), in every release since. */
    public static final MethodSym SECURITY_MATCHER = method("HttpSecurity.securityMatcher", HTTP_SECURITY,
            since("securityMatcher", SPRING_SECURITY, "5.8"));
    /**
     * The security matchers HttpSecurity had before securityMatcher, one symbol per matcher kind: 5.7.11 has
     * antMatcher, mvcMatcher and regexMatcher(String); 6.5.11 and 7.2.0 have none of them (javap).
     */
    public static final MethodSym HTTP_ANT_MATCHER = method("HttpSecurity.antMatcher", HTTP_SECURITY,
            before("antMatcher", SPRING_SECURITY, "6.0"));
    public static final MethodSym HTTP_MVC_MATCHER = method("HttpSecurity.mvcMatcher", HTTP_SECURITY,
            before("mvcMatcher", SPRING_SECURITY, "6.0"));
    public static final MethodSym HTTP_REGEX_MATCHER = method("HttpSecurity.regexMatcher", HTTP_SECURITY,
            before("regexMatcher", SPRING_SECURITY, "6.0"));
    /** The no-argument configurer methods that and() chains use; removed in 7.0 along with and(). */
    public static final MethodSym NO_ARGUMENT_CONFIGURERS = method("HttpSecurity.noArgumentConfigurers", HTTP_SECURITY,
            before("httpBasic()", SPRING_SECURITY, "7.0"), before("csrf()", SPRING_SECURITY, "7.0"),
            before("authorizeHttpRequests()", SPRING_SECURITY, "7.0"));
    public static final MethodSym ANT_MATCHERS = method("Registry.antMatchers", REQUEST_MATCHER_REGISTRY,
            before("antMatchers", SPRING_SECURITY, "6.0"));
    public static final MethodSym MVC_MATCHERS = method("Registry.mvcMatchers", REQUEST_MATCHER_REGISTRY,
            before("mvcMatchers", SPRING_SECURITY, "6.0"));
    public static final MethodSym REGEX_MATCHERS = method("Registry.regexMatchers", REQUEST_MATCHER_REGISTRY,
            before("regexMatchers", SPRING_SECURITY, "6.0"));
    /** Security 5.7 has only requestMatchers(RequestMatcher...); the String overload arrived in 5.8 (range-checked: 5.8.0). */
    public static final MethodSym REQUEST_MATCHERS_BY_PATTERN = method("Registry.requestMatchers(String...)", REQUEST_MATCHER_REGISTRY,
            since("requestMatchers(java.lang.String[])", SPRING_SECURITY, "5.8"));
    /**
     * What mvcMatchers(..) returns, in each registry the grammar reads (authorizeRequests', authorizeHttpRequests',
     * HttpSecurity's requestMatchers() and WebSecurity's ignoring()): the types with servletPath(String). In 5.7.11,
     * 5.8.0 and 5.8.16; gone with mvcMatchers in 6.0.0 (javap).
     */
    public static final TypeSym MVC_MATCHERS_RESULTS = type("MvcMatchersResults",
            before("org.springframework.security.config.annotation.web.configurers.ExpressionUrlAuthorizationConfigurer$MvcMatchersAuthorizedUrl",
                    SPRING_SECURITY, "6.0"),
            before("org.springframework.security.config.annotation.web.configurers.AuthorizeHttpRequestsConfigurer$MvcMatchersAuthorizedUrl",
                    SPRING_SECURITY, "6.0"),
            before("org.springframework.security.config.annotation.web.builders.HttpSecurity$MvcMatchersRequestMatcherConfigurer",
                    SPRING_SECURITY, "6.0"),
            before("org.springframework.security.config.annotation.web.builders.WebSecurity$MvcMatchersIgnoredRequestConfigurer",
                    SPRING_SECURITY, "6.0"));
    /**
     * servletPath(String) on mvcMatchers(..)'s result: sets the servlet path its MvcRequestMatchers require
     * ({@code MvcRequestMatcher.setServletPath}: a request matches only when {@code getServletPath()} equals it), so their
     * patterns are matched within that servlet. A modifier of the matcher before it, not a matcher or a rule. In 5.7.11,
     * 5.8.0 and 5.8.16 (javap), gone in 6.0.0.
     */
    public static final MethodSym SERVLET_PATH = method("MvcMatchers.servletPath", MVC_MATCHERS_RESULTS,
            before("servletPath", SPRING_SECURITY, "6.0"));

    // The HttpSecurity DSL, for the builder grammar.
    /** authorizeRequests' AuthorizedUrl, which sets an expression; it went with authorizeRequests in 7.0. */
    public static final TypeSym EXPRESSION_AUTHORIZED_URL = type("ExpressionAuthorizedUrl",
            before("org.springframework.security.config.annotation.web.configurers.ExpressionUrlAuthorizationConfigurer$AuthorizedUrl", SPRING_SECURITY, "7.0"));
    /** authorizeHttpRequests' AuthorizedUrl, which sets an AuthorizationManager. */
    public static final TypeSym MANAGER_AUTHORIZED_URL = type("ManagerAuthorizedUrl",
            since("org.springframework.security.config.annotation.web.configurers.AuthorizeHttpRequestsConfigurer$AuthorizedUrl", SPRING_SECURITY, "5.5"));
    /** The object an access rule is set on after a matcher: either of the two above. */
    public static final TypeSym AUTHORIZED_URL = type("AuthorizedUrl",
            EXPRESSION_AUTHORIZED_URL.candidates().getFirst(), MANAGER_AUTHORIZED_URL.candidates().getFirst());
    /**
     * not() negates the access rule after it, by setting a flag on the AuthorizedUrl (so a second not() changes
     * nothing). The expression AuthorizedUrl has it in 5.7.11 and 6.5.11 (javap), and is gone in 7.2.0.
     */
    public static final MethodSym EXPRESSION_NOT = method("ExpressionAuthorizedUrl.not", EXPRESSION_AUTHORIZED_URL,
            before("not", SPRING_SECURITY, "7.0"));
    /** authorizeHttpRequests' not(): range-checked, first in 6.3.0 (6.2.8 lacks it), in 7.2.0. */
    public static final MethodSym MANAGER_NOT = method("ManagerAuthorizedUrl.not", MANAGER_AUTHORIZED_URL,
            since("not", SPRING_SECURITY, "6.3"));
    /** Where and() is declared: on the URL registries and on every configurer. */
    public static final TypeSym AND_OWNERS = type("DslAndOwners",
            before("org.springframework.security.config.annotation.web.configurers.ExpressionUrlAuthorizationConfigurer$ExpressionInterceptUrlRegistry", SPRING_SECURITY, "7.0"),
            since("org.springframework.security.config.annotation.web.configurers.AuthorizeHttpRequestsConfigurer$AuthorizationManagerRequestMatcherRegistry", SPRING_SECURITY, "5.5"),
            always("org.springframework.security.config.annotation.SecurityConfigurerAdapter", SPRING_SECURITY),
            always("org.springframework.security.config.annotation.web.builders.HttpSecurity$RequestMatcherConfigurer", SPRING_SECURITY),
            always("org.springframework.security.config.annotation.web.configurers.oauth2.server.resource.OAuth2ResourceServerConfigurer$JwtConfigurer",
                    SPRING_SECURITY));
    public static final TypeSym HTTP_CONFIGURER = stable("config.annotation.web.configurers.AbstractHttpConfigurer");
    /**
     * Range-checked: and() is on the URL registries, the configurers, HttpSecurity's RequestMatcherConfigurer and the
     * resource server's JwtConfigurer until 7.0 (6.5.11 has them, 7.0.0 doesn't). WebSecurity's
     * IgnoredRequestConfigurer keeps its own in 7.2.0: {@link #IGNORING_AND}.
     */
    public static final MethodSym AND = method("Dsl.and", AND_OWNERS, before("and", SPRING_SECURITY, "7.0"));
    public static final MethodSym DISABLE = method("Configurer.disable", HTTP_CONFIGURER, always("disable", SPRING_SECURITY));
    /** What HttpSecurity (and every Security builder) implements; in 5.7.11, 6.5.11 and 7.2.0 (javap). */
    public static final TypeSym SECURITY_BUILDER = stable("config.annotation.SecurityBuilder");
    /**
     * build(), which ends a builder's configuration and returns what it built (a filter chain, for HttpSecurity).
     * Declared {@code O build()} on SecurityBuilder and implemented final by AbstractSecurityBuilder in 5.7.11, 6.5.11
     * and 7.2.0 (javap; 7.2.0 drops {@code throws Exception}).
     */
    public static final MethodSym BUILD = method("SecurityBuilder.build", SECURITY_BUILDER, always("build", SPRING_SECURITY));
    /**
     * The configurers that aren't an authentication mechanism (the {@link #AUTHENTICATION_CONFIGURERS} are). Each has a
     * no-argument form (until 7.0) that returns the configurer, and a Customizer form that returns HttpSecurity. A
     * configurer left out (requiresChannel, servletApi) is read past: its Customizer form keeps HttpSecurity, and its
     * no-argument form goes opaque.
     */
    public static final MethodSym HTTP_CONFIGURERS = method("HttpSecurity.configurers", HTTP_SECURITY,
            always("csrf", SPRING_SECURITY), always("cors", SPRING_SECURITY), always("sessionManagement", SPRING_SECURITY),
            always("logout", SPRING_SECURITY), always("headers", SPRING_SECURITY), always("exceptionHandling", SPRING_SECURITY),
            always("anonymous", SPRING_SECURITY), always("requestCache", SPRING_SECURITY), always("securityContext", SPRING_SECURITY));

    // Authentication mechanisms: one symbol per configurer method on HttpSecurity, each with a no-argument form until
    // 7.0 and a Customizer form.
    /** formLogin, httpBasic, oauth2ResourceServer, oauth2Login, saml2Login, x509, rememberMe: range-checked, in every release. */
    public static final MethodSym FORM_LOGIN = method("HttpSecurity.formLogin", HTTP_SECURITY, always("formLogin", SPRING_SECURITY));
    public static final MethodSym HTTP_BASIC = method("HttpSecurity.httpBasic", HTTP_SECURITY, always("httpBasic", SPRING_SECURITY));
    public static final MethodSym OAUTH2_RESOURCE_SERVER = method("HttpSecurity.oauth2ResourceServer", HTTP_SECURITY,
            always("oauth2ResourceServer", SPRING_SECURITY));
    public static final MethodSym OAUTH2_LOGIN = method("HttpSecurity.oauth2Login", HTTP_SECURITY, always("oauth2Login", SPRING_SECURITY));
    public static final MethodSym SAML2_LOGIN = method("HttpSecurity.saml2Login", HTTP_SECURITY, always("saml2Login", SPRING_SECURITY));
    public static final MethodSym X509 = method("HttpSecurity.x509", HTTP_SECURITY, always("x509", SPRING_SECURITY));
    public static final MethodSym REMEMBER_ME = method("HttpSecurity.rememberMe", HTTP_SECURITY, always("rememberMe", SPRING_SECURITY));
    /** Customizer form only: range-checked, first in 6.4.0 (6.3.10 lacks it), in 7.2.0. */
    public static final MethodSym ONE_TIME_TOKEN_LOGIN = method("HttpSecurity.oneTimeTokenLogin", HTTP_SECURITY,
            since("oneTimeTokenLogin", SPRING_SECURITY, "6.4"));
    /** Customizer form only: range-checked, first in 6.4.0 (6.3.10 lacks it), in 7.2.0. */
    public static final MethodSym WEB_AUTHN = method("HttpSecurity.webAuthn", HTTP_SECURITY, since("webAuthn", SPRING_SECURITY, "6.4"));
    /** Every authentication configurer above, in the order of the grammar's {@code Mechanism}. */
    public static final List<MethodSym> AUTHENTICATION_CONFIGURERS = List.of(FORM_LOGIN, HTTP_BASIC, OAUTH2_RESOURCE_SERVER, OAUTH2_LOGIN,
            SAML2_LOGIN, X509, REMEMBER_ME, ONE_TIME_TOKEN_LOGIN, WEB_AUTHN);

    /** The resource server's configurer and its token configurers (nested classes): range-checked, in every release. */
    public static final TypeSym RESOURCE_SERVER_CONFIGURER = stable("config.annotation.web.configurers.oauth2.server.resource.OAuth2ResourceServerConfigurer");
    public static final TypeSym JWT_CONFIGURER = stable(
            "config.annotation.web.configurers.oauth2.server.resource.OAuth2ResourceServerConfigurer$JwtConfigurer");
    public static final TypeSym OPAQUE_TOKEN_CONFIGURER = stable(
            "config.annotation.web.configurers.oauth2.server.resource.OAuth2ResourceServerConfigurer$OpaqueTokenConfigurer");
    /**
     * jwt() and opaqueToken(): a Customizer form in every release, and a no-argument form returning the token
     * configurer until 7.0 (range-checked: 6.5.11 has it, 7.0.0 doesn't).
     */
    public static final MethodSym RESOURCE_SERVER_JWT = method("ResourceServer.jwt", RESOURCE_SERVER_CONFIGURER, always("jwt", SPRING_SECURITY));
    public static final MethodSym RESOURCE_SERVER_OPAQUE_TOKEN = method("ResourceServer.opaqueToken", RESOURCE_SERVER_CONFIGURER,
            always("opaqueToken", SPRING_SECURITY));
    /** The authentication configurers whose settings a trace records: the types {@link #AUTHENTICATION_SETTINGS} are on. */
    public static final TypeSym AUTHENTICATION_SETTING_OWNERS = type("AuthenticationSettingOwners",
            always("org.springframework.security.config.annotation.web.configurers.AbstractAuthenticationFilterConfigurer", SPRING_SECURITY),
            always("org.springframework.security.config.annotation.web.configurers.HttpBasicConfigurer", SPRING_SECURITY),
            always("org.springframework.security.config.annotation.web.configurers.X509Configurer", SPRING_SECURITY),
            always("org.springframework.security.config.annotation.web.configurers.RememberMeConfigurer", SPRING_SECURITY),
            RESOURCE_SERVER_CONFIGURER.candidates().getFirst(), JWT_CONFIGURER.candidates().getFirst(),
            OPAQUE_TOKEN_CONFIGURER.candidates().getFirst());
    /**
     * The settings of an authentication configurer a trace records, with their arguments: which converter, decoder,
     * introspector or login page it uses. Range-checked, in every release: loginPage (FormLoginConfigurer's, and
     * oauth2Login's and saml2Login's own), loginProcessingUrl, realmName (HttpBasicConfigurer), subjectPrincipalRegex
     * (X509Configurer), key, tokenValiditySeconds and userDetailsService (RememberMeConfigurer),
     * authenticationManagerResolver and bearerTokenResolver (the resource server), jwtAuthenticationConverter, decoder and
     * jwkSetUri (JwtConfigurer), introspector and introspectionUri (OpaqueTokenConfigurer). authenticationConverter is
     * OpaqueTokenConfigurer's from 5.8.0 (5.7.11 lacks it) and the resource server's own from 7.0.0 (6.5.11 lacks it).
     * Any other call keeps the configurer and records nothing.
     */
    public static final MethodSym AUTHENTICATION_SETTINGS = method("Authentication.settings", AUTHENTICATION_SETTING_OWNERS,
            always("loginPage", SPRING_SECURITY), always("loginProcessingUrl", SPRING_SECURITY), always("realmName", SPRING_SECURITY),
            always("subjectPrincipalRegex", SPRING_SECURITY), always("key", SPRING_SECURITY), always("tokenValiditySeconds", SPRING_SECURITY),
            always("userDetailsService", SPRING_SECURITY), always("authenticationManagerResolver", SPRING_SECURITY),
            always("bearerTokenResolver", SPRING_SECURITY), always("jwtAuthenticationConverter", SPRING_SECURITY),
            always("decoder", SPRING_SECURITY), always("jwkSetUri", SPRING_SECURITY), always("introspector", SPRING_SECURITY),
            always("introspectionUri", SPRING_SECURITY), since("authenticationConverter", SPRING_SECURITY, "5.8"));

    // Authority sources: the objects that turn a token into authorities, and role hierarchies. Range-checked against
    // spring-security-oauth2-resource-server and spring-security-core 5.7.11, 5.8.0, 5.8.16, each 6.x minor's .0 and
    // latest patch (6.0.8, 6.1.9, 6.2.8, 6.3.10, 6.4.13, 6.5.0, 6.5.11), 7.0.0, 7.1.0 and 7.2.0 (javap, jars from Maven
    // Central). Listed by authoritySymbols().
    /**
     * JWT claims to authorities: in every release (same package, final). Defaults DEFAULT_AUTHORITY_PREFIX = "SCOPE_" and
     * WELL_KNOWN_AUTHORITIES_CLAIM_NAMES (scope, scp) in every release; DEFAULT_AUTHORITIES_CLAIM_DELIMITER = " " from
     * 6.1.0 (6.0.8 splits on " ", fixed).
     */
    public static final TypeSym JWT_GRANTED_AUTHORITIES_CONVERTER = stable("oauth2.server.resource.authentication.JwtGrantedAuthoritiesConverter");
    /**
     * A JWT to an authentication: in every release. Its constructor makes a default JwtGrantedAuthoritiesConverter; its
     * principal claim is "sub" (the field principalClaimName before 7.1.0, JwtAuthenticatedPrincipal(Jwt) from 7.1.0).
     */
    public static final TypeSym JWT_AUTHENTICATION_CONVERTER = stable("oauth2.server.resource.authentication.JwtAuthenticationConverter");
    /** A SpEL expression's claims to authorities (Boot 4.1's authorities-claim-expressions): first in 6.4.0 (6.3.10 lacks it). */
    public static final TypeSym EXPRESSION_JWT_GRANTED_AUTHORITIES_CONVERTER = type(
            "oauth2.server.resource.authentication.ExpressionJwtGrantedAuthoritiesConverter",
            since("org.springframework.security.oauth2.server.resource.authentication.ExpressionJwtGrantedAuthoritiesConverter", SPRING_SECURITY, "6.4"));
    /** Decodes a bearer JWT: spring-security-oauth2-jose, in 5.7.11, 6.5.11 and 7.2.0 (the fixtures' jars, same package). */
    public static final TypeSym JWT_DECODER = stable("oauth2.jwt.JwtDecoder");
    /**
     * JwtGrantedAuthoritiesConverter's setters: setAuthoritiesClaimName and setAuthorityPrefix in every release;
     * setAuthoritiesClaimDelimiter first in 6.1.0 (6.0.8 lacks it).
     */
    public static final MethodSym GRANTED_AUTHORITIES_SETTERS = method("JwtGrantedAuthoritiesConverter.setters", JWT_GRANTED_AUTHORITIES_CONVERTER,
            always("setAuthoritiesClaimName", SPRING_SECURITY), always("setAuthorityPrefix", SPRING_SECURITY),
            since("setAuthoritiesClaimDelimiter", SPRING_SECURITY, "6.1"));
    /**
     * JwtAuthenticationConverter's setters: setJwtGrantedAuthoritiesConverter and setPrincipalClaimName in every release;
     * setJwtPrincipalConverter first in 7.1.0 (7.0.0 lacks it).
     */
    public static final MethodSym JWT_CONVERTER_SETTERS = method("JwtAuthenticationConverter.setters", JWT_AUTHENTICATION_CONVERTER,
            always("setJwtGrantedAuthoritiesConverter", SPRING_SECURITY), always("setPrincipalClaimName", SPRING_SECURITY),
            since("setJwtPrincipalConverter", SPRING_SECURITY, "7.1"));
    /**
     * A role hierarchy, in spring-security-core: in every release (final, with no public constructor, from 7.0.0). Its
     * text is lines of {@code A > B > C}: buildRolesReachableInOneStepMap splits on "\n", trims each line and splits it on
     * {@code \s+>\s+} (5.7.11, 6.3.0, 7.2.0).
     */
    public static final TypeSym ROLE_HIERARCHY_IMPL = stable("access.hierarchicalroles.RoleHierarchyImpl");
    /** Its builder, and the builder's role(..) result: first in 6.3.0 (6.2.8 lacks them). */
    public static final TypeSym ROLE_HIERARCHY_BUILDER = type("RoleHierarchyImpl$Builder",
            since("org.springframework.security.access.hierarchicalroles.RoleHierarchyImpl$Builder", SPRING_SECURITY, "6.3"));
    public static final TypeSym ROLE_HIERARCHY_IMPLIED_ROLES = type("RoleHierarchyImpl$Builder$ImpliedRoles",
            since("org.springframework.security.access.hierarchicalroles.RoleHierarchyImpl$Builder$ImpliedRoles", SPRING_SECURITY, "6.3"));
    /** setHierarchy(String), with the public constructor: last in 6.5.11 (7.0.0 lacks both). */
    public static final MethodSym SET_HIERARCHY = method("RoleHierarchyImpl.setHierarchy", ROLE_HIERARCHY_IMPL,
            before("setHierarchy", SPRING_SECURITY, "7.0"));
    /** The static factories fromHierarchy(String), withDefaultRolePrefix() and withRolePrefix(String): first in 6.3.0. */
    public static final MethodSym FROM_HIERARCHY = method("RoleHierarchyImpl.fromHierarchy", ROLE_HIERARCHY_IMPL,
            since("fromHierarchy", SPRING_SECURITY, "6.3"));
    /** withDefaultRolePrefix() builds with "ROLE_" (6.3.0 and 7.2.0: ldc "ROLE_"). */
    public static final MethodSym WITH_DEFAULT_ROLE_PREFIX = method("RoleHierarchyImpl.withDefaultRolePrefix", ROLE_HIERARCHY_IMPL,
            since("withDefaultRolePrefix", SPRING_SECURITY, "6.3"));
    public static final MethodSym WITH_ROLE_PREFIX = method("RoleHierarchyImpl.withRolePrefix", ROLE_HIERARCHY_IMPL,
            since("withRolePrefix", SPRING_SECURITY, "6.3"));
    /**
     * Builder.role(String) and build(), ImpliedRoles.implies(String...): first in 6.3.0. addHierarchy prefixes the role and
     * each implied role with the builder's prefix (6.3.0, 7.2.0).
     */
    public static final MethodSym HIERARCHY_ROLE = method("RoleHierarchyImpl$Builder.role", ROLE_HIERARCHY_BUILDER,
            since("role", SPRING_SECURITY, "6.3"));
    public static final MethodSym HIERARCHY_BUILD = method("RoleHierarchyImpl$Builder.build", ROLE_HIERARCHY_BUILDER,
            since("build", SPRING_SECURITY, "6.3"));
    public static final MethodSym HIERARCHY_IMPLIES = method("RoleHierarchyImpl$Builder$ImpliedRoles.implies", ROLE_HIERARCHY_IMPLIED_ROLES,
            since("implies", SPRING_SECURITY, "6.3"));
    /**
     * What WebSecurityConfiguration collects as configurers (getBeansOfType, AutowiredWebSecurityConfigurersIgnoreParents):
     * WebSecurityConfigurerAdapter implements it. In 5.7.11, 6.0.0, 6.5.11 and 7.2.0 (same package).
     */
    public static final TypeSym WEB_SECURITY_CONFIGURER = stable("config.annotation.web.WebSecurityConfigurer");
    /** Builds springSecurityFilterChain from the configurers or the chain beans: in 5.7.11 to 7.2.0 (same package). */
    public static final TypeSym WEB_SECURITY_CONFIGURATION = stable("config.annotation.web.configuration.WebSecurityConfiguration");

    // Custom filters
    /** addFilterBefore(Filter, Class), addFilterAfter, addFilterAt and addFilter(Filter): range-checked, in every release. */
    public static final MethodSym ADD_FILTER_BEFORE = method("HttpSecurity.addFilterBefore", HTTP_SECURITY, always("addFilterBefore", SPRING_SECURITY));
    public static final MethodSym ADD_FILTER_AFTER = method("HttpSecurity.addFilterAfter", HTTP_SECURITY, always("addFilterAfter", SPRING_SECURITY));
    public static final MethodSym ADD_FILTER_AT = method("HttpSecurity.addFilterAt", HTTP_SECURITY, always("addFilterAt", SPRING_SECURITY));
    public static final MethodSym ADD_FILTER = method("HttpSecurity.addFilter", HTTP_SECURITY, always("addFilter", SPRING_SECURITY));

    // Custom DSLs, on AbstractConfiguredSecurityBuilder
    /** apply(C), which returns the configurer: range-checked, in every release (deprecated in 6.2). */
    public static final MethodSym APPLY = method("HttpSecurity.apply", HTTP_SECURITY, always("apply", SPRING_SECURITY));
    /** with(C, Customizer), which returns the builder: range-checked, first in 6.2.0 (6.1.9 lacks it). */
    public static final MethodSym WITH_CUSTOMIZER = method("HttpSecurity.with(C, Customizer)", HTTP_SECURITY, since(
            "with(org.springframework.security.config.annotation.SecurityConfigurerAdapter, org.springframework.security.config.Customizer)",
            SPRING_SECURITY, "6.2"));
    /** with(C): range-checked, first in 7.0.0 (6.5.11 lacks it). */
    public static final MethodSym WITH = method("HttpSecurity.with(C)", HTTP_SECURITY,
            since("with(org.springframework.security.config.annotation.SecurityConfigurerAdapter)", SPRING_SECURITY, "7.0"));

    // Which requests a chain handles
    /** HttpSecurity's matcher registry for securityMatchers (requestMatchers() before 6.0): range-checked, in every release. */
    public static final TypeSym REQUEST_MATCHER_CONFIGURER = stable("config.annotation.web.builders.HttpSecurity$RequestMatcherConfigurer");
    /**
     * The callback a configurer's {@code withObjectPostProcessor(..)} takes:
     * {@code config.annotation.ObjectPostProcessor} until 7.0, and {@code config.ObjectPostProcessor} (its supertype
     * then) from 6.4. Range-checked by javap: the first in 5.7.11 to 6.5.11, not 7.0.0; the second first in 6.4.0
     * (6.3.10 lacks it), in 7.2.0.
     */
    public static final TypeSym OBJECT_POST_PROCESSOR = type("ObjectPostProcessor",
            before("org.springframework.security.config.annotation.ObjectPostProcessor", SPRING_SECURITY, "7.0"),
            since("org.springframework.security.config.ObjectPostProcessor", SPRING_SECURITY, "6.4"));
    /** securityMatchers() and securityMatchers(Customizer): range-checked, first in 5.8.0 (5.7.11 lacks them). */
    public static final MethodSym SECURITY_MATCHERS = method("HttpSecurity.securityMatchers", HTTP_SECURITY,
            since("securityMatchers", SPRING_SECURITY, "5.8"));
    /** What securityMatchers was first: HttpSecurity.requestMatchers() and (Customizer), range-checked, last in 5.8.16 (6.0.0 lacks them). */
    public static final MethodSym HTTP_REQUEST_MATCHERS = method("HttpSecurity.requestMatchers", HTTP_SECURITY,
            before("requestMatchers", SPRING_SECURITY, "6.0"));
    /** What securityMatcher(RequestMatcher) was first: HttpSecurity.requestMatcher(..), range-checked, last in 5.8.16. */
    public static final MethodSym HTTP_REQUEST_MATCHER = method("HttpSecurity.requestMatcher", HTTP_SECURITY,
            before("requestMatcher", SPRING_SECURITY, "6.0"));
    /** dispatcherTypeMatchers(DispatcherType...) and (HttpMethod, DispatcherType...): range-checked, in every release. */
    public static final MethodSym DISPATCHER_TYPE_MATCHERS = method("Registry.dispatcherTypeMatchers", REQUEST_MATCHER_REGISTRY,
            always("dispatcherTypeMatchers", SPRING_SECURITY));

    // WebSecurity: requests no filter chain sees
    public static final TypeSym WEB_SECURITY = stable("config.annotation.web.builders.WebSecurity");
    /** A bean that customizes WebSecurity: range-checked, in every release (5.4 is its {@code @since}). */
    public static final TypeSym WEB_SECURITY_CUSTOMIZER = stable("config.annotation.web.configuration.WebSecurityCustomizer");
    /**
     * What Security 6.5 on validates the chains with when WebSecurity builds the FilterChainProxy: it throws
     * UnreachableFilterChainException for an any-request chain that isn't last, and for a chain whose request matcher
     * equals the one before it. In 6.5.0, 6.5.11, 7.0.0 and 7.2.0; not in 5.7.11, 5.8.16 or 6.0.0 to 6.4.13 (javap).
     * See SecurityConflicts' chainValidation.
     */
    public static final TypeSym WEB_SECURITY_FILTER_CHAIN_VALIDATOR = type("WebSecurityFilterChainValidator",
            since("org.springframework.security.config.annotation.web.builders.WebSecurityFilterChainValidator", SPRING_SECURITY, "6.5"));
    /** What the validator throws (spring-security-web): from 6.5, as the validator (javap, 6.4.13 lacks it, 6.5.0 has it). */
    public static final TypeSym UNREACHABLE_FILTER_CHAIN_EXCEPTION = type("UnreachableFilterChainException",
            since("org.springframework.security.web.UnreachableFilterChainException", SPRING_SECURITY, "6.5"));
    /** ignoring(): an IgnoredRequestConfigurer (a matcher registry), range-checked, in every release. */
    public static final MethodSym IGNORING = method("WebSecurity.ignoring", WEB_SECURITY, always("ignoring", SPRING_SECURITY));
    public static final TypeSym IGNORED_REQUEST_CONFIGURER = stable("config.annotation.web.builders.WebSecurity$IgnoredRequestConfigurer");
    /** IgnoredRequestConfigurer.and(), back to WebSecurity: range-checked, in every release, 7.2.0 too, unlike the other and()s. */
    public static final MethodSym IGNORING_AND = method("IgnoredRequestConfigurer.and", IGNORED_REQUEST_CONFIGURER, always("and", SPRING_SECURITY));

    // Matcher types: what a RequestMatcher passed to requestMatchers or securityMatcher was built as.
    public static final TypeSym REQUEST_MATCHER = stable("web.util.matcher.RequestMatcher");
    /** Constructors in every release; static regexMatcher(..) factories from 5.8.0 (range-checked). */
    public static final TypeSym REGEX_REQUEST_MATCHER = stable("web.util.matcher.RegexRequestMatcher");
    public static final TypeSym DISPATCHER_TYPE_REQUEST_MATCHER = stable("web.util.matcher.DispatcherTypeRequestMatcher");
    /** Its pattern(..) returns an MvcRequestMatcher: range-checked, first in 5.8.0, last in 6.5.11 (7.0.0 lacks it). */
    public static final TypeSym MVC_REQUEST_MATCHER_BUILDER = type("MvcRequestMatcher.Builder",
            between("org.springframework.security.web.servlet.util.matcher.MvcRequestMatcher$Builder", SPRING_SECURITY, "5.8", "7.0"));
    /** Its matcher(..) returns a PathPatternRequestMatcher: range-checked, first in 6.5 (6.4.13 lacks it). */
    public static final TypeSym PATH_PATTERN_REQUEST_MATCHER_BUILDER = type("PathPatternRequestMatcher.Builder",
            since("org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher$Builder", SPRING_SECURITY, "6.5"));

    // Authorization managers, for access(AuthorizationManager)
    /** The interface access(..) takes (authorizeHttpRequests): range-checked, in every release. */
    public static final TypeSym AUTHORIZATION_MANAGER = stable("authorization.AuthorizationManager");
    /** allOf and anyOf: range-checked, first in 5.8.0 (5.7.11 lacks the class); not(..) from 6.3.0 (6.2.8 lacks it). */
    public static final TypeSym AUTHORIZATION_MANAGERS = type("AuthorizationManagers",
            since("org.springframework.security.authorization.AuthorizationManagers", SPRING_SECURITY, "5.8"));
    /** hasRole, hasAuthority, hasAnyRole, hasAnyAuthority: static factories, range-checked, in every release. */
    public static final TypeSym AUTHORITY_AUTHORIZATION_MANAGER = stable("authorization.AuthorityAuthorizationManager");
    /** authenticated() in every release; fullyAuthenticated, rememberMe and anonymous from 5.8.0 (range-checked). */
    public static final TypeSym AUTHENTICATED_AUTHORIZATION_MANAGER = stable("authorization.AuthenticatedAuthorizationManager");
    /** hasIpAddress(String): range-checked, first in 6.3.0 (6.2.8 lacks the class). */
    public static final TypeSym IP_ADDRESS_AUTHORIZATION_MANAGER = type("IpAddressAuthorizationManager",
            since("org.springframework.security.web.access.IpAddressAuthorizationManager", SPRING_SECURITY, "6.3"));
    /** A SpEL expression as an AuthorizationManager: range-checked, first in 5.8.0 (5.7.11 lacks it). */
    public static final TypeSym WEB_EXPRESSION_AUTHORIZATION_MANAGER = type("WebExpressionAuthorizationManager",
            since("org.springframework.security.web.access.expression.WebExpressionAuthorizationManager", SPRING_SECURITY, "5.8"));
    /** The AuthorizationManager factories an access(..) argument is read through; anything else is an opaque leaf. */
    public static final List<TypeSym> AUTHORIZATION_MANAGER_FACTORIES = List.of(AUTHORIZATION_MANAGERS, AUTHORITY_AUTHORIZATION_MANAGER,
            AUTHENTICATED_AUTHORIZATION_MANAGER, IP_ADDRESS_AUTHORIZATION_MANAGER, WEB_EXPRESSION_AUTHORIZATION_MANAGER);

    // Rules beyond ACCESS_RULES' simple ones
    /**
     * hasVariable(String) on authorizeHttpRequests' AuthorizedUrl, returning an AuthorizedUrlVariable whose
     * equalTo(Function) returns the registry: range-checked, first in 6.3.0 (6.2.8 lacks them).
     */
    public static final MethodSym HAS_VARIABLE = method("ManagerAuthorizedUrl.hasVariable", MANAGER_AUTHORIZED_URL,
            since("hasVariable", SPRING_SECURITY, "6.3"));
    public static final TypeSym AUTHORIZED_URL_VARIABLE = type("AuthorizedUrlVariable",
            since("org.springframework.security.config.annotation.web.configurers.AuthorizeHttpRequestsConfigurer$AuthorizedUrl$AuthorizedUrlVariable",
                    SPRING_SECURITY, "6.3"));
    public static final MethodSym VARIABLE_EQUAL_TO = method("AuthorizedUrlVariable.equalTo", AUTHORIZED_URL_VARIABLE,
            since("equalTo", SPRING_SECURITY, "6.3"));
    /** Any overload: requestMatchers(RequestMatcher...) is in 5.7; the String forms arrived in 5.8 (see REQUEST_MATCHERS_BY_PATTERN). */
    public static final MethodSym REQUEST_MATCHERS = method("Registry.requestMatchers", REQUEST_MATCHER_REGISTRY,
            always("requestMatchers", SPRING_SECURITY));
    public static final MethodSym ANY_REQUEST = method("Registry.anyRequest", REQUEST_MATCHER_REGISTRY, always("anyRequest", SPRING_SECURITY));
    /**
     * The access rules. hasAllRoles and hasAllAuthorities are range-checked, first in 7.0.0 (6.5.11 lacks them).
     * hasIpAddress(String) is on the expression AuthorizedUrl only, range-checked until 6.5.11, gone with it in 7.0;
     * authorizeHttpRequests writes {@code access(IpAddressAuthorizationManager.hasIpAddress(..))}.
     */
    public static final MethodSym ACCESS_RULES = method("AuthorizedUrl.rules", AUTHORIZED_URL,
            always("permitAll", SPRING_SECURITY), always("denyAll", SPRING_SECURITY), always("authenticated", SPRING_SECURITY),
            always("fullyAuthenticated", SPRING_SECURITY), always("anonymous", SPRING_SECURITY), always("rememberMe", SPRING_SECURITY),
            always("hasRole", SPRING_SECURITY), always("hasAnyRole", SPRING_SECURITY), always("hasAuthority", SPRING_SECURITY),
            always("hasAnyAuthority", SPRING_SECURITY), always("access", SPRING_SECURITY),
            since("hasAllRoles", SPRING_SECURITY, "7.0"), since("hasAllAuthorities", SPRING_SECURITY, "7.0"),
            before("hasIpAddress", SPRING_SECURITY, "7.0"));

    private SpringSecurity() {
    }

    public static List<Symbol> symbols() {
        return List.of(ENABLE_WEB_SECURITY, WEB_SECURITY_CONFIGURER_ADAPTER, SECURITY_FILTER_CHAIN, DEFAULT_SECURITY_FILTER_CHAIN, HTTP_SECURITY,
                REQUEST_MATCHER_REGISTRY, CUSTOMIZER, ENABLE_METHOD_SECURITY, ENABLE_GLOBAL_METHOD_SECURITY,
                ENABLE_REACTIVE_METHOD_SECURITY, PRE_AUTHORIZE, POST_AUTHORIZE, SECURED, ANT_PATH_REQUEST_MATCHER, MVC_REQUEST_MATCHER,
                PATH_PATTERN_REQUEST_MATCHER, ACCESS_DECISION_MANAGER, AUTHORIZE_REQUESTS, AUTHORIZE_HTTP_REQUESTS, SECURITY_MATCHER,
                HTTP_ANT_MATCHER, HTTP_MVC_MATCHER, HTTP_REGEX_MATCHER, NO_ARGUMENT_CONFIGURERS, ANT_MATCHERS, MVC_MATCHERS, REGEX_MATCHERS, REQUEST_MATCHERS_BY_PATTERN,
                MVC_MATCHERS_RESULTS, SERVLET_PATH, EXPRESSION_AUTHORIZED_URL, MANAGER_AUTHORIZED_URL, AUTHORIZED_URL, EXPRESSION_NOT, MANAGER_NOT, AND_OWNERS, HTTP_CONFIGURER, AND,
                DISABLE, SECURITY_BUILDER, BUILD, HTTP_CONFIGURERS, REQUEST_MATCHERS, ANY_REQUEST, ACCESS_RULES,
                PreAuthorize.VALUE.spellings(), PostAuthorize.VALUE.spellings(), PreFilter.VALUE.spellings(), PreFilter.FILTER_TARGET.spellings(),
                PostFilter.VALUE.spellings(), Secured.VALUE.spellings(), EnableMethodSecurity.PRE_POST_ENABLED.spellings(),
                EnableMethodSecurity.SECURED_ENABLED.spellings(), EnableMethodSecurity.JSR250_ENABLED.spellings(),
                EnableGlobalMethodSecurity.PRE_POST_ENABLED.spellings(), EnableGlobalMethodSecurity.SECURED_ENABLED.spellings(),
                EnableGlobalMethodSecurity.JSR250_ENABLED.spellings(), FORM_LOGIN, HTTP_BASIC, OAUTH2_RESOURCE_SERVER, OAUTH2_LOGIN,
                SAML2_LOGIN, X509, REMEMBER_ME, ONE_TIME_TOKEN_LOGIN, WEB_AUTHN, RESOURCE_SERVER_CONFIGURER, JWT_CONFIGURER,
                OPAQUE_TOKEN_CONFIGURER, RESOURCE_SERVER_JWT, RESOURCE_SERVER_OPAQUE_TOKEN, AUTHENTICATION_SETTING_OWNERS, AUTHENTICATION_SETTINGS,
                ADD_FILTER_BEFORE, ADD_FILTER_AFTER, ADD_FILTER_AT, ADD_FILTER, APPLY, WITH_CUSTOMIZER, WITH, REQUEST_MATCHER_CONFIGURER,
                SECURITY_MATCHERS, HTTP_REQUEST_MATCHERS, HTTP_REQUEST_MATCHER, DISPATCHER_TYPE_MATCHERS, WEB_SECURITY, WEB_SECURITY_CUSTOMIZER,
                IGNORING, IGNORED_REQUEST_CONFIGURER, IGNORING_AND, REQUEST_MATCHER, REGEX_REQUEST_MATCHER, DISPATCHER_TYPE_REQUEST_MATCHER,
                MVC_REQUEST_MATCHER_BUILDER, PATH_PATTERN_REQUEST_MATCHER_BUILDER, AUTHORIZATION_MANAGER, AUTHORIZATION_MANAGERS,
                AUTHORITY_AUTHORIZATION_MANAGER, AUTHENTICATED_AUTHORIZATION_MANAGER, IP_ADDRESS_AUTHORIZATION_MANAGER,
                WEB_EXPRESSION_AUTHORIZATION_MANAGER, HAS_VARIABLE, AUTHORIZED_URL_VARIABLE, VARIABLE_EQUAL_TO, PRE_FILTER, POST_FILTER,
                GRANTED_AUTHORITY_DEFAULTS, ANNOTATION_TEMPLATE_EXPRESSION_DEFAULTS, PRE_POST_TEMPLATE_DEFAULTS, AUTHORIZATION_FILTER,
                PRE_POST_METHOD_SECURITY_CONFIGURATION, OBJECT_POST_PROCESSOR, REQUEST_MATCHER_DELEGATING_AUTHORIZATION_MANAGER,
                FILTER_SECURITY_INTERCEPTOR);
    }

    /** The authority sources' symbols: the JWT converters, role hierarchies, and what Security refuses to start with. */
    public static List<Symbol> authoritySymbols() {
        return List.of(JWT_GRANTED_AUTHORITIES_CONVERTER, JWT_AUTHENTICATION_CONVERTER, EXPRESSION_JWT_GRANTED_AUTHORITIES_CONVERTER, JWT_DECODER,
                GRANTED_AUTHORITIES_SETTERS, JWT_CONVERTER_SETTERS, ROLE_HIERARCHY_IMPL, ROLE_HIERARCHY_BUILDER, ROLE_HIERARCHY_IMPLIED_ROLES,
                SET_HIERARCHY, FROM_HIERARCHY, WITH_DEFAULT_ROLE_PREFIX, WITH_ROLE_PREFIX, HIERARCHY_ROLE, HIERARCHY_BUILD, HIERARCHY_IMPLIES,
                WEB_SECURITY_CONFIGURER, WEB_SECURITY_CONFIGURATION, WEB_SECURITY_FILTER_CHAIN_VALIDATOR, UNREACHABLE_FILTER_CHAIN_EXCEPTION);
    }

    /** The typed attributes of Security's annotations. */
    public static List<AttrSym<?>> attributes() {
        return List.of(PreAuthorize.VALUE, PostAuthorize.VALUE, PreFilter.VALUE, PreFilter.FILTER_TARGET, PostFilter.VALUE, Secured.VALUE,
                EnableMethodSecurity.PRE_POST_ENABLED, EnableMethodSecurity.SECURED_ENABLED, EnableMethodSecurity.JSR250_ENABLED,
                EnableGlobalMethodSecurity.PRE_POST_ENABLED, EnableGlobalMethodSecurity.SECURED_ENABLED, EnableGlobalMethodSecurity.JSR250_ENABLED);
    }

    private static TypeSym stable(String suffix) {
        return type(suffix, always("org.springframework.security." + suffix, SPRING_SECURITY));
    }
}
