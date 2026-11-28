package dev.crain.bjteprobe.query;

import static dev.crain.bjteprobe.query.TestSchema.ITEM;
import static dev.crain.bjteprobe.query.dsl.Dsl.from;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.crain.bjteprobe.core.Scan;
import dev.crain.bjteprobe.query.TestSchema.Domains;
import dev.crain.bjteprobe.query.TestSchema.Domains.Shape;
import dev.crain.bjteprobe.query.TestSchema.Domains.Signal;
import dev.crain.bjteprobe.query.TestSchema.Item;
import dev.crain.bjteprobe.query.dsl.Query;
import dev.crain.bjteprobe.query.dsl.Settings;
import dev.crain.bjteprobe.query.dsl.Var;
import dev.crain.bjteprobe.query.eval.Checker;
import dev.crain.bjteprobe.query.eval.Result;
import dev.crain.bjteprobe.query.schema.Domain;
import dev.crain.bjteprobe.query.schema.RelationDef;
import dev.crain.bjteprobe.query.schema.Schema;
import dev.crain.bjteprobe.query.schema.SchemaProvider;
import dev.crain.bjteprobe.query.syntax.Problem;
import dev.crain.bjteprobe.query.text.Library;
import dev.crain.bjteprobe.query.text.Parsed;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/**
 * Domains: only the built-ins are in scope without {@code with domain}; a domain's names come in with it, nested
 * blocks add to it, two domains' shared name is qualified, and a Java query prints the block its handles need.
 */
class DomainsTest {
    private final Scan scan = TestSchema.scan();

    private static List<String> codes(String text) {
        return check(text, Library.NONE).problems().stream().map(Problem::code).toList();
    }

    private static Checker.Checked check(String text, Library library) {
        Parsed parsed = Queries.parse("t", text);
        assertThat(parsed.problems()).as("syntax problems").isEmpty();
        return Queries.check(parsed, Schema.installed(), Optional.empty(), library);
    }

    private List<String> column(String text) {
        Result.Table table = (Result.Table) Queries.run("t", text, scan).results().getLast();
        return table.rows().stream().map(row -> String.valueOf(row.value().getFirst())).toList();
    }

    @Test
    void aDomainsNamesNeedWithDomain() {
        assertThat(codes("from shape s select s.name")).containsExactly("UNKNOWN_RELATION");
        assertThat(column("with domain test { from shape s select s.name }")).containsExactly("triangle", "square");
        assertThat(column("with domain test.alpha { from shape s select s.name }")).containsExactly("triangle", "square");
        assertThat(codes("with domain test.beta { from shape s select s.name }")).containsExactly("UNKNOWN_RELATION");
        // The built-ins need none.
        assertThat(codes("from item i where big(i) select i")).isEmpty();
    }

    /**
     * A domain's variant or family of a type is read only where the domain is in scope, as a navigation is, and so are
     * its attributes' types; narrowing needs no domain, since the rows are the relation's. signal and its variant am
     * are built in; fm, and the family Wave both belong to, are test.beta's.
     */
    @Test
    void aDomainsVariantsAndFamiliesNeedWithDomain() {
        assertThat(codes("from signal s where s.band == \"am\" select s.carrier, s.*am.carrier")).isEmpty();
        assertThat(column("from signal s where s.band == \"fm\" select s.frequency")).containsExactly("100000");
        assertThat(check("from signal s where s.band == \"fm\" select s.channels", Library.NONE).problems().getFirst().message())
                .isEqualTo("fm's channels is in domain test (test.beta): add 'with domain test'");
        assertThat(codes("from signal s select s.*fm.channels")).containsExactly("NO_SUCH_ATTRIBUTE");
        assertThat(check("from signal s where s.band == \"am\" select s.wavelength", Library.NONE).problems().getFirst().message())
                .isEqualTo("the family Wave's wavelength is in domain test (test.beta): add 'with domain test'");
        assertThat(column("with domain test.beta { from signal s where s.band == \"fm\" select s.channels }")).containsExactly("STEREO");
        assertThat(column("with domain test { from signal s select s.*fm.channels }")).containsExactly("null", "STEREO");
        assertThat(column("with domain test { from signal s where s.band == \"am\" or s.band == \"fm\" select s.wavelength }"))
                .containsExactly("333", "3");
        assertThat(codes("def tuned(c: Channels) = from signal s select s")).containsExactly("UNKNOWN_TYPE");
        assertThat(codes("with domain test.beta { def tuned(c: Channels) = from signal s select s }")).isEmpty();
    }

    /** A Java query narrowed to a domain's variant prints the block it needs, though its relation is built in. */
    @Test
    void aJavaQueryPrintsTheDomainItsVariantNeeds() {
        Var<Signal> fm = Domains.SIGNAL.of(Signal.FM).as("s");
        Query<?> channels = from(fm).select(fm.get(Signal.CHANNELS));
        assertThat(channels.toText()).isEqualTo("""
                with domain test {
                    from signal s
                    where s.band == "fm"
                    select s.channels
                }
                """);
        assertThat(Queries.parse(channels.toText())).isEqualTo(channels.document());
        Var<Signal> am = Domains.SIGNAL.of(Signal.AM).as("s");
        assertThat(from(am).select(am.get(Signal.CARRIER)).toText()).isEqualTo("""
                from signal s
                where s.band == "am"
                select s.carrier
                """);
    }

