package dev.crain.bjteprobe.spring.grammar;

import static org.assertj.core.api.Assertions.assertThat;

import dev.crain.bjteprobe.code.JvmType;
import dev.crain.bjteprobe.code.MethodRef;
import dev.crain.bjteprobe.code.TypeName;
import dev.crain.bjteprobe.code.ir.FieldRef;
import dev.crain.bjteprobe.dataflow.Site;
import dev.crain.bjteprobe.dataflow.Val;
import dev.crain.bjteprobe.spring.grammar.RoutePredicate.Accept;
import dev.crain.bjteprobe.spring.grammar.RoutePredicate.All;
import dev.crain.bjteprobe.spring.grammar.RoutePredicate.And;
import dev.crain.bjteprobe.spring.grammar.RoutePredicate.ContentType;
import dev.crain.bjteprobe.spring.grammar.RoutePredicate.Headers;
import dev.crain.bjteprobe.spring.grammar.RoutePredicate.Not;
import dev.crain.bjteprobe.spring.grammar.RoutePredicate.Or;
import dev.crain.bjteprobe.spring.grammar.RoutePredicate.Param;
import dev.crain.bjteprobe.spring.grammar.RoutePredicate.Path;
import dev.crain.bjteprobe.spring.grammar.RoutePredicate.Unread;
import dev.crain.bjteprobe.spring.grammar.RoutePredicate.Verb;
import dev.crain.bjteprobe.spring.grammar.RoutePredicate.Version;
import dev.crain.bjteprobe.spring.vocabulary.SpringWebFn;
import java.util.List;
import java.util.Optional;
import java.util.TreeMap;
import org.junit.jupiter.api.Test;

/** Reading a router function's {@code RequestPredicate} from its value: each factory, each combinator, and what isn't one. */
class RoutePredicateTest {
    private static final String MVC = "org.springframework.web.servlet.function.";
    private static final String WEBFLUX = "org.springframework.web.reactive.function.server.";
    private static final Site SITE = new Site(MethodRef.of(TypeName.of("app.Routes"), "routes", "()V"), 0, 1);

    /** {@code RequestPredicates.name(args)} on {@code pkg}'s stack. */
    private static Val.Call factory(String pkg, String name, Val... args) {
        return new Val.Call(MethodRef.of(TypeName.of(pkg + "RequestPredicates"), name, "()L" + pkg.replace('.', '/') + "RequestPredicate;"),
                Optional.empty(), List.of(args), SITE);
    }

    /** {@code receiver.name(args)} on a {@code RequestPredicate}. */
    private static Val.Call combine(String pkg, Val receiver, String name, Val... args) {
        return new Val.Call(MethodRef.of(TypeName.of(pkg + "RequestPredicate"), name, "()L" + pkg.replace('.', '/') + "RequestPredicate;"),
                Optional.of(receiver), List.of(args), SITE);
    }

    private static Val.Static constant(String owner, String name) {
        TypeName type = TypeName.of(owner);
        return new Val.Static(new FieldRef(type, name, JvmType.of(type)));
    }

    private static Val.ArrayOf array(Val... elements) {
        TreeMap<Integer, Val> stored = new TreeMap<>();
        for (int i = 0; i < elements.length; i++) {
            stored.put(i, elements[i]);
        }
        return new Val.ArrayOf(JvmType.of(TypeName.of("org.springframework.http.MediaType")), SITE, stored, Optional.empty());
    }

    @Test
    void factoriesAreLeaves() {
        assertThat(RoutePredicate.read(factory(MVC, "all"), SpringWebFn.MVC)).isEqualTo(new All());
        assertThat(RoutePredicate.read(factory(MVC, "path", Val.Const.of("/a/**")), SpringWebFn.MVC)).isEqualTo(new Path(Val.Const.of("/a/**")));
        assertThat(RoutePredicate.read(factory(MVC, "GET", Val.Const.of("/a")), SpringWebFn.MVC))
                .isEqualTo(new Verb("GET", Optional.of(Val.Const.of("/a"))));
        assertThat(RoutePredicate.read(factory(MVC, "method", constant("org.springframework.http.HttpMethod", "DELETE")), SpringWebFn.MVC))
                .isEqualTo(new Verb("DELETE", Optional.empty()));
        Val json = constant("org.springframework.http.MediaType", "APPLICATION_JSON");
        assertThat(RoutePredicate.read(factory(MVC, "accept", array(json)), SpringWebFn.MVC)).isEqualTo(new Accept(List.of(json)));
        assertThat(RoutePredicate.read(factory(MVC, "contentType", array(json)), SpringWebFn.MVC)).isEqualTo(new ContentType(List.of(json)));
        assertThat(RoutePredicate.read(factory(MVC, "param", Val.Const.of("q"), Val.Const.of("all")), SpringWebFn.MVC))
                .isEqualTo(new Param("param", Val.Const.of("q"), Val.Const.of("all")));
        Val test = new Val.Param(1, Optional.of("test"));
        assertThat(RoutePredicate.read(factory(MVC, "headers", test), SpringWebFn.MVC)).isEqualTo(new Headers(test));
        assertThat(RoutePredicate.read(factory(MVC, "version", Val.Const.of("1.1")), SpringWebFn.MVC)).isEqualTo(new Version(Val.Const.of("1.1")));
    }

