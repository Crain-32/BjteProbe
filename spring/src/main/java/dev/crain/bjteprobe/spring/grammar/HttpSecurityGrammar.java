package dev.crain.bjteprobe.spring.grammar;

import static dev.crain.bjteprobe.spring.grammar.SecurityState.CONFIGURER;
import static dev.crain.bjteprobe.spring.grammar.SecurityState.HTTP;
import static dev.crain.bjteprobe.spring.grammar.SecurityState.IGNORED;
import static dev.crain.bjteprobe.spring.grammar.SecurityState.MATCHERS;
import static dev.crain.bjteprobe.spring.grammar.SecurityState.NEGATED;
import static dev.crain.bjteprobe.spring.grammar.SecurityState.NEGATED_VARIABLE;
import static dev.crain.bjteprobe.spring.grammar.SecurityState.RULE;
import static dev.crain.bjteprobe.spring.grammar.SecurityState.URLS;
import static dev.crain.bjteprobe.spring.grammar.SecurityState.VARIABLE;
import static dev.crain.bjteprobe.spring.grammar.SecurityState.WEB;

import dev.crain.bjteprobe.code.JvmType;
import dev.crain.bjteprobe.code.TypeName;
import dev.crain.bjteprobe.codequery.CodeTypes;
import dev.crain.bjteprobe.core.Symbol.MethodSym;
import dev.crain.bjteprobe.dataflow.Val;
import dev.crain.bjteprobe.dataflow.grammar.Call;
import dev.crain.bjteprobe.dataflow.grammar.Grammar;
import dev.crain.bjteprobe.dataflow.grammar.Unrecognised;
import dev.crain.bjteprobe.query.schema.Attr;
import dev.crain.bjteprobe.query.schema.EnumType;
import dev.crain.bjteprobe.query.schema.Prim;
import dev.crain.bjteprobe.spring.grammar.SecurityEffect.Access;
import dev.crain.bjteprobe.spring.grammar.SecurityEffect.AddFilter;
import dev.crain.bjteprobe.spring.grammar.SecurityEffect.AnyRequest;
import dev.crain.bjteprobe.spring.grammar.SecurityEffect.Api;
import dev.crain.bjteprobe.spring.grammar.SecurityEffect.Authentication;
import dev.crain.bjteprobe.spring.grammar.SecurityEffect.Authorize;
import dev.crain.bjteprobe.spring.grammar.SecurityEffect.BearerToken;
import dev.crain.bjteprobe.spring.grammar.SecurityEffect.Configure;
import dev.crain.bjteprobe.spring.grammar.SecurityEffect.CustomDsl;
import dev.crain.bjteprobe.spring.grammar.SecurityEffect.Disable;
import dev.crain.bjteprobe.spring.grammar.SecurityEffect.Ignore;
import dev.crain.bjteprobe.spring.grammar.SecurityEffect.Match;
import dev.crain.bjteprobe.spring.grammar.SecurityEffect.Not;
import dev.crain.bjteprobe.spring.grammar.SecurityEffect.SecurityMatcher;
import dev.crain.bjteprobe.spring.grammar.SecurityEffect.ServletPath;
import dev.crain.bjteprobe.spring.grammar.SecurityEffect.Setting;
import dev.crain.bjteprobe.spring.grammar.WebSecurityEffect.FilterPosition;
import dev.crain.bjteprobe.spring.grammar.WebSecurityEffect.MatcherKind;
import dev.crain.bjteprobe.spring.grammar.WebSecurityEffect.Mechanism;
import dev.crain.bjteprobe.spring.grammar.WebSecurityEffect.TokenFormat;
import dev.crain.bjteprobe.spring.vocabulary.SpringFramework;
import dev.crain.bjteprobe.spring.vocabulary.SpringSecurity;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeSet;

