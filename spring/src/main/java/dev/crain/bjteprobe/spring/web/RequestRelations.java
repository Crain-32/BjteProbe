package dev.crain.bjteprobe.spring.web;

import dev.crain.bjteprobe.core.Evidence;
import dev.crain.bjteprobe.core.Fact;
import dev.crain.bjteprobe.core.Location;
import dev.crain.bjteprobe.core.Tri;
import dev.crain.bjteprobe.spring.web.PathDialect.Kind;
import dev.crain.bjteprobe.spring.web.RequestPattern.Alternative;
import dev.crain.bjteprobe.spring.web.RequestPattern.DispatcherType;
import dev.crain.bjteprobe.spring.web.RequestPattern.Hole;
import dev.crain.bjteprobe.spring.web.RequestPattern.Reading;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * The relations between two {@link RequestPattern}s, sound three-valued: TRUE only if it holds for every text the holes
 * may hold (and every reading), FALSE only if it holds for none, otherwise UNKNOWN with the holes as evidence. Pure
 * functions of the two values, dialects included, so the {@code spring.web} functions over them can be keyed
 * ({@link WebFunctions}).
 *
 * <p>Each answer rests on a proof or a concrete witness, never on a sample alone being absent: TRUE for
 * {@code covers} is a proof of inclusion, FALSE a request one matches and the other doesn't (or a proof that they are
 * disjoint); TRUE for {@code overlaps} is a request both match (or an inclusion), FALSE a proof of disjointness. What
 * neither settles is UNKNOWN. So {@code /x*} against {@code *y} in one segment, which a witness {@code /xy} would settle,
 * is UNKNOWN: imprecise, never wrong.
 */
public final class RequestRelations {
    /** The methods a request may have that a mapping or matcher can name; {@link #OTHER} stands for any other. */
    static final List<String> METHODS = List.of("GET", "HEAD", "POST", "PUT", "PATCH", "DELETE", "OPTIONS", "TRACE");
    /** A method no list names: only "any method" accepts it. */
    private static final String OTHER = "*";
    private static final Set<DispatcherType> ALL_DISPATCHES = EnumSet.allOf(DispatcherType.class);
    /** A query string a request may have, for a witness: a regex that doesn't accept it doesn't match the request. */
    private static final String QUERY = "x=1";

    private RequestRelations() {
    }

    /** {@code covers(a, b)}: every request {@code b} matches, {@code a} matches too. */
    public static Fact<Tri> covers(RequestPattern a, RequestPattern b) {
        List<Tri> each = new ArrayList<>();
        for (List<Reading> x : a.mixes(b)) {
            for (List<Reading> y : b.mixes(a)) {
                each.add(covers(x, y));
            }
        }
        return answer(all(each), a, b, "whether every request " + b.render() + " matches, " + a.render() + " matches too");
    }

    /** {@code overlaps(a, b)}: some request both match. */
    public static Fact<Tri> overlaps(RequestPattern a, RequestPattern b) {
        return answer(overlap(a, b), a, b, "whether some request matches both " + a.render() + " and " + b.render());
    }

    /**
     * {@code moreSpecific(a, b)}: for a request both match, Spring prefers {@code a}'s pattern to {@code b}'s, by the
     * dialect's comparator ({@code PathPattern.SPECIFICITY_COMPARATOR}, or {@code AntPathMatcher}'s
     * {@code AntPatternComparator}). FALSE when no request matches both, as Spring never compares them; FALSE for a tie.
     * UNKNOWN where they may overlap, or where Spring's ranking can't be read: a hole, a regex or an unknown matcher, or
     * two dialects (one handler mapping reads one).
     */
    public static Fact<Tri> moreSpecific(RequestPattern a, RequestPattern b) {
        Tri overlap = overlap(a, b);
        if (overlap == Tri.FALSE) {
            return Fact.of(Tri.FALSE);
        }
        List<Tri> each = new ArrayList<>();
        for (Alternative x : alternatives(a.readings(), a.mixes(b))) {
            for (Alternative y : alternatives(b.readings(), b.mixes(a))) {
                if (meets(x, y) && x.path().mayIntersect(y.path())) {
                    each.add(ranked(x, y));
                }
            }
        }
        return answer(overlap.and(all(each)), a, b, "whether Spring prefers " + a.render() + " to " + b.render());
    }

