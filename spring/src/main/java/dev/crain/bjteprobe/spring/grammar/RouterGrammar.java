package dev.crain.bjteprobe.spring.grammar;

import static dev.crain.bjteprobe.spring.grammar.RouterState.BUILDER;
import static dev.crain.bjteprobe.spring.grammar.RouterState.ROUTER;

import dev.crain.bjteprobe.dataflow.Val;
import dev.crain.bjteprobe.dataflow.grammar.Call;
import dev.crain.bjteprobe.dataflow.grammar.Grammar;
import dev.crain.bjteprobe.dataflow.grammar.Unrecognised;
import dev.crain.bjteprobe.spring.grammar.RouterEffect.Add;
import dev.crain.bjteprobe.spring.grammar.RouterEffect.Build;
import dev.crain.bjteprobe.spring.grammar.RouterEffect.Filter;
import dev.crain.bjteprobe.spring.grammar.RouterEffect.Nest;
import dev.crain.bjteprobe.spring.grammar.RouterEffect.Resources;
import dev.crain.bjteprobe.spring.grammar.RouterEffect.Route;
import dev.crain.bjteprobe.spring.grammar.RoutePredicate.And;
import dev.crain.bjteprobe.spring.grammar.RoutePredicate.Path;
import dev.crain.bjteprobe.spring.grammar.RoutePredicate.Verb;
import dev.crain.bjteprobe.spring.vocabulary.SpringWebFn;
import java.util.List;
import java.util.Optional;

/**
 * Router functions: how an application builds a {@code RouterFunction}, servlet ({@link #WEBMVC}, {@code webMvcFn},
 * WebMvc.fn) and reactive ({@link #WEBFLUX}, {@code webFluxFn}, WebFlux.fn): two grammars of one family
 * ({@link RouterEffect}), built by one method from each stack's vocabulary ({@link SpringWebFn}), since the two DSLs
 * have the same methods in packages of their own. Framework 5.3 to 7.1; the Kotlin router DSL isn't read.
 *
 * <ul>
 *   <li><b>The builder:</b> {@code RouterFunctions.route()} starts one ({@link RouterState#BUILDER}). The method
 *       shortcuts ({@code GET}, ..., {@code OPTIONS}, each with a pattern, a predicate, both or neither) and
 *       {@code route(predicate, handler)} are {@code Route}s; {@code add(router)} an {@code Add};
 *       {@code nest(predicate, ..)} and {@code path(pattern, ..)} a {@code Nest}, whose lambda is followed with the
 *       builder as its parameter (a {@code Consumer<Builder>}), or for the router it returns (a
 *       {@code Supplier<RouterFunction>}); {@code filter}, {@code before}, {@code after} and {@code onError} a
 *       {@code Filter}, read past; {@code build()} a {@code Build}, whose result is the router function.</li>
 *   <li><b>The static forms:</b> {@code route(predicate, handler)} and {@code nest(predicate, router)} start a
 *       {@link RouterState#ROUTER}; {@code andRoute}, {@code and}, {@code andOther}, {@code andNest} and {@code filter}
 *       add to it. A router function the application is given (a bean method's parameter) enters as a ROUTER too.</li>
 *   <li><b>Predicates</b> are arguments, read as trees ({@link RoutePredicate}).</li>
 * </ul>
 *
 * <p>Calls a state doesn't recognise ({@code withAttribute}, {@code withAttributes}) keep the state when they return
 * the builder or router function, as these do, and otherwise drop the value (keepSelf, else drop): a call that returns
 * something else ({@code route(request)}'s {@code Optional}) has left the DSL.
 *
 * <p>Only methods whose signature names a router function or its builder are traced ({@link TraceGrammar#tracing}): a
 * bean method returning a {@code RouterFunction}, a helper given a builder, a {@code nest} lambda. So a scan with no
 * router function pays nothing for these grammars. Not handled: a router built in a method whose signature names
 * neither (a static initialiser) isn't traced, and a bean returning it is unread.
 */
public final class RouterGrammar {
    public static final TraceGrammar<RouterState, RouterEffect> WEBMVC = TraceGrammar.of(grammar("webMvcFn", SpringWebFn.MVC),
            List.of(SpringWebFn.MVC.routerFunction, SpringWebFn.MVC.builder));
    public static final TraceGrammar<RouterState, RouterEffect> WEBFLUX = TraceGrammar.of(grammar("webFluxFn", SpringWebFn.WEBFLUX),
            List.of(SpringWebFn.WEBFLUX.routerFunction, SpringWebFn.WEBFLUX.builder));

    private RouterGrammar() {
    }