/**
 * The HttpSecurity DSL across Security 5.7 to 7: the {@code and()} chain of {@code WebSecurityConfigurerAdapter}
 * days, and the lambda (Customizer) form, which is all 7 has. Both idioms give the same effects; what Security itself
 * does differently (the authorization API, the matcher kind) is a field of the effect. Methods missing from a
 * generation (antMatchers after 5, and() in 7) never match there. {@code build()} ends a chain: its result, the filter
 * chain, has left the DSL. WebSecurity is a root too, for {@code ignoring()}: a {@code WebSecurityCustomizer}'s
 * argument, or 5.7's adapter {@code configure(WebSecurity)}.
 *
 * <p>{@code not()} on an AuthorizedUrl ({@link SecurityState#NEGATED}) negates the rule after it, which is recorded as
 * a {@link Not} wrapping its {@link Access}, never as a plain {@code Access}. Security sets a flag, so a second
 * {@code not()} changes nothing. {@code hasVariable(name).equalTo(f)} is one rule, recorded at {@code equalTo} as
 * {@code Access(hasVariable, [name, f])}: the rule's step reaches its matcher through the {@code hasVariable} step, as a
 * negated rule's does through the {@code not} step ({@link TraceStep#receiver}).
 *
 * <p>5.x's {@code servletPath(..)} on {@code mvcMatchers(..)}'s result (in a rule, a chain's {@code requestMatchers()} or
 * {@code ignoring()}) is a {@link ServletPath}, a {@link TraceStep.Modifier} of the matcher before it: the rule after it
 * pairs with the matcher past it, and the matcher's {@code request} reads its argument as its patterns' prefix.
 *
 * <p>A matcher's kind is the method family's ({@code antMatchers}), {@link MatcherKind#REQUEST} for patterns given to
 * {@code requestMatchers}/{@code securityMatcher} (Security picks the type; see the {@code requestMatcherDefault}
 * relation), or what a {@code RequestMatcher} argument was built as ({@link RequestMatcherReading}).
 *
 * <p>Calls a state doesn't recognise follow keepSelf, else opaque:
 * <ul>
 *   <li>{@link SecurityState#HTTP} and {@link SecurityState#CONFIGURER} keep their state when the method is declared to
 *       return the builder or configurer it was called on, or a supertype of it ({@code authenticationProvider},
 *       a configurer setting the grammar doesn't record, a {@code B} the tracer binds to HttpSecurity from the
 *       generic signatures). Anything
 *       else ({@code requiresChannel()}'s registry, {@code servletApi()}'s configurer, {@code getSharedObject(..)})
 *       becomes opaque between the two, in a scope nested in the receiver's: the configurer's {@code and()} resolves it
 *       and returns to the receiver, and a call only HttpSecurity has resolves it as HttpSecurity. Transitions match by
 *       the call's declared owner, so neither candidate recognises the calls of an object that is neither:
 *       {@code requiresChannel().anyRequest()} is not a URL rule. A call on the opaque value declared to return the type
 *       of a value it is nested in returns to that value: {@code headers().frameOptions().sameOrigin()} returns to
 *       {@code headers()}' configurer, and the channel registry's {@code and()}, which the grammar doesn't know, returns
 *       to HttpSecurity, its {@code H} bound to HttpSecurity.</li>
 *   <li>{@link SecurityState#WEB} does the same between WebSecurity and itself.</li>
 *   <li>{@link SecurityState#MATCHERS} and {@link SecurityState#IGNORED} keep their state for a method that returns the
 *       registry, and go opaque in it otherwise: the next matcher resolves it.</li>
 *   <li>{@link SecurityState#URLS} and {@link SecurityState#RULE} become opaque between the two, in the receiver's
 *       scope: a registry setting ({@code withObjectPostProcessor}) returns the registry, and a rule modifier the grammar
 *       doesn't know returns the rule. The next matcher or access rule decides which, so
 *       the rules after it are still traced, and its step lists the calls it read past. A rule and its registry are one
 *       level, so the registry's {@code and()} after a resolved rule still returns to HttpSecurity.
 *       {@link SecurityState#VARIABLE} does the same.</li>
 *   <li>{@link SecurityState#NEGATED} and {@link SecurityState#NEGATED_VARIABLE} become opaque between
 *       {@link SecurityState#URLS} and {@link SecurityState#NEGATED}: a modifier returns the same AuthorizedUrl, whose
 *       flag is still set, so the rule that resolves it is still negated.</li>
 * </ul>
 *
 * <p>The grammar {@link dev.crain.bjteprobe.dataflow.grammar.Grammar#searchesFunctions searches} the functions given to
 * calls it doesn't recognise ({@code requiresChannel(c -> ..)}, kept): a matcher set on the HttpSecurity the channel
 * registry's {@code and()} returns is the chain's. And {@code anyRequest()} on the chain's matcher configurer
 * ({@link SecurityState#MATCHERS}) is a {@code SecurityMatcher} of every request, {@link MatcherKind#ANY_REQUEST}.
 */
