package dev.crain.bjteprobe.spring.web;

import dev.crain.bjteprobe.core.Tri;
import dev.crain.bjteprobe.spring.web.PathDialect.Kind;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

/**
 * One alternative's path, read in its dialect: the paths it matches, as segment shapes. Package-private: the relations
 * between {@link RequestPattern}s are built on three things it answers, each sound on its own.
 *
 * <ul>
 *   <li><b>A proof of inclusion</b> ({@link #provesCovers}): every path the other matches, this one matches. A
 *       sufficient check, so "not proved" says nothing.</li>
 *   <li><b>A proof of disjointness</b> ({@link #mayIntersect} false): no path matches both. The check over-approximates
 *       the intersection, so false is certain.</li>
 *   <li><b>Membership of a concrete path</b> ({@link #member}), exact where the path has no holes, and the paths it
 *       surely matches ({@link #witnesses}), each checked against itself. A witness decides what proofs can't: a path
 *       one matches and the other doesn't makes {@code covers} FALSE, one both match makes {@code overlaps} TRUE.</li>
 * </ul>
 *
 * <p>Where the text has a hole (a part no one knows), the shapes are an upper bound: the segment holding it reads as any
 * number of segments, and nothing is surely matched.
 */
final class PathExpr {
    /** Stands for a hole in the text while it is split into segments. */
    static final char HOLE = '\u0000';

    /** One element of a path pattern. */
    sealed interface Seg permits Lit, Glob, Var, Mixed, Rest {
    }

    /** Exactly this segment; {@code ""} is the empty segment after a trailing slash. */
    record Lit(String text) implements Seg {
    }

    /** A segment matching a glob of {@code *} (any run) and {@code ?} (one character), the rest literal. */
    record Glob(String glob) implements Seg {
    }

    /** {@code {name}} or {@code {name:regex}}: one non-empty segment, which the regex (if any) must match whole. */
    record Var(String name, String regex) implements Seg {
    }

    /** Any other one-segment pattern ({@code {a}-{b}}, {@code {id}.json}), as the Java regex a segment must match. */
    record Mixed(String text, String regex) implements Seg {
    }

    /** Zero or more segments: {@code **}, {@code {*name}}, and in an upper bound a segment holding a hole. */
    record Rest() implements Seg {
    }

    private static final Rest REST = new Rest();
    private static final Lit EMPTY = new Lit("");
    private static final int MAX_WITNESSES = 48;
    private static final Map<String, Pattern> PATTERNS = new ConcurrentHashMap<>();

    private final PathDialect dialect;
    private final boolean exact;
    private final List<List<Seg>> shapes;
    /** A regex the path must match, when that is the exact reading and the shapes only bound it. */
    private final Pattern regex;
    /**
     * A regex read as its shapes exactly that accepts anything after what it matches ({@code /admin/.*}), so also the path
     * with any {@code ?query}: {@code RegexRequestMatcher} matches the path and query string together.
     */
    private final boolean anySuffix;
    private volatile List<String> witnesses;

    private PathExpr(PathDialect dialect, boolean exact, List<List<Seg>> shapes, Pattern regex) {
        this(dialect, exact, shapes, regex, false);
    }

    private PathExpr(PathDialect dialect, boolean exact, List<List<Seg>> shapes, Pattern regex, boolean anySuffix) {
        this.dialect = dialect;
        this.exact = exact;
        this.shapes = List.copyOf(shapes);
        this.regex = regex;
        this.anySuffix = anySuffix;
    }

