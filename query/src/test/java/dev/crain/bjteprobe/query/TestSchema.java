package dev.crain.bjteprobe.query;

import dev.crain.bjteprobe.core.Applicability;
import dev.crain.bjteprobe.core.Assumption;
import dev.crain.bjteprobe.core.Candidate;
import dev.crain.bjteprobe.core.Detected;
import dev.crain.bjteprobe.core.Diagnostic;
import dev.crain.bjteprobe.core.Completeness;
import dev.crain.bjteprobe.core.Component;
import dev.crain.bjteprobe.core.Evidence;
import dev.crain.bjteprobe.core.Fact;
import dev.crain.bjteprobe.core.Location;
import dev.crain.bjteprobe.core.Platform;
import dev.crain.bjteprobe.core.Resolved;
import dev.crain.bjteprobe.core.Scan;
import dev.crain.bjteprobe.core.Symbol.MethodSym;
import dev.crain.bjteprobe.core.Symbol.TypeSym;
import dev.crain.bjteprobe.core.Tri;
import dev.crain.bjteprobe.core.Version;
import dev.crain.bjteprobe.core.VersionRange;
import dev.crain.bjteprobe.core.Vocabulary;
import dev.crain.bjteprobe.query.schema.AssumptionDef;
import dev.crain.bjteprobe.query.schema.Attr;
import dev.crain.bjteprobe.query.schema.AttrSym;
import dev.crain.bjteprobe.query.schema.Builtins;
import dev.crain.bjteprobe.query.schema.CoarseKey;
import dev.crain.bjteprobe.query.schema.EntityType;
import dev.crain.bjteprobe.query.schema.EnumType;
import dev.crain.bjteprobe.query.schema.Extraction;
import dev.crain.bjteprobe.query.schema.FactStrategy;
import dev.crain.bjteprobe.query.schema.Family;
import dev.crain.bjteprobe.query.schema.FlowDef;
import dev.crain.bjteprobe.query.schema.ListType;
import dev.crain.bjteprobe.query.schema.Fn1;
import dev.crain.bjteprobe.query.schema.Fn2;
import dev.crain.bjteprobe.query.schema.Matcher;
import dev.crain.bjteprobe.query.schema.MemberRef;
import dev.crain.bjteprobe.query.schema.MultiAttr;
import dev.crain.bjteprobe.query.schema.PartialOrder;
import dev.crain.bjteprobe.query.schema.Prim;
import dev.crain.bjteprobe.query.schema.ReadCheck;
import dev.crain.bjteprobe.query.schema.ReadMemo;
import dev.crain.bjteprobe.query.schema.Reads;
import dev.crain.bjteprobe.query.schema.QType;
import dev.crain.bjteprobe.query.schema.RelationDef;
import dev.crain.bjteprobe.query.schema.Rows;
import dev.crain.bjteprobe.query.schema.Schema;
import dev.crain.bjteprobe.query.schema.SchemaProvider;
import dev.crain.bjteprobe.query.schema.SettingDef;
import dev.crain.bjteprobe.query.schema.Variant;
import dev.crain.bjteprobe.query.tree.Expr;
import dev.crain.bjteprobe.query.tree.Statement;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeSet;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * A small schema over in-memory data, so the language can be tested without Spring: items with sizes, classes
 * with annotations, a function that is only sure under an assumption, and symbols whose simple names collide.
 *
 * <p>Most of it is built in, so the language's tests need no {@code with domain}. What the domains {@code test.alpha},
 * {@code test.beta} and {@code other.gamma} register is not ({@link Domains}).
 */
public final class TestSchema implements SchemaProvider {
    private static final Component LIB = new Component("test-lib");

    public record Item(String name, long size, Location at) {
        public static final EntityType<Item> TYPE = EntityType.of("Item", Item.class, Item::name);
        public static final Attr<Item, String> NAME = TYPE.attr("name", Prim.STRING, Item::name);
        public static final Attr<Item, Long> SIZE = TYPE.attr("size", Prim.INT, Item::size);
        public static final Attr<Item, Location> AT = TYPE.attr("at", Builtins.LOCATION, Item::at);
    }

    /**
     * A class {@code com.example.<name>}. {@code supertypes} are binary names; {@code complete} is false when some of
     * its supertypes are missing from the classpath.
     */
    public record Klass(String name, List<String> annotations, List<String> supertypes, boolean complete) {
        public static final EntityType<Klass> TYPE = EntityType.of("Klass", Klass.class, Klass::name);
        public static final Attr<Klass, String> NAME = TYPE.attr("name", Prim.STRING, Klass::name);
        /** Its marks, the mark relation's rows on it; partial when its supertypes are incomplete, as if a mark could be inherited. */
        public static final MultiAttr<Klass, Mark> MARKS = TYPE.many("marks", Mark.TYPE, (klass, facts) -> new Rows<>(
                facts.rows(MARK).stream().filter(mark -> mark.value().klass().equals(klass.binaryName())).toList(),
                klass.complete() ? Completeness.COMPLETE : Completeness.PARTIAL,
                klass.complete() ? List.of() : List.of(Diagnostic.warning("MARKS_PARTIAL", klass.name() + "'s supertypes are incomplete",
                        Location.type(klass.binaryName()))), List.of()));

        public String binaryName() {
            return "com.example." + name;
        }
    }

    /** {@code k === T}: k is T; {@code k == T}: k is T or a subtype, UNKNOWN when k's supertypes are incomplete. */
    public static final Matcher<Klass, TypeSym> KLASS_MATCHER = Matcher.of(Klass.TYPE, Builtins.TYPE_REF, (klass, symbol, reach, context) -> {
        List<String> names = symbol.candidates().stream().map(Candidate::name).toList();
        if (names.contains(klass.binaryName())) {
            return Fact.of(Tri.TRUE);
        }
        if (reach == Matcher.Reach.NODE) {
            return Fact.of(Tri.FALSE);
        }
        if (klass.supertypes().stream().anyMatch(names::contains)) {
            return Fact.of(Tri.TRUE);
        }
        return klass.complete() ? Fact.of(Tri.FALSE)
                : Fact.of(Tri.UNKNOWN).because(new Evidence(klass.name() + "'s supertypes are incomplete", Location.type(klass.binaryName())));
    });

    /** An assumption that renders as given. */
    public record Named(String render) implements Assumption {
    }

    public static final Named CLOSED = new Named("closed");

    public static final TypeSym MARKER = type("test.Marker", "com.example.Marker");
    public static final TypeSym OTHER = type("test.Other", "com.example.Other");
    public static final TypeSym DUP_A = type("a.Dup", "com.example.a.Dup");
    public static final TypeSym DUP_B = type("b.Dup", "com.example.b.Dup");
    public static final TypeSym BASE = type("test.Base", "com.example.Base");
    /** {@code @Labelled(Label value)}, an annotation with one attribute, and {@code @Captioned}, with a value and a color. */
    public static final TypeSym LABELLED = type("test.Labelled", "com.example.Labelled");
    public static final TypeSym CAPTIONED = type("test.Captioned", "com.example.Captioned");