public final class HttpSecurityGrammar {
    public static final TraceGrammar<SecurityState, SecurityEffect> GRAMMAR = TraceGrammar.of(grammar());

    // The attributes only its steps have, readings of their effects: no value on a step whose effect has none. The ones
    // both security stacks have (matcherKind, patterns, rule, mechanism, filterType, tokenFormat, setting, manager, ...)
    // are WebSecurityEffect's. AnyRequest and Disable carry nothing; their kind names them.

    /** {@code Authorize}: which authorization API the URL rules after it go through. */
    public static final Attr<TraceStep<SecurityEffect>, Api> API = GRAMMAR.attr("api", EnumType.of(Api.class),
            effect -> effect instanceof Authorize authorize ? authorize.api() : null);
    /** {@code AddFilter}: the filter class it is placed relative to (its class literal); no value for {@code addFilter}. */
    public static final Attr<TraceStep<SecurityEffect>, TypeName> ANCHOR_TYPE = GRAMMAR.attr("anchorType", CodeTypes.TYPE,
            effect -> effect instanceof AddFilter filter ? filter.anchor().flatMap(anchor -> anchor instanceof Val.ClassLit literal
                    && literal.type() instanceof JvmType.Reference reference ? Optional.of(reference.name()) : Optional.empty()).orElse(null) : null);
    /** {@code CustomDsl}: the configurer's class, when its value shows it. */
    public static final Attr<TraceStep<SecurityEffect>, TypeName> DSL_TYPE = GRAMMAR.attr("dslType", CodeTypes.TYPE,
            effect -> effect instanceof CustomDsl dsl ? dsl.dslType().orElse(null) : null);
    /**
     * {@code ServletPath}: the servlet path 5.x's {@code servletPath(..)} sets on the {@code mvcMatchers(..)} it is called
     * on ({@code "/app"}); no value where the code doesn't fix it. That matcher's {@code request} has it as its patterns'
     * prefix.
     */
    public static final Attr<TraceStep<SecurityEffect>, String> SERVLET_PATH = GRAMMAR.attr("servletPath", Prim.STRING,
            effect -> effect instanceof ServletPath path ? Readings.text(path.path()) : null);

    private HttpSecurityGrammar() {
    }