    @Test
    void theStacksNameTheirParameterPredicateApart() {
        // WebFlux's is queryParam; MVC's param. A predicate of the other stack's package isn't this stack's.
        assertThat(RoutePredicate.read(factory(WEBFLUX, "queryParam", Val.Const.of("q"), Val.Const.of("all")), SpringWebFn.WEBFLUX))
                .isEqualTo(new Param("queryParam", Val.Const.of("q"), Val.Const.of("all")));
        assertThat(RoutePredicate.read(factory(WEBFLUX, "param", Val.Const.of("q"), Val.Const.of("all")), SpringWebFn.WEBFLUX))
                .isInstanceOf(Unread.class);
        assertThat(RoutePredicate.read(factory(MVC, "GET", Val.Const.of("/a")), SpringWebFn.WEBFLUX)).isInstanceOf(Unread.class);
    }

    @Test
    void combinatorsAreNodes() {
        Val.Call get = factory(MVC, "GET", Val.Const.of("/a"));
        Val.Call json = factory(MVC, "accept", array(constant("org.springframework.http.MediaType", "APPLICATION_JSON")));
        Val.Call internal = factory(MVC, "path", Val.Const.of("/internal/**"));
        RoutePredicate and = RoutePredicate.read(combine(MVC, get, "and", json), SpringWebFn.MVC);
        assertThat(and).isInstanceOf(And.class);
        assertThat(and.render()).isEqualTo("GET(\"/a\").and(accept(MediaType.APPLICATION_JSON))");
        RoutePredicate or = RoutePredicate.read(combine(MVC, get, "or", factory(MVC, "POST", Val.Const.of("/b"))), SpringWebFn.MVC);
        assertThat(or).isInstanceOf(Or.class);
        assertThat(or.methodNames()).containsExactly("GET", "POST");
        assertThat(or.patterns()).containsExactly(Val.Const.of("/a"), Val.Const.of("/b"));
        RoutePredicate not = RoutePredicate.read(combine(MVC, internal, "negate"), SpringWebFn.MVC);
        assertThat(not).isEqualTo(new Not(new Path(Val.Const.of("/internal/**"))));
        assertThat(not.render()).isEqualTo("path(\"/internal/**\").negate()");
        RoutePredicate nested = RoutePredicate.read(combine(MVC, combine(MVC, internal, "negate"), "and",
                factory(MVC, "method", constant("org.springframework.http.HttpMethod", "DELETE"))), SpringWebFn.MVC);
        assertThat(nested.render()).isEqualTo("path(\"/internal/**\").negate().and(method(DELETE))");
    }

    @Test
    void whatIsntAPredicateFactoryIsUnread() {
        Val field = new Val.Field(new Val.This(), new FieldRef(TypeName.of("app.Routes"), "custom", JvmType.of(TypeName.of(MVC + "RequestPredicate"))));
        assertThat(RoutePredicate.read(field, SpringWebFn.MVC)).isEqualTo(new Unread(field));
        Val.Call application = new Val.Call(MethodRef.of(TypeName.of("app.Predicates"), "admin", "()L" + MVC.replace('.', '/') + "RequestPredicate;"),
                Optional.empty(), List.of(), SITE);
        assertThat(RoutePredicate.read(application, SpringWebFn.MVC)).isEqualTo(new Unread(application));
        // An unread operand keeps the tree: and(GET("/a"), ?(field)).
        RoutePredicate partly = RoutePredicate.read(combine(MVC, factory(MVC, "GET", Val.Const.of("/a")), "and", field), SpringWebFn.MVC);
        assertThat(partly).isEqualTo(new And(new Verb("GET", Optional.of(Val.Const.of("/a"))), new Unread(field)));
        assertThat(partly.render()).startsWith("GET(\"/a\").and(?(");
        // A factory with arguments it doesn't take is no factory either.
        assertThat(RoutePredicate.read(factory(MVC, "path"), SpringWebFn.MVC)).isInstanceOf(Unread.class);
    }
}
