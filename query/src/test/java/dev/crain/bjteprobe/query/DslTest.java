package dev.crain.bjteprobe.query;

import static dev.crain.bjteprobe.query.TestSchema.BASE;
import static dev.crain.bjteprobe.query.TestSchema.BIG;
import static dev.crain.bjteprobe.query.TestSchema.DUP_A;
import static dev.crain.bjteprobe.query.TestSchema.ITEM;
import static dev.crain.bjteprobe.query.TestSchema.KLASS;
import static dev.crain.bjteprobe.query.TestSchema.OTHER;
import static dev.crain.bjteprobe.query.dsl.Def1.def;
import static dev.crain.bjteprobe.query.dsl.Def1.param;
import static dev.crain.bjteprobe.query.dsl.Dsl.exists;
import static dev.crain.bjteprobe.query.dsl.Dsl.from;
import static dev.crain.bjteprobe.query.dsl.Dsl.subquery;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.crain.bjteprobe.core.Fact;
import dev.crain.bjteprobe.core.Scan;
import dev.crain.bjteprobe.core.Tri;
import dev.crain.bjteprobe.query.TestSchema.Item;
import dev.crain.bjteprobe.query.TestSchema.Klass;
import dev.crain.bjteprobe.query.dsl.Assumed;
import dev.crain.bjteprobe.query.dsl.Def0;
import dev.crain.bjteprobe.query.dsl.Def;
import dev.crain.bjteprobe.query.dsl.Def1;
import dev.crain.bjteprobe.query.dsl.Dsl;
import dev.crain.bjteprobe.query.dsl.Def2;
import dev.crain.bjteprobe.query.dsl.Def3;
import dev.crain.bjteprobe.query.dsl.Exists0;
import dev.crain.bjteprobe.query.dsl.Exists1;
import dev.crain.bjteprobe.query.dsl.Exists2;
import dev.crain.bjteprobe.query.dsl.Exists3;
import dev.crain.bjteprobe.query.dsl.Ordering;
import dev.crain.bjteprobe.query.dsl.Query;
import dev.crain.bjteprobe.query.dsl.Row;
import dev.crain.bjteprobe.query.dsl.Row1;
import dev.crain.bjteprobe.query.dsl.Row2;
import dev.crain.bjteprobe.query.dsl.Row3;
import dev.crain.bjteprobe.query.dsl.Row4;
import dev.crain.bjteprobe.query.dsl.Term;
import dev.crain.bjteprobe.query.dsl.Settings;
import dev.crain.bjteprobe.query.dsl.TypeRef;
import java.util.List;
import dev.crain.bjteprobe.query.dsl.Var;
import dev.crain.bjteprobe.query.eval.Checker;
import dev.crain.bjteprobe.query.eval.Plan;
import dev.crain.bjteprobe.query.schema.AttrSym;
import dev.crain.bjteprobe.query.schema.AttrUnion;
import dev.crain.bjteprobe.query.schema.Prim;
import dev.crain.bjteprobe.query.schema.Schema;
import dev.crain.bjteprobe.query.text.Parsed;
import dev.crain.bjteprobe.query.tree.Document;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/** The Java DSL builds the tree the parser builds, prints text that parses back to it, and runs to the same rows. */
class DslTest {
    static final Def1<Long, Item> SIZED = def("sized", param("n", Prim.INT), n -> {
        Var<Item> i = ITEM.as("i");
        return from(i).where(i.get(Item.SIZE).eq(n)).select(i);
    });

    static final Def0<Item> BIG_ITEMS = Def0.def("bigItems", () -> {
        Var<Item> i = ITEM.as("i");
        return from(i).where(BIG.call(i)).select(i);
    });

    /** A definition whose body is exists: a Bool, called in a where clause. */
    static final Exists1<Item> BIG_PEER = Def.exists("bigPeer", param("i", Item.TYPE), i -> {
        Var<Item> j = ITEM.as("j");
        return from(j).where(j.get(Item.SIZE).ne(i.get(Item.SIZE)).and(BIG.call(j)));
    });

    static final Def2<Long, String, Item> SIZED_NOT = Def2.def("sizedNot", param("n", Prim.INT), param("s", Prim.STRING), (n, s) -> {
        Var<Item> i = ITEM.as("i");
        return from(i).where(i.get(Item.SIZE).eq(n).and(i.get(Item.NAME).ne(s))).select(i);
    });

    static final Def3<Long, Long, String, Item> BETWEEN = Def3.def("between", param("lo", Prim.INT), param("hi", Prim.INT), param("s", Prim.STRING),
            (lo, hi, s) -> {
                Var<Item> i = ITEM.as("i");
                return from(i).where(Dsl.lt(lo, i.get(Item.SIZE)).and(Dsl.lt(i.get(Item.SIZE), hi)).and(i.get(Item.NAME).ne(s))).select(i);
            });

    static final Exists0 ANY_BIG = Def.exists("anyBig", () -> {
        Var<Item> j = ITEM.as("j");
        return from(j).where(BIG.call(j));
    });