    @Test
    void aNameTwoDomainsShareIsQualified() {
        assertThat(codes("with domain test { from item i, item j where covers(i, j) select i }")).containsExactly("AMBIGUOUS_NAME");
        assertThat(codes("with domain test.alpha { from item i, item j where covers(i, j) select i }")).isEmpty();
        String query = "from item i, item j where i.name == \"a\" and %s(j, i) select j.name";
        assertThat(column("with domain test { " + query.formatted("alpha.covers") + " }")).containsExactly("a", "b", "c");
        assertThat(column("with domain test { " + query.formatted("test.alpha.covers") + " }")).containsExactly("a", "b", "c");
        assertThat(column("with domain test { " + query.formatted("beta.covers") + " }")).containsExactly("a");
        // Brought in by a nested block: domains add up.
        assertThat(column("with domain test.alpha { with domain other { " + query.formatted("gamma.covers") + " } }")).isEmpty();
        assertThat(codes("with domain test.alpha { " + query.formatted("beta.covers") + " }")).containsExactly("UNKNOWN_FUNCTION");
        assertThat(codes("with domain [test, other] { " + query.formatted("nope.covers") + " }")).containsExactly("UNKNOWN_FUNCTION");
        assertThat(check("with domain [test, other] { " + query.formatted("covers") + " }", Library.NONE).problems().getFirst().message())
                .contains("alpha.covers or beta.covers or gamma.covers");
    }

    @Test
    void settingsAssumptionsTypesNavigationsAndDefinitionsBelongToTheirDomain() {
        assertThat(codes("with domain test, precision 2 { exists item i }")).isEmpty();
        assertThat(codes("with precision 2, domain test { exists item i }")).isEmpty();
        assertThat(codes("with domain test { exists item i assuming tidy() }")).isEmpty();
        assertThat(codes("with domain test { def sided(s: Shape) = from shape t where t == s select t }")).isEmpty();
        assertThat(column("with domain test { from item i, i.shapes s select s.name }")).containsExactly("triangle", "square");
        assertThat(column("with domain test { from triangles() t select t.name }")).containsExactly("triangle");
        assertThat(codes("from triangles() t select t.name")).containsExactly("UNKNOWN_FUNCTION");
        // A definition's body sees the domains where it is declared, wherever it is called.
        assertThat(column("with domain test { def squares() = from shape s where s.sides == 4 select s.name }\nfrom squares() n select n"))
                .containsExactly("square");
        assertThat(codes("with domain test { def shape() = from item i select i }")).containsExactly("NAME_TAKEN");
        assertThat(codes("def shape() = from item i select i")).isEmpty();
        assertThat(codes("with domain nope { exists item i }")).containsExactly("SETTING_VALUE");
    }

    @Test
    void noDomainMayTakeABuiltInsName() {
        assertThatThrownBy(() -> Schema.of(List.<SchemaProvider>of(schema -> schema.relation(ITEM), schema -> schema.domain("x.y").relation(
                RelationDef.of("item", Item.TYPE))))).isInstanceOf(IllegalStateException.class).hasMessageContaining("item is built in");
        assertThat(Domain.of("spring.web").qualifier(List.of(Domain.of("messaging.web"), Domain.of("spring.beans")))).isEqualTo("spring.web");
        assertThat(Domain.of("spring.web").qualifier(List.of(Domain.of("spring.beans")))).isEqualTo("web");
    }