    /** Every alternative of every reading a mix holds. */
    private static List<Alternative> alternatives(List<Reading> readings, List<List<Reading>> mixes) {
        List<Reading> all = new ArrayList<>(readings);
        mixes.forEach(mix -> mix.stream().filter(reading -> !all.contains(reading)).forEach(all::add));
        return all.stream().flatMap(reading -> reading.alternatives().stream()).toList();
    }

    // ---- covers ----

    /**
     * {@code covers} between two mixes ({@link RequestPattern#mixes}): each request reads one reading of each, not
     * knowing which. TRUE where every reading of {@code a} covers every one of {@code b}; FALSE only on one request that
     * every reading of {@code b} matches and none of {@code a} does: two FALSEs on different requests don't make one,
     * as the request each rests on may read the other way.
     */
    private static Tri covers(List<Reading> a, List<Reading> b) {
        if (a.size() == 1 && b.size() == 1) {
            return covers(a.getFirst(), b.getFirst());
        }
        if (a.stream().allMatch(x -> b.stream().allMatch(y -> covers(x, y) == Tri.TRUE))) {
            return Tri.TRUE;
        }
        return Mixed.uncovered(a, b) ? Tri.FALSE : Tri.UNKNOWN;
    }

    private static Tri covers(Reading a, Reading b) {
        boolean proved = b.alternatives().stream().allMatch(alternative -> provedCovered(a, alternative));
        if (proved) {
            return Tri.TRUE;
        }
        // An alternative with inexact methods may match nothing (a predicate rejected it whole), though not all of a
        // reading's: FALSE rests on an exact one, or on every one where all are inexact.
        List<Alternative> exact = b.alternatives().stream().filter(Alternative::methodsExact).toList();
        List<Alternative> inexact = b.alternatives().stream().filter(alternative -> !alternative.methodsExact()).toList();
        if (exact.stream().anyMatch(alternative -> provedUncovered(a, alternative))
                || exact.isEmpty() && inexact.stream().allMatch(alternative -> provedUncovered(a, alternative))) {
            return Tri.FALSE;
        }
        return Tri.UNKNOWN;
    }

    /**
     * Each method and dispatch of {@code b} is accepted by an alternative of {@code a} whose path covers {@code b}'s. A
     * regex of {@code a} covers a path matcher's paths only if it accepts any query after them ({@link PathExpr#acceptsAnyQuery}):
     * the path matcher matches {@code /x?y=1} wherever it matches {@code /x}. Against another regex, both read the query.
     */
    private static boolean provedCovered(Reading a, Alternative b) {
        List<String> methods = b.methods().isEmpty() ? List.of(OTHER) : List.copyOf(b.methods());
        for (String method : methods) {
            for (DispatcherType type : dispatches(b)) {
                boolean found = false;
                for (Alternative candidate : a.alternatives()) {
                    if (accepts(candidate, method, type) && candidate.methodsExact() && candidate.path().provesCovers(b.path())
                            && (candidate.path().acceptsAnyQuery() || b.dialect().kind() == Kind.REGEX)) {
                        found = true;
                        break;
                    }
                }
                if (!found) {
                    return false;
                }
            }
        }
        return true;
    }

    /**
     * Some request {@code b} matches that no alternative of {@code a} does, whatever the holes hold: a method or dispatch
     * none accepts, or a path {@code b} surely matches that none of those accepting it does (with no query string, or,
     * where {@code b} reads no query, with one, which a regex of {@code a} may not accept), or a path none of them shares
     * with {@code b} at all.
     *
     * <p>Where {@code b}'s methods are an upper bound ({@link Alternative#inexactMethods}), it matches some of them, not
     * knowing which: so it must be so for every one. An alternative of {@code a} with inexact methods may accept those it
     * lists, so it counts among those that may (and, in {@link #provedCovered}, never among those that surely do).
     */
    private static boolean provedUncovered(Reading a, Alternative b) {
        List<String> methods = new ArrayList<>(b.methods());
        if (methods.isEmpty()) {
            methods.addAll(METHODS);
            methods.add(OTHER);
        }
        boolean every = !b.methodsExact();
        for (String method : methods) {
            boolean uncovered = uncovered(a, b, method);
            if (uncovered && !every) {
                return true;
            }
            if (!uncovered && every) {
                return false;
            }
        }
        return every;
    }