    static final Exists2<Item, Long> PEER_OF_SIZE = Def.exists("peerOfSize", param("i", Item.TYPE), param("n", Prim.INT), (i, n) -> {
        Var<Item> j = ITEM.as("j");
        return from(j).where(j.get(Item.SIZE).eq(n).and(j.get(Item.NAME).ne(i.get(Item.NAME))));
    });

    static final Exists3<Item, Long, String> PEER_NOT = Def.exists("peerNot", param("i", Item.TYPE), param("n", Prim.INT), param("s", Prim.STRING),
            (i, n, s) -> {
                Var<Item> j = ITEM.as("j");
                return from(j).where(PEER_OF_SIZE.call(i, n).and(j.get(Item.NAME).ne(s)));
            });

    private final Scan scan = TestSchema.scan();

    /** {@code query} and {@code text} are the same statement: equal trees, round trip, equal plans, equal results. */
    private void assertSame(Query<?> query, String text) {
        Document parsed = Queries.parse(text);
        assertThat(query.document()).isEqualTo(parsed);
        assertThat(Queries.parse(query.toText())).isEqualTo(query.document());
        Parsed reparsed = Queries.parse("dsl", query.toText());
        Checker.Checked fromText = Checker.check(parsed, Map.of(), Schema.installed(), Optional.empty());
        Checker.Checked fromJava = Checker.check(reparsed.document(), Map.of(), Schema.installed(), Optional.empty());
        assertThat(fromText.problems()).isEmpty();
        assertThat(fromJava.statements()).isEqualTo(fromText.statements());
        assertThat(query.evaluate(scan).render()).isEqualTo(Queries.run("t", text, scan).results().getLast().render());
    }

    /**
     * Java narrows a variable to a variant where it binds it, and it prints as the where conjunct that narrows it in
     * text, first in the where clause; the query's own conjuncts follow, joined as text joins them.
     */
    @Test
    void aVariableNarrowedAtTheSource() {
        Var<TestSchema.Figure> s = TestSchema.FIGURE.of(TestSchema.Figure.CIRCLE).as("s");
        assertSame(from(s).select(s.get(TestSchema.Figure.DIAMETER), s.get(TestSchema.Figure.RADIUS)),
                "from figure s where s.kind == \"circle\" select s.diameter, s.radius");
        assertSame(from(s).where(s.get(TestSchema.Figure.SIZE).eq(3L).and(s.get(TestSchema.Figure.DIAMETER).eq(6L))).select(s.get(TestSchema.Figure.SIZE)),
                "from figure s where s.kind == \"circle\" and s.size == 3 and s.diameter == 6 select s.size");
        assertThat(from(s).select(s.get(TestSchema.Figure.DIAMETER)).rows(scan)).extracting(row -> row.value().first()).containsExactly(6L, 10L);
    }

    /** An enum constant is written as its name, and reads back as the constant. */
    @Test
    void enumConstantsAreStrings() {
        Var<TestSchema.Figure> s = TestSchema.FIGURE.as("s");
        assertSame(from(s).where(s.get(TestSchema.Figure.FILL).eq(TestSchema.Fill.HOLLOW)).select(s.get(TestSchema.Figure.FILL)),
                "from figure s where s.fill == \"HOLLOW\" select s.fill");
        assertThat(from(s).where(s.get(TestSchema.Figure.FILL).eq(TestSchema.Fill.HOLLOW)).select(s.get(TestSchema.Figure.FILL)).rows(scan))
                .extracting(row -> row.value().first()).containsExactly(TestSchema.Fill.HOLLOW);
    }

    /** A union of a family's variants is typed by the family: what reads on it is the family's attributes and the type's. */
    @Test
    void aUnionOfVariantsTypedByTheirFamily() {
        Var<TestSchema.Figure> s = TestSchema.FIGURE.of(TestSchema.Figure.ROUND.union(TestSchema.Figure.CIRCLE, TestSchema.Figure.RING)).as("s");
        assertSame(from(s).select(s.get(TestSchema.Figure.KIND), s.get(TestSchema.Figure.RADIUS)),
                "from figure s where (s.kind == \"circle\" or s.kind == \"ring\") select s.kind, s.radius");
        assertThatThrownBy(() -> TestSchema.Figure.ROUND.union(TestSchema.Figure.SQUARE)).isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("square is not a member of Round");
        assertThatThrownBy(() -> TestSchema.FIGURE.of(TestSchema.Figure.ROUND.union())).isInstanceOf(IllegalArgumentException.class);
    }

    /** A variant's attribute names are its own: no other variant of its families, nor the type, may reuse one. */
    @Test
    void variantAttributesDontCollide() {
        assertThatThrownBy(() -> TestSchema.Figure.CIRCLE.attr("radius", Prim.INT, TestSchema.Figure::size)).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("circle already has an attribute radius");
        assertThatThrownBy(() -> TestSchema.Figure.RING.attr("size", Prim.INT, TestSchema.Figure::size)).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Figure already has an attribute size");
        assertThatThrownBy(() -> TestSchema.Figure.ROUND.attr("inner", Prim.INT, TestSchema.Figure::size)).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("ring already has an attribute inner");
        assertThatThrownBy(() -> TestSchema.Figure.TYPE.attr("diameter", Prim.INT, TestSchema.Figure::size)).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("circle already has an attribute diameter");
        assertThat(TestSchema.Figure.RADIUS.get(new TestSchema.Figure("square", 2, 0))).as("no value on a row outside the family").isNull();
    }