    private static Grammar<SecurityState, SecurityEffect> grammar() {
        Grammar.Builder<SecurityState, SecurityEffect> g = Grammar.builder("httpSecurity", SecurityState.class, SecurityEffect.class);
        g.root(SpringSecurity.HTTP_SECURITY, HTTP);
        g.root(SpringSecurity.WEB_SECURITY, WEB);

        // HttpSecurity: authorization, which requests the chain handles, configurers, filters and custom DSLs.
        g.from(HTTP).on(SpringSecurity.AUTHORIZE_REQUESTS).opens(URLS).customizes(0).effect(new Authorize(Api.EXPRESSIONS));
        g.from(HTTP).on(SpringSecurity.AUTHORIZE_HTTP_REQUESTS).opens(URLS).customizes(0).effect(new Authorize(Api.MANAGER));
        g.from(HTTP).on(SpringSecurity.SECURITY_MATCHER).stays(HTTP).effect(HttpSecurityGrammar::securityMatcher);
        g.from(HTTP).on(SpringSecurity.HTTP_REQUEST_MATCHER).stays(HTTP).effect(HttpSecurityGrammar::securityMatcher);
        g.from(HTTP).on(SpringSecurity.HTTP_ANT_MATCHER).stays(HTTP).effect(call -> new SecurityMatcher(MatcherKind.ANT, call.spread()));
        g.from(HTTP).on(SpringSecurity.HTTP_MVC_MATCHER).stays(HTTP).effect(call -> new SecurityMatcher(MatcherKind.MVC, call.spread()));
        g.from(HTTP).on(SpringSecurity.HTTP_REGEX_MATCHER).stays(HTTP).effect(call -> new SecurityMatcher(MatcherKind.REGEX, call.spread()));
        g.from(HTTP).on(SpringSecurity.SECURITY_MATCHERS).opens(MATCHERS).customizes(0);
        g.from(HTTP).on(SpringSecurity.HTTP_REQUEST_MATCHERS).opens(MATCHERS).customizes(0);
        mechanisms().forEach((mechanism, configurer) ->
                g.from(HTTP).on(configurer).opens(CONFIGURER).customizes(0).effect(new Authentication(mechanism)));
        g.from(HTTP).on(SpringSecurity.HTTP_CONFIGURERS).opens(CONFIGURER).customizes(0).effect(call -> new Configure(call.name()));
        g.from(HTTP).on(SpringSecurity.ADD_FILTER_BEFORE).stays(HTTP).effect(call -> addFilter(FilterPosition.BEFORE, call));
        g.from(HTTP).on(SpringSecurity.ADD_FILTER_AFTER).stays(HTTP).effect(call -> addFilter(FilterPosition.AFTER, call));
        g.from(HTTP).on(SpringSecurity.ADD_FILTER_AT).stays(HTTP).effect(call -> addFilter(FilterPosition.AT, call));
        g.from(HTTP).on(SpringSecurity.ADD_FILTER).stays(HTTP).effect(call -> addFilter(FilterPosition.OWN_ORDER, call));
        g.from(HTTP).on(SpringSecurity.WITH_CUSTOMIZER).opens(CONFIGURER).customizes(1).effect(HttpSecurityGrammar::customDsl);
        g.from(HTTP).on(SpringSecurity.WITH).stays(HTTP).effect(HttpSecurityGrammar::customDsl);
        g.from(HTTP).on(SpringSecurity.APPLY).opens(CONFIGURER).effect(HttpSecurityGrammar::customDsl);
        g.from(HTTP).on(SpringSecurity.BUILD).ends();

        // The URL rules.
        g.from(URLS).on(SpringSecurity.ANT_MATCHERS).stays(RULE).effect(call -> match(MatcherKind.ANT, call));
        g.from(URLS).on(SpringSecurity.MVC_MATCHERS).stays(RULE).effect(call -> match(MatcherKind.MVC, call));
        g.from(URLS).on(SpringSecurity.REGEX_MATCHERS).stays(RULE).effect(call -> match(MatcherKind.REGEX, call));
        g.from(URLS).on(SpringSecurity.REQUEST_MATCHERS).stays(RULE).effect(HttpSecurityGrammar::requestMatch);
        g.from(URLS).on(SpringSecurity.DISPATCHER_TYPE_MATCHERS).stays(RULE).effect(call -> match(MatcherKind.DISPATCHER_TYPE, call));
        g.from(URLS).on(SpringSecurity.ANY_REQUEST).stays(RULE).effect(new AnyRequest());
        g.from(URLS).on(SpringSecurity.AND).closes();
        g.from(RULE).on(SpringSecurity.ACCESS_RULES).stays(URLS).effect(HttpSecurityGrammar::access);
        g.from(NEGATED).on(SpringSecurity.ACCESS_RULES).stays(URLS).effect(call -> new Not(access(call)));
        for (MethodSym not : List.of(SpringSecurity.EXPRESSION_NOT, SpringSecurity.MANAGER_NOT)) {
            g.from(RULE).on(not).stays(NEGATED);
            g.from(NEGATED).on(not).stays(NEGATED);
        }
        g.from(RULE).on(SpringSecurity.HAS_VARIABLE).stays(VARIABLE);
        g.from(NEGATED).on(SpringSecurity.HAS_VARIABLE).stays(NEGATED_VARIABLE);
        g.from(VARIABLE).on(SpringSecurity.VARIABLE_EQUAL_TO).stays(URLS).effect(HttpSecurityGrammar::variable);
        g.from(NEGATED_VARIABLE).on(SpringSecurity.VARIABLE_EQUAL_TO).stays(URLS).effect(call -> new Not(variable(call)));
        // 5.x: servletPath(..) on mvcMatchers(..)'s result modifies the matchers before it; their rule follows.
        g.from(RULE).on(SpringSecurity.SERVLET_PATH).stays(RULE).effect(HttpSecurityGrammar::servletPath);

        // A chain's own matchers.
        g.from(MATCHERS).on(SpringSecurity.ANT_MATCHERS).stays(MATCHERS).effect(call -> securityMatcher(match(MatcherKind.ANT, call)));
        g.from(MATCHERS).on(SpringSecurity.MVC_MATCHERS).stays(MATCHERS).effect(call -> securityMatcher(match(MatcherKind.MVC, call)));
        g.from(MATCHERS).on(SpringSecurity.REGEX_MATCHERS).stays(MATCHERS).effect(call -> securityMatcher(match(MatcherKind.REGEX, call)));
        g.from(MATCHERS).on(SpringSecurity.REQUEST_MATCHERS).stays(MATCHERS).effect(call -> securityMatcher(requestMatch(call)));
        g.from(MATCHERS).on(SpringSecurity.DISPATCHER_TYPE_MATCHERS).stays(MATCHERS)
                .effect(call -> securityMatcher(match(MatcherKind.DISPATCHER_TYPE, call)));
        // anyRequest() adds a matcher of every request to the chain's.
        g.from(MATCHERS).on(SpringSecurity.ANY_REQUEST).stays(MATCHERS)
                .effect(call -> new SecurityMatcher(MatcherKind.ANY_REQUEST, Optional.empty(), List.of(), Optional.empty()));
        g.from(MATCHERS).on(SpringSecurity.SERVLET_PATH).stays(MATCHERS).effect(HttpSecurityGrammar::servletPath);
        g.from(MATCHERS).on(SpringSecurity.AND).closes();

        // Configurers: disable(), an authentication mechanism's settings, a resource server's token format.
        g.from(CONFIGURER).on(SpringSecurity.DISABLE).closes().effect(new Disable());
        g.from(CONFIGURER).on(SpringSecurity.AND).closes();
        g.from(CONFIGURER).on(SpringSecurity.RESOURCE_SERVER_JWT).opens(CONFIGURER).customizes(0).effect(new BearerToken(TokenFormat.JWT));
        g.from(CONFIGURER).on(SpringSecurity.RESOURCE_SERVER_OPAQUE_TOKEN).opens(CONFIGURER).customizes(0)
                .effect(new BearerToken(TokenFormat.OPAQUE));
        g.from(CONFIGURER).on(SpringSecurity.AUTHENTICATION_SETTINGS).stays(CONFIGURER).effect(call -> new Setting(call.name(), call.spread(),
                call.arg(0).flatMap(first -> Readings.typeOf(first, call.invocation().site()))));

        // WebSecurity: what no chain sees.
        g.from(WEB).on(SpringSecurity.IGNORING).opens(IGNORED);
        g.from(IGNORED).on(SpringSecurity.ANT_MATCHERS).stays(IGNORED).effect(call -> ignore(match(MatcherKind.ANT, call)));
        g.from(IGNORED).on(SpringSecurity.MVC_MATCHERS).stays(IGNORED).effect(call -> ignore(match(MatcherKind.MVC, call)));
        g.from(IGNORED).on(SpringSecurity.REGEX_MATCHERS).stays(IGNORED).effect(call -> ignore(match(MatcherKind.REGEX, call)));
        g.from(IGNORED).on(SpringSecurity.REQUEST_MATCHERS).stays(IGNORED).effect(call -> ignore(requestMatch(call)));
        g.from(IGNORED).on(SpringSecurity.DISPATCHER_TYPE_MATCHERS).stays(IGNORED).effect(call -> ignore(match(MatcherKind.DISPATCHER_TYPE, call)));
        g.from(IGNORED).on(SpringSecurity.SERVLET_PATH).stays(IGNORED).effect(HttpSecurityGrammar::servletPath);
        g.from(IGNORED).on(SpringSecurity.IGNORING_AND).closes();

        return g.unrecognised(state -> switch (state) {
            case HTTP, CONFIGURER -> Unrecognised.keepSelf(Unrecognised.nestedOpaque(HTTP, CONFIGURER));
            case WEB -> Unrecognised.keepSelf(Unrecognised.nestedOpaque(WEB));
            case MATCHERS -> Unrecognised.keepSelf(Unrecognised.opaque(MATCHERS));
            case IGNORED -> Unrecognised.keepSelf(Unrecognised.opaque(IGNORED));
            case URLS, RULE, VARIABLE -> Unrecognised.opaque(URLS, RULE);
            case NEGATED, NEGATED_VARIABLE -> Unrecognised.opaque(URLS, NEGATED);
        }).searchesFunctions().build();
    }

