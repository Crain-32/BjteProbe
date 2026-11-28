package dev.crain.bjteprobe.spring.web;

import dev.crain.bjteprobe.core.Location;
import dev.crain.bjteprobe.core.Tri;
import dev.crain.bjteprobe.dataflow.DomainValue;
import dev.crain.bjteprobe.dataflow.Source;
import dev.crain.bjteprobe.dataflow.Val;
import dev.crain.bjteprobe.query.schema.Attr;
import dev.crain.bjteprobe.query.schema.CoarseKey;
import dev.crain.bjteprobe.query.schema.EntityType;
import dev.crain.bjteprobe.query.schema.ListType;
import dev.crain.bjteprobe.query.schema.Prim;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.EnumSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.SortedSet;
import java.util.TreeSet;
import java.util.function.BiFunction;
import java.util.function.UnaryOperator;
import java.util.stream.Collectors;

/**
 * A request denotation: the requests a handler mapping or a matcher reaches, as a set of (HTTP method, path, dispatcher
 * type), in the request-path key space (see {@code docs/architecture.md}). The first {@link DomainValue}: dataflow
 * carries it as {@link Val.Domain}, and {@code covers}, {@code overlaps} and {@code moreSpecific} relate two
 * ({@link RequestRelations}).
 *
 * <ul>
 *   <li><b>Alternatives.</b> A pattern is a union of {@link Alternative}s, each the product of its HTTP methods (none
 *       listed: any), its path in its {@link PathDialect}, and its dispatcher types (none listed: any). A mapping with two
 *       paths has two.</li>
 *   <li><b>Holes.</b> A part of the text no one knows (a value the code doesn't fix, a prefix nothing traced) is a
 *       {@link Hole}: the relations are TRUE only for every text it may hold, FALSE for none, and otherwise UNKNOWN,
 *       citing it.</li>
 *   <li><b>Readings.</b> Where the value is one of several (two paths of a method meet, or a dataflow {@code OneOf}),
 *       each is a {@link Reading}; a relation is TRUE or FALSE only when it is so for every reading.</li>
 *   <li><b>The dialect is on the value</b>, stamped by whoever builds it from the version facts
 *       ({@link PathMatching}), so the relations are pure and can be keyed ({@link #bucket}).</li>
 *
 *   <li><b>Mapped requests.</b> Security's {@code MvcRequestMatcher} reads a request a handler mapping maps as the
 *       mapping does, and any other with {@code AntPathMatcher} ({@code mvcMatcherFallback}). Such a pattern has
 *       {@link #unmapped} readings beside its own; a handler's request is {@link #mapped}, and against it the pattern
 *       reads only its own. Against anything else a request reads one or the other, not knowing which: a mix
 *       ({@link #mixes}).</li>
 * </ul>
 *
 * <p>Paths are what the request's path is within the application: the servlet path and the path within it, without the
 * context path, as Security matches them. A query string isn't part of the key: a regex reads it ({@link PathExpr}).
 *
 * @param readings the readings, one of which holds; for a request a handler mapping maps, where {@code unmapped} differ
 * @param unmapped the readings for a request no handler mapping maps, where they differ from {@code readings}: an
 *                 {@code MvcRequestMatcher}'s {@code AntPathMatcher} fallback. Empty when they don't
 * @param mapped   every request it matches is one a handler mapping maps: a handler's request
 */
public record RequestPattern(List<Reading> readings, List<Reading> unmapped, boolean mapped) implements DomainValue {
    /** More readings than this aren't merged: dataflow keeps the values apart, as a {@code OneOf}. */
    static final int MAX_READINGS = 8;

