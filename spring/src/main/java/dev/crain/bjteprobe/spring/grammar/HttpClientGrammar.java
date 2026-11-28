package dev.crain.bjteprobe.spring.grammar;

import static dev.crain.bjteprobe.spring.grammar.ClientState.CLIENT;
import static dev.crain.bjteprobe.spring.grammar.ClientState.CLIENT_BUILDER;
import static dev.crain.bjteprobe.spring.grammar.ClientState.REQUEST;
import static dev.crain.bjteprobe.spring.grammar.ClientState.RESPONSE;
import static dev.crain.bjteprobe.spring.grammar.ClientState.REST_TEMPLATE;
import static dev.crain.bjteprobe.spring.grammar.ClientState.TEMPLATE_BUILDER;

import dev.crain.bjteprobe.dataflow.grammar.Grammar;
import dev.crain.bjteprobe.dataflow.grammar.Unrecognised;
import dev.crain.bjteprobe.query.schema.Attr;
import dev.crain.bjteprobe.query.schema.Prim;
import dev.crain.bjteprobe.spring.grammar.ClientEffect.BaseUrl;
import dev.crain.bjteprobe.spring.grammar.ClientEffect.Body;
import dev.crain.bjteprobe.spring.grammar.ClientEffect.Build;
import dev.crain.bjteprobe.spring.grammar.ClientEffect.Create;
import dev.crain.bjteprobe.spring.grammar.ClientEffect.Exchange;
import dev.crain.bjteprobe.spring.grammar.ClientEffect.Request;
import dev.crain.bjteprobe.spring.grammar.ClientEffect.Uri;
import dev.crain.bjteprobe.spring.vocabulary.SpringBoot;
import dev.crain.bjteprobe.spring.vocabulary.SpringFramework;

/**
 * How outbound HTTP calls are built: RestTemplate's one-call exchanges, and the fluent RestClient and WebClient
 * (method, then uri, then retrieve, then the body), plus the builders that set a base URL. An exchange and a body
 * read end the trace: their result is the response, not part of the DSL.
 *
 * <p>Calls a state doesn't recognise:
 * <ul>
 *   <li>the builders, {@link ClientState#REQUEST} and {@link ClientState#RESPONSE} keep their state: their other
 *       methods (headers, {@code onStatus}, timeouts) return the builder or spec;</li>
 *   <li>{@link ClientState#REST_TEMPLATE} and {@link ClientState#CLIENT} drop the result: their other methods return
 *       something else ({@code getInterceptors()}, {@code mutate()}), and the trace records where it stopped.</li>
 * </ul>
 */
public final class HttpClientGrammar {
    public static final TraceGrammar<ClientState, ClientEffect> GRAMMAR = TraceGrammar.of(grammar());

    // The attributes of its trace steps, readings of their effects: no value on a step whose effect has none. Build
    // carries nothing; its kind names it.

    /**
     * The URL or URI template a step gives, when the code fixes it as a string: a {@code BaseUrl}'s, a {@code Create}'s
     * base URL, an {@code Exchange}'s URL, a {@code Uri}'s template.
     */
    public static final Attr<TraceStep<ClientEffect>, String> URL = GRAMMAR.attr("url", Prim.STRING, effect -> switch (effect) {
        case BaseUrl base -> Readings.text(base.url());
        case Create create -> Readings.first(create.args());
        case Exchange exchange -> Readings.first(exchange.args());
        case Uri uri -> Readings.first(uri.args());
        default -> null;
    });
    /**
     * {@code Request}: the HTTP method a fluent request starts with, by name: {@code get()} is {@code GET},
     * {@code method(HttpMethod.PUT)} is {@code PUT}; no value when the code doesn't fix it.
     */
    public static final Attr<TraceStep<ClientEffect>, String> HTTP_METHOD = GRAMMAR.attr("httpMethod", Prim.STRING,
            effect -> effect instanceof Request request ? (request.method().equals("method")
                    ? request.args().stream().findFirst().map(Readings::constant).orElse(null)
                    : request.method().toUpperCase(java.util.Locale.ROOT)) : null);
    /** {@code Exchange}: RestTemplate's method ({@code getForObject}). */
    public static final Attr<TraceStep<ClientEffect>, String> EXCHANGE = GRAMMAR.attr("exchange", Prim.STRING,
            effect -> effect instanceof Exchange exchange ? exchange.method() : null);
    /** {@code Body}: how the response is read ({@code bodyToMono}). */
    public static final Attr<TraceStep<ClientEffect>, String> BODY = GRAMMAR.attr("body", Prim.STRING,
            effect -> effect instanceof Body body ? body.method() : null);

    private HttpClientGrammar() {
    }

    private static Grammar<ClientState, ClientEffect> grammar() {
        Grammar.Builder<ClientState, ClientEffect> g = Grammar.builder("httpClient", ClientState.class, ClientEffect.class);
        g.root(SpringFramework.REST_TEMPLATE, REST_TEMPLATE);
        g.root(SpringBoot.REST_TEMPLATE_BUILDER, TEMPLATE_BUILDER);
        g.root(SpringFramework.HTTP_CLIENTS, CLIENT);
        g.root(SpringFramework.CLIENT_BUILDERS, CLIENT_BUILDER);

        g.from(REST_TEMPLATE).on(SpringFramework.REST_TEMPLATE_EXCHANGES).ends().effect(call -> new Exchange(call.name(), call.spread()));

        g.from(TEMPLATE_BUILDER).on(SpringBoot.REST_TEMPLATE_ROOT_URI).stays(TEMPLATE_BUILDER).effect(call -> new BaseUrl(call.arg(0)));
        g.from(TEMPLATE_BUILDER).on(SpringBoot.REST_TEMPLATE_BUILD).stays(REST_TEMPLATE).effect(new Build());

        g.factory().on(SpringFramework.CLIENT_CREATE).stays(CLIENT).effect(call -> new Create(call.spread()));
        g.factory().on(SpringFramework.CLIENT_NEW_BUILDER).stays(CLIENT_BUILDER);
        g.from(CLIENT_BUILDER).on(SpringFramework.CLIENT_BASE_URL).stays(CLIENT_BUILDER).effect(call -> new BaseUrl(call.arg(0)));
        g.from(CLIENT_BUILDER).on(SpringFramework.CLIENT_BUILD).stays(CLIENT).effect(new Build());

        g.from(CLIENT).on(SpringFramework.CLIENT_HTTP_METHODS).stays(REQUEST).effect(call -> new Request(call.name(), call.spread()));
        g.from(REQUEST).on(SpringFramework.URI).stays(REQUEST).effect(call -> new Uri(call.spread()));
        g.from(REQUEST).on(SpringFramework.RETRIEVE).stays(RESPONSE);
        g.from(RESPONSE).on(SpringFramework.RESPONSE_BODIES).ends().effect(call -> new Body(call.name(), call.spread()));

        return g.unrecognised(state -> switch (state) {
            case TEMPLATE_BUILDER, CLIENT_BUILDER, REQUEST, RESPONSE -> Unrecognised.keep();
            case REST_TEMPLATE, CLIENT -> Unrecognised.drop();
        }).build();
    }
}