    /** What {@code @Labelled} and {@code @Captioned} hold: a text, which has a length. */
    public record Label(String text) {
        public static final EntityType<Label> TYPE = EntityType.of("Label", Label.class, label -> Prim.STRING.render(label.text()));
        public static final Attr<Label, String> TEXT = TYPE.attr("text", Prim.STRING, Label::text);
        public static final Attr<Label, Long> LENGTH = TYPE.attr("length", Prim.INT, label -> (long) label.text().length());
        /** Its text's words, a row each: rows navigated from an annotation's typed attribute. */
        public static final MultiAttr<Label, String> WORDS = TYPE.many("words", Prim.STRING, (label, facts) -> new Rows<>(
                java.util.Arrays.stream(label.text().split(" ")).map(Fact::of).toList(), Completeness.COMPLETE, List.of(), List.of()));
    }

    /** The elements each test annotation declares, as its class would: what the shorthand m.text checks. */
    private static final Map<String, List<String>> ELEMENTS = Map.of("com.example.Marker", List.of("level", "note", "tags"),
            "com.example.Other", List.of("grade"), "com.example.Labelled", List.of("value"), "com.example.Captioned", List.of("color", "value"));

    /**
     * An annotation on a klass, as the spring module's {@code annotation} relation has them: written {@code direct}ly
     * or through a meta-annotation, with its attributes' values by name.
     */
    public record Mark(String klass, String annotation, boolean direct, Map<String, Object> values) {
        public static final EntityType<Mark> TYPE = EntityType.of("Mark", Mark.class, mark -> "@" + mark.annotation() + " on " + mark.klass());
        public static final Attr<Mark, String> KLASS = TYPE.attr("klass", Prim.STRING, Mark::klass);
        public static final Attr<Mark, Tri> DIRECT = TYPE.attr("direct", Prim.BOOL, mark -> Tri.of(mark.direct()));
    }

    public static final RelationDef<Mark> MARK = RelationDef.of("mark", Mark.TYPE);

    /**
     * {@code m == @Marker}: the mark is a {@code @Marker}, direct or not; {@code ===}: written directly. It narrows
     * {@code m}, whose typed attributes it reads by their spellings.
     */
    public static final Matcher<Mark, TypeSym> MARK_MATCHER = Matcher.narrowing(Mark.TYPE, Builtins.ANNOTATION,
            (mark, symbol, reach, context) -> Fact.of(Tri.of(symbol.candidates().stream().anyMatch(c -> c.name().equals(mark.annotation()))
                    && (reach == Matcher.Reach.BRANCH || mark.direct()))),
            (mark, attribute, facts) -> new Matcher.Read(attribute.spellings().candidates().stream().map(Candidate::name)
                    .filter(mark.values()::containsKey).findFirst().map(mark.values()::get).map(attribute::decode).orElse(null),
                    Location.type(mark.klass())),
            (mark, facts) -> java.util.Optional.ofNullable(ELEMENTS.get(mark.annotation())));

    /**
     * {@code @Marker}'s level (an Int), note and tags (a {@code String[]}, a list); {@code @Other}'s level is a String,
     * spelled {@code grade} by older versions.
     */
    public static final AttrSym<Long> MARKER_LEVEL = attr(MARKER, "level", Prim.INT, Long.class, "level");
    public static final AttrSym<String> MARKER_NOTE = attr(MARKER, "note", Prim.STRING, String.class, "note");
    @SuppressWarnings("unchecked")
    public static final AttrSym<List<String>> MARKER_TAGS = attr(MARKER, "tags", ListType.of(Prim.STRING), (Class<List<String>>) (Class<?>) List.class,
            "tags");
    public static final AttrSym<String> OTHER_LEVEL = attr(OTHER, "level", Prim.STRING, String.class, "grade", "level");
    public static final AttrSym<Label> LABELLED_VALUE = attr(LABELLED, "value", Label.TYPE, Label.class, "value");
    public static final AttrSym<Label> CAPTIONED_VALUE = attr(CAPTIONED, "value", Label.TYPE, Label.class, "value");
    public static final AttrSym<String> CAPTIONED_COLOR = attr(CAPTIONED, "color", Prim.STRING, String.class, "color");

    private static <V> AttrSym<V> attr(TypeSym owner, String name, QType<V> type, Class<V> raw, String... spellings) {
        return AttrSym.of(new MethodSym(owner.id() + "." + name, owner, java.util.Arrays.stream(spellings)
                .map(spelling -> new Candidate(spelling, LIB, VersionRange.ALL)).toList()), name, type, raw, value -> value);
    }

    /**
     * A is marked directly; B carries @Other directly, an old one that spells level grade, and @Marker through it; C
     * is @Labelled and @Captioned (C is no klass).
     */
    private static final FactStrategy MARKS = strategy("mark.data", Applicability.ALWAYS, List.of(MARK), extraction -> {
        extraction.add(MARK, Fact.of(new Mark("com.example.A", "com.example.Marker", true, Map.of("level", 1L, "note", "first", "tags", List.of("x", "y")))));
        extraction.add(MARK, Fact.of(new Mark("com.example.B", "com.example.Other", true, Map.of("grade", "high"))));
        extraction.add(MARK, Fact.of(new Mark("com.example.B", "com.example.Marker", false, Map.of("level", 2L, "note", "via @Other", "tags",
                List.of("z")))));
        extraction.add(MARK, Fact.of(new Mark("com.example.C", "com.example.Labelled", true, Map.of("value", new Label("hello")))));
        extraction.add(MARK, Fact.of(new Mark("com.example.C", "com.example.Captioned", true, Map.of("value", new Label("caption"), "color", "red"))));
    });

    /** How families see figures: a round figure, circles and rings, has a radius. */
    public interface Round {
    }

    public static final class Circle implements Round {
    }

    public static final class Ring implements Round {
    }

    public static final class Square {
    }

    /** How a figure is drawn: an enum, which text compares with strings. */
    public enum Fill { SOLID, HOLLOW }

    /**
     * A figure whose {@code kind} tells it apart: circles, rings and squares are variants, each with attributes of its
     * own, and circles and rings share a radius through the family {@code Round}. {@code size} is a circle's radius, a
     * ring's outer radius and a square's side.
     */
    public record Figure(String kind, long size, long inner) {
        public static final EntityType<Figure> TYPE = EntityType.of("Figure", Figure.class, figure -> figure.kind() + " " + figure.size());
        public static final Attr<Figure, String> KIND = TYPE.attr("kind", Prim.STRING, Figure::kind);
        public static final Attr<Figure, Long> SIZE = TYPE.attr("size", Prim.INT, Figure::size);
        /** A ring is hollow, every other figure solid. */
        public static final Attr<Figure, Fill> FILL = TYPE.attr("fill", EnumType.of(Fill.class), figure -> figure.kind().equals("ring") ? Fill.HOLLOW
                : Fill.SOLID);

        static {
            TYPE.discriminator(KIND);
        }

