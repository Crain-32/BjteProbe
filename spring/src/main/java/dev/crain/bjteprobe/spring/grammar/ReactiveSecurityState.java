package dev.crain.bjteprobe.spring.grammar;

/**
 * Where a value is in the ServerHttpSecurity DSL. What each state does with a call the grammar doesn't recognise is in
 * {@link ServerHttpSecurityGrammar}. The names are ServerHttpSecurity's own ({@code AuthorizeExchangeSpec}, its
 * {@code Access}, the specs), not the servlet grammar's.
 */
public enum ReactiveSecurityState {
    /** ServerHttpSecurity itself. */
    HTTP,
    /** {@code authorizeExchange}'s AuthorizeExchangeSpec: waiting for a matcher. */
    EXCHANGES,
    /** After a matcher (an AuthorizeExchangeSpec.Access): waiting for its access rule. */
    ACCESS,
    /**
     * A spec: csrf, headers, an authentication mechanism's (formLogin, a resource server and its jwt() or opaqueToken()
     * spec). A spec nested in it that the grammar doesn't know (headers' frameOptions()) is an opaque value in a scope
     * of its own, so its {@code and()} or {@code disable()} returns here.
     */
    SPEC
}