    /**
     * A union of annotations, narrowed where the variable binds, reads their shared attribute bare, as text's m.value
     * after an or; an attribute only one has stays qualified. The union is checked as it is made.
     */
    @Test
    void aUnionOfAnnotationsReadsTheirSharedAttribute() {
        AttrUnion<TestSchema.Label> values = AttrSym.union(TestSchema.LABELLED_VALUE, TestSchema.CAPTIONED_VALUE);
        Var<TestSchema.Mark> m = TestSchema.MARK.of(values).as("m");
        Query<Row3<String, TestSchema.Label, String>> both = from(m).select(m.get(TestSchema.Mark.KLASS), m.get(values), m.get(TestSchema.CAPTIONED_COLOR));
        assertSame(both, "from mark m where m == @Labelled or m == @Captioned select m.klass, m.value, m.@Captioned.color");
        assertThat(both.rows(scan)).extracting(row -> row.value().second().text() + " " + row.value().third()).containsExactly("hello null", "caption red");
        assertSame(from(m).where(m.get(TestSchema.Mark.KLASS).eq("com.example.C")).select(m.get(values).get(TestSchema.Label.TEXT)),
                "from mark m where (m == @Labelled or m == @Captioned) and m.klass == \"com.example.C\" select m.value.text");
        Var<TestSchema.Mark> n = TestSchema.KLASS.as("k").get(Klass.MARKS).of(values).as("n");
        assertThat(n.condition().map(dev.crain.bjteprobe.query.text.Printer::print)).contains("n == @Labelled or n == @Captioned");
        assertThatThrownBy(() -> AttrSym.union(TestSchema.LABELLED_VALUE)).isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("at least two annotations, not 1");
        assertThatThrownBy(() -> AttrSym.union(TestSchema.LABELLED_VALUE, TestSchema.LABELLED_VALUE)).isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("@test.Labelled is named twice");
        assertThatThrownBy(() -> AttrSym.union(TestSchema.MARKER_NOTE, TestSchema.OTHER_LEVEL)).isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("have different names");
    }

    /** A variable over a multi-valued attribute of an earlier one, narrowed as any other variable is. */
    @Test
    void navigationOverAMultiValuedAttribute() {
        Var<Klass> k = KLASS.as("k");
        Var<TestSchema.Mark> m = k.get(Klass.MARKS).as("m");
        assertSame(from(k, m).where(m.subtypeOf(TestSchema.MARKER)).select(k.get(Klass.NAME), m.get(TestSchema.MARKER_LEVEL)),
                "from klass k, k.marks m where m == @Marker select k.name, m.@Marker.level");
    }

    /** count() as a column, then groupedBy and orderedBy on the query: the text's clauses, in its order. */
    @Test
    void groupedAndOrdered() {
        Var<TestSchema.Mark> m = TestSchema.MARK.as("m");
        Query<Row2<String, Long>> counted = from(m).select(m.get(TestSchema.Mark.KLASS), Dsl.count()).groupedBy(m.get(TestSchema.Mark.KLASS))
                .orderedBy(Dsl.count());
        assertSame(counted, "from mark m select m.klass, count() groupedBy m.klass orderedBy count()");
        assertThat(counted.rows(scan)).extracting(row -> row.value().second()).containsExactly(1L, 2L, 2L);
        Var<Item> i = ITEM.as("i");
        assertSame(from(i).select(i.get(Item.NAME)).orderedBy(i.get(Item.SIZE)), "from item i select i.name orderedBy i.size");
        assertSame(from(i).select(Dsl.count()), "from item i select count()");
    }

    /**
     * then is the comma: a chain is the select's keys in turn, and prints with commas. and merges keys of one type into
     * one, which javac checks, left-nested as text parses it.
     */
    @Test
    void orderedByKeysCombine() {
        Var<Item> i = ITEM.as("i");
        Query<Row1<String>> chained = from(i).select(i.get(Item.NAME))
                .orderedBy(TestSchema.HALF.call(i).then(Ordering.by(i.get(Item.SIZE)).and(TestSchema.HALF.call(i))).then(i.get(Item.NAME)), i.get(Item.NAME));
        assertSame(chained, "from item i select i.name orderedBy half(i) then i.size and half(i) then i.name, i.name");
        assertSame(chained, "from item i select i.name orderedBy half(i), i.size and half(i), i.name, i.name");
        assertThat(chained.toText()).contains("orderedBy half(i), i.size and half(i), i.name, i.name");
        Query<Row1<String>> nested = from(i).select(i.get(Item.NAME)).orderedBy(i.get(Item.NAME).then(i.get(Item.SIZE).then(i.get(Item.NAME))));
        assertSame(nested, "from item i select i.name orderedBy i.name, i.size, i.name");
        assertThat(chained.rows(scan)).extracting(row -> row.value().first()).containsExactly("b", "c", "a");
    }