    /** The stack's vocabulary of {@code grammar}: {@link SpringWebFn#MVC} for {@link #WEBMVC}, {@link SpringWebFn#WEBFLUX} for {@link #WEBFLUX}. */
    public static SpringWebFn vocabulary(Grammar<?, ?> grammar) {
        return grammar.name().equals(WEBFLUX.name()) ? SpringWebFn.WEBFLUX : SpringWebFn.MVC;
    }

    private static Grammar<RouterState, RouterEffect> grammar(String name, SpringWebFn fn) {
        Grammar.Builder<RouterState, RouterEffect> g = Grammar.builder(name, RouterState.class, RouterEffect.class);
        g.root(fn.builder, BUILDER);
        g.root(fn.routerFunction, ROUTER);

        // The static entry points: route() is spelled with its parameters, so it comes first and isn't route(p, h).
        g.factory().on(fn.routeBuilder).stays(BUILDER);
        g.factory().on(fn.route).stays(ROUTER).effect(call -> route(fn, call));
        g.factory().on(fn.nest).stays(ROUTER).effect(call -> nest(fn, call));
        g.factory().on(fn.resources).stays(ROUTER).effect(call -> new Resources(call.name(), call.spread()));

        // The builder.
        g.from(BUILDER).on(fn.builderVerbs).stays(BUILDER).effect(call -> verb(fn, call));
        g.from(BUILDER).on(fn.builderRoute).stays(BUILDER).effect(call -> route(fn, call));
        g.from(BUILDER).on(fn.builderAdd).stays(BUILDER).effect(call -> new Add(call.args().getFirst()));
        g.from(BUILDER).on(fn.builderNest).stays(BUILDER).customizes(1).effect(call -> nest(fn, call));
        g.from(BUILDER).on(fn.builderPath).stays(BUILDER).customizes(1)
                .effect(call -> new Nest(new Path(call.args().getFirst()), call.args().get(1)));
        g.from(BUILDER).on(fn.builderFilters).stays(BUILDER).effect(call -> new Filter(call.name(), call.args()));
        g.from(BUILDER).on(fn.builderResources).stays(BUILDER).effect(call -> new Resources(call.name(), call.spread()));
        g.from(BUILDER).on(fn.build).stays(ROUTER).effect(new Build());

        // A router function.
        g.from(ROUTER).on(fn.andRoute).stays(ROUTER).effect(call -> route(fn, call));
        g.from(ROUTER).on(fn.and).stays(ROUTER).effect(call -> new Add(call.args().getFirst()));
        g.from(ROUTER).on(fn.andNest).stays(ROUTER).effect(call -> nest(fn, call));
        g.from(ROUTER).on(fn.routerFilter).stays(ROUTER).effect(call -> new Filter(call.name(), call.args()));

        return g.unrecognised(state -> Unrecognised.<RouterState>keepSelf(Unrecognised.drop())).build();
    }

    /** {@code route(predicate, handler)}, on {@code RouterFunctions}, the builder, or {@code andRoute}. */
    private static Route route(SpringWebFn fn, Call call) {
        return new Route(RoutePredicate.read(call.args().getFirst(), fn), call.args().get(1));
    }

    /** {@code nest(predicate, router | lambda)}, static, the builder's, or {@code andNest}. */
    private static Nest nest(SpringWebFn fn, Call call) {
        return new Nest(RoutePredicate.read(call.args().getFirst(), fn), call.args().get(1));
    }

    /**
     * A builder's method shortcut: {@code GET(handler)} is {@code method(GET)}, {@code GET(pattern, handler)}
     * {@code GET(pattern)}, {@code GET(predicate, handler)} {@code method(GET).and(predicate)} and
     * {@code GET(pattern, predicate, handler)} {@code GET(pattern).and(predicate)}, as {@code RouterFunctionBuilder} has
     * them (5.3.31, 6.2.19, 7.1.0). The handler is the last argument; a pattern is the {@code String} one.
     */
    private static Route verb(SpringWebFn fn, Call call) {
        List<Val> args = call.args();
        Val handler = args.getLast();
        Optional<Val> pattern = Optional.empty();
        Optional<Val> predicate = Optional.empty();
        for (int i = 0; i < args.size() - 1; i++) {
            if (call.parameterIs(i, fn.requestPredicate)) {
                predicate = Optional.of(args.get(i));
            } else {
                pattern = Optional.of(args.get(i));
            }
        }
        RoutePredicate verb = new Verb(call.name(), pattern);
        RoutePredicate read = predicate.map(value -> RoutePredicate.read(value, fn)).orElse(null);
        return new Route(read == null ? verb : new And(verb, read), handler);
    }
}