        public static final Family<Figure> ROUND = TYPE.family("Round", Round.class);
        public static final Variant<Figure> CIRCLE = TYPE.variant("circle", Circle.class);
        public static final Variant<Figure> RING = TYPE.variant("ring", Ring.class);
        public static final Variant<Figure> SQUARE = TYPE.variant("square", Square.class);
        public static final Attr<Figure, Long> RADIUS = ROUND.attr("radius", Prim.INT, Figure::size);
        public static final Attr<Figure, Long> DIAMETER = CIRCLE.attr("diameter", Prim.INT, figure -> 2 * figure.size());
        /** A circle's label is a String, a square's an Int: a union of the two reads it as mixed types. */
        public static final Attr<Figure, String> CIRCLE_LABEL = CIRCLE.attr("label", Prim.STRING, figure -> "r" + figure.size());
        public static final Attr<Figure, Long> INNER = RING.attr("inner", Prim.INT, Figure::inner);
        /** A ring's width and a square's are both Ints: aligned without a family. */
        public static final Attr<Figure, Long> RING_WIDTH = RING.attr("width", Prim.INT, figure -> figure.size() - figure.inner());
        public static final Attr<Figure, Long> SIDE = SQUARE.attr("side", Prim.INT, Figure::size);
        public static final Attr<Figure, Long> SQUARE_WIDTH = SQUARE.attr("width", Prim.INT, Figure::size);
        public static final Attr<Figure, Long> SQUARE_LABEL = SQUARE.attr("label", Prim.INT, Figure::size);
    }

    public static final RelationDef<Figure> FIGURE = RelationDef.of("figure", Figure.TYPE);

    private static final FactStrategy FIGURES = strategy("figure.data", Applicability.ALWAYS, List.of(FIGURE), extraction -> {
        extraction.add(FIGURE, Fact.of(new Figure("circle", 3, 0)));
        extraction.add(FIGURE, Fact.of(new Figure("ring", 4, 1)));
        extraction.add(FIGURE, Fact.of(new Figure("square", 2, 0)));
        extraction.add(FIGURE, Fact.of(new Figure("circle", 5, 0)));
    });

    /** A piece of a group: the piece relation's completeness is kept per group, as trace's is per chain. */
    public record Piece(String group, String name) {
        public static final EntityType<Piece> TYPE = EntityType.of("Piece", Piece.class, piece -> piece.group() + "/" + piece.name());
        public static final Attr<Piece, String> GROUP = TYPE.attr("group", Prim.STRING, Piece::group);
        public static final Attr<Piece, String> NAME = TYPE.attr("name", Prim.STRING, Piece::name);
    }

    public static final RelationDef<Piece> PIECE = RelationDef.partitioned("piece", Piece.TYPE, Piece.GROUP);

    /** Groups a and b; b may be missing pieces, as a trace chain with a dropped call may be missing steps. */
    private static final FactStrategy PIECES = strategy("piece.data", Applicability.ALWAYS, List.of(PIECE), extraction -> {
        extraction.add(PIECE, Fact.of(new Piece("a", "one")));
        extraction.add(PIECE, Fact.of(new Piece("a", "two")));
        extraction.add(PIECE, Fact.of(new Piece("b", "three")));
        extraction.partial(PIECE, "b");
        extraction.diagnose(Diagnostic.warning("PIECES_LOST", "group b may be missing pieces", Location.NOWHERE));
    });

    /**
     * A part of a group, with its group's colour: the part relation's completeness is kept per group, every part of a
     * group shares its colour, and each group's head part is there however partial the group is, as trace's chains share
     * their grammar and keep their ROOT step.
     */
    public record Part(String group, String name, String colour, String role) {
        public static final EntityType<Part> TYPE = EntityType.of("Part", Part.class, part -> part.group() + "/" + part.name());
        public static final Attr<Part, String> GROUP = TYPE.attr("group", Prim.STRING, Part::group);
        public static final Attr<Part, String> NAME = TYPE.attr("name", Prim.STRING, Part::name);
        public static final Attr<Part, String> COLOUR = TYPE.attr("colour", Prim.STRING, Part::colour);
        public static final Attr<Part, String> ROLE = TYPE.attr("role", Prim.STRING, Part::role);
    }

    public static final RelationDef<Part> PART = RelationDef.partitioned("part", Part.TYPE, Part.GROUP).sharing(Part.COLOUR)
            .headedBy(Part.ROLE, "head");

    /**
     * Groups a (red), b (blue, may be missing parts) and c (green). b's warning is about b, as a trace chain's
     * {@code TRACE_HANDED} is about its chain; the note is about the whole relation. c's warning is given about c twice,
     * and once more about the relation as a whole: about the relation, as one copy is.
     */
    private static final FactStrategy PARTS = strategy("part.data", Applicability.ALWAYS, List.of(PART), extraction -> {
        extraction.add(PART, Fact.of(new Part("a", "a0", "red", "head")));
        extraction.add(PART, Fact.of(new Part("a", "one", "red", "member")));
        extraction.add(PART, Fact.of(new Part("b", "b0", "blue", "head")));
        extraction.add(PART, Fact.of(new Part("b", "two", "blue", "member")));
        extraction.add(PART, Fact.of(new Part("c", "c0", "green", "head")));
        extraction.partial(PART, "b");
        extraction.diagnose(PART, "b", Diagnostic.warning("PARTS_LOST", "group b may be missing parts", Location.NOWHERE));
        extraction.diagnose(Diagnostic.info("PARTS_NOTE", "every group's parts", Location.NOWHERE));
        extraction.diagnose(PART, "c", Diagnostic.warning("PARTS_ODD", "group c is odd", Location.NOWHERE));
        extraction.diagnose(PART, "c", Diagnostic.warning("PARTS_ODD", "group c is odd", Location.NOWHERE));
        extraction.diagnose(Diagnostic.info("PARTS_ODD", "group c is odd", Location.NOWHERE));
    });

    /**
     * A tile of a group, of a kind: the tile relation's completeness is kept per group, and a group may be partial in
     * some kinds only (as a trace chain that read past a call that can't set its matcher is partial in every kind but
     * SecurityMatcher). Each group's head tile is there however partial the group is.
     */
    public record Tile(String group, String name, String kind) {
        public static final EntityType<Tile> TYPE = EntityType.of("Tile", Tile.class, tile -> tile.group() + "/" + tile.name());
        public static final Attr<Tile, String> GROUP = TYPE.attr("group", Prim.STRING, Tile::group);
        public static final Attr<Tile, String> NAME = TYPE.attr("name", Prim.STRING, Tile::name);
        public static final Attr<Tile, String> KIND = TYPE.attr("kind", Prim.STRING, Tile::kind);
    }

    public static final RelationDef<Tile> TILE = RelationDef.partitioned("tile", Tile.TYPE, Tile.GROUP).headedBy(Tile.KIND, "head")
            .scopedBy(Tile.KIND);