    /** type() and str() take a value of any type. */
    @Test
    void builtinsTakeAnyType() {
        Var<Item> i = ITEM.as("i");
        assertSame(from(i).select(Dsl.type(i.get(Item.SIZE)), Dsl.str(i.get(Item.SIZE))), "from item i select type(i.size), str(i.size)");
        assertThat(from(i).select(Dsl.str(i)).rows(scan)).extracting(row -> row.value().first()).containsExactly("a", "b", "c");
    }

    /** A list's selections are static methods, so javac checks they select from a list. */
    @Test
    void listsSelect() {
        Var<TestSchema.Mark> m = TestSchema.MARK.as("m");
        Term<List<String>> tags = m.get(TestSchema.MARKER_TAGS);
        Query<Row2<String, List<String>>> selected = from(m).where(m.subtypeOf(TestSchema.MARKER)).select(Dsl.at(tags, 0), Dsl.slice(tags, 0, 1));
        assertSame(selected, "from mark m where m == @Marker select m.@Marker.tags[0], m.@Marker.tags[0:1]");
        assertThat(selected.rows(scan)).extracting(row -> row.value().first()).containsExactly("x", "z");
        assertSame(from(m).where(m.subtypeOf(TestSchema.MARKER)).select(Dsl.sliceFrom(tags, 1), Dsl.sliceTo(tags, 1)),
                "from mark m where m == @Marker select m.@Marker.tags[1:], m.@Marker.tags[:1]");
    }

    /**
     * A spread is a row per element: as a column, a row per element for each row the where clause keeps; bound, a
     * variable over the elements, which a where clause filters.
     */
    @Test
    void spreadsAreRows() {
        Var<TestSchema.Mark> m = TestSchema.MARK.as("m");
        Term<List<String>> tags = m.get(TestSchema.MARKER_TAGS);
        Query<Row2<String, String>> perTag = from(m).where(m.subtypeOf(TestSchema.MARKER)).select(m.get(TestSchema.Mark.KLASS), Dsl.spread(tags));
        assertSame(perTag, "from mark m where m == @Marker select m.klass, m.@Marker.tags*");
        assertThat(perTag.rows(scan)).extracting(row -> row.value().second()).containsExactly("x", "y", "z");
        Var<List<String>> l = subquery(from(m).where(m.subtypeOf(TestSchema.MARKER)).select(tags), "l");
        Var<String> t = Dsl.spread(l).as("t");
        Query<Row1<String>> filtered = from(l, t).where(t.ne("y")).select(t);
        assertSame(filtered, "from (from mark m where m == @Marker select m.@Marker.tags) l, l* t where t != \"y\" select t");
        assertThat(filtered.rows(scan)).extracting(row -> row.value().first()).containsExactly("x", "z");
    }

    /**
     * List membership is Dsl.in(value, list), static so javac checks the value has the elements' type. It prints as
     * text's canonical 'in', which text may also write list first, with '*='.
     */
    @Test
    void membership() {
        Var<TestSchema.Mark> m = TestSchema.MARK.as("m");
        Term<List<String>> tags = m.get(TestSchema.MARKER_TAGS);
        Query<Row2<String, Tri>> tagged = from(m).where(m.subtypeOf(TestSchema.MARKER).and(Dsl.in("y", tags).not()))
                .select(m.get(TestSchema.Mark.KLASS), Dsl.in(Dsl.at(tags, 0), tags));
        assertSame(tagged, "from mark m where m == @Marker and not \"y\" in m.@Marker.tags select m.klass, m.@Marker.tags[0] in m.@Marker.tags");
        assertSame(tagged, "from mark m where m == @Marker and not m.@Marker.tags *= \"y\" select m.klass, m.@Marker.tags *= m.@Marker.tags[0]");
        assertThat(tagged.rows(scan)).extracting(row -> row.value().first() + " " + row.value().second()).containsExactly("com.example.B TRUE");
    }

    /** The string tests are static methods, as type() and str() are, and print as text's built-ins. */
    @Test
    void stringTests() {
        Var<Item> i = ITEM.as("i");
        Query<Row2<String, Tri>> tested = from(i).where(Dsl.startsWith(i.get(Item.NAME), "a").or(Dsl.endsWith(i.get(Item.NAME), i.get(Item.NAME))))
                .select(i.get(Item.NAME), Dsl.contains(i.get(Item.NAME), "b").and(Dsl.matches(i.get(Item.NAME), "^[a-z]$")));
        assertSame(tested, "from item i where startsWith(i.name, \"a\") or endsWith(i.name, i.name) select i.name, contains(i.name, \"b\") and matches(i.name, \"^[a-z]$\")");
        assertThat(tested.rows(scan)).extracting(row -> row.value().first() + " " + row.value().second()).containsExactly("a FALSE", "b TRUE", "c FALSE");
    }