    /** Each authentication mechanism's configurer method. */
    private static Map<Mechanism, MethodSym> mechanisms() {
        Map<Mechanism, MethodSym> mechanisms = new EnumMap<>(Mechanism.class);
        mechanisms.put(Mechanism.FORM_LOGIN, SpringSecurity.FORM_LOGIN);
        mechanisms.put(Mechanism.HTTP_BASIC, SpringSecurity.HTTP_BASIC);
        mechanisms.put(Mechanism.OAUTH2_RESOURCE_SERVER, SpringSecurity.OAUTH2_RESOURCE_SERVER);
        mechanisms.put(Mechanism.OAUTH2_LOGIN, SpringSecurity.OAUTH2_LOGIN);
        mechanisms.put(Mechanism.SAML2_LOGIN, SpringSecurity.SAML2_LOGIN);
        mechanisms.put(Mechanism.X509, SpringSecurity.X509);
        mechanisms.put(Mechanism.REMEMBER_ME, SpringSecurity.REMEMBER_ME);
        mechanisms.put(Mechanism.ONE_TIME_TOKEN_LOGIN, SpringSecurity.ONE_TIME_TOKEN_LOGIN);
        mechanisms.put(Mechanism.WEB_AUTHN, SpringSecurity.WEB_AUTHN);
        return Collections.unmodifiableMap(mechanisms);
    }

