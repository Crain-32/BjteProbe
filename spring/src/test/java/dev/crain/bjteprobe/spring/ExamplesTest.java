package dev.crain.bjteprobe.spring;

import static dev.crain.bjteprobe.query.dsl.Def1.def;
import static dev.crain.bjteprobe.query.dsl.Def1.param;
import static dev.crain.bjteprobe.query.dsl.Dsl.exists;
import static dev.crain.bjteprobe.query.dsl.Dsl.from;
import static dev.crain.bjteprobe.spring.beans.BeanFacts.BEAN;
import static dev.crain.bjteprobe.spring.beans.BeanFacts.enabled;
import static dev.crain.bjteprobe.spring.environment.ConfigAssumptions.configClosed;
import static dev.crain.bjteprobe.spring.environment.ConfigAssumptions.profiles;
import static org.assertj.core.api.Assertions.assertThat;

import dev.crain.bjteprobe.code.TypeName;
import dev.crain.bjteprobe.code.ir.FieldRef;
import dev.crain.bjteprobe.codequery.CodeFacts;
import dev.crain.bjteprobe.codequery.CodeTypes;
import dev.crain.bjteprobe.core.Location;
import dev.crain.bjteprobe.core.Symbol.TypeSym;
import dev.crain.bjteprobe.core.Tri;
import dev.crain.bjteprobe.query.Queries;
import dev.crain.bjteprobe.query.dsl.Def;
import dev.crain.bjteprobe.query.dsl.Def1;
import dev.crain.bjteprobe.query.dsl.Exists1;
import dev.crain.bjteprobe.query.dsl.Query;
import dev.crain.bjteprobe.query.dsl.Row1;
import dev.crain.bjteprobe.query.dsl.Row2;
import dev.crain.bjteprobe.query.dsl.Row3;
import dev.crain.bjteprobe.query.dsl.Var;
import dev.crain.bjteprobe.query.schema.Builtins;
import dev.crain.bjteprobe.query.text.Printer;
import dev.crain.bjteprobe.spring.beans.Bean;
import dev.crain.bjteprobe.spring.beans.BeanFacts;
import dev.crain.bjteprobe.spring.vocabulary.SpringFramework;
import dev.crain.bjteprobe.testkit.Fixture;
import dev.crain.bjteprobe.testkit.FixtureSource;
import dev.crain.bjteprobe.testkit.Golden;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.params.ParameterizedTest;

/** The design doc's examples: a query file with a golden per generation, and the Java DSL agreeing with text. */
class ExamplesTest {
    static final Def1<TypeSym, Bean> ANNOTATED_WITH = def("annotatedWith", param("a", Builtins.ANNOTATION), a -> {
        Var<Bean> b = BEAN.as("b");
        return from(b).where(b.get(Bean.CLASS).has(a)).select(b);
    });

    private FixtureScan scan;

    @AfterEach
    void close() {
        if (scan != null) {
            scan.close();
        }
    }

    @ParameterizedTest
    @FixtureSource
    void examplesMatchGolden(Fixture fixture) {
        scan = FixtureScan.of(fixture, true);
        Golden.assertMatches("queries/examples/" + fixture.name() + ".txt", QueryFile.run(scan, "examples.query"));
    }

