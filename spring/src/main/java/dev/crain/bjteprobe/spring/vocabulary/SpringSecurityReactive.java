package dev.crain.bjteprobe.spring.vocabulary;

import static dev.crain.bjteprobe.spring.platform.SpringComponents.SPRING_SECURITY;
import static dev.crain.bjteprobe.spring.vocabulary.Spell.always;
import static dev.crain.bjteprobe.spring.vocabulary.Spell.before;
import static dev.crain.bjteprobe.spring.vocabulary.Spell.bool;
import static dev.crain.bjteprobe.spring.vocabulary.Spell.method;
import static dev.crain.bjteprobe.spring.vocabulary.Spell.since;
import static dev.crain.bjteprobe.spring.vocabulary.Spell.type;

import dev.crain.bjteprobe.core.Candidate;
import dev.crain.bjteprobe.core.Symbol;
import dev.crain.bjteprobe.core.Symbol.MethodSym;
import dev.crain.bjteprobe.core.Symbol.TypeSym;
import dev.crain.bjteprobe.core.Tri;
import dev.crain.bjteprobe.query.schema.AttrSym;
import java.util.ArrayList;
import java.util.List;

/**
 * Spring Security for WebFlux: {@code ServerHttpSecurity} and its DSL, {@code SecurityWebFilterChain},
 * {@code @EnableWebFluxSecurity}, the exchange matchers, the reactive authorization managers, and
 * {@code @EnableReactiveMethodSecurity}'s typed attribute (its type symbol is
 * {@link SpringSecurity#ENABLE_REACTIVE_METHOD_SECURITY}).
 *
 * <p>Every member was checked with {@code javap} against spring-security-config, -web and -core 5.7.11, 5.8.0, 5.8.16,
 * the first and last patch of 6.0 to 6.4 (6.0.0, 6.0.8, 6.1.0, 6.1.9, 6.2.0, 6.2.8, 6.3.0, 6.3.10, 6.4.0, 6.4.13),
 * 6.5.11, 7.0.0, 7.1.0 and 7.2.0. A "since" or "before" is the first or last release that has the name,
 * from those jars, not from {@code @since} tags. The DSL's shape:
 * <ul>
 *   <li>Until 7.0 each spec has two forms on ServerHttpSecurity: {@code csrf()}, returning the spec, whose {@code and()}
 *       returns ServerHttpSecurity, and {@code csrf(Customizer)}, returning ServerHttpSecurity. 7.0.0 dropped the
 *       no-argument forms and every {@code and()} but {@code HeaderSpec$FeaturePolicySpec}'s; {@code disable()} stays
 *       where a spec has it.</li>
 *   <li>The access rules ({@code AuthorizeExchangeSpec$Access}) are the same nine methods in every release: there is no
 *       {@code not()}, no {@code hasAllRoles}, no {@code hasVariable}.</li>
 * </ul>
 */
public final class SpringSecurityReactive {
    private static final String SHS = "org.springframework.security.config.web.server.ServerHttpSecurity$";