    /**
     * An access rule: its method, and its arguments (varargs spread). {@code access(AuthorizationManager)}'s argument is
     * read as a tree as well; {@code access(String)}'s is a SpEL expression.
     */
    private static Access access(Call call) {
        boolean manager = call.name().equals("access") && call.parameterIs(0, SpringSecurity.AUTHORIZATION_MANAGER);
        return new Access(call.name(), call.spread(), manager ? call.arg(0).map(ManagerReading::servlet) : Optional.empty());
    }

    /** {@code hasVariable(name).equalTo(f)}: the rule {@code hasVariable}, with the name and the function. */
    private static Access variable(Call call) {
        Val name = call.invocation().receiver().flatMap(HttpSecurityGrammar::hasVariableName)
                .orElse(new Val.Opaque("hasVariable's name", new TreeSet<>()));
        List<Val> args = new ArrayList<>(List.of(name));
        args.addAll(call.spread());
        return new Access("hasVariable", args);
    }

    /** The name passed to the {@code hasVariable(..)} call whose result {@code equalTo} is called on. */
    private static Optional<Val> hasVariableName(Val receiver) {
        return receiver instanceof Val.Call made && !made.args().isEmpty() ? Optional.of(made.args().getFirst()) : Optional.empty();
    }

    /** A matcher of a method family, with the HTTP method its first argument may name, and its patterns (varargs spread). */
    private static Match match(MatcherKind kind, Call call) {
        boolean limited = call.parameterIs(0, SpringFramework.HTTP_METHOD);
        return new Match(kind, limited ? call.arg(0) : Optional.empty(), call.spread(limited ? 1 : 0));
    }

