package dev.crain.bjteprobe.spring.grammar;

/**
 * Where a value is in the HttpSecurity DSL, or in WebSecurity's. What each state does with a call the grammar doesn't
 * recognise is in {@link HttpSecurityGrammar}.
 */
public enum SecurityState {
    /** HttpSecurity itself. */
    HTTP,
    /** A request matcher registry, from authorizeRequests or authorizeHttpRequests: waiting for a matcher. */
    URLS,
    /** After a matcher (an AuthorizedUrl): waiting for its access rule. */
    RULE,
    /** After not() on an AuthorizedUrl: waiting for the access rule it negates. */
    NEGATED,
    /**
     * A configurer: csrf, sessionManagement, an authentication mechanism's (formLogin, a resource server and its jwt()
     * or opaqueToken() configurer), or a custom DSL passed to apply(..).
     */
    CONFIGURER,
    /** A chain's matcher registry, from securityMatchers (requestMatchers() on HttpSecurity before 6.0): each matcher returns it. */
    MATCHERS,
    /** WebSecurity: a WebSecurityCustomizer's argument, or 5.7's adapter configure(WebSecurity). */
    WEB,
    /** WebSecurity.ignoring()'s registry: each matcher returns it. */
    IGNORED,
    /** After hasVariable(name) on an AuthorizedUrl: waiting for equalTo, which completes the rule. */
    VARIABLE,
    /** After not().hasVariable(name): waiting for equalTo, which completes the negated rule. */
    NEGATED_VARIABLE
}