    // Types.
    public static final TypeSym SERVER_HTTP_SECURITY = stable("config.web.server.ServerHttpSecurity");
    public static final TypeSym SECURITY_WEB_FILTER_CHAIN = stable("web.server.SecurityWebFilterChain");
    /**
     * The SecurityWebFilterChain ServerHttpSecurity#build() makes: {@code new MatcherSecurityWebFilterChain(..)}, returned,
     * in 5.7.11, 5.8.16, 6.0.0, 6.3.10, 6.4.13, 6.5.11, 7.0.0 and 7.2.0 (javap). It implements only
     * SecurityWebFilterChain, so it isn't Ordered. The bean model's builtObject relation reads it.
     */
    public static final TypeSym MATCHER_SECURITY_WEB_FILTER_CHAIN = stable("web.server.MatcherSecurityWebFilterChain");
    /** No attributes in any release; it imports ServerHttpSecurityConfiguration and WebFluxSecurityConfiguration. */
    public static final TypeSym ENABLE_WEB_FLUX_SECURITY = stable("config.annotation.web.reactive.EnableWebFluxSecurity");
    /** Where {@code addFilterAt/Before/After} put a filter; ONE_TIME_TOKEN and ONE_TIME_TOKEN_SUBMIT_PAGE_GENERATING first in 6.4.0. */
    public static final TypeSym SECURITY_WEB_FILTERS_ORDER = stable("config.web.server.SecurityWebFiltersOrder");
    public static final TypeSym SERVER_WEB_EXCHANGE_MATCHER = stable("web.server.util.matcher.ServerWebExchangeMatcher");
    /**
     * Static {@code pathMatchers(..)} ({@code String...}, each with an optional {@code HttpMethod} first; the
     * {@code PathPattern...} forms come and go between patch releases), {@code matchers(..)} and {@code anyExchange()}.
     */
    public static final TypeSym SERVER_WEB_EXCHANGE_MATCHERS = stable("web.server.util.matcher.ServerWebExchangeMatchers");
    /** Constructors {@code (String)}, {@code (String, HttpMethod)}, {@code (PathPattern)} and {@code (PathPattern, HttpMethod)}. */
    public static final TypeSym PATH_PATTERN_EXCHANGE_MATCHER = stable("web.server.util.matcher.PathPatternParserServerWebExchangeMatcher");
    /** {@code pathMatchers}, {@code matchers} and {@code anyExchange}, declared here and returning the registry's {@code T}. */
    public static final TypeSym EXCHANGE_MATCHER_REGISTRY = stable("config.web.server.AbstractServerWebExchangeMatcherRegistry");
    public static final TypeSym AUTHORIZE_EXCHANGE_SPEC = type("ServerHttpSecurity.AuthorizeExchangeSpec",
            always(SHS + "AuthorizeExchangeSpec", SPRING_SECURITY));
    /** Where an access rule is set after a matcher. */
    public static final TypeSym EXCHANGE_ACCESS = type("ServerHttpSecurity.AuthorizeExchangeSpec.Access",
            always(SHS + "AuthorizeExchangeSpec$Access", SPRING_SECURITY));

    /**
     * Every spec a DSL value can be in besides the authorization ones: the top-level specs and the specs nested in them
     * (HeaderSpec's, OAuth2ResourceServerSpec's jwt and opaqueToken). OidcLogoutSpec and its BackChannelLogoutConfigurer
     * first in 6.2.0 (6.1.9 lacks them), SessionManagementSpec and its ConcurrentSessionsSpec first in 6.3.0 (6.2.8 lacks
     * them), OneTimeTokenLoginSpec first in 6.4.0 (6.3.10 lacks it); the others are in every release.
     */
    public static final TypeSym SPECS = type("ServerHttpSecurity.Specs", specs());
    /** The resource server's spec, whose {@code jwt} and {@code opaqueToken} open the token specs. */
    public static final TypeSym RESOURCE_SERVER_SPEC = type("ServerHttpSecurity.OAuth2ResourceServerSpec",
            always(SHS + "OAuth2ResourceServerSpec", SPRING_SECURITY));
    /** The authentication specs whose settings a trace records: the types {@link #AUTHENTICATION_SETTINGS} are on. */
    public static final TypeSym AUTHENTICATION_SETTING_OWNERS = type("ServerHttpSecurity.AuthenticationSettingOwners",
            always(SHS + "FormLoginSpec", SPRING_SECURITY), always(SHS + "HttpBasicSpec", SPRING_SECURITY),
            always(SHS + "X509Spec", SPRING_SECURITY), always(SHS + "OAuth2LoginSpec", SPRING_SECURITY),
            always(SHS + "OAuth2ResourceServerSpec", SPRING_SECURITY), always(SHS + "OAuth2ResourceServerSpec$JwtSpec", SPRING_SECURITY),
            always(SHS + "OAuth2ResourceServerSpec$OpaqueTokenSpec", SPRING_SECURITY), since(SHS + "OneTimeTokenLoginSpec", SPRING_SECURITY, "6.4"));