    /** Some request {@code b} matches with this method that no alternative of {@code a} does. */
    private static boolean uncovered(Reading a, Alternative b, String method) {
        for (DispatcherType type : dispatches(b)) {
            List<Alternative> candidates = a.alternatives().stream().filter(candidate -> accepts(candidate, method, type)).toList();
            if (candidates.isEmpty()) {
                return true;
            }
            for (String witness : b.path().witnesses()) {
                if (candidates.stream().allMatch(candidate -> candidate.path().member(witness) == Tri.FALSE)) {
                    return true;
                }
                if (b.path().acceptsAnyQuery()
                        && candidates.stream().allMatch(candidate -> candidate.path().memberWithQuery(witness, QUERY) == Tri.FALSE)) {
                    return true;
                }
            }
            if (candidates.stream().noneMatch(candidate -> candidate.path().mayIntersect(b.path()))) {
                return true;
            }
        }
        return false;
    }

    // ---- overlaps ----

    private static Tri overlap(RequestPattern a, RequestPattern b) {
        List<Tri> each = new ArrayList<>();
        for (List<Reading> x : a.mixes(b)) {
            for (List<Reading> y : b.mixes(a)) {
                each.add(overlap(x, y));
            }
        }
        return all(each);
    }

    /**
     * {@code overlaps} between two mixes: FALSE where every reading of one is disjoint from every one of the other; TRUE
     * only on one request every reading of both surely matches.
     */
    private static Tri overlap(List<Reading> a, List<Reading> b) {
        if (a.size() == 1 && b.size() == 1) {
            return overlap(a.getFirst(), b.getFirst());
        }
        if (a.stream().allMatch(x -> b.stream().allMatch(y -> overlap(x, y) == Tri.FALSE))) {
            return Tri.FALSE;
        }
        return Mixed.overlapping(a, b) ? Tri.TRUE : Tri.UNKNOWN;
    }

    private static Tri overlap(Reading x, Reading y) {
        Tri any = Tri.FALSE;
        for (Alternative one : x.alternatives()) {
            for (Alternative two : y.alternatives()) {
                Tri paths = meets(one, two) ? overlap(one.path(), two.path()) : Tri.FALSE;
                // Where a side's methods are an upper bound, a request both match is one only if its methods surely meet.
                // ... and only if neither side may be empty: an inexact alternative beside others may be.
                boolean mayBeEmpty = !one.methodsExact() && x.alternatives().size() > 1 || !two.methodsExact() && y.alternatives().size() > 1;
                any = any.or(paths == Tri.TRUE && (!surelyMeets(one, two) || mayBeEmpty) ? Tri.UNKNOWN : paths);
            }
        }
        return any;
    }

    private static Tri overlap(PathExpr a, PathExpr b) {
        if (!a.mayIntersect(b)) {
            return Tri.FALSE;
        }
        // Either side inside the other, which matches something whatever its holes hold.
        if (a.provesCovers(b) || b.provesCovers(a)) {
            return Tri.TRUE;
        }
        for (String witness : a.witnesses()) {
            if (b.member(witness) == Tri.TRUE) {
                return Tri.TRUE;
            }
        }
        for (String witness : b.witnesses()) {
            if (a.member(witness) == Tri.TRUE) {
                return Tri.TRUE;
            }
        }
        return Tri.UNKNOWN;
    }