    /**
     * A variable over a typed attribute's elements, bound after the variable the where clause narrows: Java writes the
     * narrowing anywhere in its where clause, and the text it prints checks and runs, a row per tag.
     */
    @Test
    void aSpreadBoundAfterTheVariableItNarrows() {
        Var<Klass> k = KLASS.as("k");
        Var<TestSchema.Mark> m = k.get(Klass.MARKS).as("m");
        Var<String> t = Dsl.spread(m.get(TestSchema.MARKER_TAGS)).as("t");
        Query<Row2<String, String>> tagged = from(k, m, t).where(m.subtypeOf(TestSchema.MARKER)).select(k.get(Klass.NAME), t);
        assertSame(tagged, "from klass k, k.marks m, m.@Marker.tags* t where m == @Marker select k.name, t");
        AttrUnion<TestSchema.Label> values = AttrSym.union(TestSchema.LABELLED_VALUE, TestSchema.CAPTIONED_VALUE);
        Var<TestSchema.Mark> n = TestSchema.MARK.of(values).as("n");
        Var<String> w = n.get(values).get(TestSchema.Label.WORDS).as("w");
        assertSame(from(n, w).select(w), "from mark n, n.value.words w where n == @Labelled or n == @Captioned select w");
        assertThat(from(n, w).select(w).rows(scan)).extracting(row -> row.value().first()).containsExactly("hello", "caption");
    }

    /** < and > between Ints, as static methods so javac checks both sides are Ints. */
    @Test
    void lessAndGreaterThan() {
        Var<Item> i = ITEM.as("i");
        assertSame(from(i).where(Dsl.gt(i.get(Item.SIZE), 1L).and(Dsl.lt(i.get(Item.SIZE), i.get(Item.SIZE)).not())).select(i.get(Item.NAME)),
                "from item i where i.size > 1 and not i.size < i.size select i.name");
    }

    /** !f(x) is the function handle's callOrUnknown: a missing value is UNKNOWN, and the row stays. */
    @Test
    void aCallMayKeepItsRow() {
        Var<Item> i = ITEM.as("i");
        Query<Row2<String, Long>> kept = from(i).select(i.get(Item.NAME), TestSchema.HALF.callOrUnknown(i));
        assertSame(kept, "from item i select i.name, !half(i)");
        assertThat(kept.rows(scan)).extracting(row -> row.value().second()).containsExactly(null, 1L, null);
        assertThat(from(i).select(i.get(Item.NAME), TestSchema.HALF.call(i)).rows(scan)).extracting(row -> row.value().first()).containsExactly("b", "c");
    }

    /** An exists-bodied definition prints as text's def, round-trips, and checks and runs to the text's plan and rows. */
    @Test
    void anExistsDefinitionIsABool() {
        Var<Item> i = ITEM.as("i");
        Query<Row1<String>> lonely = from(i).where(BIG_PEER.call(i).not()).select(i.get(Item.NAME));
        assertSame(lonely, """
                def bigPeer(i: Item) = exists item j where j.size != i.size and big(j)
                from item i where not bigPeer(i) select i.name""");
        assertThat(lonely.toText()).isEqualTo("""
                def bigPeer(i: Item) =
                    exists item j
                    where j.size != i.size and big(j)

                from item i
                where not bigPeer(i)
                select i.name
                """);
        assertSame(from(i).where(BIG_PEER.call(i)).select(i.get(Item.NAME)), """
                def bigPeer(i: Item) = exists item j where j.size != i.size and big(j)
                from item i where bigPeer(i) select i.name""");
    }

    /**
     * Java definitions take none to three parameters, typed, whether they return rows (Def0 to Def3) or are exists-bodied
     * Bools (Exists0 to Exists3): each prints as text's def, the definitions it calls before it, round-trips, and checks
     * and runs as the text does.
     */
    @Test
    void definitionsTakeNoneToThreeParameters() {
        Var<Item> x = SIZED_NOT.call(2L, "a").as("x");
        Var<Item> y = BETWEEN.call(0L, 40L, "a").as("y");
        Query<Row2<String, String>> query = from(x, y)
                .where(ANY_BIG.call().and(PEER_OF_SIZE.call(x, Term.literal(1L, Prim.INT))).and(PEER_NOT.call(y, Term.literal(2L, Prim.INT), Term.string("b")).not()))
                .select(x.get(Item.NAME), y.get(Item.NAME));
        assertSame(query, """
                def sizedNot(n: Int, s: String) = from item i where i.size == n and i.name != s select i
                def between(lo: Int, hi: Int, s: String) = from item i where lo < i.size and i.size < hi and i.name != s select i
                def anyBig() = exists item j where big(j)
                def peerOfSize(i: Item, n: Int) = exists item j where j.size == n and j.name != i.name
                def peerNot(i: Item, n: Int, s: String) = exists item j where peerOfSize(i, n) and j.name != s
                from sizedNot(2, "a") x, between(0, 40, "a") y where anyBig() and peerOfSize(x, 1) and not peerNot(y, 2, "b") select x.name, y.name
                """);
        assertThat(query.toText()).startsWith("""
                def sizedNot(n: Int, s: String) =
                    from item i
                    where i.size == n and i.name != s
                    select i
                """);
        assertThat(query.run(scan).rows()).extracting(row -> row.first() + " " + row.second()).containsExactly("b b");
    }

    @Test
    void existsQuery() {
        Var<Item> i = ITEM.as("i");
        assertSame(exists(from(i).where(i.get(Item.NAME).eq("a"))), "exists item i where i.name == \"a\"");
    }