    // ServerHttpSecurity's methods.
    /** {@code ServerHttpSecurity.http()}, the static factory; Boot and Security inject a prototype bean instead. In every release. */
    public static final MethodSym HTTP = method("ServerHttpSecurity.http", SERVER_HTTP_SECURITY, always("http", SPRING_SECURITY));
    /** {@code authorizeExchange()} until 7.0 (6.5.11 has it, 7.0.0 doesn't), {@code authorizeExchange(Customizer)} in every release. */
    public static final MethodSym AUTHORIZE_EXCHANGE = method("ServerHttpSecurity.authorizeExchange", SERVER_HTTP_SECURITY,
            always("authorizeExchange", SPRING_SECURITY));
    /** {@code securityMatcher(ServerWebExchangeMatcher)}, the only form, in every release. */
    public static final MethodSym SECURITY_MATCHER = method("ServerHttpSecurity.securityMatcher", SERVER_HTTP_SECURITY,
            always("securityMatcher", SPRING_SECURITY));
    /** {@code (WebFilter, SecurityWebFiltersOrder)}, in every release. */
    public static final MethodSym ADD_FILTER_AT = method("ServerHttpSecurity.addFilterAt", SERVER_HTTP_SECURITY,
            always("addFilterAt", SPRING_SECURITY));
    public static final MethodSym ADD_FILTER_BEFORE = method("ServerHttpSecurity.addFilterBefore", SERVER_HTTP_SECURITY,
            always("addFilterBefore", SPRING_SECURITY));
    public static final MethodSym ADD_FILTER_AFTER = method("ServerHttpSecurity.addFilterAfter", SERVER_HTTP_SECURITY,
            always("addFilterAfter", SPRING_SECURITY));
    /**
     * The specs that aren't an authentication mechanism (the {@link #AUTHENTICATION_SPECS} are), each opening its spec,
     * with a no-argument form until 7.0 and a Customizer form. oidcLogout first in 6.2.0 and sessionManagement first in
     * 6.3.0, Customizer form only; the others in every release.
     */
    public static final MethodSym SPEC_METHODS = method("ServerHttpSecurity.specs", SERVER_HTTP_SECURITY,
            always("redirectToHttps", SPRING_SECURITY), always("csrf", SPRING_SECURITY), always("cors", SPRING_SECURITY),
            always("anonymous", SPRING_SECURITY), always("passwordManagement", SPRING_SECURITY), always("oauth2Client", SPRING_SECURITY),
            always("headers", SPRING_SECURITY), always("exceptionHandling", SPRING_SECURITY), always("logout", SPRING_SECURITY),
            always("requestCache", SPRING_SECURITY), since("oidcLogout", SPRING_SECURITY, "6.2"),
            since("sessionManagement", SPRING_SECURITY, "6.3"));
    /** build(), which ends the configuration and returns the SecurityWebFilterChain; in every release. */
    public static final MethodSym BUILD = method("ServerHttpSecurity.build", SERVER_HTTP_SECURITY, always("build", SPRING_SECURITY));

    // Authentication mechanisms: one symbol per spec method on ServerHttpSecurity, each with a no-argument form until 7.0
    // and a Customizer form. There is no reactive saml2Login, rememberMe or webAuthn in any release.
    /** formLogin, httpBasic, oauth2ResourceServer, oauth2Login and x509: in every release. */
    public static final MethodSym FORM_LOGIN = method("ServerHttpSecurity.formLogin", SERVER_HTTP_SECURITY, always("formLogin", SPRING_SECURITY));
    public static final MethodSym HTTP_BASIC = method("ServerHttpSecurity.httpBasic", SERVER_HTTP_SECURITY, always("httpBasic", SPRING_SECURITY));
    public static final MethodSym OAUTH2_RESOURCE_SERVER = method("ServerHttpSecurity.oauth2ResourceServer", SERVER_HTTP_SECURITY,
            always("oauth2ResourceServer", SPRING_SECURITY));
    public static final MethodSym OAUTH2_LOGIN = method("ServerHttpSecurity.oauth2Login", SERVER_HTTP_SECURITY, always("oauth2Login", SPRING_SECURITY));
    public static final MethodSym X509 = method("ServerHttpSecurity.x509", SERVER_HTTP_SECURITY, always("x509", SPRING_SECURITY));
    /** Customizer form only: first in 6.4.0 (6.3.10 lacks it). */
    public static final MethodSym ONE_TIME_TOKEN_LOGIN = method("ServerHttpSecurity.oneTimeTokenLogin", SERVER_HTTP_SECURITY,
            since("oneTimeTokenLogin", SPRING_SECURITY, "6.4"));
    /** Every authentication spec method above. */
    public static final List<MethodSym> AUTHENTICATION_SPECS = List.of(FORM_LOGIN, HTTP_BASIC, OAUTH2_RESOURCE_SERVER, OAUTH2_LOGIN, X509,
            ONE_TIME_TOKEN_LOGIN);