    /** Whether some method and some dispatch both accept. */
    private static boolean meets(Alternative a, Alternative b) {
        boolean methods = a.methods().isEmpty() || b.methods().isEmpty() || a.methods().stream().anyMatch(b.methods()::contains);
        boolean types = a.dispatcherTypes().isEmpty() || b.dispatcherTypes().isEmpty()
                || a.dispatcherTypes().stream().anyMatch(b.dispatcherTypes()::contains);
        return methods && types;
    }

    /**
     * Whether some method both accept whatever subsets of their methods an inexact side has: an inexact side's every
     * possible method is the exact side's (any method: every one); two inexact sides never surely meet.
     */
    private static boolean surelyMeets(Alternative a, Alternative b) {
        if (a.methodsExact() && b.methodsExact()) {
            return true;
        }
        if (!a.methodsExact() && !b.methodsExact()) {
            return false;
        }
        Alternative inexact = a.methodsExact() ? b : a;
        Alternative exact = a.methodsExact() ? a : b;
        return exact.methods().isEmpty() || !inexact.methods().isEmpty() && exact.methods().containsAll(inexact.methods());
    }

    private static boolean accepts(Alternative alternative, String method, DispatcherType type) {
        boolean methods = alternative.methods().isEmpty() || alternative.methods().contains(method);
        boolean types = alternative.dispatcherTypes().isEmpty() || alternative.dispatcherTypes().contains(type);
        return methods && types;
    }

    private static Set<DispatcherType> dispatches(Alternative alternative) {
        return alternative.dispatcherTypes().isEmpty() ? ALL_DISPATCHES : alternative.dispatcherTypes();
    }

    // ---- moreSpecific ----

    /** TRUE when Spring ranks {@code a}'s pattern before {@code b}'s, FALSE when not, UNKNOWN when the ranking can't be read. */
    private static Tri ranked(Alternative a, Alternative b) {
        Kind kind = a.dialect().kind();
        if (!a.exact() || !b.exact() || kind != b.dialect().kind() || kind != Kind.ANT && kind != Kind.PATH_PATTERN) {
            return Tri.UNKNOWN;
        }
        String one = leadingSlash(a.text());
        String two = leadingSlash(b.text());
        int order = kind == Kind.ANT ? Specificity.ant(one, two) : Specificity.pathPattern(one, two);
        return Tri.of(order < 0);
    }

    private static String leadingSlash(String text) {
        return text.startsWith("/") ? text : "/" + text;
    }

    // ---- answers ----

    /** TRUE if all are, FALSE if all are, otherwise UNKNOWN (no results: FALSE). */
    private static Tri all(List<Tri> each) {
        if (each.isEmpty()) {
            return Tri.FALSE;
        }
        boolean allTrue = each.stream().allMatch(result -> result == Tri.TRUE);
        boolean allFalse = each.stream().allMatch(result -> result == Tri.FALSE);
        return allTrue ? Tri.TRUE : allFalse ? Tri.FALSE : Tri.UNKNOWN;
    }

    /**
     * The answer as a fact. TRUE and FALSE carry nothing, so a keyed join may skip a FALSE ({@code Fn2.keyed}); UNKNOWN
     * cites each hole, or says what couldn't be settled.
     */
    private static Fact<Tri> answer(Tri value, RequestPattern a, RequestPattern b, String question) {
        if (value != Tri.UNKNOWN) {
            return Fact.of(value);
        }
        Set<Hole> holes = new LinkedHashSet<>(a.holes());
        holes.addAll(b.holes());
        Fact<Tri> fact = Fact.of(Tri.UNKNOWN);
        Set<String> inexact = new LinkedHashSet<>();
        for (RequestPattern pattern : List.of(a, b)) {
            pattern.alternatives().stream().filter(alternative -> !alternative.methodsExact()).forEach(alternative -> inexact.add(alternative.inexactMethods()));
        }
        for (String why : inexact) {
            fact = fact.because(new Evidence(why + " may narrow the HTTP methods, so " + question + " isn't known", Location.NOWHERE));
        }
        for (Hole hole : holes) {
            fact = fact.because(new Evidence(hole.why() + " isn't known, so " + question + " isn't known", hole.where()));
        }
        if (holes.isEmpty() && inexact.isEmpty()) {
            fact = fact.because(new Evidence(reason(a, b) + ", so " + question + " isn't known", Location.NOWHERE));
        }
        return fact;
    }