    /**
     * Groups a (complete), b (partial but in its edges: one strategy says edges and fills are all there, the other edges
     * only, so fills may be missing) and c (partial in every kind).
     */
    private static final FactStrategy TILES = strategy("tile.data", Applicability.ALWAYS, List.of(TILE), extraction -> {
        extraction.add(TILE, Fact.of(new Tile("a", "a0", "head")));
        extraction.add(TILE, Fact.of(new Tile("a", "a1", "edge")));
        extraction.add(TILE, Fact.of(new Tile("b", "b0", "head")));
        extraction.add(TILE, Fact.of(new Tile("b", "b1", "edge")));
        extraction.add(TILE, Fact.of(new Tile("c", "c0", "head")));
        extraction.add(TILE, Fact.of(new Tile("c", "c1", "edge")));
        extraction.partial(TILE, "b", java.util.Set.of("edge", "fill"));
        extraction.partial(TILE, "c");
    });
    private static final FactStrategy MORE_TILES = strategy("tile.more", Applicability.ALWAYS, List.of(TILE), extraction -> {
        extraction.add(TILE, Fact.of(new Tile("b", "b2", "fill")));
        extraction.partial(TILE, "b", java.util.Set.of("edge"));
    });

    /** A path or a path pattern, for joins through {@code covers}. */
    public record Route(String text) {
        public static final EntityType<Route> TYPE = EntityType.of("Route", Route.class, Route::text);
        public static final Attr<Route, String> TEXT = TYPE.attr("text", Prim.STRING, Route::text);
        /** The text, looked up: reading it reads the setting maxDepth, so the statement reports that setting. */
        public static final Attr<Route, String> SEEN = TYPE.lookup("seen", Prim.STRING, (route, facts) -> {
            facts.setting(MAX_DEPTH);
            return route.text();
        });
    }

    public static final RelationDef<Route> ROUTE = RelationDef.of("route", Route.TYPE);

    /** Patterns and paths; one route's text is undetermined. */
    private static final FactStrategy ROUTES = strategy("route.data", Applicability.ALWAYS, List.of(ROUTE), extraction -> {
        for (String text : List.of("/a/**", "/a/b", "/b/*", "/b/x", "/**", "/c", "/{id}/edit", "/a/edit", "/c/d/e")) {
            extraction.add(ROUTE, Fact.of(new Route(text)));
        }
        extraction.add(ROUTE, Fact.of(new Route(null)));
    });

    /** How many times each covers function ran. */
    public static final AtomicInteger COVERS_CALLS = new AtomicInteger();
    public static final AtomicInteger COVERS_ALL_CALLS = new AtomicInteger();

    /**
     * Whether a path pattern covers a path, segment by segment: {@code **} covers the rest, {@code *} and
     * {@code {x}} one segment, anything else itself. UNKNOWN when either is undetermined.
     */
    private static Fact<Tri> covers(String pattern, String path) {
        if (pattern == null || path == null) {
            return Fact.of(Tri.UNKNOWN);
        }
        String[] wanted = pattern.substring(1).split("/");
        String[] given = path.substring(1).split("/");
        for (int i = 0; i < wanted.length; i++) {
            if (wanted[i].equals("**")) {
                return Fact.of(Tri.TRUE);
            }
            if (i >= given.length || !(wanted[i].equals("*") || wanted[i].startsWith("{") || wanted[i].equals(given[i]))) {
                return Fact.of(Tri.FALSE);
            }
        }
        return Fact.of(Tri.of(wanted.length == given.length));
    }

    /** A path's first segment, or ANY for a pattern that starts with a wildcard: covers is FALSE across buckets. */
    private static Object firstSegment(String route) {
        String first = route.substring(1).split("/")[0];
        return first.equals("**") || first.equals("*") || first.startsWith("{") ? CoarseKey.ANY : first;
    }

    /** {@code covers(pattern, path)}, keyed by first segment, so a join through it compares within buckets. */
    public static final Fn2<String, String, Tri> COVERS = Fn2.<String, String, Tri>of("covers", Prim.BOOL, "pattern", Prim.STRING, "path",
            Prim.STRING, (pattern, path, context) -> {
                COVERS_CALLS.incrementAndGet();
                return covers(pattern, path);
            }).keyed(TestSchema::firstSegment, TestSchema::firstSegment);

    /** The same function without keys, to compare with. */
    public static final Fn2<String, String, Tri> COVERS_ALL = Fn2.of("coversAll", Prim.BOOL, "pattern", Prim.STRING, "path", Prim.STRING,
            (pattern, path, context) -> {
                COVERS_ALL_CALLS.incrementAndGet();
                return covers(pattern, path);
            });

    public static final RelationDef<Item> ITEM = RelationDef.of("item", Item.TYPE);
    public static final RelationDef<Klass> KLASS = RelationDef.of("klass", Klass.TYPE);
    /** Rows that depend on the version of test-lib: old before 2.0, new from 2.0, both always. */
    public static final RelationDef<Feature> FEATURE = RelationDef.of("feature", Feature.TYPE);
    /** A strategy that adds a row and then throws. */
    public static final RelationDef<Feature> BROKEN = RelationDef.of("broken", Feature.TYPE);
    /** Two relations whose strategies read each other. */
    public static final RelationDef<Feature> PING = RelationDef.of("ping", Feature.TYPE);
    public static final RelationDef<Feature> PONG = RelationDef.of("pong", Feature.TYPE);
    /** One strategy producing two relations. */
    public static final RelationDef<Feature> LEFT = RelationDef.of("left", Feature.TYPE);
    public static final RelationDef<Feature> RIGHT = RelationDef.of("right", Feature.TYPE);
    public static final AtomicInteger PAIR_RUNS = new AtomicInteger();

    public static final Component TEST_LIB = LIB;

    /**
     * Where a task runs: in order within its group, and in an order nobody knows across groups, as Spring registers beans
     * in order within a class and in an order the scan doesn't know across classes.
     */
    public record Slot(String group, int position) {
        public static final EntityType<Slot> TYPE = EntityType.of("Slot", Slot.class, Slot::render).ordered(new PartialOrder<>() {
            @Override
            public int compare(Slot left, Slot right) {
                int groups = left.group().compareTo(right.group());
                return groups != 0 ? groups : Integer.compare(left.position(), right.position());
            }

            @Override
            public Optional<String> undetermined(Slot left, Slot right) {
                return left.group().equals(right.group()) ? Optional.empty()
                        : Optional.of(left.render() + " and " + right.render() + " are in different groups, whose order isn't known");
            }
        });

        String render() {
            return group + "#" + position;
        }
    }

    /** A task with a rank and a slot: {@code orderedBy t.rank, t.slot} ties tasks of one rank, and lists them by slot. */
    public record Task(String name, long rank, Slot slot) {
        public static final EntityType<Task> TYPE = EntityType.of("Task", Task.class, Task::name);
        public static final Attr<Task, String> NAME = TYPE.attr("name", Prim.STRING, Task::name);
        public static final Attr<Task, Long> RANK = TYPE.attr("rank", Prim.INT, Task::rank);
        public static final Attr<Task, Slot> SLOT = TYPE.attr("slot", Slot.TYPE, Task::slot);
    }

    public static final RelationDef<Task> TASK = RelationDef.of("task", Task.TYPE);

