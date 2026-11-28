package dev.crain.bjteprobe.spring.grammar;

import static dev.crain.bjteprobe.spring.grammar.ReactiveSecurityState.ACCESS;
import static dev.crain.bjteprobe.spring.grammar.ReactiveSecurityState.EXCHANGES;
import static dev.crain.bjteprobe.spring.grammar.ReactiveSecurityState.HTTP;
import static dev.crain.bjteprobe.spring.grammar.ReactiveSecurityState.SPEC;

import dev.crain.bjteprobe.core.Symbol.MethodSym;
import dev.crain.bjteprobe.dataflow.Val;
import dev.crain.bjteprobe.dataflow.grammar.Call;
import dev.crain.bjteprobe.dataflow.grammar.Grammar;
import dev.crain.bjteprobe.dataflow.grammar.Unrecognised;
import dev.crain.bjteprobe.query.schema.Attr;
import dev.crain.bjteprobe.query.schema.Prim;
import dev.crain.bjteprobe.spring.grammar.ReactiveSecurityEffect.Access;
import dev.crain.bjteprobe.spring.grammar.ReactiveSecurityEffect.AddFilter;
import dev.crain.bjteprobe.spring.grammar.ReactiveSecurityEffect.AnyRequest;
import dev.crain.bjteprobe.spring.grammar.ReactiveSecurityEffect.Authentication;
import dev.crain.bjteprobe.spring.grammar.ReactiveSecurityEffect.AuthorizeExchange;
import dev.crain.bjteprobe.spring.grammar.ReactiveSecurityEffect.BearerToken;
import dev.crain.bjteprobe.spring.grammar.ReactiveSecurityEffect.Configure;
import dev.crain.bjteprobe.spring.grammar.ReactiveSecurityEffect.Disable;
import dev.crain.bjteprobe.spring.grammar.ReactiveSecurityEffect.Match;
import dev.crain.bjteprobe.spring.grammar.ReactiveSecurityEffect.SecurityMatcher;
import dev.crain.bjteprobe.spring.grammar.ReactiveSecurityEffect.Setting;
import dev.crain.bjteprobe.spring.grammar.RequestMatcherReading.Read;
import dev.crain.bjteprobe.spring.grammar.WebSecurityEffect.FilterPosition;
import dev.crain.bjteprobe.spring.grammar.WebSecurityEffect.MatcherKind;
import dev.crain.bjteprobe.spring.grammar.WebSecurityEffect.Mechanism;
import dev.crain.bjteprobe.spring.grammar.WebSecurityEffect.TokenFormat;
import dev.crain.bjteprobe.spring.vocabulary.SpringFramework;
import dev.crain.bjteprobe.spring.vocabulary.SpringSecurityReactive;
import java.util.Collections;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * The ServerHttpSecurity DSL (Spring Security for WebFlux) across Security 5.7 to 7: the {@code and()} chains of 5.x and
 * 6.x, and the Customizer form, which is all 7 has. Both idioms give the same effects. Methods missing from a generation
 * never match there ({@link SpringSecurityReactive}). {@code build()} ends a chain: its result, the
 * {@code SecurityWebFilterChain}, has left the DSL. Its steps are the {@code trace} relation's rows of grammar
 * {@code serverHttpSecurity}; the attributes it shares with the servlet {@code httpSecurity} are
 * {@link WebSecurityEffect}'s, so a union of the two reads them bare.
 *
 * <p>A spec's {@code and()} and {@code disable()} return what opened it, ServerHttpSecurity or, for a nested spec
 * ({@code jwt}), its parent spec, so both close the spec's scope. A matcher's kind is {@code PATH_PATTERN} for
 * {@code pathMatchers(..)}, which always builds a {@code PathPatternParserServerWebExchangeMatcher}, and what a
 * {@code ServerWebExchangeMatcher} argument was built as otherwise ({@link ExchangeMatcherReading}).
 *
 * <p>Calls a state doesn't recognise follow keepSelf, else opaque, as the servlet grammar's do:
 * <ul>
 *   <li>{@link ReactiveSecurityState#HTTP} and {@link ReactiveSecurityState#SPEC} keep their state when the method is
 *       declared to return the ServerHttpSecurity or spec it was called on ({@code securityContextRepository(..)}, a
 *       spec's setting the grammar doesn't record, a nested spec's Customizer form such as
 *       {@code headers.frameOptions(..)}). Anything else (a nested spec's no-argument form, {@code frameOptions()}, a
 *       spec of a later release) becomes opaque between the two, in a scope nested in the receiver's: its
 *       {@code and()} or {@code disable()} resolves it as a spec and closes that scope, returning to the receiver, so
 *       {@code headers().frameOptions().disable().and()} returns to ServerHttpSecurity, not past it. Transitions match by
 *       the call's declared owner, so a spec's {@code and()} resolves it only when its class is one of the vocabulary's
 *       specs.</li>
 *   <li>{@link ReactiveSecurityState#EXCHANGES} and {@link ReactiveSecurityState#ACCESS} become opaque between the two,
 *       in the receiver's scope, as the servlet grammar's URLS and RULE do: the next matcher or access rule decides which,
 *       and its step lists the calls it read past.</li>
 * </ul>
 */
public final class ServerHttpSecurityGrammar {
    public static final TraceGrammar<ReactiveSecurityState, ReactiveSecurityEffect> GRAMMAR = TraceGrammar.of(grammar());

    // The attributes only its steps have. The ones both security stacks have (matcherKind, httpMethod, patterns, rule,
    // configurer, mechanism, tokenFormat, setting, filterPosition, filterType, manager, ...) are WebSecurityEffect's.
    // AuthorizeExchange, AnyRequest and Disable carry nothing; their kind names them.

    /**
     * {@code AddFilter}: the {@code SecurityWebFiltersOrder} position the filter is placed at, before or after, by name
     * ({@code AUTHENTICATION}); no value when the code doesn't name a constant. The servlet grammar's counterpart is
     * {@code anchorType}, the filter class.
     */
    public static final Attr<TraceStep<ReactiveSecurityEffect>, String> ANCHOR_ORDER = GRAMMAR.attr("anchorOrder", Prim.STRING,
            effect -> effect instanceof AddFilter filter ? Readings.constant(filter.order()) : null);

    private ServerHttpSecurityGrammar() {
    }

    private static Grammar<ReactiveSecurityState, ReactiveSecurityEffect> grammar() {
        Grammar.Builder<ReactiveSecurityState, ReactiveSecurityEffect> g = Grammar.builder("serverHttpSecurity", ReactiveSecurityState.class,
                ReactiveSecurityEffect.class);
        g.root(SpringSecurityReactive.SERVER_HTTP_SECURITY, HTTP);
        g.factory().on(SpringSecurityReactive.HTTP).stays(HTTP);

        // ServerHttpSecurity: authorization, which exchanges the chain handles, specs and filters.
        g.from(HTTP).on(SpringSecurityReactive.AUTHORIZE_EXCHANGE).opens(EXCHANGES).customizes(0).effect(new AuthorizeExchange());
        g.from(HTTP).on(SpringSecurityReactive.SECURITY_MATCHER).stays(HTTP).effect(ServerHttpSecurityGrammar::securityMatcher);
        mechanisms().forEach((mechanism, spec) -> g.from(HTTP).on(spec).opens(SPEC).customizes(0).effect(new Authentication(mechanism)));
        g.from(HTTP).on(SpringSecurityReactive.SPEC_METHODS).opens(SPEC).customizes(0).effect(call -> new Configure(call.name()));
        g.from(HTTP).on(SpringSecurityReactive.ADD_FILTER_AT).stays(HTTP).effect(call -> addFilter(FilterPosition.AT, call));
        g.from(HTTP).on(SpringSecurityReactive.ADD_FILTER_BEFORE).stays(HTTP).effect(call -> addFilter(FilterPosition.BEFORE, call));
        g.from(HTTP).on(SpringSecurityReactive.ADD_FILTER_AFTER).stays(HTTP).effect(call -> addFilter(FilterPosition.AFTER, call));
        g.from(HTTP).on(SpringSecurityReactive.BUILD).ends();

        // The exchange rules.
        g.from(EXCHANGES).on(SpringSecurityReactive.PATH_MATCHERS).stays(ACCESS).effect(ServerHttpSecurityGrammar::pathMatch);
        g.from(EXCHANGES).on(SpringSecurityReactive.MATCHERS).stays(ACCESS).effect(ServerHttpSecurityGrammar::match);
        g.from(EXCHANGES).on(SpringSecurityReactive.ANY_EXCHANGE).stays(ACCESS).effect(new AnyRequest());
        g.from(EXCHANGES).on(SpringSecurityReactive.AUTHORIZE_EXCHANGE_AND).closes();
        g.from(ACCESS).on(SpringSecurityReactive.ACCESS_RULES).stays(EXCHANGES).effect(ServerHttpSecurityGrammar::access);

        // Specs: disable(), and(), a resource server's token format, an authentication spec's settings.
        g.from(SPEC).on(SpringSecurityReactive.SPEC_DISABLE).closes().effect(new Disable());
        g.from(SPEC).on(SpringSecurityReactive.SPEC_AND).closes();
        g.from(SPEC).on(SpringSecurityReactive.RESOURCE_SERVER_JWT).opens(SPEC).customizes(0).effect(new BearerToken(TokenFormat.JWT));
        g.from(SPEC).on(SpringSecurityReactive.RESOURCE_SERVER_OPAQUE_TOKEN).opens(SPEC).customizes(0).effect(new BearerToken(TokenFormat.OPAQUE));
        g.from(SPEC).on(SpringSecurityReactive.AUTHENTICATION_SETTINGS).stays(SPEC).effect(call -> new Setting(call.name(), call.spread(),
                call.arg(0).flatMap(first -> Readings.typeOf(first, call.invocation().site()))));

        return g.unrecognised(state -> switch (state) {
            case HTTP, SPEC -> Unrecognised.keepSelf(Unrecognised.nestedOpaque(HTTP, SPEC));
            case EXCHANGES, ACCESS -> Unrecognised.opaque(EXCHANGES, ACCESS);
        }).searchesFunctions().build();
    }

    /** Each authentication mechanism's spec method. */
    private static Map<Mechanism, MethodSym> mechanisms() {
        Map<Mechanism, MethodSym> mechanisms = new EnumMap<>(Mechanism.class);
        mechanisms.put(Mechanism.FORM_LOGIN, SpringSecurityReactive.FORM_LOGIN);
        mechanisms.put(Mechanism.HTTP_BASIC, SpringSecurityReactive.HTTP_BASIC);
        mechanisms.put(Mechanism.OAUTH2_RESOURCE_SERVER, SpringSecurityReactive.OAUTH2_RESOURCE_SERVER);
        mechanisms.put(Mechanism.OAUTH2_LOGIN, SpringSecurityReactive.OAUTH2_LOGIN);
        mechanisms.put(Mechanism.X509, SpringSecurityReactive.X509);
        mechanisms.put(Mechanism.ONE_TIME_TOKEN_LOGIN, SpringSecurityReactive.ONE_TIME_TOKEN_LOGIN);
        return Collections.unmodifiableMap(mechanisms);
    }

    /** {@code pathMatchers(..)}: the HTTP method its first argument may name, and its patterns (varargs spread). */
    private static Match pathMatch(Call call) {
        boolean limited = call.parameterIs(0, SpringFramework.HTTP_METHOD);
        return new Match(MatcherKind.PATH_PATTERN, limited ? call.arg(0) : Optional.empty(), call.spread(limited ? 1 : 0), Optional.empty(),
                List.of());
    }

    /** {@code matchers(..)}: the ServerWebExchangeMatchers, read for what they were built as. */
    private static Match match(Call call) {
        Read read = ExchangeMatcherReading.all(call.spread(), call.invocation().site());
        return new Match(read.kind(), read.httpMethod(), read.patterns(), read.type(), call.spread());
    }

    /** {@code securityMatcher(matcher)}: the one ServerWebExchangeMatcher, read for what it was built as. */
    private static SecurityMatcher securityMatcher(Call call) {
        Read read = ExchangeMatcherReading.one(call.args().getFirst(), call.invocation().site());
        return new SecurityMatcher(read.kind(), read.httpMethod(), read.patterns(), read.type(), List.of(call.args().getFirst()));
    }

    /** An access rule: its method, and its arguments (varargs spread); {@code access(manager)}'s manager read as a tree too. */
    private static Access access(Call call) {
        boolean manager = call.name().equals("access") && call.parameterIs(0, SpringSecurityReactive.REACTIVE_AUTHORIZATION_MANAGER);
        return new Access(call.name(), call.spread(), manager ? call.arg(0).map(ManagerReading::reactive) : Optional.empty());
    }

    /** {@code addFilterAt(filter, order)} and the like. */
    private static AddFilter addFilter(FilterPosition position, Call call) {
        Val filter = call.args().getFirst();
        return new AddFilter(position, filter, call.args().get(1), Readings.typeOf(filter, call.invocation().site()));
    }
}