    @Test
    void selectWithFunctionsAndAssumptions() {
        Var<Item> i = ITEM.as("i");
        Query<Row2<String, Long>> query = from(i).where(BIG.call(i).not().or(i.get(Item.NAME).ne("c")))
                .select(i.get(Item.NAME), i.get(Item.SIZE))
                .assuming(Assumed.call("closed"), Assumed.call("tags", "x", "y"));
        assertSame(query, "from item i where not big(i) or i.name != \"c\" select i.name, i.size assuming closed(), tags(\"x\", \"y\")");
    }

    @Test
    void symbolsPrintAsTheirShortestUnambiguousName() {
        Var<Klass> k = KLASS.as("k");
        assertSame(from(k).where(k.has(OTHER).or(k.has(DUP_A))).select(k.get(Klass.NAME)),
                "from klass k where k has @Other or k has @a.Dup select k.name");
    }

    @Test
    void definitionsTravelWithTheQueriesThatCallThem() {
        Var<Item> s = SIZED.call(2L).as("s");
        Var<Item> b = BIG_ITEMS.call().as("b");
        Query<Row2<String, String>> query = from(s, b).select(s.get(Item.NAME), b.get(Item.NAME));
        assertSame(query, """
                def sized(n: Int) = from item i where i.size == n select i
                def bigItems() = from item i where big(i) select i
                from sized(2) s, bigItems() b select s.name, b.name
                """);
    }

    @Test
    void subqueries() {
        Var<Item> i = ITEM.as("i");
        Var<String> n = subquery(from(i).where(i.get(Item.SIZE).ne(1L)).select(i.get(Item.NAME)), "n");
        assertSame(from(n).select(n), "from (from item i where i.size != 1 select i.name) n select n");
    }

    /**
     * A select of five or more columns is a Row, each column read by the term that selected it and typed by it; run(scan)
     * gives the rows' values beside their facts. One to four terms still pick Row1 to Row4.
     */
    @Test
    void aSelectOfAnyArity() {
        Var<Item> i = ITEM.as("i");
        Term<String> name = i.get(Item.NAME);
        Term<Long> size = i.get(Item.SIZE);
        Term<List<String>> letters = TestSchema.LETTERS.call(i);
        Term<Tri> big = BIG.call(i);
        Term<String> type = Dsl.type(size);
        Query<Row> wide = from(i).where(name.ne("c")).select(name, size, letters, big, type);
        assertSame(wide, "from item i where i.name != \"c\" select i.name, i.size, letters(i), big(i), type(i.size)");
        List<String> seen = new java.util.ArrayList<>();
        for (Row row : wide.run(scan).rows()) {
            String n = row.get(name);
            Long s = row.get(size);
            List<String> l = row.get(letters);
            Tri b = row.get(big);
            seen.add(n + " " + s + " " + l + " " + b + " " + row.get(type));
        }
        assertThat(seen).containsExactly("a 1 [a] FALSE Int", "b 2 [b] UNKNOWN Int");
        Query.Answer<Row> answer = wide.run(scan);
        assertThat(answer.facts()).extracting(Fact::truth).containsExactly(Tri.TRUE, Tri.TRUE);
        assertThat(answer.result().render()).isEqualTo(wide.evaluate(scan).render());

        // An equal term built again reads its column; a term selected twice reads the first; one not selected says which are.
        Row a = answer.rows().getFirst();
        assertThat(a.get(i.get(Item.NAME))).isEqualTo("a");
        assertThat(a.values()).containsExactly("a", 1L, List.of("a"), Tri.FALSE, "Int");
        assertThat(from(i).select(name, size, name, size, size).run(scan).rows().getFirst().get(size)).isEqualTo(1L);
        assertThatThrownBy(() -> a.get(Dsl.str(size))).isInstanceOf(IllegalArgumentException.class)
                .hasMessage("str(i.size) isn't selected; the columns are i.name, i.size, letters(i), big(i), type(i.size)");
        assertThatThrownBy(() -> from(i).select(new Term<?>[0])).isInstanceOf(IllegalArgumentException.class);
        // An array of terms is a Row too, whatever its length; written out, one to four terms are Row1 to Row4.
        Query<Row> one = from(i).select(new Term<?>[] {name});
        assertSame(one, "from item i select i.name");
        Query<Row4<String, Long, List<String>, Tri>> four = from(i).select(name, size, letters, big);
        assertThat(four.run(scan).rows().getFirst()).isEqualTo(new Row4<>("a", 1L, List.of("a"), Tri.FALSE));
    }

    @Test
    void rowsAreTyped() {
        Var<Item> i = ITEM.as("i");
        java.util.List<Fact<Row1<Long>>> rows = from(i).select(i.get(Item.SIZE)).rows(scan);
        assertThat(rows).extracting(row -> row.value().first()).containsExactly(1L, 2L, 30L);
        assertThat(rows.get(2).truth()).isEqualTo(Tri.UNKNOWN);
        assertThat(exists(from(i).where(i.get(Item.SIZE).eq(1L))).rows(scan).getFirst().value()).isEqualTo(Tri.TRUE);
    }