    /**
     * Gadgets, a relation with bodies for two ranges of test-lib, [1.0,2.0) and [3.0,), and a function with one body
     * for both: test-lib 2.0, {@link #scan()}'s, is between them. In a domain of their own, {@code sample.gadgets}.
     */
    public static final RelationDef<Feature> GADGET = RelationDef.of("gadget", Feature.TYPE);
    public static final Applicability.InRange OLD_GADGETS = new Applicability.InRange(LIB, VersionRange.parse("[1.0,2.0)"));
    public static final Applicability.InRange NEW_GADGETS = new Applicability.InRange(LIB, VersionRange.atLeast("3.0"));
    private static final FactStrategy OLD_GADGET = FactStrategy.body("gadget.old", OLD_GADGETS, List.of(GADGET),
            extraction -> extraction.add(GADGET, Fact.of(new Feature("old gadget"))));
    private static final FactStrategy NEW_GADGET = FactStrategy.body("gadget.new", NEW_GADGETS, List.of(GADGET),
            extraction -> extraction.add(GADGET, Fact.of(new Feature("new gadget"))));
    /** {@code gadgetLevel(n)}: ten times {@code n}, on the versions the gadgets cover. */
    public static final Fn1<Long, Long> GADGET_LEVEL = Fn1.of("gadgetLevel", Prim.INT, "n", Prim.INT,
            (Long n, dev.crain.bjteprobe.query.schema.FunctionContext context) -> Fact.of(n * 10)).covering(OLD_GADGETS, NEW_GADGETS);

    private static final FactStrategy TASKS = strategy("task.data", Applicability.ALWAYS, List.of(TASK), extraction -> {
        extraction.add(TASK, Fact.of(new Task("a", 1, new Slot("x", 2))));
        extraction.add(TASK, Fact.of(new Task("b", 2, new Slot("y", 1))));
        extraction.add(TASK, Fact.of(new Task("c", 2, new Slot("x", 1))));
        extraction.add(TASK, Fact.of(new Task("d", 2, new Slot("x", 3))));
        extraction.add(TASK, Fact.of(new Task("e", 3, new Slot("z", 2))));
        extraction.add(TASK, Fact.of(new Task("f", 3, new Slot("z", 1))));
    });

    public record Feature(String name) {
        public static final EntityType<Feature> TYPE = EntityType.of("Feature", Feature.class, Feature::name);
        public static final Attr<Feature, String> NAME = TYPE.attr("name", Prim.STRING, Feature::name);
    }

    /** Items a, b, c and gone: c's existence is UNKNOWN, gone's is FALSE (so no query sees it). */
    private static final FactStrategy ITEMS = strategy("item.data", Applicability.ALWAYS, List.of(ITEM), extraction -> {
        extraction.add(ITEM, Fact.of(new Item("a", 1, Location.resource("data", "items", 1))));
        extraction.add(ITEM, Fact.of(new Item("b", 2, Location.resource("data", "items", 2))));
        extraction.add(ITEM, Fact.of(new Item("c", 30, Location.resource("data", "items", 3))).withTruth(Tri.UNKNOWN)
                .because(new Evidence("c may be generated", Location.resource("data", "items", 3))));
        extraction.add(ITEM, Fact.of(new Item("gone", 4, Location.resource("data", "items", 4))).withTruth(Tri.FALSE));
    });

    /** Classes, read from an incomplete classpath. */
    private static final FactStrategy KLASSES = strategy("klass.data", Applicability.ALWAYS, List.of(KLASS), extraction -> {
        extraction.add(KLASS, Fact.of(new Klass("A", List.of("com.example.Marker"), List.of("com.example.Base"), true)));
        extraction.add(KLASS, Fact.of(new Klass("B", List.of("com.example.Other", "com.example.a.Dup"), List.of(), false)));
        extraction.add(KLASS, Fact.of(new Klass("Base", List.of(), List.of(), true)));
        extraction.partial();
    });

    private static final List<FactStrategy> STRATEGIES = List.of(ITEMS, KLASSES, MARKS, FIGURES, PIECES, PARTS, TILES, MORE_TILES, ROUTES,
            strategy("feature.both", Applicability.ALWAYS, List.of(FEATURE), extraction -> extraction.add(FEATURE, Fact.of(new Feature("both")))),
            strategy("feature.old", Applicability.inRange(LIB, VersionRange.below("2.0")), List.of(FEATURE), extraction -> {
                extraction.add(FEATURE, Fact.of(new Feature("old")));
                extraction.diagnose(Diagnostic.info("OLD_STYLE", "old-style features", Location.NOWHERE));
            }),
            strategy("feature.new", Applicability.inRange(LIB, VersionRange.atLeast("2.0")), List.of(FEATURE),
                    extraction -> extraction.add(FEATURE, Fact.of(new Feature("new")))),
            strategy("broken.data", Applicability.ALWAYS, List.of(BROKEN), extraction -> {
                extraction.add(BROKEN, Fact.of(new Feature("before")));
                throw new IllegalStateException("boom");
            }),
            strategy("ping.data", Applicability.ALWAYS, List.of(PING),
                    extraction -> extraction.add(PING, Fact.of(new Feature("ping saw " + extraction.rows(PONG).size())))),
            strategy("pong.data", Applicability.ALWAYS, List.of(PONG),
                    extraction -> extraction.add(PONG, Fact.of(new Feature("pong saw " + extraction.rows(PING).size())))),
            strategy("pair.data", Applicability.ALWAYS, List.of(LEFT, RIGHT), extraction -> {
                PAIR_RUNS.incrementAndGet();
                extraction.add(LEFT, Fact.of(new Feature("l")));
                extraction.add(RIGHT, Fact.of(new Feature("r")));
            }));

    public static final SettingDef<Long> MAX_DEPTH = SettingDef.atLeast("maxDepth", 8, 0);

    /** Which items {@code scoped} lists: {@code Some} (a and b), {@code All}, or a list of names. */
    public record Reach(boolean all, List<String> names) {
        public static final Reach SOME = new Reach(false, List.of("a", "b"));
        public static final EntityType<Reach> TYPE = EntityType.of("Reach", Reach.class, Reach::toString);

        static Reach read(Statement.SettingValue written) {
            return switch (written) {
                case Statement.Word word when word.word().equals("Some") -> SOME;
                case Statement.Word word when word.word().equals("All") -> new Reach(true, List.of());
                case Statement.Items items when !items.items().isEmpty() && items.items().stream().allMatch(Expr.Str.class::isInstance) ->
                        new Reach(false, items.items().stream().map(item -> ((Expr.Str) item).value()).toList());
                default -> throw new IllegalArgumentException("scope is Some, All, or a list of item names");
            };
        }

        Statement.SettingValue write() {
            return this.equals(SOME) ? new Statement.Word("Some") : all ? new Statement.Word("All")
                    : new Statement.Items(names.stream().<Statement.SettingValue>map(Expr.Str::new).toList());
        }
    }

    public static final SettingDef<Reach> SCOPE = SettingDef.of("scope", Reach.TYPE, Reach.SOME, Reach::read, Reach::write);
    /** The items within the scope setting. */
    public static final RelationDef<Item> SCOPED = RelationDef.of("scoped", Item.TYPE);
    public static final AtomicInteger SCOPED_RUNS = new AtomicInteger();