    /** {@code raw} in {@code dialect}, with {@link #HOLE} where a part isn't known. */
    static PathExpr parse(String raw, PathDialect dialect) {
        boolean holed = raw.indexOf(HOLE) >= 0;
        return switch (dialect.kind()) {
            case UNKNOWN -> new PathExpr(dialect, false, List.of(List.of(REST)), null);
            case REGEX -> regex(raw, holed, dialect);
            case ANT, PATH_PATTERN -> {
                boolean ant = dialect.kind() == Kind.ANT;
                List<Seg> base = segments(raw, ant);
                List<List<Seg>> shapes = new ArrayList<>();
                shapes.add(base);
                Seg last = base.getLast();
                boolean open = last instanceof Rest || last.equals(new Lit(""));
                if (dialect.suffixPatterns() && raw.indexOf('.') < 0 && !(last instanceof Rest)) {
                    List<Seg> suffixed = new ArrayList<>(base);
                    suffixed.set(suffixed.size() - 1, suffixed(last));
                    shapes.add(List.copyOf(suffixed));
                }
                if (dialect.trailingSlash() && !open) {
                    List<Seg> slashed = new ArrayList<>(base);
                    slashed.add(new Lit(""));
                    shapes.add(List.copyOf(slashed));
                }
                if (ant && base.size() >= 2 && base.getLast().equals(new Lit("")) && base.get(base.size() - 2).equals(new Glob("*"))
                        && !base.contains(REST)) {
                    // AntPathMatcher: a path that ends where a last {@code *} would start, with a slash, matches ({@code /a/*}{@code /}
                    // matches {@code /a/}).
                    List<Seg> shorter = new ArrayList<>(base.subList(0, base.size() - 2));
                    shorter.add(new Lit(""));
                    shapes.add(List.copyOf(shorter));
                }
                if (dialect.legacyDoubleWildcard() && !(last instanceof Rest) && doubleWildcardBeforeLast(raw)) {
                    // spring-core 5.3 compares the last elements without checking that both end in a slash or neither does.
                    List<Seg> toggled = new ArrayList<>(base);
                    if (last.equals(new Lit(""))) {
                        toggled.removeLast();
                    } else {
                        toggled.add(new Lit(""));
                    }
                    shapes.add(List.copyOf(toggled));
                }
                List<List<Seg>> read = shapes.stream().distinct().map(shape -> ant ? shape : pathPatternWildcards(shape)).toList();
                yield new PathExpr(dialect, !holed, read, null);
            }
        };
    }

    PathDialect dialect() {
        return dialect;
    }

    /** Whether the text has a {@code **} segment of its own (not a hole's) before its last one. */
    private static boolean doubleWildcardBeforeLast(String raw) {
        List<String> pieces = split(raw.startsWith("/") ? raw.substring(1) : raw);
        return pieces.subList(0, pieces.size() - 1).contains("**");
    }

    /**
     * A PathPattern {@code *} matches an empty segment only at the very end ({@code /a/*} matches {@code /a/}): elsewhere
     * the path has no segment there to match, so a lone {@code *} before the last element is any non-empty segment.
     */
    private static List<Seg> pathPatternWildcards(List<Seg> shape) {
        List<Seg> out = new ArrayList<>(shape);
        for (int i = 0; i < out.size() - 1; i++) {
            if (out.get(i) instanceof Glob glob && glob.glob().chars().allMatch(c -> c == '*')) {
                out.set(i, new Var("*", null));
            }
        }
        return List.copyOf(out);
    }

    /** Whether the text has no hole: the shapes, or the regex, are exactly what it matches. */
    boolean exact() {
        return exact;
    }

    /**
     * Whether the shapes are exactly what it matches, so a proof over them is a proof of it: exact, and not a regex
     * read through a bound.
     */
    boolean shapesExact() {
        return exact && regex == null;
    }

    /** The first segment every path it may match starts with, lower-cased, or null when that isn't one literal. */
    String firstLiteral() {
        String first = null;
        for (List<Seg> shape : shapes) {
            if (shape.isEmpty() || !(shape.getFirst() instanceof Lit lit)) {
                return null;
            }
            String text = lit.text().toLowerCase(Locale.ROOT);
            if (first != null && !first.equals(text)) {
                return null;
            }
            first = text;
        }
        return first;
    }

    // ---- Membership ----

    /** Whether it matches {@code path} (which starts with {@code /}): exact without holes, otherwise FALSE or UNKNOWN. */
    Tri member(String path) {
        if (regex != null) {
            return Tri.of(regex.matcher(path).matches());
        }
        List<String> segments = tokens(path, dialect.kind() == Kind.ANT);
        boolean in = false;
        for (List<Seg> shape : shapes) {
            if (matches(shape, segments, dialect.caseSensitive())) {
                in = true;
                break;
            }
        }
        if (exact) {
            return Tri.of(in);
        }
        return in ? Tri.UNKNOWN : Tri.FALSE;
    }

    /**
     * Paths it surely matches, a few per shape, each checked with {@link #member}: none for a path with a hole, or a regex
     * that isn't a literal.
     */
    List<String> witnesses() {
        List<String> known = witnesses;
        if (known == null) {
            known = sample();
            witnesses = known;
        }
        return known;
    }