    /** A Java query prints the with block its handles need, qualifies a shared name, and calls a domain's definition by name. */
    @Test
    void javaQueriesPrintTheirDomains() {
        Var<Item> i = ITEM.as("i");
        Var<Item> j = ITEM.as("j");
        Query<?> covered = from(i, j).where(i.get(Item.NAME).eq("a").and(Domains.ALPHA_COVERS.call(j, i))).select(j.get(Item.NAME));
        assertSame(covered, """
                with domain test {
                    from item i, item j
                    where i.name == "a" and alpha.covers(j, i)
                    select j.name
                }
                """);
        assertSame(Settings.inheritAndOverride().domain("other").call(() -> from(i, j)
                .where(i.get(Item.NAME).eq("a").and(Domains.ALPHA_COVERS.call(j, i))).select(j.get(Item.NAME))), """
                with domain [other, test] {
                    from item i, item j
                    where i.name == "a" and alpha.covers(j, i)
                    select j.name
                }
                """);

        Var<Shape> t = Domains.TRIANGLES.call().as("t");
        Query<?> triangles = from(t).select(t.get(Shape.NAME));
        assertSame(triangles, "with domain test { from triangles() t select t.name }");
        assertThat(triangles.toText(true)).isEqualTo("""
                with domain test.alpha {
                    from alpha.triangles() t
                    select t.name
                }
                """);

        Var<Shape> s = i.get(Domains.ITEM_SHAPES).as("s");
        Query<?> shapes = Settings.inheritAndOverride().with(Domains.PRECISION, 3L).call(() -> from(i, s).select(s.get(Shape.NAME)));
        assertSame(shapes, "with domain test, precision 3 { from item i, i.shapes s select s.name }");

        Var<Shape> all = Domains.SHAPE.as("a");
        Query<?> verbose = from(all, i).where(Domains.BETA_COVERS.call(i, i)).select(all.get(Shape.NAME));
        assertThat(verbose.toText(true)).isEqualTo("""
                with domain [test.alpha, test.beta] {
                    from alpha.shape a, item i
                    where beta.covers(i, i)
                    select a.name
                }
                """);
        assertThat(Queries.parse(verbose.toText(true))).isEqualTo(verbose.document(true));
        // The same rows; only the statement's text, which heads its result, is qualified.
        String rows = verbose.evaluate(scan).render();
        assertThat(Queries.run(Queries.parse(verbose.toText(true)), scan).getLast().render()).endsWith(rows.substring(rows.indexOf("-- ")));
        // Without domain names, nothing changes.
        assertThat(from(i).select(i.get(Item.NAME)).toText()).isEqualTo("from item i\nselect i.name\n");
    }

    private void assertSame(Query<?> query, String text) {
        assertThat(query.document()).isEqualTo(Queries.parse(text));
        assertThat(Queries.parse(query.toText())).isEqualTo(query.document());
        assertThat(query.evaluate(scan).render()).isEqualTo(Queries.run("t", text, scan).results().getLast().render());
    }

    /** {@code import def}: another file's text definitions, by name, each checked with the domains around it there. */
    @Test
    void textDefinitionsImportByName() {
        Library library = Library.of(Map.of(
                "shapes.query", """
                        with domain test {
                            def triangleNames() = from shape s where s.sides == 3 select s.name
                        }
                        def bigItems() = from item i where big(i) select i
                        from item i select i
                        """,
                "broken.query", "from nothing n select n",
                "a.query", "import def b from \"b.query\"\ndef a() = from item i select i",
                "b.query", "import def a from \"a.query\"\ndef b() = from item i select i"));
        Result result = Queries.run("t", "import def triangleNames, bigItems from \"shapes.query\"\nfrom triangleNames() n select n", scan, library)
                .results().getLast();
        assertThat(((Result.Table) result).rows()).extracting(row -> row.value().getFirst()).containsExactly("triangle");
        assertThat(codes("import def triangleNames from \"shapes.query\"\nfrom triangleNames() n select n")).containsExactly("UNKNOWN_FILE",
                "UNKNOWN_FUNCTION");
        assertThat(check("import def nope from \"shapes.query\"", library).problems()).extracting(Problem::code).containsExactly("UNKNOWN_DEFINITION");
        assertThat(check("import def nope from \"missing.query\"", library).problems()).extracting(Problem::code).containsExactly("UNKNOWN_FILE");
        assertThat(check("import def nope from \"broken.query\"", library).problems()).extracting(Problem::code).containsExactly("IMPORTED_ERRORS");
        assertThat(check("import def a from \"a.query\"", library).problems()).singleElement()
                .satisfies(problem -> assertThat(problem.message()).contains("IMPORT_CYCLE"));
        assertThat(check("import def bigItems from \"shapes.query\"\ndef bigItems() = from item i select i", library).problems())
                .extracting(Problem::code).containsExactly("DUPLICATE_DEFINITION");
    }

    @Test
    void theSchemaListsEveryNameTypeSettingAndAssumptionWithWhereItIsRegistered() {
        Schema schema = Schema.installed();
        assertThat(schema.names()).anySatisfy(name -> {
            assertThat(name.name()).isEqualTo("shape");
            assertThat(name.kind()).isEqualTo("relation");
            assertThat(name.where()).isEqualTo("test.alpha");
        });
        assertThat(schema.names()).filteredOn(name -> name.name().equals("covers")).extracting(Schema.Name::where)
                .contains("test.alpha", "test.beta");
        assertThat(schema.names()).anySatisfy(name -> assertThat(name.kind() + " " + name.name() + " " + name.where())
                .isEqualTo("relation item built in"));
        assertThat(schema.names()).anySatisfy(name -> assertThat(name.kind() + " " + name.name())
                .isEqualTo("definition triangles"));
        assertThat(schema.types()).extracting(type -> type.name()).contains("Item", "Shape", "Signal").isSorted();
        assertThat(schema.settings()).extracting(setting -> setting.name()).contains("domain").isSorted();
        assertThat(schema.assumptions()).extracting(assumption -> assumption.name()).contains("tidy", "version")
                .isSorted();
    }
}