    public static final EntityType<RequestPattern> TYPE = EntityType.of("RequestPattern", RequestPattern.class, RequestPattern::render);
    /** Each alternative's path as written, a hole as {@code <?>}, in order and without repeats. */
    public static final Attr<RequestPattern, List<String>> PATHS = TYPE.attr("paths", ListType.of(Prim.STRING), RequestPattern::paths);
    /** The HTTP methods, by name, when every alternative has the same ones; empty for any method. */
    public static final Attr<RequestPattern, List<String>> METHODS = TYPE.attr("methods", ListType.of(Prim.STRING),
            pattern -> pattern.common(alternative -> List.copyOf(alternative.methods())));
    /** The dispatcher types, when every alternative has the same ones; empty for any. */
    public static final Attr<RequestPattern, List<String>> DISPATCHER_TYPES = TYPE.attr("dispatcherTypes", ListType.of(Prim.STRING),
            pattern -> pattern.common(alternative -> alternative.dispatcherTypes().stream().map(Enum::name).toList()));
    /** The dialect, when every alternative has the same one. */
    public static final Attr<RequestPattern, PathDialect> DIALECT = TYPE.attr("dialect", PathDialect.TYPE,
            pattern -> pattern.common(Alternative::dialect));
    /**
     * Whether its HTTP methods are what it matches, not an upper bound ({@link Alternative#inexactMethods}): a router
     * predicate the scanner can't read may narrow them.
     */
    public static final Attr<RequestPattern, Tri> METHODS_EXACT = TYPE.attr("methodsExact", Prim.BOOL,
            pattern -> Tri.of(pattern.alternatives().stream().allMatch(Alternative::methodsExact)));
    /** Whether every request it matches is one a handler mapping maps: a handler's request. */
    public static final Attr<RequestPattern, Tri> MAPPED = TYPE.attr("mapped", Prim.BOOL, pattern -> Tri.of(pattern.mapped()));
    /** Whether nothing in it is unknown: no hole, exact methods, and one reading. */
    public static final Attr<RequestPattern, Tri> EXACT = TYPE.attr("exact", Prim.BOOL, pattern -> Tri.of(pattern.exact()));
    /** What each hole stands for, as the evidence of an UNKNOWN relation names it. */
    public static final Attr<RequestPattern, List<String>> HOLES = TYPE.attr("holes", ListType.of(Prim.STRING),
            pattern -> pattern.holes().stream().map(Hole::why).distinct().toList());

    /** The dispatches a servlet request may be on ({@code jakarta.servlet.DispatcherType}, {@code javax} before). */
    public enum DispatcherType { REQUEST, FORWARD, INCLUDE, ERROR, ASYNC }

    /** Part of a pattern's text. */
    public sealed interface Part permits Text, Hole {
    }

    /** Text as written. */
    public record Text(String text) implements Part {
    }

    /**
     * Text no one knows, which may hold anything, slashes too.
     *
     * @param why   what it stands for: the value the code passes ({@code p1(id)}), or why nothing was traced
     * @param where where it was read, for the evidence
     * @param value the dataflow value it came from, if any: substituting a caller's arguments may make it known
     */
    public record Hole(String why, Location where, Optional<Val> value) implements Part {
        public static Hole of(String why, Location where) {
            return new Hole(why, where, Optional.empty());
        }
    }

    /**
     * One way the pattern may be: a union of alternatives. With none it matches no request ({@link #nothing()}): what
     * {@code ignoring()} takes where no customizer that gives it a matcher runs. The relations read it so: it covers
     * nothing and overlaps nothing, and every pattern covers it.
     */
    public record Reading(List<Alternative> alternatives) {
        public Reading {
            alternatives = List.copyOf(alternatives);
        }
    }

    /**
     * The product of HTTP methods, a path in a dialect, and dispatcher types. Its methods may be an upper bound
     * ({@link #inexactMethods}), as a hole is for its path: it matches some of them, not knowing which.
     */
    public static final class Alternative {
        private final SortedSet<String> methods;
        private final String inexactMethods;
        private final Set<DispatcherType> dispatcherTypes;
        private final List<Part> parts;
        private final PathDialect dialect;
        private final PathExpr path;

        private Alternative(Collection<String> methods, String inexactMethods, Collection<DispatcherType> dispatcherTypes, List<Part> parts,
                PathDialect dialect) {
            this.methods = Collections.unmodifiableSortedSet(new TreeSet<>(methods));
            // Kept for a single method too: what may narrow the methods may reject the alternative whole.
            this.inexactMethods = inexactMethods;
            this.dispatcherTypes = dispatcherTypes.isEmpty() ? Set.of() : Collections.unmodifiableSet(EnumSet.copyOf(dispatcherTypes));
            this.parts = join(parts);
            this.dialect = dialect;
            this.path = PathExpr.parse(raw(this.parts), dialect);
        }

