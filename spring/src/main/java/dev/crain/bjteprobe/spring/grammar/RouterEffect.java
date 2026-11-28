package dev.crain.bjteprobe.spring.grammar;

import dev.crain.bjteprobe.code.MethodRef;
import dev.crain.bjteprobe.codequery.CodeTypes;
import dev.crain.bjteprobe.dataflow.Val;
import dev.crain.bjteprobe.dataflow.grammar.Effect;
import dev.crain.bjteprobe.query.schema.Attr;
import dev.crain.bjteprobe.query.schema.Family;
import dev.crain.bjteprobe.query.schema.ListType;
import dev.crain.bjteprobe.query.schema.Prim;
import dev.crain.bjteprobe.query.schema.Variants;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * What building a router function configures, on either web stack: the effects of the two router grammars,
 * {@link RouterGrammar#WEBMVC} ({@code webMvcFn}) and {@link RouterGrammar#WEBFLUX} ({@code webFluxFn}), two grammars of
 * one family, as the security stacks are ({@link WebSecurityEffect}).
 *
 * <p>Unlike security's, the two stacks' router DSLs have the same methods with the same meaning, in packages of their
 * own ({@link dev.crain.bjteprobe.spring.vocabulary.SpringWebFn}), so the records are shared: this interface is both
 * the family's parent and each grammar's effect type, where {@code SecurityEffect} and {@code ReactiveSecurityEffect}
 * each have their own records. A union of the two reads every attribute below bare:
 * {@code TRACE.of(RouterEffect.union(RouterGrammar.WEBMVC, RouterGrammar.WEBFLUX))}, or in text
 * {@code where s.grammar == "webMvcFn" or s.grammar == "webFluxFn"}.
 */
public sealed interface RouterEffect extends Effect {
    /**
     * A route: a builder's {@code GET("/a", handler)} (its predicate {@code GET("/a")}), {@code route(predicate, handler)},
     * {@code andRoute(predicate, handler)}; {@code GET(predicate, handler)} is {@code method(GET).and(predicate)}, and
     * {@code GET("/a", predicate, handler)} is {@code GET("/a").and(predicate)}, as Spring builds them.
     */
    record Route(RoutePredicate predicate, Val handler) implements RouterEffect {
        @Override
        public String render() {
            return kind() + "(" + predicate.render() + ", " + handlerText(handler) + ")";
        }
    }

    /**
     * A nested router: static {@code nest(predicate, router)} and {@code andNest(predicate, router)}, whose {@code body}
     * is the router function; a builder's {@code nest(predicate, ..)} and {@code path(pattern, ..)}
     * ({@code nest(path(pattern), ..)}), whose body is a {@code Consumer<Builder>} (its routes are the builder's calls in
     * it) or a {@code Supplier<RouterFunction>} (its routes are the router it returns). The predicate's path is a prefix
     * of the nested routes'.
     */
    record Nest(RoutePredicate predicate, Val body) implements RouterEffect {
        @Override
        public String render() {
            return kind() + "(" + predicate.render() + ", " + body.render() + ")";
        }
    }

    /** Another router function's routes: {@code and(router)}, {@code andOther(router)}, a builder's {@code add(router)}. */
    record Add(Val router) implements RouterEffect {
        @Override
        public String render() {
            return Effect.format(kind(), router);
        }
    }

    /**
     * A filter around routes: a builder's {@code filter}, {@code before}, {@code after} and {@code onError} (every route
     * the builder builds, whenever added), a router function's {@code filter} (every route it has). Read past: it adds
     * no route and changes none's request.
     */
    record Filter(String method, List<Val> args) implements RouterEffect {
        public Filter {
            args = List.copyOf(args);
        }

        @Override
        public String render() {
            return Effect.format(kind(), method, args);
        }
    }

    /** Static resources: {@code resources(..)} and 6.2's {@code resource(..)}. Spring's resource handler, not the application's. */
    record Resources(String method, List<Val> args) implements RouterEffect {
        public Resources {
            args = List.copyOf(args);
        }

        @Override
        public String render() {
            return Effect.format(kind(), method, args);
        }
    }

    /** A builder's {@code build()}: the router function of the routes it was given. */
    record Build() implements RouterEffect {
        @Override
        public String render() {
            return kind();
        }
    }

    /**
     * {@code Route}, {@code Nest}: the predicate, as the code chains it ({@code GET("/a").and(accept(..))}); an unread one
     * as {@code ?(value)}.
     */
    Attr<TraceStep<? extends RouterEffect>, String> PREDICATE = parent().attr("predicate", Prim.STRING,
            effect -> predicate(effect).map(RoutePredicate::render).orElse(null));
    /**
     * {@code Route}, {@code Nest}: the path patterns its predicate names, as written (before any nest's prefix); no
     * value when one isn't text the code fixes.
     */
    Attr<TraceStep<? extends RouterEffect>, List<String>> PATTERNS = parent().attr("patterns", ListType.of(Prim.STRING),
            effect -> predicate(effect).map(predicate -> Readings.texts(predicate.patterns())).orElse(null));
    /** {@code Route}, {@code Nest}: the HTTP methods its predicate names; empty for none. */
    Attr<TraceStep<? extends RouterEffect>, List<String>> HTTP_METHODS = parent().attr("httpMethods", ListType.of(Prim.STRING),
            effect -> predicate(effect).map(RoutePredicate::methodNames).orElse(null));
    /**
     * {@code Route}: the method the route runs: a method reference's target ({@code OrderHandler#get}), a lambda's own
     * method ({@code lambda$routes$0}); no value for a handler that isn't one ({@code h.method.enclosing} is the method
     * that wrote a lambda).
     */
    Attr<TraceStep<? extends RouterEffect>, MethodRef> HANDLER = parent().attr("handler", CodeTypes.METHOD,
            effect -> effect instanceof Route route && route.handler() instanceof Val.Fn fn ? fn.impl() : null);

    /** A route's or a nest's predicate; empty for the other effects. */
    private static Optional<RoutePredicate> predicate(RouterEffect effect) {
        return switch (effect) {
            case Route route -> Optional.of(Readings.recorded(route.predicate()));
            case Nest nest -> Optional.of(Readings.recorded(nest.predicate()));
            default -> Optional.empty();
        };
    }

    /** {@code OrderHandler::get} for a method reference, {@code lambda RouterConfig#lambda$routes$0} for a lambda, else the value. */
    static String handlerText(Val handler) {
        if (handler instanceof Val.Fn fn) {
            boolean lambda = fn.impl().name().startsWith("lambda$");
            return lambda ? "lambda " + fn.impl().owner().simpleName() + "#" + fn.impl().name() : fn.impl().owner().simpleName() + "::" + fn.impl().name();
        }
        return handler.render();
    }

    /** A source over the steps of {@code grammars}, typed by this parent, as {@link WebSecurityEffect#union} is. */
    @SafeVarargs
    static Variants<TraceStep<? extends RouterEffect>> union(TraceGrammar<?, ? extends RouterEffect>... grammars) {
        List<TraceGrammar<?, ? extends RouterEffect>> members = new ArrayList<>();
        for (TraceGrammar<?, ? extends RouterEffect> grammar : grammars) {
            members.add(grammar);
        }
        return parent().union(members);
    }

    /** The family of the router grammars, as the query language sees it: what {@code spring.grammar} registers. */
    static Family<TraceStep<? extends RouterEffect>> family() {
        return parent().family();
    }

    private static EffectFamily<RouterEffect> parent() {
        return EffectFamily.of(RouterEffect.class);
    }
}