    private static String reason(RequestPattern a, RequestPattern b) {
        List<Alternative> all = new ArrayList<>(a.alternatives());
        all.addAll(b.alternatives());
        if (all.stream().anyMatch(alternative -> alternative.dialect().kind() == Kind.UNKNOWN)) {
            return "what an unknown matcher matches isn't known";
        }
        if (all.stream().anyMatch(alternative -> alternative.dialect().kind() == Kind.REGEX && PathExpr.literal(alternative.text()) == null)) {
            return "a regex is compared only through a path it matches";
        }
        if (!a.unmapped().isEmpty() && !b.mapped() || !b.unmapped().isEmpty() && !a.mapped()) {
            return "an MvcRequestMatcher matches a request no handler maps with AntPathMatcher, and no one request settles it under "
                    + "whichever reading applies to it";
        }
        if (a.mixes(b).size() > 1 || b.mixes(a).size() > 1) {
            return "the answer differs between the values it may be";
        }
        if (all.stream().map(alternative -> alternative.dialect().kind()).distinct().count() > 1) {
            return "the two are read in different dialects";
        }
        return "no request was found that settles it";
    }

    /**
     * The witnesses for mixes: one concrete request (an HTTP method, a dispatch, a path and maybe a query string) that
     * settles a relation under whichever reading applies to it. The methods and dispatches tried are those any side names,
     * and one that none names, which stands for the rest.
     */
    static final class Mixed {
        private Mixed() {
        }

        /** A request: {@code query} null for none. */
        private record Request(String method, DispatcherType type, String path, String query) {
        }

        /** Some request every reading of {@code b} surely matches, and no reading of {@code a} does. */
        static boolean uncovered(List<Reading> a, List<Reading> b) {
            Set<String> methods = methods(a, b);
            Set<DispatcherType> types = types(a, b);
            // Where b reads one way and no reading of a shares a request with anything b may match, every request of b is
            // one: b matches some, inexact methods too (not every alternative of a reading is empty).
            if (b.size() == 1 && b.getFirst().alternatives().stream().allMatch(beta -> (beta.methods().isEmpty() ? methods : beta.methods()).stream()
                    .allMatch(method -> (beta.dispatcherTypes().isEmpty() ? types : beta.dispatcherTypes()).stream()
                            .allMatch(type -> a.stream().allMatch(x -> disjoint(x, beta, method, type)))))) {
                return true;
            }
            for (Reading first : b) {
                for (Alternative beta : first.alternatives()) {
                    if (!beta.methodsExact()) {
                        continue;
                    }
                    for (String method : beta.methods().isEmpty() ? methods : beta.methods()) {
                        for (DispatcherType type : beta.dispatcherTypes().isEmpty() ? types : beta.dispatcherTypes()) {
                            // Where b reads one way, a reading of a that shares no path with beta excludes every request of it.
                            if (b.size() == 1 && a.stream().allMatch(x -> disjoint(x, beta, method, type))) {
                                return true;
                            }
                            for (Request request : requests(beta, method, type)) {
                                if (b.stream().allMatch(y -> surely(y, request)) && a.stream().allMatch(x -> surelyNot(x, request))) {
                                    return true;
                                }
                            }
                        }
                    }
                }
            }
            return false;
        }

        /** Some request every reading of both surely matches. */
        static boolean overlapping(List<Reading> a, List<Reading> b) {
            Set<String> methods = methods(a, b);
            Set<DispatcherType> types = types(a, b);
            List<Reading> all = new ArrayList<>(a);
            all.addAll(b);
            for (Reading first : all) {
                for (Alternative alternative : first.alternatives()) {
                    if (!alternative.methodsExact()) {
                        continue;
                    }
                    for (String method : alternative.methods().isEmpty() ? methods : alternative.methods()) {
                        for (DispatcherType type : alternative.dispatcherTypes().isEmpty() ? types : alternative.dispatcherTypes()) {
                            for (Request request : requests(alternative, method, type)) {
                                if (all.stream().allMatch(reading -> surely(reading, request))) {
                                    return true;
                                }
                            }
                        }
                    }
                }
            }
            return false;
        }