        static Alternative of(Collection<String> methods, Collection<DispatcherType> dispatcherTypes, List<Part> parts, PathDialect dialect) {
            return new Alternative(methods, null, dispatcherTypes, parts, dialect);
        }

        /** Upper-case names; empty for any method. */
        public SortedSet<String> methods() {
            return methods;
        }

        /**
         * Why its methods are an upper bound, or null when they are exact: it matches a subset of {@link #methods} (of
         * every method, when that is empty), each with its whole path, not knowing which; the subset may be empty, as an
         * unread predicate may reject the alternative whole, though not every alternative of a pattern. A relation is
         * UNKNOWN wherever the methods decide.
         */
        public String inexactMethods() {
            return inexactMethods;
        }

        public boolean methodsExact() {
            return inexactMethods == null;
        }

        /** Empty for any dispatch. */
        public Set<DispatcherType> dispatcherTypes() {
            return dispatcherTypes;
        }

        /** The path's text, holes included. */
        public List<Part> parts() {
            return parts;
        }

        public PathDialect dialect() {
            return dialect;
        }

        PathExpr path() {
            return path;
        }

        /** The path as written, a hole as {@code <?>}. */
        public String text() {
            return parts.stream().map(part -> switch (part) {
                case Text text -> text.text();
                case Hole ignored -> "<?>";
            }).collect(Collectors.joining());
        }

        public boolean exact() {
            return methodsExact() && parts.stream().noneMatch(Hole.class::isInstance);
        }

        Alternative with(Collection<String> newMethods, Collection<DispatcherType> newTypes, List<Part> newParts) {
            return new Alternative(newMethods, inexactMethods, newTypes, newParts, dialect);
        }

        Alternative withInexactMethods(String why) {
            return new Alternative(methods, inexactMethods == null ? why : inexactMethods, dispatcherTypes, parts, dialect);
        }

        // The parsed path is derived from the parts and the dialect, so it is left out of equality.
        @Override
        public boolean equals(Object other) {
            return other instanceof Alternative that && methods.equals(that.methods) && Objects.equals(inexactMethods, that.inexactMethods)
                    && dispatcherTypes.equals(that.dispatcherTypes) && parts.equals(that.parts) && dialect.equals(that.dialect);
        }

        @Override
        public int hashCode() {
            return Objects.hash(methods, inexactMethods, dispatcherTypes, parts, dialect);
        }

        // The parts too, so two alternatives that print alike but hold different holes don't compare equal (Val's order
        // breaks a tie of renders by toString, and a OneOf is a sorted set).
        @Override
        public String toString() {
            return render(List.of(this)) + " " + parts;
        }
    }

    public RequestPattern {
        readings = List.copyOf(readings);
        unmapped = List.copyOf(unmapped);
        if (readings.isEmpty()) {
            throw new IllegalArgumentException("a pattern has at least one reading");
        }
        if (unmapped.equals(readings)) {
            unmapped = List.of();
        }
    }

    /** A pattern that reads every request alike, mapped or not. */
    public RequestPattern(List<Reading> readings) {
        this(readings, List.of(), false);
    }

    // ---- Building ----

    /** A path in {@code dialect}, for any method and dispatch. */
    public static RequestPattern of(String text, PathDialect dialect) {
        return of(List.of(new Text(text)), dialect);
    }

    /** A path written in parts, holes among them, for any method and dispatch. */
    public static RequestPattern of(List<? extends Part> parts, PathDialect dialect) {
        return single(Alternative.of(List.of(), List.of(), List.copyOf(parts), dialect));
    }

    /**
     * A path a dataflow value gives: a constant is its text; a concatenation its parts, each part the code doesn't fix a
     * hole; a {@code OneOf} one reading per option; a request pattern already built, itself; anything else one hole.
     * {@code where} is cited by the holes.
     */
    public static RequestPattern of(Val value, PathDialect dialect, Location where) {
        return switch (value) {
            case Val.Domain domain when domain.value() instanceof RequestPattern pattern -> pattern;
            case Val.OneOf oneOf when oneOf.options().size() <= MAX_READINGS ->
                    oneOf(oneOf.options().stream().map(option -> of(option, dialect, where)).toList());
            default -> of(parts(value, where), dialect);
        };
    }