    // The specs' methods.
    /**
     * {@code and()} on a spec returns what opened it: ServerHttpSecurity, or for a nested spec its parent. Until 7.0
     * (5.7.11 to 6.5.11) every top-level spec with a no-argument form has it (OidcLogoutSpec too, from 6.2.0), and so do
     * the resource server's JwtSpec and OpaqueTokenSpec and HeaderSpec's ContentSecurityPolicySpec, CrossOrigin*Spec,
     * FeaturePolicySpec, HstsSpec, PermissionsPolicySpec and ReferrerPolicySpec; 7.0.0 to 7.2.0 keep it only on
     * {@code HeaderSpec$FeaturePolicySpec}. The specs with only {@code disable()} (CacheSpec, FrameOptionsSpec, ...) never
     * had it.
     */
    public static final MethodSym SPEC_AND = method("ServerHttpSecurity.Spec.and", SPECS, always("and", SPRING_SECURITY));
    /**
     * {@code disable()} returns what opened the spec too. In every release on AnonymousSpec, CorsSpec, CsrfSpec,
     * FormLoginSpec, HeaderSpec, HttpBasicSpec, LogoutSpec, RequestCacheSpec and HeaderSpec's CacheSpec,
     * ContentTypeOptionsSpec, FrameOptionsSpec, HstsSpec and XssProtectionSpec.
     */
    public static final MethodSym SPEC_DISABLE = method("ServerHttpSecurity.Spec.disable", SPECS, always("disable", SPRING_SECURITY));
    /**
     * {@code jwt()} and {@code opaqueToken()} on the resource server's spec: a Customizer form in every release, and a
     * no-argument form returning the token spec until 7.0 (6.5.11 has it, 7.0.0 doesn't).
     */
    public static final MethodSym RESOURCE_SERVER_JWT = method("OAuth2ResourceServerSpec.jwt", RESOURCE_SERVER_SPEC, always("jwt", SPRING_SECURITY));
    public static final MethodSym RESOURCE_SERVER_OPAQUE_TOKEN = method("OAuth2ResourceServerSpec.opaqueToken", RESOURCE_SERVER_SPEC,
            always("opaqueToken", SPRING_SECURITY));
    /**
     * The settings of an authentication spec a trace records, with their arguments: which login page, manager,
     * converter, decoder or introspector it uses. loginPage (FormLoginSpec in every release, OAuth2LoginSpec from 6.4.0,
     * OneTimeTokenLoginSpec from 6.5); authenticationManager (FormLoginSpec, HttpBasicSpec, X509Spec, OAuth2LoginSpec,
     * JwtSpec, and OneTimeTokenLoginSpec); principalExtractor (X509Spec); authenticationManagerResolver and
     * bearerTokenConverter (OAuth2ResourceServerSpec); jwtAuthenticationConverter, jwtDecoder, jwkSetUri and publicKey
     * (JwtSpec); introspectionUri, introspectionClientCredentials and introspector (OpaqueTokenSpec), in every release;
     * authenticationConverter, OpaqueTokenSpec's from 5.8.0 (5.7.11 lacks it), OAuth2LoginSpec's in every release.
     * Any other call keeps the spec and records nothing.
     */
    public static final MethodSym AUTHENTICATION_SETTINGS = method("ServerHttpSecurity.Authentication.settings", AUTHENTICATION_SETTING_OWNERS,
            always("loginPage", SPRING_SECURITY), always("authenticationManager", SPRING_SECURITY), always("principalExtractor", SPRING_SECURITY),
            always("authenticationManagerResolver", SPRING_SECURITY), always("bearerTokenConverter", SPRING_SECURITY),
            always("jwtAuthenticationConverter", SPRING_SECURITY), always("jwtDecoder", SPRING_SECURITY), always("jwkSetUri", SPRING_SECURITY),
            always("publicKey", SPRING_SECURITY), always("introspectionUri", SPRING_SECURITY),
            always("introspectionClientCredentials", SPRING_SECURITY), always("introspector", SPRING_SECURITY),
            always("authenticationConverter", SPRING_SECURITY));