    @Test
    void namesMustBeWritableInText() {
        assertThatThrownBy(() -> ITEM.as("from")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> ITEM.as("a b")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> TypeRef.named("com.example.lowercase")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> TypeRef.named("com..A")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> TypeRef.named("from.A")).isInstanceOf(IllegalArgumentException.class);
    }

    /** Java keeps subtypeOf: it is == against a symbol (the branch), and eq(symbol) is === (the node). */
    @Test
    void symbolsCompareAsBranchOrNode() {
        Var<Klass> k = KLASS.as("k");
        assertSame(from(k).where(k.subtypeOf(BASE).and(k.eq(BASE).not())).select(k.get(Klass.NAME)),
                "from klass k where k == Base and not k === Base select k.name");
        assertSame(from(k).where(k.ne(BASE).and(k.subtypeOf(TypeRef.named("com.example.Base").term()))).select(k.get(Klass.NAME)),
                "from klass k where k !== Base and k == com.example.Base select k.name");
        assertSame(from(k).where(k.exactly(TypeRef.named("com.example.A").term())).select(k.get(Klass.NAME)),
                "from klass k where k === com.example.A select k.name");
    }

    /**
     * Java narrows as text does: subtypeOf (==) and eq (===) against an annotation symbol narrow the row, and
     * get(AttrSym) reads the symbol's attribute, which the shared checker types from the narrowing: a union for an or.
     */
    @Test
    void annotationRowsNarrowAsTextDoes() {
        Var<TestSchema.Mark> m = TestSchema.MARK.as("m");
        assertSame(from(m).where(m.subtypeOf(TestSchema.MARKER).and(m.get(TestSchema.MARKER_LEVEL).eq(2L)))
                        .select(m.get(TestSchema.Mark.KLASS), m.get(TestSchema.MARKER_NOTE)),
                "from mark m where m == @Marker and m.@Marker.level == 2 select m.klass, m.@Marker.note");
        Query<Row1<Long>> exact = from(m).where(m.eq(TestSchema.MARKER)).select(m.get(TestSchema.MARKER_LEVEL));
        assertSame(exact, "from mark m where m === @Marker select m.@Marker.level");
        assertThat(exact.rows(scan)).extracting(row -> row.value().first()).containsExactly(1L);
        // Narrowed to one annotation, the qualified attribute and the bare one are the same plan (only their column names differ).
        assertThat(((Plan.Select) plan("from mark m where m === @Marker select m.level")).columns())
                .isEqualTo(((Plan.Select) plan(exact.toText())).columns());
        // Without a narrowing, the checker says what to add.
        assertThatThrownBy(() -> from(m).select(m.get(TestSchema.MARKER_LEVEL)).evaluate(scan))
                .isInstanceOf(Queries.QueryException.class).hasMessageContaining("NEEDS_NARROWING");
    }

    /**
     * get(AttrSym) carries its annotation: a where clause narrowing to another annotation with an attribute of that
     * name doesn't pass, and in a union a row of the other annotation has no value (the eager reading).
     */
    @Test
    void aTypedAttributeKeepsItsAnnotation() {
        Var<TestSchema.Mark> m = TestSchema.MARK.as("m");
        assertThatThrownBy(() -> from(m).where(m.subtypeOf(OTHER)).select(m.get(TestSchema.MARKER_LEVEL)).evaluate(scan))
                .isInstanceOf(Queries.QueryException.class)
                .hasMessageContaining("NEEDS_NARROWING: m.@Marker.level reads @Marker's level, so the where clause must narrow m to @Marker: "
                        + "write 'm == @Marker and ...'; here m is @Other");
        Query<Row2<TestSchema.Mark, String>> union = from(m).where(m.subtypeOf(TestSchema.MARKER).or(m.subtypeOf(OTHER)))
                .select(m, m.get(TestSchema.OTHER_LEVEL));
        assertSame(union, "from mark m where m == @Marker or m == @Other select m, m.@Other.level");
        assertThat(union.rows(scan)).extracting(row -> row.value().second()).containsExactly(null, "high", null);
    }

    private static Plan.Query plan(String text) {
        Checker.Checked checked = Checker.check(Queries.parse(text), Map.of(), Schema.installed(), Optional.empty());
        assertThat(checked.problems()).isEmpty();
        return checked.statements().getFirst().query();
    }

    /** A statement reads the scoped settings when it is built, keeps them wherever it runs, and prints them as a with block. */
    @Test
    void settingsAreReadWhenAStatementIsBuilt() {
        Var<Item> i = ITEM.as("i");
        Query<Row1<String>> within = Settings.inheritAndOverride().with(TestSchema.CALL_DEPTH, 1L)
                .call(() -> from(i).where(TestSchema.WITHIN.call(i)).select(i.get(Item.NAME)));
        assertSame(within, """
                with callDepth 1 {
                    from item i where within(i) select i.name
                }
                """);
        assertThat(within.evaluate(scan).settings()).containsExactly(Map.entry("callDepth", "1"));
        assertThat(within.rows(scan)).extracting(row -> row.value().first()).containsExactly("a");

        Var<Item> s = TestSchema.SCOPED.as("s");
        Query<Row1<String>> nested = Settings.current().with(TestSchema.SCOPE, new TestSchema.Reach(false, List.of("c"))).call(() ->
                Settings.inheritAndOverride().with(TestSchema.CALL_DEPTH, 40L).call(() -> from(s).where(TestSchema.WITHIN.call(s)).select(s.get(Item.NAME))));
        assertSame(nested, """
                with callDepth 40, scope ["c"] {
                    from scoped s where within(s) select s.name
                }
                """);
        assertThat(nested.assuming(Assumed.call("closed")).settings()).isEqualTo(nested.settings());
        assertThat(from(s).select(s).document().statements()).singleElement().isInstanceOf(dev.crain.bjteprobe.query.tree.Statement.Run.class);
    }