    /** No request: one reading with no alternative, {@code nothing}. See {@link Reading}. */
    public static RequestPattern nothing() {
        return new RequestPattern(List.of(new Reading(List.of())));
    }

    /** What a matcher no one can read matches: every request, as an upper bound, unknown. */
    public static RequestPattern unknown(String why, Location where) {
        return of(List.of(Hole.of(why, where)), PathDialect.UNKNOWN);
    }

    /**
     * Every alternative of each, as one pattern: a mapping or matcher with several paths. Patterns with several readings
     * give a reading per combination; past {@link #MAX_READINGS} of them, such a pattern reads as unknown (every
     * request, an upper bound), which stays sound.
     */
    public static RequestPattern union(List<RequestPattern> patterns) {
        if (patterns.isEmpty()) {
            throw new IllegalArgumentException("a union of no patterns matches nothing, which no pattern is");
        }
        List<Reading> mappedReadings = combine(patterns.stream().map(RequestPattern::readings).toList());
        boolean fallback = patterns.stream().anyMatch(pattern -> !pattern.unmapped().isEmpty());
        List<Reading> unmappedReadings = fallback ? combine(patterns.stream().map(RequestPattern::unmappedReadings).toList()) : List.of();
        return new RequestPattern(mappedReadings, unmappedReadings, patterns.stream().allMatch(RequestPattern::mapped));
    }

    /** Each combination of one reading of each, as one reading: a union's. */
    private static List<Reading> combine(List<List<Reading>> each) {
        List<List<Alternative>> combinations = List.of(List.of());
        for (List<Reading> of : each) {
            List<Reading> readings = of;
            if (combinations.size() * readings.size() > MAX_READINGS) {
                readings = unknown("one of " + readings.size() + " patterns: " + new RequestPattern(of).render(), Location.NOWHERE).readings();
            }
            List<List<Alternative>> next = new ArrayList<>();
            for (List<Alternative> combination : combinations) {
                for (Reading reading : readings) {
                    List<Alternative> more = new ArrayList<>(combination);
                    reading.alternatives().stream().filter(alternative -> !more.contains(alternative)).forEach(more::add);
                    next.add(more);
                }
            }
            combinations = next;
        }
        return combinations.stream().distinct().map(Reading::new).toList();
    }

    /** One of these, not knowing which: each pattern's readings are this one's, and so are their unmapped ones. */
    public static RequestPattern oneOf(List<RequestPattern> patterns) {
        List<Reading> readings = new ArrayList<>();
        List<Reading> unmapped = new ArrayList<>();
        boolean fallback = patterns.stream().anyMatch(pattern -> !pattern.unmapped().isEmpty());
        for (RequestPattern pattern : patterns) {
            addNew(readings, pattern.readings());
            if (fallback) {
                addNew(unmapped, pattern.unmappedReadings());
            }
        }
        return new RequestPattern(readings, unmapped, patterns.stream().allMatch(RequestPattern::mapped));
    }

    private static void addNew(List<Reading> into, List<Reading> readings) {
        for (Reading reading : readings) {
            if (!into.contains(reading)) {
                into.add(reading);
            }
        }
    }

    /** As a handler's request: every request it matches, a handler mapping maps. */
    public RequestPattern asMapped() {
        return new RequestPattern(readings, unmapped, true);
    }

    /**
     * With {@code fallback}'s readings for a request no handler mapping maps: an {@code MvcRequestMatcher}, which matches
     * those with {@code AntPathMatcher} ({@code mvcMatcherFallback}).
     */
    public RequestPattern unmappedAs(RequestPattern fallback) {
        return new RequestPattern(readings, fallback.readings(), mapped);
    }

    /** The readings for a request no handler mapping maps: the unmapped ones, or, where they don't differ, its own. */
    public List<Reading> unmappedReadings() {
        return unmapped.isEmpty() ? readings : unmapped;
    }