    private List<String> sample() {
        if (!shapesExact()) {
            return List.of();
        }
        Set<String> out = new LinkedHashSet<>();
        for (List<Seg> shape : shapes) {
            for (List<String> segments : samples(shape)) {
                String path = "/" + String.join("/", segments);
                out.add(path);
                if (!dialect.caseSensitive()) {
                    out.add(path.toUpperCase(Locale.ROOT));
                }
            }
        }
        return out.stream().filter(path -> member(path) == Tri.TRUE).limit(MAX_WITNESSES).toList();
    }

    // ---- The query string ----

    /**
     * Whether, for every path it matches, it matches that path with any query string too: true for a path matcher, which
     * never reads the query, and for a regex only if it accepts anything after a match ({@code /admin/.*}).
     * {@code RegexRequestMatcher} matches {@code servletPath + pathInfo + "?" + query} when there is a query (javap of
     * {@code matches}, 5.7.11, 6.5.11 and 7.2.0: {@code getQueryString}, {@code append('?')}), so a literal regex
     * ({@code /admin}) doesn't match {@code /admin?x=1}.
     */
    boolean acceptsAnyQuery() {
        return dialect.kind() != Kind.REGEX || anySuffix;
    }

    /**
     * Whether it matches the request with this path and this query string ({@code path} has no {@code ?}): a path
     * matcher as {@link #member} the path; a regex the two as {@code RegexRequestMatcher} joins them.
     */
    Tri memberWithQuery(String path, String query) {
        if (acceptsAnyQuery()) {
            return member(path);
        }
        if (regex != null) {
            return Tri.of(regex.matcher(path + "?" + query).matches());
        }
        if (exact) {
            // A literal regex, which has no '?': it matches only its path, without a query.
            return Tri.FALSE;
        }
        // A bound (its literal prefix, which has no '?'): what starts outside it doesn't match with a query either.
        return member(path) == Tri.FALSE ? Tri.FALSE : Tri.UNKNOWN;
    }

    // ---- Proofs ----

    /** Proved: every path {@code other} may match, this one matches. Needs this side's shapes to be exact. */
    boolean provesCovers(PathExpr other) {
        if (!shapesExact()) {
            return false;
        }
        for (List<Seg> theirs : other.shapes) {
            boolean covered = false;
            for (List<Seg> mine : shapes) {
                if (new Cover(mine, dialect.caseSensitive(), theirs, other.dialect.caseSensitive()).holds()) {
                    covered = true;
                    break;
                }
            }
            if (!covered) {
                return false;
            }
        }
        return true;
    }

    /** Whether some path may match both; false only when none can. */
    boolean mayIntersect(PathExpr other) {
        boolean ci = !dialect.caseSensitive() || !other.dialect.caseSensitive();
        for (List<Seg> mine : shapes) {
            for (List<Seg> theirs : other.shapes) {
                if (new Overlap(mine, dialect.kind() == Kind.ANT, theirs, other.dialect.kind() == Kind.ANT, ci).holds()) {
                    return true;
                }
            }
        }
        return false;
    }

    // ---- Reading the text ----

    /** The segments of a path for matching: Ant ignores empty segments, keeping a trailing slash as an empty last one. */
    static List<String> tokens(String path, boolean ant) {
        String rest = path.startsWith("/") ? path.substring(1) : path;
        List<String> pieces = new ArrayList<>(List.of(rest.split("/", -1)));
        if (ant) {
            boolean trailing = path.endsWith("/");
            pieces.removeIf(String::isEmpty);
            if (trailing) {
                pieces.add("");
            }
        }
        return pieces;
    }

    private static List<Seg> segments(String raw, boolean ant) {
        String text = raw.isEmpty() || raw.charAt(0) != '/' && raw.charAt(0) != HOLE ? "/" + raw : raw;
        String rest = text.charAt(0) == '/' ? text.substring(1) : text;
        List<String> pieces = split(rest);
        if (ant) {
            boolean trailing = text.endsWith("/");
            pieces.removeIf(String::isEmpty);
            if (trailing) {
                pieces.add("");
            }
        }
        List<Seg> out = new ArrayList<>();
        for (String piece : pieces) {
            out.add(segment(piece, ant));
        }
        return List.copyOf(out);
    }