    @Test
    void referencesPrintAsTextWritesThem() {
        TypeRef a = TypeRef.named("com.example.A");
        assertThat(a.method("run").toString()).isEqualTo("com.example.A#run(..)");
        assertThat(a.method("run", "String", "int[]").toString()).isEqualTo("com.example.A#run(String, int[])");
        assertThat(a.method("run", new String[0]).toString()).isEqualTo("com.example.A#run()");
        assertThat(a.constructors().toString()).isEqualTo("com.example.A#new(..)");
        assertThat(a.field("size").toString()).isEqualTo("com.example.A#size");
        assertThat(TypeRef.of(BASE).field("id").toString()).isEqualTo("Base#id");
        assertThat(Queries.parse("exists item i where i == com.example.A#run(String, int[])"))
                .isEqualTo(exists(from(ITEM.as("i")).where(ITEM.as("i").subtypeOf(a.method("run", "String", "int[]")))).document());
    }
    /**
     * {@code Dsl.lt} and {@code Dsl.gt} on a type with a partial order, as text writes {@code <}; {@code Dsl.exists(x)}
     * and {@code Dsl.size(list)}; and a definition's parameter takes a term of a subtype (here a {@code Term<Item>} for a
     * {@code Term<? extends Item>}).
     */
    @Test
    void javaComparesPartialOrdersAndTestsValues() {
        Var<TestSchema.Task> a = TestSchema.TASK.as("a");
        Var<TestSchema.Task> b = TestSchema.TASK.as("b");
        Query<?> before = from(a, b).where(a.get(TestSchema.Task.NAME).eq("c").and(b.get(TestSchema.Task.NAME).ne("c")))
                .select(b.get(TestSchema.Task.NAME), Dsl.lt(a.get(TestSchema.Task.SLOT), b.get(TestSchema.Task.SLOT)),
                        Dsl.gt(a.get(TestSchema.Task.SLOT), b.get(TestSchema.Task.SLOT)));
        assertSame(before, "from task a, task b where a.name == \"c\" and b.name != \"c\" select b.name, a.slot < b.slot, a.slot > b.slot");
        assertThat(before.rows(scan)).extracting(row -> row.value().toString()).containsExactly(
                "Row3[first=a, second=TRUE, third=FALSE]", "Row3[first=b, second=UNKNOWN, third=UNKNOWN]",
                "Row3[first=d, second=TRUE, third=FALSE]", "Row3[first=e, second=UNKNOWN, third=UNKNOWN]", "Row3[first=f, second=UNKNOWN, third=UNKNOWN]");
        assertThatThrownBy(() -> Dsl.lt(a.get(TestSchema.Task.NAME), b.get(TestSchema.Task.NAME))).isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("String has none");

        Var<Item> i = ITEM.as("i");
        Query<?> values = from(i).where(Dsl.exists(TestSchema.HALF.call(i)))
                .select(i.get(Item.NAME), Dsl.size(TestSchema.LETTERS.call(i)), Dsl.size(TestSchema.LETTERS.call(i)).eq(0L));
        assertSame(values, "from item i where exists(half(i)) select i.name, size(letters(i)), size(letters(i)) == 0");
        assertThat(values.rows(scan)).extracting(row -> row.value().toString()).containsExactly("Row3[first=b, second=1, third=FALSE]",
                "Row3[first=c, second=null, third=UNKNOWN]");
        Term<Item> item = i;
        assertThat(BIG_PEER.call(item).node()).isEqualTo(BIG_PEER.call(i).node());
    }
    /** Settings.assumptions switches a configuration on, and the document declares it before the block. */
    @Test
    void javaSwitchesAssumptionConfigurationsOn() {
        dev.crain.bjteprobe.query.dsl.Assumptions shut = dev.crain.bjteprobe.query.dsl.Assumptions.named("shut", Assumed.call("closed"));
        Var<Item> i = ITEM.as("i");
        Query<Row1<Tri>> query = Settings.inheritAndOverride().assumptions(shut).call(() ->
                from(i).where(i.get(Item.NAME).eq("b")).select(BIG.call(i)));
        assertSame(query, """
                assumptions shut = closed()
                with assumptions shut {
                    from item i where i.name == "b" select big(i)
                }
                """);
        assertThat(query.rows(scan)).extracting(row -> row.value().first()).containsExactly(Tri.FALSE);
        assertThatThrownBy(() -> Settings.inheritAndOverride().assumptions(shut,
                dev.crain.bjteprobe.query.dsl.Assumptions.named("shut", Assumed.call("tags", "x")))).isInstanceOf(IllegalArgumentException.class);
    }
}