    /**
     * How it reads the requests {@code other} may match: a list of mixes, one of which holds; each mix a list of readings
     * applied per request, a request reading one of them, not knowing which.
     * Against a handler's request (mapped), or where it reads every request alike, each reading is a mix of its own.
     * Otherwise each reading is mixed with every unmapped one: an {@code MvcRequestMatcher} reads a request a handler maps
     * as MVC does and any other with its fallback, and {@code MVC_OR_ANT} a request to the DispatcherServlet as MVC and
     * any other as Ant. Unmapped readings that are each one of several global readings (two {@code antPathMatching}
     * rows) are mixed too, which is weaker, so still sound.
     */
    public List<List<Reading>> mixes(RequestPattern other) {
        if (other.mapped() || unmapped.isEmpty()) {
            return readings.stream().map(List::of).toList();
        }
        List<List<Reading>> mixes = new ArrayList<>();
        for (Reading reading : readings) {
            List<Reading> mix = new ArrayList<>(List.of(reading));
            addNew(mix, unmapped);
            mixes.add(List.copyOf(mix));
        }
        return mixes;
    }

    /** Limited to these HTTP methods (upper-cased; empty for any), in place of the ones it had. */
    public RequestPattern methods(Collection<String> names) {
        Set<String> upper = names.stream().map(name -> name.toUpperCase(Locale.ROOT)).collect(Collectors.toCollection(TreeSet::new));
        return map(alternative -> alternative.with(upper, alternative.dispatcherTypes(), alternative.parts()));
    }

    /**
     * Limited to these HTTP methods as a handler mapping is: a mapping for GET also answers HEAD, as
     * {@code RequestMethodsRequestCondition.getMatchingCondition} matches a HEAD request to a GET mapping (MVC and
     * WebFlux; {@code git show} of v5.3.31, v6.2.19 and v7.0.0). Empty is any method.
     */
    public RequestPattern handlerMethods(Collection<String> names) {
        Set<String> upper = names.stream().map(name -> name.toUpperCase(Locale.ROOT)).collect(Collectors.toCollection(TreeSet::new));
        if (upper.contains("GET")) {
            upper.add("HEAD");
        }
        return methods(upper);
    }

    /**
     * With its HTTP methods an upper bound, saying why: it matches some of them (each alternative's), not knowing which.
     * A router predicate the scanner can't read may narrow them.
     */
    public RequestPattern inexactMethods(String why) {
        return map(alternative -> alternative.withInexactMethods(why));
    }

    /** Limited to these dispatches (empty for any), in place of the ones it had. */
    public RequestPattern dispatcherTypes(Collection<DispatcherType> types) {
        return map(alternative -> alternative.with(alternative.methods(), types, alternative.parts()));
    }

    /**
     * With {@code prefix} before each path: a servlet path, a base path, or a hole where the prefix wasn't traced. A
     * slash the prefix ends with and the path starts with is written once. A regex already matches the whole path, and
     * an unknown matcher is every path, so neither changes.
     */
    public RequestPattern prefixed(List<? extends Part> prefix) {
        return map(alternative -> switch (alternative.dialect().kind()) {
            case REGEX, UNKNOWN -> alternative;
            case ANT, PATH_PATTERN -> alternative.with(alternative.methods(), alternative.dispatcherTypes(), slashOnce(prefix, alternative.parts()));
        });
    }

    public RequestPattern prefixed(String prefix) {
        return prefixed(List.of(new Text(prefix)));
    }

    private static List<Part> slashOnce(List<? extends Part> prefix, List<Part> path) {
        List<Part> parts = new ArrayList<>(prefix);
        List<Part> rest = new ArrayList<>(path);
        if (!parts.isEmpty() && parts.getLast() instanceof Text last && last.text().endsWith("/") && !rest.isEmpty()
                && rest.getFirst() instanceof Text first && first.text().startsWith("/")) {
            rest.set(0, new Text(first.text().substring(1)));
        }
        parts.addAll(rest);
        return parts;
    }

    /**
     * Each alternative's path with its holes replaced by what {@code fill} gives (itself, to keep one), told whether the
     * hole starts the path: the text a placeholder resolves to, say, read in the alternative's dialect as written.
     */
    RequestPattern fillHoles(BiFunction<Hole, Boolean, List<Part>> fill) {
        if (holes().isEmpty()) {
            return this;
        }
        return map(alternative -> {
            List<Part> parts = new ArrayList<>();
            for (Part part : alternative.parts()) {
                if (part instanceof Hole hole) {
                    parts.addAll(fill.apply(hole, parts.isEmpty()));
                } else {
                    parts.add(part);
                }
            }
            return alternative.with(alternative.methods(), alternative.dispatcherTypes(), parts);
        });
    }