    /**
     * {@code requestMatchers(..)}: patterns (Strings, or only an HTTP method) are {@link MatcherKind#REQUEST}, Security's
     * choice; {@code RequestMatcher}s are read for what they were built as.
     */
    private static Match requestMatch(Call call) {
        if (givesMatchers(call)) {
            RequestMatcherReading.Read read = RequestMatcherReading.all(call.spread(), call.invocation().site());
            return new Match(read.kind(), read.httpMethod(), read.patterns(), read.type(), call.spread());
        }
        return match(MatcherKind.REQUEST, call);
    }

    /** {@code securityMatcher(..)} (5.x: {@code requestMatcher(..)} too): patterns, or a {@code RequestMatcher}. */
    private static SecurityMatcher securityMatcher(Call call) {
        return securityMatcher(requestMatch(call));
    }

    private static SecurityMatcher securityMatcher(Match read) {
        return new SecurityMatcher(read.matcher(), read.httpMethod(), read.patterns(), read.matcherType(), read.matchers());
    }

    private static Ignore ignore(Match match) {
        return new Ignore(match.matcher(), match.httpMethod(), match.patterns(), match.matcherType(), match.matchers());
    }

    /** {@code servletPath(path)} on {@code mvcMatchers(..)}'s result: a modifier of the matchers its receiver built. */
    private static ServletPath servletPath(Call call) {
        return new ServletPath(call.args().getFirst());
    }

    /** Whether the call's last parameter takes {@code RequestMatcher}s rather than patterns or an HTTP method. */
    private static boolean givesMatchers(Call call) {
        List<JvmType> parameters = JvmType.parameters(call.invocation().method().descriptor());
        if (parameters.isEmpty()) {
            return false;
        }
        JvmType last = parameters.getLast() instanceof JvmType.Array array ? array.component() : parameters.getLast();
        return last instanceof JvmType.Reference reference && Readings.is(reference.name(), SpringSecurity.REQUEST_MATCHER);
    }

    /** {@code addFilterBefore(filter, Anchor.class)} and the like; {@code addFilter(filter)} has no anchor. */
    private static AddFilter addFilter(FilterPosition position, Call call) {
        Val filter = call.args().getFirst();
        return new AddFilter(position, filter, position == FilterPosition.OWN_ORDER ? Optional.empty() : call.arg(1),
                Readings.typeOf(filter, call.invocation().site()));
    }

    /** {@code with(dsl, customizer)}, {@code with(dsl)}, {@code apply(dsl)}: the configurer applied, and its class. */
    private static CustomDsl customDsl(Call call) {
        Val dsl = call.args().getFirst();
        return new CustomDsl(dsl, Readings.typeOf(dsl, call.invocation().site()));
    }
}