    private static final FactStrategy SCOPED_ITEMS = FactStrategy.of("scoped.data", Applicability.ALWAYS, List.of(SCOPED), List.of(SCOPE),
            extraction -> {
                SCOPED_RUNS.incrementAndGet();
                Reach reach = extraction.setting(SCOPE);
                for (Fact<Item> item : extraction.rows(ITEM)) {
                    if (reach.all() || reach.names().contains(item.value().name())) {
                        extraction.add(SCOPED, item);
                    }
                }
            });

    /** Whether an item's size is within {@code maxDepth}. */
    public static final Fn1<Item, Tri> WITHIN = Fn1.of("within", Prim.BOOL, "item", Item.TYPE,
            (item, context) -> Fact.of(Tri.of(item.size() <= context.setting(MAX_DEPTH))));

    /** An item is live unless it is the dead one (size 2, b) and the statement runs under {@code ignoreDeadCode}. */
    public static final Fn1<Item, Tri> LIVE = Fn1.of("live", Prim.BOOL, "item", Item.TYPE,
            (item, context) -> Fact.of(Tri.of(item.size() != 2 || !context.setting(Schema.IGNORE_DEAD_CODE))));

    /**
     * Whether a blue group has a part, read from the part relation's blue partitions, which it declares ({@link Reads}),
     * so a statement that calls it shows their problems.
     */
    public static final Fn1<Item, Tri> BLUE_PARTS = Fn1.of("blueParts", Prim.BOOL, "item", Item.TYPE,
            (item, context) -> Fact.of(Tri.of(!context.rows(PART, Part.COLOUR, "blue").isEmpty())));

    /** {@link #BLUE_PARTS}, memoised per item ({@link ReadMemo}): a replay reads what the computation read, for the guard too. */
    public static final Fn1<Item, Tri> MEMO_BLUE_PARTS = Fn1.of("memoBlueParts", Prim.BOOL, "item", Item.TYPE,
            (item, context) -> ReadMemo.of(context, List.of("memoBlueParts", item.name()),
                    facts -> Fact.of(Tri.of(!facts.rows(PART, Part.COLOUR, "blue").isEmpty()))));

    /** The same, from every partition, undeclared: the test build's guard fails it ({@link ReadCheck}). */
    public static final Fn1<Item, Tri> UNDECLARED_PARTS = Fn1.of("undeclaredParts", Prim.BOOL, "item", Item.TYPE,
            (item, context) -> Fact.of(Tri.of(!context.rows(PART).isEmpty())));

    /** Says it reads the green partitions, by other means than their rows, and declares the blue ones only: the guard fails it. */
    public static final Fn1<Item, Tri> GREEN_PARTS = Fn1.of("greenParts", Prim.BOOL, "item", Item.TYPE, (item, context) -> {
        context.reads(PART, Part.COLOUR, "green");
        return Fact.of(Tri.TRUE);
    });

    /** At least 10 is big; 2 is big unless {@code closed} is assumed; anything else isn't. */
    public static final Fn1<Item, Tri> BIG = Fn1.of("big", Prim.BOOL, "item", Item.TYPE, (item, context) -> {
        if (item.size() >= 10) {
            return Fact.of(Tri.TRUE);
        }
        if (item.size() == 2) {
            if (context.assumes(CLOSED)) {
                return Fact.of(Tri.FALSE).assuming(List.of(CLOSED));
            }
            return Fact.of(Tri.UNKNOWN).because(new Evidence("size 2 could still grow", item.at()));
        }
        return Fact.of(Tri.FALSE);
    });

    /**
     * Half an item's size, which an odd size doesn't have: no value (a FALSE fact), saying why. From 30 up it is
     * undetermined, as if the size could still change.
     */
    public static final Fn1<Item, Long> HALF = Fn1.of("half", Prim.INT, "item", Item.TYPE, (item, context) -> {
        if (item.size() % 2 != 0) {
            return Fact.<Long>of(null).withTruth(Tri.FALSE).because(new Evidence(item.size() + " is odd", item.at()));
        }
        return item.size() >= 30 ? Fact.<Long>of(null).<Long>undetermined().because(new Evidence(item.size() + " may still change", item.at()))
                : Fact.of(item.size() / 2);
    });

    /**
     * An item's size, from a recursion as deep as it: from size 30 up so deep that it runs out of Java stack, as code
     * reading a very deep structure may.
     */
    public static final Fn1<Item, Long> DEEP = Fn1.of("deep", Prim.INT, "item", Item.TYPE,
            (item, context) -> Fact.of(item.size() >= 30 ? down(Long.MAX_VALUE) : down(item.size())));

    private static long down(long depth) {
        return depth == 0 ? 0 : 1 + down(depth - 1);
    }

    /** An item's name, a letter each: a list, undetermined from size 30 up, as {@link #HALF} is. */
    @SuppressWarnings("unchecked")
    public static final Fn1<Item, List<String>> LETTERS = Fn1.of("letters", ListType.of(Prim.STRING), "item", Item.TYPE, (item, context) ->
            item.size() >= 30 ? Fact.<List<String>>of(null).<List<String>>undetermined().because(new Evidence(item.size() + " may still change", item.at()))
                    : Fact.of(item.name().chars().mapToObj(c -> String.valueOf((char) c)).toList()));

    /** An item's size's divisors, ascending: a list of Ints, undetermined from size 30 up, as {@link #HALF} is. */
    @SuppressWarnings("unchecked")
    public static final Fn1<Item, List<Long>> DIVISORS = Fn1.of("divisors", ListType.of(Prim.INT), "item", Item.TYPE, (item, context) ->
            item.size() >= 30 ? Fact.<List<Long>>of(null).<List<Long>>undetermined().because(new Evidence(item.size() + " may still change", item.at()))
                    : Fact.of(java.util.stream.LongStream.rangeClosed(1, item.size()).filter(d -> item.size() % d == 0).boxed().toList()));

    /**
     * What the toy flow returns: its request, as text, and each waypoint as crossed: described, or null for an
     * alternative not taken (it takes each {@code or}'s first).
     */
    public record Step(String text, List<String> waypoints) {
        public Step {
            waypoints = java.util.Collections.unmodifiableList(new java.util.ArrayList<>(waypoints));
        }

        public static final EntityType<Step> TYPE = EntityType.of("Step", Step.class, Step::text);
        public static final Attr<Step, String> TEXT = TYPE.attr("text", Prim.STRING, Step::text);
        public static final Attr<Step, List<String>> WAYPOINTS = TYPE.attr("waypoints", ListType.of(Prim.STRING), Step::waypoints);
    }