    private RequestPattern map(UnaryOperator<Alternative> change) {
        return new RequestPattern(map(readings, change), map(unmapped, change), mapped);
    }

    private static List<Reading> map(List<Reading> readings, UnaryOperator<Alternative> change) {
        return readings.stream().map(reading -> new Reading(reading.alternatives().stream().map(change).toList())).toList();
    }

    private static RequestPattern single(Alternative alternative) {
        return new RequestPattern(List.of(new Reading(List.of(alternative))));
    }

    private static List<Part> parts(Val value, Location where) {
        List<Part> out = new ArrayList<>();
        switch (value) {
            case Val.Const constant when constant.value() instanceof String text -> out.add(new Text(text));
            case Val.Concat concat -> {
                for (Val.Concat.Part part : concat.parts()) {
                    switch (part) {
                        case Val.Concat.Text text -> out.add(new Text(text.text()));
                        case Val.Concat.Value inner -> out.addAll(parts(inner.value(), where));
                    }
                }
            }
            default -> out.add(new Hole(value.render(), where, Optional.of(value)));
        }
        return out;
    }

    /** Adjacent texts as one, so equal paths written in different pieces are equal. */
    private static List<Part> join(List<Part> parts) {
        List<Part> out = new ArrayList<>();
        for (Part part : parts) {
            if (part instanceof Text text && !out.isEmpty() && out.getLast() instanceof Text previous) {
                out.set(out.size() - 1, new Text(previous.text() + text.text()));
            } else if (!(part instanceof Text text && text.text().isEmpty())) {
                out.add(part);
            }
        }
        return out;
    }

    private static String raw(List<Part> parts) {
        StringBuilder out = new StringBuilder();
        for (Part part : parts) {
            switch (part) {
                case Text text -> out.append(text.text());
                case Hole ignored -> out.append(PathExpr.HOLE);
            }
        }
        return out.toString();
    }

    // ---- Reading ----

    /** Every alternative of every reading, the unmapped ones too. */
    public List<Alternative> alternatives() {
        return java.util.stream.Stream.concat(readings.stream(), unmapped.stream()).flatMap(reading -> reading.alternatives().stream()).toList();
    }

    /**
     * No hole, exact methods, one reading, and at most one unmapped reading: an MVC matcher with its fallback is exact,
     * as whether a request is mapped isn't something the pattern doesn't know, but the request's to say.
     */
    public boolean exact() {
        return readings.size() == 1 && unmapped.size() <= 1 && alternatives().stream().allMatch(Alternative::exact);
    }

    public List<Hole> holes() {
        return alternatives().stream().flatMap(alternative -> alternative.parts().stream()).filter(Hole.class::isInstance)
                .map(Hole.class::cast).toList();
    }

    public List<String> paths() {
        return alternatives().stream().map(Alternative::text).distinct().toList();
    }

    private <V> V common(java.util.function.Function<Alternative, V> property) {
        Set<V> values = alternatives().stream().map(property).collect(Collectors.toCollection(LinkedHashSet::new));
        return values.size() == 1 ? values.iterator().next() : null;
    }

    /**
     * Its coarse key for joins ({@link CoarseKey}): the first segment every path it may match starts with, lower-cased,
     * when that is one literal; otherwise {@link CoarseKey#ANY} (a variable, a wildcard, a hole or a placeholder first).
     * Two patterns whose keys differ match no request in common, so {@code covers}, {@code overlaps} and
     * {@code moreSpecific} are FALSE for them.
     */
    public Object bucket() {
        // A reading of no request is covered by every pattern, so it shares a key with all (otherwise
        // oneof(nothing | /a/**), keyed "a", would make covers(/b, it) FALSE where it is UNKNOWN).
        if (java.util.stream.Stream.concat(readings.stream(), unmapped.stream()).anyMatch(reading -> reading.alternatives().isEmpty())) {
            return CoarseKey.ANY;
        }
        String first = null;
        for (Alternative alternative : alternatives()) {
            String literal = alternative.path().firstLiteral();
            if (literal == null || first != null && !first.equals(literal)) {
                return CoarseKey.ANY;
            }
            first = literal;
        }
        return first == null ? CoarseKey.ANY : first;
    }