    // The exchange rules.
    /** {@code pathMatchers(String...)}, {@code (HttpMethod, String...)} and {@code (HttpMethod)} (every path), in every release. */
    public static final MethodSym PATH_MATCHERS = method("ExchangeRegistry.pathMatchers", EXCHANGE_MATCHER_REGISTRY,
            always("pathMatchers", SPRING_SECURITY));
    /** {@code matchers(ServerWebExchangeMatcher...)}, in every release. */
    public static final MethodSym MATCHERS = method("ExchangeRegistry.matchers", EXCHANGE_MATCHER_REGISTRY, always("matchers", SPRING_SECURITY));
    public static final MethodSym ANY_EXCHANGE = method("ExchangeRegistry.anyExchange", EXCHANGE_MATCHER_REGISTRY,
            always("anyExchange", SPRING_SECURITY));
    /** AuthorizeExchangeSpec.and(), back to ServerHttpSecurity: until 7.0 (6.5.11 has it, 7.0.0 doesn't). */
    public static final MethodSym AUTHORIZE_EXCHANGE_AND = method("AuthorizeExchangeSpec.and", AUTHORIZE_EXCHANGE_SPEC,
            before("and", SPRING_SECURITY, "7.0"));
    /** The access rules of {@code AuthorizeExchangeSpec$Access}: the same nine in every release. */
    public static final MethodSym ACCESS_RULES = method("AuthorizeExchangeSpec.Access.rules", EXCHANGE_ACCESS,
            always("permitAll", SPRING_SECURITY), always("denyAll", SPRING_SECURITY), always("authenticated", SPRING_SECURITY),
            always("hasRole", SPRING_SECURITY), always("hasAnyRole", SPRING_SECURITY), always("hasAuthority", SPRING_SECURITY),
            always("hasAnyAuthority", SPRING_SECURITY), always("hasIpAddress", SPRING_SECURITY), always("access", SPRING_SECURITY));

    // Matcher factories, for what a ServerWebExchangeMatcher value was built as.
    /** {@code ServerWebExchangeMatchers.pathMatchers(..)}: a PathPatternParserServerWebExchangeMatcher per pattern, or-ed. */
    public static final MethodSym EXCHANGE_MATCHERS_PATH_MATCHERS = method("ServerWebExchangeMatchers.pathMatchers", SERVER_WEB_EXCHANGE_MATCHERS,
            always("pathMatchers", SPRING_SECURITY));
    /** {@code ServerWebExchangeMatchers.matchers(..)}: the matchers given, or-ed. */
    public static final MethodSym EXCHANGE_MATCHERS_MATCHERS = method("ServerWebExchangeMatchers.matchers", SERVER_WEB_EXCHANGE_MATCHERS,
            always("matchers", SPRING_SECURITY));

