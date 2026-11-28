package dev.crain.bjteprobe.spring.web;

import static dev.crain.bjteprobe.query.dsl.Dsl.from;
import static org.assertj.core.api.Assertions.assertThat;

import dev.crain.bjteprobe.code.MethodRef;
import dev.crain.bjteprobe.code.TypeName;
import dev.crain.bjteprobe.codequery.CodeTypes;
import dev.crain.bjteprobe.codequery.Parameter;
import dev.crain.bjteprobe.core.Tri;
import dev.crain.bjteprobe.query.Queries;
import dev.crain.bjteprobe.query.dsl.Query;
import dev.crain.bjteprobe.query.dsl.Row3;
import dev.crain.bjteprobe.query.dsl.Var;
import dev.crain.bjteprobe.spring.FixtureScan;
import dev.crain.bjteprobe.spring.beans.BeanFacts;
import dev.crain.bjteprobe.spring.beans.Injection;
import dev.crain.bjteprobe.spring.environment.ConfigFacts;
import dev.crain.bjteprobe.spring.environment.PlaceholderKey;
import dev.crain.bjteprobe.spring.environment.Property;
import dev.crain.bjteprobe.spring.web.Bindings.Binding;
import dev.crain.bjteprobe.spring.web.PathDialect.Kind;
import dev.crain.bjteprobe.spring.web.PathMatching.MatchingBasis;
import dev.crain.bjteprobe.spring.web.PathMatching.MvcPathMatching;
import dev.crain.bjteprobe.testkit.Fixture;
import dev.crain.bjteprobe.testkit.FixtureSource;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.params.ParameterizedTest;

/** spring.web's and spring.environment's new names in Java: the same trees and results as the text. */
class WebJavaTest {
    private FixtureScan scan;

    @AfterEach
    void close() {
        if (scan != null) {
            scan.close();
        }
    }

    /** The relaxed-name join: a placeholder's key reaches the config entries of its name in any spelling. */
    @ParameterizedTest
    @FixtureSource
    void javaJoinsPlaceholdersToPropertiesAsTextDoes(Fixture fixture) {
        scan = FixtureScan.of(fixture, true);
        Var<Injection> i = BeanFacts.INJECTION.as("i");
        Var<PlaceholderKey> k = i.get(PlaceholderKey.PLACEHOLDERS).as("k");
        Var<Property> p = ConfigFacts.PROPERTY.as("p");
        Query<Row3<String, String, String>> joined = from(i, k, p).where(k.get(PlaceholderKey.NAME).eq(p.get(Property.NAME)))
                .select(i.get(Injection.MEMBER), k.get(PlaceholderKey.TEXT), p.get(Property.KEY));
        assertSame(joined, "with domain spring { from injection i, i.placeholders k, property p where k.name == p.name "
                + "select i.member, k.text, p.key }");
        assertThat(joined.rows(scan.scan())).isNotEmpty();
    }

    /** The MVC path-matching version fact, read through the dialect. */
    @ParameterizedTest
    @FixtureSource
    void javaReadsTheMvcDialectAsTextDoes(Fixture fixture) {
        scan = FixtureScan.of(fixture, true);
        Var<MvcPathMatching> m = PathMatching.MVC_PATH_MATCHING.as("m");
        Query<Row3<Kind, Tri, MatchingBasis>> dialect = from(m).select(m.get(MvcPathMatching.DIALECT).get(PathDialect.KIND),
                m.get(MvcPathMatching.DIALECT).get(PathDialect.TRAILING_SLASH), m.get(MvcPathMatching.BASIS));
        assertSame(dialect, "with domain spring { from mvcPathMatching m select m.dialect.kind, m.dialect.trailingSlash, m.basis }");
        assertThat(dialect.rows(scan.scan())).isNotEmpty();
    }

    /** Handlers, their bindings, bodies and placeholders: the same trees and results as the text. */
    @ParameterizedTest
    @FixtureSource
    void javaReadsHandlersAsTextDoes(Fixture fixture) {
        scan = FixtureScan.of(fixture, true);
        Var<Handler> h = Handlers.HANDLER.as("h");
        Var<Parameter> p = h.get(Handler.METHOD).get(CodeTypes.PARAMETERS).as("p");
        Query<Row3<MethodRef, RequestPattern, Binding>> bound = from(h, p)
                .where(Responses.WRITES_BODY.call(h).and(Bindings.BINDING.call(p).eq(Binding.PATH_VARIABLE)))
                .select(h.get(Handler.METHOD), h.get(Handler.REQUEST), Bindings.BINDING.call(p));
        assertSame(bound, "with domain spring { from handler h, h.method.parameters p where writesBody(h) and binding(p) == \"PATH_VARIABLE\""
                + " select h.method, h.request, binding(p) }");
        assertThat(bound.rows(scan.scan())).isNotEmpty();
        Query<Row3<List<String>, RequestPattern, TypeName>> resolved = from(h).where(h.get(Handler.REQUEST).get(RequestPattern.EXACT).not())
                .select(h.get(Handler.PATTERNS), Handlers.RESOLVE_PLACEHOLDERS.call(h.get(Handler.REQUEST)), Responses.RESPONSE_TYPE.call(h));
        assertSame(resolved, "with domain spring { from handler h where not h.request.exact"
                + " select h.patterns, resolvePlaceholders(h.request), responseType(h) }");
        // The two placeholder mappings, and RouterConfig's negated route (FUNCTIONAL), whose path is a hole past its start.
        assertThat(resolved.rows(scan.scan())).hasSize(3);
    }

    private void assertSame(Query<?> query, String text) {
        assertThat(query.document()).isEqualTo(Queries.parse(text));
        assertThat(Queries.parse(query.toText())).isEqualTo(query.document());
        assertThat(query.evaluate(scan.scan()).render()).isEqualTo(Queries.run("t", text, scan.scan()).results().getLast().render());
    }
}