    /** Splits on {@code /} outside braces, so a variable's regex may hold one. */
    private static List<String> split(String text) {
        List<String> pieces = new ArrayList<>();
        int depth = 0;
        int start = 0;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == '{') {
                depth++;
            } else if (c == '}' && depth > 0) {
                depth--;
            } else if (c == '/' && depth == 0) {
                pieces.add(text.substring(start, i));
                start = i + 1;
            }
        }
        pieces.add(text.substring(start));
        return pieces;
    }

    private static Seg segment(String piece, boolean ant) {
        if (piece.indexOf(HOLE) >= 0 || piece.equals("**")) {
            return REST;
        }
        if (!ant && piece.startsWith("{*") && piece.endsWith("}")) {
            return REST;
        }
        if (piece.startsWith("{") && close(piece, 0) == piece.length() - 1) {
            String inner = piece.substring(1, piece.length() - 1);
            int colon = inner.indexOf(':');
            return colon < 0 ? new Var(inner, null) : new Var(inner.substring(0, colon), inner.substring(colon + 1));
        }
        if (piece.indexOf('{') >= 0) {
            return new Mixed(piece, regexOf(piece));
        }
        if (piece.indexOf('*') >= 0 || piece.indexOf('?') >= 0) {
            return new Glob(piece);
        }
        return new Lit(piece);
    }

    /** The index of the brace closing the one at {@code open}, or -1. */
    private static int close(String text, int open) {
        int depth = 0;
        for (int i = open; i < text.length(); i++) {
            if (text.charAt(i) == '{') {
                depth++;
            } else if (text.charAt(i) == '}' && --depth == 0) {
                return i;
            }
        }
        return -1;
    }

    /** A one-segment pattern as a Java regex: a variable is its regex (or any run), {@code *} any run, {@code ?} one character. */
    private static String regexOf(String piece) {
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < piece.length(); i++) {
            char c = piece.charAt(i);
            int end = c == '{' ? close(piece, i) : -1;
            if (end > i) {
                String inner = piece.substring(i + 1, end);
                int colon = inner.indexOf(':');
                out.append('(').append(colon < 0 ? ".*" : inner.substring(colon + 1)).append(')');
                i = end;
            } else if (c == '*') {
                out.append(".*");
            } else if (c == '?') {
                out.append('.');
            } else {
                out.append(Pattern.quote(String.valueOf(c)));
            }
        }
        return out.toString();
    }

    /** The last segment with any extension, as Spring 5.3's suffix pattern match appends {@code .*}. */
    private static Seg suffixed(Seg last) {
        return switch (last) {
            case Lit lit -> new Glob(lit.text() + ".*");
            case Glob glob -> new Glob(glob.glob() + ".*");
            case Var variable -> new Mixed("{" + variable.name() + (variable.regex() == null ? "" : ":" + variable.regex()) + "}.*",
                    "(" + (variable.regex() == null ? ".*" : variable.regex()) + ")\\..*");
            case Mixed mixed -> new Mixed(mixed.text() + ".*", mixed.regex() + "\\..*");
            case Rest rest -> rest;
        };
    }

    // ---- Regex matchers ----

    /**
     * {@code RegexRequestMatcher}: the whole path matches the regex. A literal regex is the one path it spells; any
     * other is bounded by its literal prefix (everything after it may be anything), and a path is checked with the regex
     * itself. A hole leaves only the prefix before it.
     */
    private static PathExpr regex(String raw, boolean holed, PathDialect dialect) {
        if (!holed) {
            String literal = literal(raw);
            if (literal != null) {
                return new PathExpr(dialect, true, List.of(literalSegments(literal)), null);
            }
            String start = anySuffixPrefix(raw);
            if (start != null) {
                // The literal start, then any rest of a segment, then any segments: exactly what it matches.
                return new PathExpr(dialect, true, List.of(segments(start + "*/**", false)), null, true);
            }
        }
        String bound = prefix(holed ? raw.substring(0, raw.indexOf(HOLE)) : raw, holed);
        List<Seg> upper = bound.startsWith("/") ? segments(bound + HOLE, false) : List.of(REST);
        Pattern compiled = null;
        if (!holed) {
            try {
                compiled = Pattern.compile(raw, dialect.caseSensitive() ? 0 : Pattern.CASE_INSENSITIVE);
            } catch (PatternSyntaxException e) {
                compiled = null;
            }
        }
        // A regex that doesn't compile matches nothing Spring could build; it stays an upper bound, never exact.
        return new PathExpr(dialect, !holed && compiled != null, List.of(upper), compiled);
    }

    private static final String META = ".[]{}()*+?^$|\\";

    /**
     * The literal start of a regex that is that start and then {@code .*} ({@code /admin/.*}, {@code ^/a.*$}), so that it
     * matches exactly the paths that start with it, and accepts any suffix; or null. The start must begin with a slash (or
     * be empty), as every path does, and hold no character the path patterns read ({@code * ? { }}).
     */
    static String anySuffixPrefix(String regex) {
        String text = regex.startsWith("^") ? regex.substring(1) : regex;
        if (text.endsWith("$") && !text.endsWith("\\$")) {
            text = text.substring(0, text.length() - 1);
        }
        if (!text.endsWith(".*") || text.endsWith("\\.*")) {
            return null;
        }
        String start = text.substring(0, text.length() - 2);
        if (start.endsWith("$") || start.startsWith("^")) {
            return null;
        }
        String literal = start.isEmpty() ? "" : literal(start);
        if (literal == null || !literal.isEmpty() && !literal.startsWith("/") || literal.chars().anyMatch(c -> "*?{}".indexOf(c) >= 0)) {
            return null;
        }
        return literal;
    }

    /**
     * The one path a regex spells, or null: no metacharacters but {@code ^} first, {@code $} last and escaped symbols.
     * Not one with an escaped {@code ?}: {@code RegexRequestMatcher} matches the query string after a {@code ?}, so
     * {@code /a\?b=1} is the path {@code /a} with the query {@code b=1}, and is read through its prefix before the
     * {@code ?} ({@link #prefix}).
     */
    static String literal(String regex) {
        String text = regex.startsWith("^") ? regex.substring(1) : regex;
        if (text.endsWith("$") && !text.endsWith("\\$")) {
            text = text.substring(0, text.length() - 1);
        }
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == '\\' && i + 1 < text.length() && !Character.isLetterOrDigit(text.charAt(i + 1))) {
                out.append(text.charAt(++i));
            } else if (META.indexOf(c) >= 0) {
                return null;
            } else {
                out.append(c);
            }
        }
        return out.indexOf("?") >= 0 ? null : out.toString();
    }

    /**
     * The text every match starts with: literal characters (an escaped symbol is one) up to the first metacharacter, none
     * if it alternates. It stops before a {@code ?}, escaped or not: what follows a literal {@code ?} is the query string,
     * so the path of a request the regex matches is cut there.
     */
    static String prefix(String regex, boolean cut) {
        if (regex.indexOf('|') >= 0) {
            return "";
        }
        String text = regex.startsWith("^") ? regex.substring(1) : regex;
        StringBuilder out = new StringBuilder();
        boolean whole = true;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == '\\' && i + 1 < text.length() && !Character.isLetterOrDigit(text.charAt(i + 1)) && text.charAt(i + 1) != '?') {
                out.append(text.charAt(++i));
                continue;
            }
            if (c == '?' || c == '*' || c == '{') {
                // The character before a quantifier may be missing or repeated.
                if (!out.isEmpty()) {
                    out.setLength(out.length() - 1);
                }
                whole = false;
                break;
            }
            if (META.indexOf(c) >= 0) {
                whole = false;
                break;
            }
            out.append(c);
        }
        // Text before a hole may be followed by a quantifier in the hole: drop its last character too.
        if (cut && !out.isEmpty() && whole) {
            out.setLength(out.length() - 1);
        }
        return out.toString();
    }

    private static List<Seg> literalSegments(String path) {
        String text = path.startsWith("/") ? path.substring(1) : path;
        List<Seg> out = new ArrayList<>();
        for (String piece : text.split("/", -1)) {
            out.add(new Lit(piece));
        }
        return List.copyOf(out);
    }

    // ---- Segments ----

    static Pattern pattern(String regex, boolean caseSensitive) {
        return PATTERNS.computeIfAbsent((caseSensitive ? "s:" : "i:") + regex, key -> {
            try {
                return Pattern.compile(regex, caseSensitive ? 0 : Pattern.CASE_INSENSITIVE);
            } catch (PatternSyntaxException e) {
                // A variable's regex Java can't read: Spring would fail at startup; read it as matching nothing.
                return Pattern.compile("(?!)");
            }
        });
    }

    private static boolean matches(List<Seg> shape, List<String> segments, boolean caseSensitive) {
        Map<Long, Boolean> memo = new HashMap<>();
        return matches(shape, 0, segments, 0, caseSensitive, memo);
    }

    private static boolean matches(List<Seg> shape, int i, List<String> segments, int j, boolean cs, Map<Long, Boolean> memo) {
        long key = ((long) i << 32) | j;
        Boolean known = memo.get(key);
        if (known != null) {
            return known;
        }
        boolean result;
        if (i == shape.size()) {
            result = j == segments.size();
        } else if (shape.get(i) instanceof Rest) {
            result = matches(shape, i + 1, segments, j, cs, memo) || j < segments.size() && matches(shape, i, segments, j + 1, cs, memo);
        } else {
            result = j < segments.size() && segmentMatches(shape.get(i), segments.get(j), cs) && matches(shape, i + 1, segments, j + 1, cs, memo);
        }
        memo.put(key, result);
        return result;
    }

    static boolean segmentMatches(Seg seg, String text, boolean cs) {
        return switch (seg) {
            case Lit lit -> cs ? lit.text().equals(text) : lit.text().equalsIgnoreCase(text);
            case Glob glob -> Globs.matches(fold(glob.glob(), cs), fold(text, cs));
            case Var variable -> !text.isEmpty() && (variable.regex() == null || pattern(variable.regex(), cs).matcher(text).matches());
            case Mixed mixed -> pattern(mixed.regex(), cs).matcher(text).matches();
            case Rest ignored -> true;
        };
    }

    private static String fold(String text, boolean caseSensitive) {
        return caseSensitive ? text : text.toLowerCase(Locale.ROOT);
    }

    /** Every shape {@code theirs} matches, {@code mine} matches: a sufficient check, aligning their elements one by one. */
    private record Cover(List<Seg> mine, boolean myCase, List<Seg> theirs, boolean theirCase) {
        boolean holds() {
            return covers(0, 0, new HashMap<>());
        }

        private boolean covers(int i, int j, Map<Long, Boolean> memo) {
            long key = ((long) i << 32) | j;
            Boolean known = memo.get(key);
            if (known != null) {
                return known;
            }
            boolean result;
            if (i == mine.size()) {
                result = j == theirs.size();
            } else if (mine.get(i) instanceof Rest) {
                result = covers(i + 1, j, memo) || j < theirs.size() && covers(i, j + 1, memo);
            } else if (j == theirs.size() || theirs.get(j) instanceof Rest) {
                result = false;
            } else if (theirs.get(j).equals(EMPTY) && !mine.get(i).equals(EMPTY) && (i < mine.size() - 1 || j < theirs.size() - 1)) {
                // An empty segment before the end: Ant drops it, and PathPattern matches it only with an empty one.
                result = false;
            } else {
                result = segmentCovers(mine.get(i), theirs.get(j)) && covers(i + 1, j + 1, memo);
            }
            memo.put(key, result);
            return result;
        }

        private boolean segmentCovers(Seg a, Seg b) {
            // A case-sensitive pattern covers a case-insensitive one only where case can't matter.
            if (myCase && !theirCase && hasLetters(b)) {
                return false;
            }
            boolean cs = myCase;
            return switch (a) {
                case Lit lit -> b instanceof Lit other && (cs ? lit.text().equals(other.text()) : lit.text().equalsIgnoreCase(other.text()));
                case Glob glob -> switch (b) {
                    case Lit lit -> Globs.matches(fold(glob.glob(), cs), fold(lit.text(), cs));
                    case Glob other -> Globs.covers(fold(glob.glob(), cs), fold(other.glob(), cs));
                    case Var ignored -> onlyStars(glob.glob());
                    case Mixed ignored -> onlyStars(glob.glob());
                    case Rest ignored -> false;
                };
                case Var variable when variable.regex() == null -> switch (b) {
                    case Lit lit -> !lit.text().isEmpty();
                    case Glob glob -> !onlyStars(glob.glob());
                    case Var ignored -> true;
                    case Mixed mixed -> !pattern(mixed.regex(), true).matcher("").matches();
                    case Rest ignored -> false;
                };
                case Var variable -> b instanceof Lit lit && !lit.text().isEmpty() && pattern(variable.regex(), cs).matcher(lit.text()).matches();
                case Mixed mixed -> b instanceof Lit lit && pattern(mixed.regex(), cs).matcher(lit.text()).matches();
                case Rest ignored -> true;
            };
        }

        private static boolean hasLetters(Seg seg) {
            String text = switch (seg) {
                case Lit lit -> lit.text();
                case Glob glob -> glob.glob();
                default -> "x";
            };
            return text.chars().anyMatch(Character::isLetter);
        }

        private static boolean onlyStars(String glob) {
            return glob.chars().allMatch(c -> c == '*');
        }
    }

    /**
     * Some path may match both: an over-approximation, so false is certain. An Ant side ignores empty segments, so an
     * empty segment of the other side may be skipped against it.
     */
    private record Overlap(List<Seg> a, boolean aAnt, List<Seg> b, boolean bAnt, boolean caseInsensitive) {
        boolean holds() {
            return overlap(0, 0, new HashMap<>());
        }

        private boolean overlap(int i, int j, Map<Long, Boolean> memo) {
            long key = ((long) i << 32) | j;
            Boolean known = memo.get(key);
            if (known != null) {
                return known;
            }
            boolean result;
            if (i == a.size() && j == b.size()) {
                result = true;
            } else if (i < a.size() && a.get(i) instanceof Rest) {
                result = overlap(i + 1, j, memo) || j < b.size() && overlap(i, j + 1, memo);
            } else if (j < b.size() && b.get(j) instanceof Rest) {
                result = overlap(i, j + 1, memo) || i < a.size() && overlap(i + 1, j, memo);
            } else if (aAnt && j < b.size() && b.get(j).equals(new Lit("")) && overlap(i, j + 1, memo)
                    || bAnt && i < a.size() && a.get(i).equals(new Lit("")) && overlap(i + 1, j, memo)) {
                result = true;
            } else if (i == a.size() || j == b.size()) {
                result = false;
            } else {
                result = segmentsMayIntersect(a.get(i), b.get(j), !caseInsensitive) && overlap(i + 1, j + 1, memo);
            }
            memo.put(key, result);
            return result;
        }
    }

    private static boolean segmentsMayIntersect(Seg x, Seg y, boolean cs) {
        if (x instanceof Lit lit) {
            return segmentMatches(y, lit.text(), cs);
        }
        if (y instanceof Lit lit) {
            return segmentMatches(x, lit.text(), cs);
        }
        if (x instanceof Glob one && y instanceof Glob two) {
            return Globs.intersect(fold(one.glob(), cs), fold(two.glob(), cs));
        }
        return true;
    }

    // ---- Witnesses ----

    /** A few runs of segments each shape surely matches: each element's first choice, then each choice of one element. */
    private static List<List<String>> samples(List<Seg> shape) {
        List<List<List<String>>> choices = new ArrayList<>();
        for (Seg seg : shape) {
            List<List<String>> options = options(seg);
            if (options.isEmpty()) {
                return List.of();
            }
            choices.add(options);
        }
        List<List<String>> out = new ArrayList<>();
        out.add(combine(choices, -1, 0));
        for (int position = 0; position < choices.size(); position++) {
            for (int option = 1; option < choices.get(position).size(); option++) {
                out.add(combine(choices, position, option));
            }
        }
        return out;
    }

    private static List<String> combine(List<List<List<String>>> choices, int position, int option) {
        List<String> segments = new ArrayList<>();
        for (int i = 0; i < choices.size(); i++) {
            segments.addAll(choices.get(i).get(i == position ? option : 0));
        }
        return segments;
    }

    private static final List<String> VALUES = List.of("x", "zq0", "0", "42", "a-b", "abc", "X", "x.y", "a_b");

    private static List<List<String>> options(Seg seg) {
        return switch (seg) {
            case Lit lit -> List.of(List.of(lit.text()));
            case Glob glob -> distinct(glob.glob().replace("*", "").replace('?', 'x'), glob.glob().replace("*", "zq").replace('?', 'q'));
            case Var variable -> VALUES.stream().filter(value -> variable.regex() == null || pattern(variable.regex(), true).matcher(value).matches())
                    .limit(3).map(List::of).toList();
            case Mixed mixed -> {
                List<String> candidates = new ArrayList<>();
                for (String value : List.of("x", "0", "abc")) {
                    for (String star : List.of("", "zq")) {
                        candidates.add(fill(mixed.text(), value, star));
                    }
                }
                yield candidates.stream().distinct().filter(text -> pattern(mixed.regex(), true).matcher(text).matches()).limit(3).map(List::of).toList();
            }
            case Rest ignored -> List.of(List.of(), List.of("zq"), List.of("zq", "zq"));
        };
    }

    private static List<List<String>> distinct(String one, String two) {
        return one.equals(two) ? List.of(List.of(one)) : List.of(List.of(one), List.of(two));
    }

    /** A one-segment pattern's text with each variable {@code value}, each {@code *} {@code star} and each {@code ?} {@code x}. */
    private static String fill(String text, String value, String star) {
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            int end = c == '{' ? close(text, i) : -1;
            if (end > i) {
                out.append(value);
                i = end;
            } else if (c == '*') {
                out.append(star);
            } else if (c == '?') {
                out.append('x');
            } else {
                out.append(c);
            }
        }
        return out.toString();
    }

    /** Globs of literal characters, {@code ?} (one character) and {@code *} (any run). */
    static final class Globs {
        private Globs() {
        }

        static boolean matches(String glob, String text) {
            return matches(glob, 0, text, 0, new HashMap<>());
        }

        private static boolean matches(String g, int i, String t, int j, Map<Long, Boolean> memo) {
            long key = ((long) i << 32) | j;
            Boolean known = memo.get(key);
            if (known != null) {
                return known;
            }
            boolean result;
            if (i == g.length()) {
                result = j == t.length();
            } else if (g.charAt(i) == '*') {
                result = matches(g, i + 1, t, j, memo) || j < t.length() && matches(g, i, t, j + 1, memo);
            } else {
                result = j < t.length() && (g.charAt(i) == '?' || g.charAt(i) == t.charAt(j)) && matches(g, i + 1, t, j + 1, memo);
            }
            memo.put(key, result);
            return result;
        }

        /** Every text {@code h} matches, {@code g} matches too: a sufficient check. */
        static boolean covers(String g, String h) {
            return covers(g, 0, h, 0, new HashMap<>());
        }

        private static boolean covers(String g, int i, String h, int j, Map<Long, Boolean> memo) {
            long key = ((long) i << 32) | j;
            Boolean known = memo.get(key);
            if (known != null) {
                return known;
            }
            boolean result;
            if (i < g.length() && g.charAt(i) == '*') {
                result = covers(g, i + 1, h, j, memo) || j < h.length() && covers(g, i, h, j + 1, memo);
            } else if (i == g.length() || j == h.length()) {
                result = i == g.length() && j == h.length();
            } else {
                char want = g.charAt(i);
                char have = h.charAt(j);
                result = have != '*' && (want == '?' || want == have && have != '?') && covers(g, i + 1, h, j + 1, memo);
            }
            memo.put(key, result);
            return result;
        }

        /** Whether some text matches both. */
        static boolean intersect(String g, String h) {
            return intersect(g, 0, h, 0, new HashMap<>());
        }

        private static boolean intersect(String g, int i, String h, int j, Map<Long, Boolean> memo) {
            long key = ((long) i << 32) | j;
            Boolean known = memo.get(key);
            if (known != null) {
                return known;
            }
            boolean result;
            if (i < g.length() && g.charAt(i) == '*') {
                result = intersect(g, i + 1, h, j, memo) || j < h.length() && intersect(g, i, h, j + 1, memo);
            } else if (j < h.length() && h.charAt(j) == '*') {
                result = intersect(g, i, h, j + 1, memo) || i < g.length() && intersect(g, i + 1, h, j, memo);
            } else if (i == g.length() || j == h.length()) {
                result = i == g.length() && j == h.length();
            } else {
                char x = g.charAt(i);
                char y = h.charAt(j);
                result = (x == '?' || y == '?' || x == y) && intersect(g, i + 1, h, j + 1, memo);
            }
            memo.put(key, result);
            return result;
        }
    }
}