        /** The requests of {@code alternative}'s witnesses with this method and dispatch: each path, and with a query. */
        private static List<Request> requests(Alternative alternative, String method, DispatcherType type) {
            List<Request> out = new ArrayList<>();
            for (String path : alternative.path().witnesses()) {
                out.add(new Request(method, type, path, null));
                if (alternative.path().memberWithQuery(path, QUERY) == Tri.TRUE) {
                    out.add(new Request(method, type, path, QUERY));
                }
            }
            return out;
        }

        /** Some alternative of the reading surely matches the request: exact methods that take it, and the path. */
        private static boolean surely(Reading reading, Request request) {
            return reading.alternatives().stream().anyMatch(alternative -> alternative.methodsExact()
                    && accepts(alternative, request.method(), request.type()) && member(alternative, request) == Tri.TRUE);
        }

        /** No alternative of the reading matches the request: each that may take its method and dispatch misses its path. */
        private static boolean surelyNot(Reading reading, Request request) {
            return reading.alternatives().stream().filter(alternative -> accepts(alternative, request.method(), request.type()))
                    .allMatch(alternative -> member(alternative, request) == Tri.FALSE);
        }

        /** No alternative of the reading that may take this method and dispatch shares a path with {@code beta}. */
        private static boolean disjoint(Reading reading, Alternative beta, String method, DispatcherType type) {
            return reading.alternatives().stream().filter(alternative -> accepts(alternative, method, type))
                    .noneMatch(alternative -> alternative.path().mayIntersect(beta.path()));
        }

        private static Tri member(Alternative alternative, Request request) {
            return request.query() == null ? alternative.path().member(request.path()) : alternative.path().memberWithQuery(request.path(), request.query());
        }

        /** The methods any side names, and {@link #OTHER} for the rest. */
        private static Set<String> methods(List<Reading> a, List<Reading> b) {
            Set<String> out = new LinkedHashSet<>();
            for (List<Reading> side : List.of(a, b)) {
                side.forEach(reading -> reading.alternatives().forEach(alternative -> out.addAll(alternative.methods())));
            }
            out.add(OTHER);
            return out;
        }

        /** The dispatches any side names, and one none names (where there is one) for the rest. */
        private static Set<DispatcherType> types(List<Reading> a, List<Reading> b) {
            Set<DispatcherType> out = new LinkedHashSet<>();
            for (List<Reading> side : List.of(a, b)) {
                side.forEach(reading -> reading.alternatives().forEach(alternative -> out.addAll(alternative.dispatcherTypes())));
            }
            ALL_DISPATCHES.stream().filter(type -> !out.contains(type)).findFirst().ifPresent(out::add);
            return out;
        }
    }

    /** Spring's orderings of patterns, as the dialect's comparator ranks two that match one request. */
    static final class Specificity {
        private Specificity() {
        }

        /**
         * {@code PathPattern.SPECIFICITY_COMPARATOR} (spring-web 5.3.31, 6.2.19, 7.0.0, the same order): catch-all
         * patterns ({@code **}, {@code {*v}}) last, two of them longer first; then fewer wildcards and variables (a
         * {@code *} weighs 100, a variable 1); then longer first. Length is the normalized length: a separator, a
         * variable and a lone {@code *} count 1, a {@code /**} or {@code /{*v}} 1 in all, a literal its characters, a
         * segment mixing them its characters less the variables' names and one per variable.
         */
        static int pathPattern(String one, String two) {
            int[] a = pathPatternInfo(one);
            int[] b = pathPatternInfo(two);
            if (a[0] != b[0]) {
                return Integer.compare(a[0], b[0]);
            }
            if (a[0] == 1 && a[2] != b[2]) {
                return Integer.compare(b[2], a[2]);
            }
            if (a[1] != b[1]) {
                return Integer.compare(a[1], b[1]);
            }
            return Integer.compare(b[2], a[2]);
        }

