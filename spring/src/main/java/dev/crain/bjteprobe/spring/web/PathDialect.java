package dev.crain.bjteprobe.spring.web;

import dev.crain.bjteprobe.core.Tri;
import dev.crain.bjteprobe.query.schema.Attr;
import dev.crain.bjteprobe.query.schema.EntityType;
import dev.crain.bjteprobe.query.schema.EnumType;
import dev.crain.bjteprobe.query.schema.Prim;
import java.util.ArrayList;
import java.util.List;

/**
 * How a request pattern's text reads: the matcher and its options. A {@link RequestPattern} carries its dialect, so the
 * functions that relate two patterns read no version.
 * Which dialect a pattern gets is chosen where the fact is built, from version facts ({@link PathMatching}): a handler
 * mapping takes MVC's or WebFlux's as configured, a security matcher its kind's.
 *
 * @param kind           the matcher
 * @param trailingSlash  a pattern that doesn't end in {@code /} also matches the path with one: MVC's
 *                       {@code useTrailingSlashMatch} and {@code PathPatternParser}'s
 *                       {@code matchOptionalTrailingSeparator}, on in Framework 5.3, off in 6.x, gone in 7.0
 * @param suffixPatterns a pattern with no {@code .} also matches its path with any extension ({@code /a} matches
 *                       {@code /a.json}): MVC's {@code useSuffixPatternMatch}, for {@code ANT} only, off by default since
 *                       5.3 and gone in 7.0
 * @param caseSensitive  whether letters must match in case: {@code AntPathMatcher} and {@code PathPatternParser} default
 *                       to true in every supported version; {@code RegexRequestMatcher} has a flag
 * @param legacyDoubleWildcard {@code ANT} only: spring-core 5.3's {@code AntPathMatcher}, where a pattern with {@code **}
 *                       before its last element matches whether or not the path ends with a slash ({@code /**}{@code /a}
 *                       matches {@code /x/a/}); 6.0.0 made it consistent (gh-27506)
 */
public record PathDialect(Kind kind, boolean trailingSlash, boolean suffixPatterns, boolean caseSensitive, boolean legacyDoubleWildcard) {
    /** The matchers whose patterns are read. */
    public enum Kind {
        /**
         * {@code AntPathMatcher} (and Security's {@code AntPathRequestMatcher}): {@code **} for any number of segments,
         * {@code *} and {@code ?} inside a segment, {@code {v}} and {@code {v:regex}}; empty segments are ignored.
         */
        ANT,
        /**
         * {@code PathPatternParser}: {@code **} and {@code {*v}} for the rest of the path, {@code *} and {@code ?} inside a
         * segment, {@code {v}} (a non-empty segment) and {@code {v:regex}}.
         */
        PATH_PATTERN,
        /** {@code RegexRequestMatcher}: a Java regular expression the whole path must match. */
        REGEX,
        /** What the matcher matches isn't known (a custom or undetermined matcher): every request, as an upper bound. */
        UNKNOWN
    }

    public static final EntityType<PathDialect> TYPE = EntityType.of("PathDialect", PathDialect.class, PathDialect::render);
    public static final Attr<PathDialect, Kind> KIND = TYPE.attr("kind", EnumType.of(Kind.class), PathDialect::kind);
    public static final Attr<PathDialect, Tri> TRAILING_SLASH = TYPE.attr("trailingSlash", Prim.BOOL, dialect -> Tri.of(dialect.trailingSlash()));
    public static final Attr<PathDialect, Tri> SUFFIX_PATTERNS = TYPE.attr("suffixPatterns", Prim.BOOL, dialect -> Tri.of(dialect.suffixPatterns()));
    public static final Attr<PathDialect, Tri> CASE_SENSITIVE = TYPE.attr("caseSensitive", Prim.BOOL, dialect -> Tri.of(dialect.caseSensitive()));
    public static final Attr<PathDialect, Tri> LEGACY_DOUBLE_WILDCARD = TYPE.attr("legacyDoubleWildcard", Prim.BOOL,
            dialect -> Tri.of(dialect.legacyDoubleWildcard()));

    /** {@code AntPathMatcher} from spring-core 6.0: no trailing slash or suffix, case-sensitive. */
    public static final PathDialect ANT = new PathDialect(Kind.ANT, false, false, true, false);
    /** {@code PathPatternParser}'s defaults from Framework 6.0: no trailing slash, case-sensitive. */
    public static final PathDialect PATH_PATTERN = new PathDialect(Kind.PATH_PATTERN, false, false, true, false);
    /** {@code RegexRequestMatcher}'s default: case-sensitive. */
    public static final PathDialect REGEX = new PathDialect(Kind.REGEX, false, false, true, false);
    /** Nothing is known of how the matcher reads, or what. */
    public static final PathDialect UNKNOWN = new PathDialect(Kind.UNKNOWN, false, false, true, false);

    public PathDialect {
        if ((suffixPatterns || legacyDoubleWildcard) && kind != Kind.ANT) {
            throw new IllegalArgumentException("suffix patterns and the legacy ** are AntPathMatcher's: " + kind);
        }
        if (trailingSlash && (kind == Kind.REGEX || kind == Kind.UNKNOWN)) {
            throw new IllegalArgumentException("a trailing slash is an option of a path matcher: " + kind);
        }
    }

    public PathDialect withTrailingSlash(boolean on) {
        return new PathDialect(kind, on, suffixPatterns, caseSensitive, legacyDoubleWildcard);
    }

    public PathDialect withSuffixPatterns(boolean on) {
        return new PathDialect(kind, trailingSlash, on, caseSensitive, legacyDoubleWildcard);
    }

    public PathDialect withCaseSensitive(boolean on) {
        return new PathDialect(kind, trailingSlash, suffixPatterns, on, legacyDoubleWildcard);
    }

    public PathDialect withLegacyDoubleWildcard(boolean on) {
        return new PathDialect(kind, trailingSlash, suffixPatterns, caseSensitive, on);
    }

    /** {@code PATH_PATTERN, trailing slash}: the kind, then each option that differs from the matcher's plain reading. */
    public String render() {
        List<String> parts = new ArrayList<>(List.of(kind.name()));
        if (trailingSlash) {
            parts.add("trailing slash");
        }
        if (suffixPatterns) {
            parts.add("suffix patterns");
        }
        if (!caseSensitive) {
            parts.add("case-insensitive");
        }
        if (legacyDoubleWildcard) {
            parts.add("legacy **");
        }
        return String.join(", ", parts);
    }
}