    // ---- DomainValue ----

    /**
     * {@code GET,HEAD /greetings/{name} (PATH_PATTERN, trailing slash)}; several readings as {@code oneof(a | b)}; the
     * unmapped readings after {@code else unmapped}: {@code /a/** (PATH_PATTERN) else unmapped /a/** (ANT)}; a reading of no
     * request as {@code nothing}: {@code oneof(nothing | GET /a (PATH_PATTERN))}.
     */
    @Override
    public String render() {
        return unmapped.isEmpty() ? renderReadings(readings) : renderReadings(readings) + " else unmapped " + renderReadings(unmapped);
    }

    private static String renderReadings(List<Reading> readings) {
        List<String> each = readings.stream().map(reading -> render(reading.alternatives())).toList();
        return each.size() == 1 ? each.getFirst() : "oneof(" + String.join(" | ", each) + ")";
    }

    private static String render(List<Alternative> alternatives) {
        if (alternatives.isEmpty()) {
            return "nothing";
        }
        Alternative first = alternatives.getFirst();
        boolean shared = alternatives.stream().allMatch(alternative -> alternative.methods().equals(first.methods())
                && alternative.methodsExact() == first.methodsExact() && alternative.dispatcherTypes().equals(first.dispatcherTypes()) && alternative.dialect().equals(first.dialect()));
        if (shared) {
            return render(first, alternatives.stream().map(Alternative::text).collect(Collectors.joining(", ")));
        }
        return alternatives.stream().map(alternative -> render(alternative, alternative.text())).collect(Collectors.joining("; "));
    }

    /** An upper bound of methods ends in {@code ?}: {@code GET,POST? /a}, and {@code ANY? /a} for some of every method. */
    private static String render(Alternative alternative, String paths) {
        String listed = alternative.methods().isEmpty() ? alternative.methodsExact() ? "" : "ANY" : String.join(",", alternative.methods());
        String methods = listed.isEmpty() ? "" : listed + (alternative.methodsExact() ? "" : "?") + " ";
        String types = alternative.dispatcherTypes().isEmpty() ? ""
                : " on " + alternative.dispatcherTypes().stream().sorted().map(Enum::name).collect(Collectors.joining(","));
        return methods + paths + types + " (" + alternative.dialect().render() + ")";
    }

    @Override
    public SortedSet<Source> sources() {
        SortedSet<Source> all = new TreeSet<>();
        holes().forEach(hole -> hole.value().ifPresent(value -> all.addAll(value.sources())));
        return all;
    }

    @Override
    public int depth() {
        return 1 + holes().stream().mapToInt(hole -> hole.value().map(Val::depth).orElse(0)).max().orElse(0);
    }

    /** Each hole's value in the caller's terms: one that becomes a constant (or a concatenation) is read as text. */
    @Override
    public DomainValue substitute(UnaryOperator<Val> each) {
        if (holes().stream().noneMatch(hole -> hole.value().isPresent())) {
            return this;
        }
        return map(alternative -> {
            List<Part> parts = new ArrayList<>();
            for (Part part : alternative.parts()) {
                if (part instanceof Hole hole && hole.value().isPresent()) {
                    parts.addAll(parts(each.apply(hole.value().get()), hole.where()));
                } else {
                    parts.add(part);
                }
            }
            return alternative.with(alternative.methods(), alternative.dispatcherTypes(), parts);
        });
    }

    /** Where two paths meet: one of the two, as readings, while there are few enough. */
    @Override
    public Optional<DomainValue> merge(DomainValue other) {
        if (!(other instanceof RequestPattern pattern)) {
            return Optional.empty();
        }
        RequestPattern merged = oneOf(List.of(this, pattern));
        return merged.readings().size() <= MAX_READINGS && merged.unmapped().size() <= MAX_READINGS ? Optional.of(merged) : Optional.empty();
    }
}