        /** {catchAll 0 or 1, score, normalized length}. */
        private static int[] pathPatternInfo(String text) {
            int catchAll = 0;
            int score = 0;
            int length = 0;
            String rest = text.substring(1);
            for (String piece : rest.split("/", -1)) {
                if (piece.equals("**") || piece.startsWith("{*") && piece.endsWith("}")) {
                    catchAll = 1;
                    length += 1;
                    continue;
                }
                length += 1;
                int variables = count(piece, '{');
                int stars = count(piece, '*');
                if (piece.equals("*")) {
                    score += 100;
                    length += 1;
                } else if (variables == 1 && piece.startsWith("{") && piece.endsWith("}") && piece.indexOf('}') == piece.length() - 1) {
                    score += 1;
                    length += 1;
                } else if (variables > 0 || stars > 0) {
                    score += variables + 100 * stars;
                    int names = 0;
                    for (int i = piece.indexOf('{'); i >= 0; i = piece.indexOf('{', i + 1)) {
                        int end = piece.indexOf('}', i);
                        String inner = end < 0 ? "" : piece.substring(i + 1, end);
                        int colon = inner.indexOf(':');
                        names += colon < 0 ? inner.length() : colon;
                    }
                    length += piece.length() - names - variables;
                } else {
                    length += piece.length();
                }
            }
            return new int[] {catchAll, score, length};
        }

        /**
         * {@code AntPathMatcher.AntPatternComparator} (spring-core 5.3.31 to 7.1.0), for a request path neither pattern
         * spells out: {@code /**} last; two prefix patterns ({@code /x/**}) longer first, and a prefix pattern after one
         * with no {@code **}; then fewer variables, single wildcards and (twice weighed) double wildcards; then longer
         * (a variable counting 1); then fewer single wildcards; then fewer variables.
         */
        static int ant(String one, String two) {
            AntInfo a = new AntInfo(one);
            AntInfo b = new AntInfo(two);
            if (a.catchAll && b.catchAll) {
                return 0;
            } else if (a.catchAll) {
                return 1;
            } else if (b.catchAll) {
                return -1;
            }
            if (a.prefix && b.prefix) {
                return b.length - a.length;
            } else if (a.prefix && b.doubleWildcards == 0) {
                return 1;
            } else if (b.prefix && a.doubleWildcards == 0) {
                return -1;
            }
            if (a.total() != b.total()) {
                return a.total() - b.total();
            }
            if (a.length != b.length) {
                return b.length - a.length;
            }
            if (a.singleWildcards != b.singleWildcards) {
                return a.singleWildcards < b.singleWildcards ? -1 : 1;
            }
            if (a.variables != b.variables) {
                return a.variables < b.variables ? -1 : 1;
            }
            return 0;
        }

        private static final Pattern VARIABLE = Pattern.compile("\\{[^/]+?}");

        private static final class AntInfo {
            int variables;
            int singleWildcards;
            int doubleWildcards;
            final boolean catchAll;
            final boolean prefix;
            final int length;

            AntInfo(String pattern) {
                int pos = 0;
                while (pos < pattern.length()) {
                    char c = pattern.charAt(pos);
                    if (c == '{') {
                        variables++;
                        pos++;
                    } else if (c == '*') {
                        if (pos + 1 < pattern.length() && pattern.charAt(pos + 1) == '*') {
                            doubleWildcards++;
                            pos += 2;
                        } else if (pos > 0 && !pattern.substring(pos - 1).equals(".*")) {
                            singleWildcards++;
                            pos++;
                        } else {
                            pos++;
                        }
                    } else {
                        pos++;
                    }
                }
                catchAll = pattern.equals("/**");
                prefix = !catchAll && pattern.endsWith("/**");
                length = variables == 0 ? pattern.length() : VARIABLE.matcher(pattern).replaceAll("#").length();
            }

            int total() {
                return variables + singleWildcards + 2 * doubleWildcards;
            }
        }

        private static int count(String text, char c) {
            return (int) text.chars().filter(each -> each == c).count();
        }
    }
}
