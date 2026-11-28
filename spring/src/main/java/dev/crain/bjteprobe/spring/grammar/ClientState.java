package dev.crain.bjteprobe.spring.grammar;

/**
 * Where a value is in building an outbound HTTP call. What each state does with a call the grammar doesn't recognise is
 * in {@link HttpClientGrammar}.
 */
public enum ClientState {
    /** A RestTemplate: each exchange is one call. */
    REST_TEMPLATE,
    /** Boot's RestTemplateBuilder. */
    TEMPLATE_BUILDER,
    /** A WebClient or RestClient. */
    CLIENT,
    /** A WebClient or RestClient builder. */
    CLIENT_BUILDER,
    /** A fluent request, after its HTTP method. */
    REQUEST,
    /** After {@code retrieve()}: waiting for how the body is read. */
    RESPONSE
}