    // Authorization managers, for access(ReactiveAuthorizationManager).
    /** The interface {@code access(..)} takes: in every release ({@code check} until 6.5.11, {@code authorize} abstract from 7.0.0). */
    public static final TypeSym REACTIVE_AUTHORIZATION_MANAGER = stable("authorization.ReactiveAuthorizationManager");
    /** hasAuthority, hasAnyAuthority, hasRole, hasAnyRole: static factories in every release. */
    public static final TypeSym AUTHORITY_REACTIVE_AUTHORIZATION_MANAGER = stable("authorization.AuthorityReactiveAuthorizationManager");
    /** authenticated(): in every release. */
    public static final TypeSym AUTHENTICATED_REACTIVE_AUTHORIZATION_MANAGER = stable("authorization.AuthenticatedReactiveAuthorizationManager");
    /** hasIpAddress(String): in every release. */
    public static final TypeSym IP_ADDRESS_REACTIVE_AUTHORIZATION_MANAGER = stable("web.server.authorization.IpAddressReactiveAuthorizationManager");
    /** hasAllRoles, hasAllAuthorities, hasAllPrefixedAuthorities: first in 7.0.0 (6.5.11 lacks the class). */
    public static final TypeSym ALL_AUTHORITIES_REACTIVE_AUTHORIZATION_MANAGER = type("AllAuthoritiesReactiveAuthorizationManager",
            since("org.springframework.security.authorization.AllAuthoritiesReactiveAuthorizationManager", SPRING_SECURITY, "7.0"));
    /** The reactive manager factories an {@code access(..)} argument is read through; anything else is an opaque leaf. */
    public static final List<TypeSym> AUTHORIZATION_MANAGER_FACTORIES = List.of(AUTHORITY_REACTIVE_AUTHORIZATION_MANAGER,
            AUTHENTICATED_REACTIVE_AUTHORIZATION_MANAGER, IP_ADDRESS_REACTIVE_AUTHORIZATION_MANAGER, ALL_AUTHORITIES_REACTIVE_AUTHORIZATION_MANAGER);

    /**
     * {@code @EnableReactiveMethodSecurity}'s typed attribute: {@code boolean useAuthorizationManager()}, first in 5.8.0
     * (5.7.11 lacks it). Its default is false in 5.8.0 to 5.8.16 and 6.0.0 to 6.0.1, and true from 6.0.2 (every 5.8 and
     * 6.0 patch read); what Security does with it is the {@code reactiveMethodSecurityDefault} version fact. A row's value
     * is the merged one, the default included when the application doesn't write it.
     */
    public static final class EnableReactiveMethodSecurity {
        public static final AttrSym<Tri> USE_AUTHORIZATION_MANAGER = bool(SpringSecurity.ENABLE_REACTIVE_METHOD_SECURITY, "useAuthorizationManager",
                since("useAuthorizationManager", SPRING_SECURITY, "5.8"));

        private EnableReactiveMethodSecurity() {
        }
    }

    /**
     * Where the reactive method security configuration is chosen: {@code ReactiveMethodSecuritySelector}, which imports
     * ReactiveMethodSecurityConfiguration in 5.7.11, and from 5.8.0 ReactiveAuthorizationManagerMethodSecurityConfiguration
     * when {@code useAuthorizationManager} is true, ReactiveMethodSecurityConfiguration when it is false.
     */
    public static final TypeSym REACTIVE_METHOD_SECURITY_SELECTOR = stable("config.annotation.method.configuration.ReactiveMethodSecuritySelector");
    /** The legacy interceptor configuration: in every release. */
    public static final TypeSym REACTIVE_METHOD_SECURITY_CONFIGURATION = stable(
            "config.annotation.method.configuration.ReactiveMethodSecurityConfiguration");
    /** The AuthorizationManager-based one: first in 5.8.0 (5.7.11 lacks it). */
    public static final TypeSym REACTIVE_AUTHORIZATION_MANAGER_METHOD_SECURITY_CONFIGURATION = type(
            "ReactiveAuthorizationManagerMethodSecurityConfiguration", since(
                    "org.springframework.security.config.annotation.method.configuration.ReactiveAuthorizationManagerMethodSecurityConfiguration",
                    SPRING_SECURITY, "5.8"));

    private SpringSecurityReactive() {
    }