    /** The design doc's examples in Java build the trees the text builds, and give the same results. */
    @ParameterizedTest
    @FixtureSource
    void javaDslMatchesText(Fixture fixture) {
        scan = FixtureScan.of(fixture, true);

        Var<Bean> b = BEAN.as("b");
        Query<Tri> named = exists(from(b).where(b.get(Bean.NAME).eq("userService")));
        assertSame(named, "with domain spring { exists bean b where b.name == \"userService\" }");

        Query<Row2<String, Location>> controllers = from(b).where(b.get(Bean.CLASS).has(SpringFramework.CONTROLLER))
                .select(b.get(Bean.NAME), b.get(Bean.SOURCE));
        assertSame(controllers, "with domain spring { from bean b where b.class has @Controller select b.name, b.source }");

        Var<Bean> c = ANNOTATED_WITH.call(SpringFramework.REST_CONTROLLER).as("c");
        Query<Row1<String>> enabledControllers = from(c).where(enabled(c)).select(c.get(Bean.NAME))
                .assuming(profiles("prod"), configClosed());
        assertSame(enabledControllers, """
                with domain spring {
                    def annotatedWith(a: Annotation) = from bean b where b.class has a select b

                    from annotatedWith(@RestController) c
                    where enabled(c)
                    select c.name
                    assuming profiles("prod"), config closed
                }
                """);
        // The verbose print lists the areas the names come from and qualifies each; has and assumptions can't be.
        assertThat(enabledControllers.toText(true)).isEqualTo("""
                with domain [spring.annotations, spring.beans, spring.environment] {
                    def annotatedWith(a: Annotation) =
                        from beans.bean b
                        where b.class has a
                        select b

                    from annotatedWith(@RestController) c
                    where beans.enabled(c)
                    select c.name
                    assuming profiles("prod"), config closed
                }
                """);
        assertThat(enabledControllers.rows(scan.scan())).extracting(row -> row.value().first()).contains("greetingController", "named");
    }

    /** A definition whose body is exists, in Java: a Bool, so a where clause calls it, as text does. */
    static final Exists1<TypeName> HAS_FIELD = Def.exists("hasField", param("t", CodeTypes.TYPE), t -> {
        Var<FieldRef> f = CodeFacts.FIELD.as("f");
        return from(f).where(f.get(CodeTypes.FIELD_OWNER).eq(t));
    });

    @ParameterizedTest
    @FixtureSource
    void javaCallsAnExistsDefinition(Fixture fixture) {
        scan = FixtureScan.of(fixture, true);
        assertThat(Printer.print(HAS_FIELD.definition())).isEqualTo("def hasField(t: Type) =\n    exists field f\n    where f.owner == t");
        Var<TypeName> t = CodeFacts.TYPE.as("t");
        Query<Row1<String>> fieldless = from(t).where(t.get(CodeTypes.PACKAGE).eq("fixture.web").and(HAS_FIELD.call(t).not()))
                .select(t.get(CodeTypes.NAME));
        assertSame(fieldless, """
                def hasField(t: Type) = exists field f where f.owner == t

                from type t where t.package == "fixture.web" and not hasField(t) select t.name
                """);
        assertThat(fieldless.rows(scan.scan())).isNotEmpty();
    }

    /**
     * Spring's bean order in Java: priorityOrdered(b) then order(b), objectClass(b), and !order(b) as the handle's
     * callOrUnknown, the same trees and results as the text.
     */
    @ParameterizedTest
    @FixtureSource
    void javaOrdersBeansAsTextDoes(Fixture fixture) {
        scan = FixtureScan.of(fixture, true);
        Var<Bean> b = BEAN.as("b");
        Query<Row3<String, TypeName, Long>> ordered = from(b).where(b.get(Bean.DECLARED_BY).get(CodeTypes.PACKAGE).eq("fixture.order"))
                .select(b.get(Bean.NAME), BeanFacts.OBJECT_CLASS.call(b), BeanFacts.ORDER.callOrUnknown(b))
                .orderedBy(BeanFacts.PRIORITY_ORDERED.call(b).then(BeanFacts.ORDER.call(b)));
        assertSame(ordered, "with domain spring { from bean b where b.declaredBy.package == \"fixture.order\" select b.name, objectClass(b), "
                + "!order(b) orderedBy priorityOrdered(b) then order(b) }");
        assertThat(ordered.rows(scan.scan())).extracting(row -> row.value().first()).startsWith("firstOfAll", "firstTask").endsWith("computedOrder");
    }

    private void assertSame(Query<?> query, String text) {
        assertThat(query.document()).isEqualTo(Queries.parse(text));
        assertThat(Queries.parse(query.toText())).isEqualTo(query.document());
        assertThat(query.evaluate(scan.scan()).render()).isEqualTo(Queries.run("t", text, scan.scan()).results().getLast().render());
    }
}