    /**
     * A toy flow whose methods are klasses: one row describing what it was asked, under maxDepth; partial when a
     * listed endpoint is empty, as if a flow might hide behind it.
     */
    public static final FlowDef<Step> FLOW = FlowDef.of(Step.TYPE, Klass.TYPE, (request, context) -> {
        String subject = request.subject() instanceof MemberRef.Field field ? field.render() : ((TypeSym) request.subject()).id();
        String text = subject + request.source().map(endpoint -> " from " + describe(endpoint)).orElse("")
                + via(request.shape(), request.through())
                + request.sink().map(endpoint -> " to " + describe(endpoint)).orElse("")
                + request.param().map(param -> " param " + param).orElse("") + (request.returns() ? " return" : "") + " depth "
                + context.setting(MAX_DEPTH);
        boolean empty = java.util.stream.Stream.of(request.source(), request.sink()).flatMap(java.util.Optional::stream)
                .anyMatch(endpoint -> endpoint instanceof FlowDef.Methods methods && methods.methods().isEmpty());
        List<String> crossed = new java.util.ArrayList<>(java.util.Collections.nCopies(request.through().size(), (String) null));
        cross(request.shape(), request.through(), crossed);
        return new Rows<>(List.of(Fact.of(new Step(text, crossed))), empty ? Completeness.PARTIAL : Completeness.COMPLETE, List.of(), List.of());
    }).withParameters(Prim.STRING).withCalls(Prim.INT).withWaypoints(Step.WAYPOINTS);

    /** The waypoints as text: {@code via a via b} in order, {@code via (a or b)} for alternatives. */
    private static String via(FlowDef.Shape shape, List<FlowDef.Endpoint> through) {
        return switch (shape) {
            case FlowDef.InOrder inOrder -> inOrder.parts().stream().map(part -> " via " + waypoints(part, through))
                    .collect(java.util.stream.Collectors.joining());
            default -> " via " + waypoints(shape, through);
        };
    }

    private static String waypoints(FlowDef.Shape shape, List<FlowDef.Endpoint> through) {
        return switch (shape) {
            case FlowDef.Leaf leaf -> describe(through.get(leaf.index()));
            case FlowDef.InOrder inOrder -> inOrder.parts().stream().map(part -> waypoints(part, through))
                    .collect(java.util.stream.Collectors.joining(" via "));
            case FlowDef.AnyOf anyOf -> anyOf.parts().stream().map(part -> waypoints(part, through))
                    .collect(java.util.stream.Collectors.joining(" or ", "(", ")"));
        };
    }

    /** Each waypoint crossed, described: all of waypoints in order, the first of alternatives. */
    private static void cross(FlowDef.Shape shape, List<FlowDef.Endpoint> through, List<String> crossed) {
        switch (shape) {
            case FlowDef.Leaf leaf -> crossed.set(leaf.index(), describe(through.get(leaf.index())));
            case FlowDef.InOrder inOrder -> inOrder.parts().forEach(part -> cross(part, through, crossed));
            case FlowDef.AnyOf anyOf -> cross(anyOf.parts().getFirst(), through, crossed);
        }
    }

    private static String describe(FlowDef.Endpoint endpoint) {
        return switch (endpoint) {
            case FlowDef.Ref ref -> ref.method().render();
            case FlowDef.Methods methods -> methods.methods().stream().map(fact -> ((Klass) fact.value()).name())
                    .collect(java.util.stream.Collectors.joining(", ", "[", "]"));
            case FlowDef.Parameters parameters -> parameters.parameters().stream().map(fact -> (String) fact.value())
                    .collect(java.util.stream.Collectors.joining(", ", "params [", "]"));
            case FlowDef.Calls calls -> calls.calls().stream().map(fact -> String.valueOf(fact.value()))
                    .collect(java.util.stream.Collectors.joining(", ", "calls [", "]"));
        };
    }

    public static final Fn2<Klass, TypeSym, Tri> HAS = Fn2.of("has", Prim.BOOL, "klass", Klass.TYPE, "annotation", Builtins.ANNOTATION,
            (klass, annotation, context) -> Fact.of(Tri.of(annotation.candidates().stream().anyMatch(c -> klass.annotations().contains(c.name())))));

    /**
     * What three domains register: {@code test.alpha} the shapes, an item's shapes, a setting, an assumption and a
     * definition it exports; {@code test.alpha}, {@code test.beta} and {@code other.gamma} a function {@code covers}
     * each, so a query that brings in two of them qualifies it; {@code test.beta} a variant and a family of the
     * built-in signals, whose other variant is built in.
     */
    public static final class Domains {
        public record Shape(String name, long sides) {
            public static final EntityType<Shape> TYPE = EntityType.of("Shape", Shape.class, Shape::name);
            public static final Attr<Shape, String> NAME = TYPE.attr("name", Prim.STRING, Shape::name);
            public static final Attr<Shape, Long> SIDES = TYPE.attr("sides", Prim.INT, Shape::sides);
        }

        public static final RelationDef<Shape> SHAPE = RelationDef.of("shape", Shape.TYPE);

        /** An item's shapes: a triangle for a, a square for b. */
        public static final MultiAttr<Item, Shape> ITEM_SHAPES = Item.TYPE.many("shapes", Shape.TYPE, (item, facts) -> MultiAttr.complete(
                facts.rows(SHAPE).stream().filter(shape -> shape.value().sides() == item.size() + 2).toList()));

        /** alpha's covers: a is at least as big as b; beta's: they are the same size; gamma's: a is smaller. */
        public static final Fn2<Item, Item, Tri> ALPHA_COVERS = Fn2.of("covers", Prim.BOOL, "a", Item.TYPE, "b", Item.TYPE,
                (a, b, context) -> Fact.of(Tri.of(a.size() >= b.size())));
        public static final Fn2<Item, Item, Tri> BETA_COVERS = Fn2.of("covers", Prim.BOOL, "a", Item.TYPE, "b", Item.TYPE,
                (a, b, context) -> Fact.of(Tri.of(a.size() == b.size())));
        public static final Fn2<Item, Item, Tri> GAMMA_COVERS = Fn2.of("covers", Prim.BOOL, "a", Item.TYPE, "b", Item.TYPE,
                (a, b, context) -> Fact.of(Tri.of(a.size() < b.size())));

        public static final SettingDef<Long> PRECISION = SettingDef.atLeast("precision", 1, 0);
        public static final Named TIDY = new Named("tidy");

        /** A Java definition test.alpha exports: the triangles. */
        public static final dev.crain.bjteprobe.query.dsl.Def0<Shape> TRIANGLES = dev.crain.bjteprobe.query.dsl.Def0.def("triangles", () -> {
            dev.crain.bjteprobe.query.dsl.Var<Shape> s = SHAPE.as("s");
            return dev.crain.bjteprobe.query.dsl.Dsl.from(s).where(s.get(Shape.SIDES).eq(3L)).select(s);
        });

        private static final FactStrategy SHAPES = strategy("shape.data", Applicability.ALWAYS, List.of(SHAPE), extraction -> {
            extraction.add(SHAPE, Fact.of(new Shape("triangle", 3)));
            extraction.add(SHAPE, Fact.of(new Shape("square", 4)));
        });

        /** What a signal's variants are: both are waves. */
        public interface Wave {
        }

        public static final class Am implements Wave {
        }

        public static final class Fm implements Wave {
        }

        public enum Channels { MONO, STEREO }