    public static List<Symbol> symbols() {
        return List.of(SERVER_HTTP_SECURITY, SECURITY_WEB_FILTER_CHAIN, MATCHER_SECURITY_WEB_FILTER_CHAIN, ENABLE_WEB_FLUX_SECURITY, SECURITY_WEB_FILTERS_ORDER,
                SERVER_WEB_EXCHANGE_MATCHER, SERVER_WEB_EXCHANGE_MATCHERS, PATH_PATTERN_EXCHANGE_MATCHER, EXCHANGE_MATCHER_REGISTRY,
                AUTHORIZE_EXCHANGE_SPEC, EXCHANGE_ACCESS, SPECS, RESOURCE_SERVER_SPEC, AUTHENTICATION_SETTING_OWNERS, HTTP, AUTHORIZE_EXCHANGE,
                SECURITY_MATCHER, ADD_FILTER_AT, ADD_FILTER_BEFORE, ADD_FILTER_AFTER, SPEC_METHODS, BUILD, FORM_LOGIN, HTTP_BASIC,
                OAUTH2_RESOURCE_SERVER, OAUTH2_LOGIN, X509, ONE_TIME_TOKEN_LOGIN, SPEC_AND, SPEC_DISABLE, RESOURCE_SERVER_JWT,
                RESOURCE_SERVER_OPAQUE_TOKEN, AUTHENTICATION_SETTINGS, PATH_MATCHERS, MATCHERS, ANY_EXCHANGE, AUTHORIZE_EXCHANGE_AND,
                ACCESS_RULES, EXCHANGE_MATCHERS_PATH_MATCHERS, EXCHANGE_MATCHERS_MATCHERS, REACTIVE_AUTHORIZATION_MANAGER,
                AUTHORITY_REACTIVE_AUTHORIZATION_MANAGER, AUTHENTICATED_REACTIVE_AUTHORIZATION_MANAGER, IP_ADDRESS_REACTIVE_AUTHORIZATION_MANAGER,
                ALL_AUTHORITIES_REACTIVE_AUTHORIZATION_MANAGER, EnableReactiveMethodSecurity.USE_AUTHORIZATION_MANAGER.spellings(),
                REACTIVE_METHOD_SECURITY_SELECTOR, REACTIVE_METHOD_SECURITY_CONFIGURATION, REACTIVE_AUTHORIZATION_MANAGER_METHOD_SECURITY_CONFIGURATION);
    }

    /** The typed attributes of the reactive annotations. */
    public static List<AttrSym<?>> attributes() {
        return List.of(EnableReactiveMethodSecurity.USE_AUTHORIZATION_MANAGER);
    }

    private static TypeSym stable(String suffix) {
        return type(suffix, always("org.springframework.security." + suffix, SPRING_SECURITY));
    }

    private static Candidate[] specs() {
        List<Candidate> specs = new ArrayList<>();
        for (String spec : List.of("HttpsRedirectSpec", "CsrfSpec", "CorsSpec", "AnonymousSpec", "HttpBasicSpec", "PasswordManagementSpec",
                "FormLoginSpec", "X509Spec", "OAuth2LoginSpec", "OAuth2ClientSpec", "OAuth2ResourceServerSpec",
                "OAuth2ResourceServerSpec$JwtSpec", "OAuth2ResourceServerSpec$OpaqueTokenSpec", "HeaderSpec", "HeaderSpec$CacheSpec",
                "HeaderSpec$ContentSecurityPolicySpec", "HeaderSpec$ContentTypeOptionsSpec", "HeaderSpec$CrossOriginEmbedderPolicySpec",
                "HeaderSpec$CrossOriginOpenerPolicySpec", "HeaderSpec$CrossOriginResourcePolicySpec", "HeaderSpec$FeaturePolicySpec",
                "HeaderSpec$FrameOptionsSpec", "HeaderSpec$HstsSpec", "HeaderSpec$PermissionsPolicySpec", "HeaderSpec$ReferrerPolicySpec",
                "HeaderSpec$XssProtectionSpec", "ExceptionHandlingSpec", "LogoutSpec", "RequestCacheSpec")) {
            specs.add(always(SHS + spec, SPRING_SECURITY));
        }
        specs.add(since(SHS + "OidcLogoutSpec", SPRING_SECURITY, "6.2"));
        specs.add(since(SHS + "OidcLogoutSpec$BackChannelLogoutConfigurer", SPRING_SECURITY, "6.2"));
        specs.add(since(SHS + "SessionManagementSpec", SPRING_SECURITY, "6.3"));
        specs.add(since(SHS + "SessionManagementSpec$ConcurrentSessionsSpec", SPRING_SECURITY, "6.3"));
        specs.add(since(SHS + "OneTimeTokenLoginSpec", SPRING_SECURITY, "6.4"));
        return specs.toArray(Candidate[]::new);
    }
}