        /**
         * A built-in relation's rows, told apart by band: am's variant is built in, and test.beta registers fm's and
         * the family of both, so their attributes, and the type {@code Channels}, are read where test.beta is in scope.
         */
        public record Signal(String band, long frequency) {
            public static final EntityType<Signal> TYPE = EntityType.of("Signal", Signal.class, signal -> signal.band() + " " + signal.frequency());
            public static final Attr<Signal, String> BAND = TYPE.attr("band", Prim.STRING, Signal::band);

            static {
                TYPE.discriminator(BAND);
            }

            /** In kHz. */
            public static final Attr<Signal, Long> FREQUENCY = TYPE.attr("frequency", Prim.INT, Signal::frequency);
            public static final Family<Signal> WAVES = TYPE.family("Wave", Wave.class);
            public static final Variant<Signal> AM = TYPE.variant("am", Am.class);
            public static final Variant<Signal> FM = TYPE.variant("fm", Fm.class);
            /** In metres. */
            public static final Attr<Signal, Long> WAVELENGTH = WAVES.attr("wavelength", Prim.INT, signal -> 300_000 / signal.frequency());
            public static final Attr<Signal, Long> CARRIER = AM.attr("carrier", Prim.INT, Signal::frequency);
            public static final Attr<Signal, Channels> CHANNELS = FM.attr("channels", EnumType.of(Channels.class), signal -> Channels.STEREO);
        }

        public static final RelationDef<Signal> SIGNAL = RelationDef.of("signal", Signal.TYPE);

        private static final FactStrategy SIGNALS = strategy("signal.data", Applicability.ALWAYS, List.of(SIGNAL), extraction -> {
            extraction.add(SIGNAL, Fact.of(new Signal("am", 900)));
            extraction.add(SIGNAL, Fact.of(new Signal("fm", 100_000)));
        });

        private Domains() {
        }

        static void contribute(Schema.Builder schema) {
            schema.domain("test.alpha").relation(SHAPE).strategy(SHAPES).navigation(ITEM_SHAPES).function(ALPHA_COVERS).setting(PRECISION)
                    .assumption(AssumptionDef.of("tidy", () -> TIDY, AssumptionDef.Intents.key("tidy"))).definition(TRIANGLES);
            schema.domain("test.beta").function(BETA_COVERS).variant(Signal.FM).family(Signal.WAVES);
            schema.domain("other.gamma").function(GAMMA_COVERS);
            schema.relation(SIGNAL).strategy(SIGNALS).variant(Signal.AM);
        }
    }

    @Override
    public void contribute(Schema.Builder schema) {
        Domains.contribute(schema);
        // The routes and their covers functions, in a domain of their own: test.alpha and test.beta have a covers too.
        schema.domain("sample.routes").relation(ROUTE).function(COVERS).function(COVERS_ALL);
        List.of(ITEM, KLASS, MARK, FIGURE, PIECE, PART, TILE, FEATURE, BROKEN, PING, PONG, LEFT, RIGHT, SCOPED, TASK).forEach(schema::relation);
        STRATEGIES.forEach(schema::strategy);
        schema.strategy(TASKS);
        schema.domain("sample.gadgets").relation(GADGET).strategy(OLD_GADGET).strategy(NEW_GADGET).function(GADGET_LEVEL);
        schema.function(BLUE_PARTS).function(UNDECLARED_PARTS).function(GREEN_PARTS).function(MEMO_BLUE_PARTS)
                .reads(MEMO_BLUE_PARTS, Reads.of(PART, Part.COLOUR, List.of("blue")))
                .reads(BLUE_PARTS, Reads.of(PART, Part.COLOUR, List.of("blue"))).reads(GREEN_PARTS, Reads.of(PART, Part.COLOUR, List.of("blue")));
        schema.component(LIB).function(BIG).function(HAS).function(WITHIN).function(LIVE).function(HALF).function(DEEP).function(LETTERS).function(DIVISORS).matcher(KLASS_MATCHER).matcher(MARK_MATCHER)
                .attributes(List.of(MARKER_LEVEL, MARKER_NOTE, MARKER_TAGS, OTHER_LEVEL, LABELLED_VALUE, CAPTIONED_VALUE, CAPTIONED_COLOR))
                .assumption(AssumptionDef.of("closed", () -> CLOSED, AssumptionDef.Intents.key("closed")))
                .assumption(AssumptionDef.of(Schema.CONFIG_CLOSED, () -> new Named("config closed"), AssumptionDef.Intents.key(Schema.CONFIG_CLOSED)))
                .assumption(AssumptionDef.variadic("tags", Prim.STRING, tags -> new Named("tags" + tags), AssumptionDef.Intents.key("tags")))
                .setting(MAX_DEPTH)
                .setting(Schema.IGNORE_DEAD_CODE)
                .setting(SCOPE)
                .strategy(SCOPED_ITEMS)
                .flow(FLOW)
                .symbols(List.of(MARKER, OTHER, DUP_A, DUP_B, BASE, LABELLED, CAPTIONED))
                .variant(Figure.CIRCLE).variant(Figure.RING).variant(Figure.SQUARE).family(Figure.ROUND);
    }

    private static TypeSym type(String id, String name) {
        return new TypeSym(id, List.of(new Candidate(name, LIB, VersionRange.ALL)));
    }

    private static FactStrategy strategy(String id, Applicability applicability, List<RelationDef<?>> produces,
            java.util.function.Consumer<Extraction> body) {
        return new FactStrategy() {
            @Override
            public String id() {
                return id;
            }

            @Override
            public Applicability applicability() {
                return applicability;
            }

            @Override
            public List<RelationDef<?>> produces() {
                return produces;
            }

            @Override
            public void extract(Extraction extraction) {
                body.accept(extraction);
            }
        };
    }

    /** A scan with no code, test-lib 2.0 on a complete classpath; its vocabulary says only that {@code com.acme.Missing} is absent. */
    public static Scan scan() {
        Platform platform = new Platform(List.of(Detected.exactly(LIB, Version.parse("2.0"), List.of())), name -> Tri.FALSE, true, List.of());
        return Scan.of("test", platform, vocabulary(), Map.of());
    }

    /** A scan of a complete classpath with test-lib as {@code detected} says: none, for a classpath without it. */
    public static Scan scan(String name, List<Detected> detected) {
        Platform platform = new Platform(detected, ignored -> Tri.FALSE, true, List.of());
        return Scan.of(name, platform, vocabulary(), Map.of());
    }

    /** A scan that can't tell test-lib's version: an incomplete classpath with no version information. */
    public static Scan unknownScan() {
        Platform platform = new Platform(List.of(), name -> Tri.UNKNOWN, false, List.of());
        return Scan.of("test-unknown", platform, vocabulary(), Map.of());
    }

    private static Vocabulary vocabulary() {
        return symbol -> {
            boolean missing = symbol.id().equals("com.acme.Missing");
            return new Resolved(symbol, missing ? new TreeSet<>() : new TreeSet<>(symbol.candidates().stream().map(Candidate::name).toList()),
                    missing ? Resolved.How.ABSENT : Resolved.How.PRESENT, List.of());
        };
    }
}
