package dev.crain.bjteprobe.spring.web;

import dev.crain.bjteprobe.core.Applicability;
import dev.crain.bjteprobe.core.Component;
import dev.crain.bjteprobe.core.Evidence;
import dev.crain.bjteprobe.core.Fact;
import dev.crain.bjteprobe.core.Location;
import dev.crain.bjteprobe.core.Symbol;
import dev.crain.bjteprobe.core.Tri;
import dev.crain.bjteprobe.core.VersionRange;
import dev.crain.bjteprobe.query.schema.Attr;
import dev.crain.bjteprobe.query.schema.Builtins;
import dev.crain.bjteprobe.query.schema.EntityType;
import dev.crain.bjteprobe.query.schema.EnumType;
import dev.crain.bjteprobe.query.schema.Extraction;
import dev.crain.bjteprobe.query.schema.FactAccess;
import dev.crain.bjteprobe.query.schema.FactStrategy;
import dev.crain.bjteprobe.query.schema.Prim;
import dev.crain.bjteprobe.query.schema.RelationDef;
import dev.crain.bjteprobe.spring.beans.StartupRefused;
import dev.crain.bjteprobe.spring.environment.ConfigFacts;
import dev.crain.bjteprobe.spring.environment.Property;
import dev.crain.bjteprobe.spring.environment.PropertyKey;
import dev.crain.bjteprobe.spring.platform.SpringComponents;
import dev.crain.bjteprobe.spring.vocabulary.SpringBoot;
import dev.crain.bjteprobe.spring.vocabulary.SpringFramework;
import dev.crain.bjteprobe.spring.vocabulary.SpringWeb;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Consumer;

/**
 * How Spring MVC and WebFlux match a request's path, by version: the dialect handler mappings read their patterns in,
 * which the handler facts stamp on their {@link RequestPattern}s (and Security's {@code MvcRequestMatcher}, which
 * matches as MVC does). Three relations of the {@code spring.web} domain:
 *
 * <ul>
 *   <li>{@code mvcPathMatching}: MVC's matcher (Ant or PathPattern) and its options. Framework 5.3 defaults to
 *       {@code AntPathMatcher}; Boot (2.6 on, so every supported 2.7) sets a {@code PathPatternParser} unless
 *       {@code spring.mvc.pathmatch.matching-strategy=ant-path-matcher}; Framework 6.0 on defaults to a
 *       {@code PathPatternParser}; Boot 4.2 no longer reads the property. A trailing slash matches in 5.3 and not in
 *       6.x (both MVC's {@code useTrailingSlashMatch} and the parser's {@code matchOptionalTrailingSeparator}), and 7.0
 *       removed the option. Suffix patterns are off by default from 5.3 (Boot 2.7's
 *       {@code spring.mvc.pathmatch.use-suffix-pattern} turns them on for Ant) and gone in 7.0. Every matcher is
 *       case-sensitive by default.</li>
 *   <li>{@code antPathMatching}: how spring-core's {@code AntPathMatcher} reads a pattern, for whatever matches with
 *       one (Security's {@code AntPathRequestMatcher}, MVC with the Ant strategy): case-sensitive, and in 5.3 a
 *       pattern with {@code **} before its last element ignores whether the path ends with a slash (gh-27506, made
 *       consistent in 6.0.0).</li>
 *   <li>{@code webfluxPathMatching}: WebFlux always reads a {@code PathPatternParser}, with the trailing slash as above.
 *       Boot's {@code spring.webflux.base-path} is a context path ({@code HttpHandlerAutoConfiguration} wraps the handler
 *       in a {@code ContextPathCompositeHandler}: 2.7.18, 3.0.0, 3.5.16, 4.0.0 and 4.2.0), so it isn't part of the path a
 *       mapping or Security's WebFlux matchers match; the row lists its configured values.</li>
 * </ul>
 *
 * <p>Each row says what determined it ({@link MatchingBasis}) and cites the members read, checked with javap against
 * spring-web, spring-webmvc, spring-webflux and spring-core 5.3.31, 6.0.0, 6.0.23, 6.1.0, 6.1.21, 6.2.19, 7.0.0 and
 * 7.1.0, Boot's autoconfigure 2.7.18, 3.0.0 and 3.5.16, and spring-boot-webmvc and spring-boot-webflux 4.0.0, 4.1.0,
 * 4.1.2 (webmvc) and 4.2.0; spring-core's AntPathMatcher change with {@code git log} in spring-framework (705bf78104,
 * first in v6.0.0). Bodies cover Framework 5.3 on, and Boot 2.7 on where Boot configures MVC; below, {@code NO_BODY}.
 *
 * <p>Not read: what the application's own code configures ({@code WebMvcConfigurer#configurePathMatch},
 * {@code WebFluxConfigurer#configurePathMatching}, {@code @EnableWebMvc}, which turns Boot's configuration off),
 * {@code use-registered-suffix-pattern}, and Framework 5.3's {@code PathPatternParser} with suffix patterns, which fails
 * at startup. A {@code DEFAULT} row is the default unless such code says otherwise.
 */
public final class PathMatching {
    /** What determined a row. */
    public enum MatchingBasis {
        /** The versions' defaults, with nothing declared that changes them (the application's code isn't read). */
        DEFAULT,
        /** The application's configuration files. */
        DECLARED
    }

    /**
     * A row of {@code mvcPathMatching}: how Spring MVC's handler mappings match paths.
     *
     * @param key         the property that chooses the matcher, as this Boot spells it; empty without Boot's
     * @param value       its value as declared; empty for the default
     * @param declaration the config entry that declares it; no value for the default
     * @param source      the member the default is read from, or the entry
     */
    public record MvcPathMatching(PathDialect dialect, MatchingBasis basis, String reason, String key, String value, Property declaration,
            Location source) {
        public static final EntityType<MvcPathMatching> TYPE = EntityType.of("MvcPathMatching", MvcPathMatching.class,
                row -> row.dialect().render() + " (" + row.basis() + ")");
        public static final Attr<MvcPathMatching, PathDialect> DIALECT = TYPE.attr("dialect", PathDialect.TYPE, MvcPathMatching::dialect);
        public static final Attr<MvcPathMatching, MatchingBasis> BASIS = TYPE.attr("basis", EnumType.of(MatchingBasis.class), MvcPathMatching::basis);
        public static final Attr<MvcPathMatching, String> REASON = TYPE.attr("reason", Prim.STRING, MvcPathMatching::reason);
        public static final Attr<MvcPathMatching, String> KEY = TYPE.attr("key", Prim.STRING, MvcPathMatching::key);
        public static final Attr<MvcPathMatching, String> VALUE = TYPE.attr("value", Prim.STRING, MvcPathMatching::value);
        public static final Attr<MvcPathMatching, Property> DECLARATION = TYPE.attr("declaration", Property.TYPE, MvcPathMatching::declaration);
        public static final Attr<MvcPathMatching, Location> SOURCE = TYPE.attr("source", Builtins.LOCATION, MvcPathMatching::source);
    }

    /**
     * A row of {@code webfluxPathMatching}: how WebFlux's handler mappings match paths.
     *
     * @param basePathKey {@code spring.webflux.base-path}, as this Boot spells it; empty without Boot's
     * @param basePath    its values in the application's config files, comma-separated; empty when none sets it. A
     *                    context path: not part of the path matched
     */
    public record WebFluxPathMatching(PathDialect dialect, MatchingBasis basis, String reason, String basePathKey, String basePath,
            Location source) {
        public static final EntityType<WebFluxPathMatching> TYPE = EntityType.of("WebFluxPathMatching", WebFluxPathMatching.class,
                row -> row.dialect().render() + " (" + row.basis() + ")");
        public static final Attr<WebFluxPathMatching, PathDialect> DIALECT = TYPE.attr("dialect", PathDialect.TYPE, WebFluxPathMatching::dialect);
        public static final Attr<WebFluxPathMatching, MatchingBasis> BASIS = TYPE.attr("basis", EnumType.of(MatchingBasis.class),
                WebFluxPathMatching::basis);
        public static final Attr<WebFluxPathMatching, String> REASON = TYPE.attr("reason", Prim.STRING, WebFluxPathMatching::reason);
        public static final Attr<WebFluxPathMatching, String> BASE_PATH_KEY = TYPE.attr("basePathKey", Prim.STRING, WebFluxPathMatching::basePathKey);
        public static final Attr<WebFluxPathMatching, String> BASE_PATH = TYPE.attr("basePath", Prim.STRING, WebFluxPathMatching::basePath);
        public static final Attr<WebFluxPathMatching, Location> SOURCE = TYPE.attr("source", Builtins.LOCATION, WebFluxPathMatching::source);
    }

    /**
     * A row of {@code antPathMatching}: how {@code AntPathMatcher} reads a pattern at this spring-core version.
     *
     * @param source the member the behaviour is read from
     */
    public record AntPathMatching(PathDialect dialect, MatchingBasis basis, String reason, Location source) {
        public static final EntityType<AntPathMatching> TYPE = EntityType.of("AntPathMatching", AntPathMatching.class,
                row -> row.dialect().render() + " (" + row.basis() + ")");
        public static final Attr<AntPathMatching, PathDialect> DIALECT = TYPE.attr("dialect", PathDialect.TYPE, AntPathMatching::dialect);
        public static final Attr<AntPathMatching, MatchingBasis> BASIS = TYPE.attr("basis", EnumType.of(MatchingBasis.class), AntPathMatching::basis);
        public static final Attr<AntPathMatching, String> REASON = TYPE.attr("reason", Prim.STRING, AntPathMatching::reason);
        public static final Attr<AntPathMatching, Location> SOURCE = TYPE.attr("source", Builtins.LOCATION, AntPathMatching::source);
    }

    public static final RelationDef<MvcPathMatching> MVC_PATH_MATCHING = RelationDef.of("mvcPathMatching", MvcPathMatching.TYPE);
    public static final RelationDef<AntPathMatching> ANT_PATH_MATCHING = RelationDef.of("antPathMatching", AntPathMatching.TYPE);
    public static final RelationDef<WebFluxPathMatching> WEBFLUX_PATH_MATCHING = RelationDef.of("webfluxPathMatching", WebFluxPathMatching.TYPE);

    private static final Component FRAMEWORK = SpringComponents.SPRING_FRAMEWORK;
    private static final Component BOOT = SpringComponents.SPRING_BOOT;
    private static final Applicability.Requirement MVC = new Applicability.Present(SpringFramework.DISPATCHER_SERVLET);
    private static final Applicability.Requirement WEBFLUX = new Applicability.Present(SpringFramework.DISPATCHER_HANDLER);
    /** Boot configures MVC: its WebMvcAutoConfiguration is on the classpath (spring-boot-autoconfigure, or Boot 4's spring-boot-webmvc). */
    private static final Applicability.Requirement BOOT_MVC = new Applicability.Present(SpringBoot.WEB_MVC_AUTO_CONFIGURATION);
    private static final Applicability.Requirement NO_BOOT_MVC = new Applicability.Absent(SpringBoot.WEB_MVC_AUTO_CONFIGURATION);

    /** spring-core 5.3's AntPathMatcher, as MVC 5.3 uses it: a trailing slash matched, and its {@code **} reading. */
    private static final PathDialect ANT_TRAILING = PathDialect.ANT.withTrailingSlash(true).withLegacyDoubleWildcard(true);
    private static final PathDialect PATH_PATTERN_TRAILING = PathDialect.PATH_PATTERN.withTrailingSlash(true);

    // MVC without Boot's configuration: Framework's own defaults.
    /** Framework 5.3 (5.3.31): no PathPatternParser in AbstractHandlerMapping, so a new AntPathMatcher; trailing slash on, suffix off. */
    static final FactStrategy MVC_FRAMEWORK_FIVE = mvc("framework-5.3", FRAMEWORK, VersionRange.between("5.3", "6.0"), NO_BOOT_MVC,
            extraction -> extraction.add(MVC_PATH_MATCHING, row(extraction, ANT_TRAILING, "Spring MVC's own defaults: AntPathMatcher, a "
                    + "trailing slash matched, no suffix patterns",
                    evidence(extraction, SpringWeb.MVC_HANDLER_MAPPING, "patternParser", "AbstractHandlerMapping has no PathPatternParser, so it "
                            + "matches with a new AntPathMatcher (5.3.31)"),
                    evidence(extraction, SpringWeb.MVC_REQUEST_MAPPING_HANDLER_MAPPING, "useTrailingSlashMatch", "RequestMappingHandlerMapping"
                            + ".useTrailingSlashMatch defaults to true and useSuffixPatternMatch to false (5.3.31)"),
                    antCase(extraction))));
    /** Framework 6.x (6.0.0 to 6.2.19): a new PathPatternParser, no trailing slash. */
    static final FactStrategy MVC_FRAMEWORK_SIX = mvc("framework-6.0", FRAMEWORK, VersionRange.between("6.0", "7.0"), NO_BOOT_MVC,
            extraction -> extraction.add(MVC_PATH_MATCHING, row(extraction, PathDialect.PATH_PATTERN, "Spring MVC's own defaults: "
                    + "PathPatternParser, no trailing slash", parserSince(extraction), trailingOffSix(extraction), parserCase(extraction))));
    /** Framework 7 (7.0.0, 7.1.0): a new PathPatternParser; the trailing-slash and suffix options are gone. */
    static final FactStrategy MVC_FRAMEWORK_SEVEN = mvc("framework-7.0", FRAMEWORK, VersionRange.atLeast("7.0"), NO_BOOT_MVC,
            extraction -> extraction.add(MVC_PATH_MATCHING, row(extraction, PathDialect.PATH_PATTERN, "Spring MVC's own defaults: "
                    + "PathPatternParser; Framework 7 has no trailing-slash or suffix option", parserSince(extraction),
                    trailingGone(extraction), parserCase(extraction))));

    // MVC as Boot configures it.
    /**
     * Boot 2.7 (2.7.18): {@code matchingStrategy} defaults to PATH_PATTERN_PARSER, and WebMvcAutoConfiguration sets its
     * static {@code new PathPatternParser()}, which matches a trailing slash in Framework 5.3. Declared
     * {@code ant-path-matcher} leaves MVC's AntPathMatcher, with its trailing slash and the declared
     * {@code use-suffix-pattern}.
     */
    static final FactStrategy MVC_BOOT_TWO = mvc("boot-2.7", BOOT, VersionRange.between("2.7", "3.0"), BOOT_MVC,
            extraction -> boot(extraction, PATH_PATTERN_TRAILING, ANT_TRAILING, true, List.of(
                    evidence(extraction, SpringWeb.PATH_PATTERN_PARSER, "matchOptionalTrailingSeparator",
                            "PathPatternParser.matchOptionalTrailingSeparator defaults to true (5.3.31)"),
                    evidence(extraction, SpringWeb.MVC_REQUEST_MAPPING_HANDLER_MAPPING, "useTrailingSlashMatch",
                            "RequestMappingHandlerMapping.useTrailingSlashMatch defaults to true and useSuffixPatternMatch to false (5.3.31)"))));
    /**
     * Boot 3.0 to 4.1 (3.0.0, 3.5.16, 4.0.0, 4.1.0, 4.1.2): {@code matchingStrategy} defaults to PATH_PATTERN_PARSER,
     * Framework's own; declared {@code ant-path-matcher} sets a new AntPathMatcher. No trailing slash (6.x's default,
     * 7.0's only behaviour), no suffix patterns.
     */
    static final FactStrategy MVC_BOOT_THREE = mvc("boot-3.0", BOOT, VersionRange.between("3.0", "4.2"), BOOT_MVC,
            extraction -> boot(extraction, PathDialect.PATH_PATTERN, PathDialect.ANT, false, List.of(trailingOffSix(extraction))));
    /**
     * Boot 4.2 (4.2.0): spring-boot-webmvc no longer configures path matching (its adapter has no
     * {@code configurePathMatch}, {@code MatchingStrategy} has only PATH_PATTERN_PARSER, and the property is deprecated:
     * "Path matching is no longer configurable"), so MVC keeps Framework 7's PathPatternParser.
     */
    static final FactStrategy MVC_BOOT_FOUR_TWO = mvc("boot-4.2", BOOT, VersionRange.atLeast("4.2"), BOOT_MVC, extraction -> {
        extraction.add(MVC_PATH_MATCHING, row(extraction, PathDialect.PATH_PATTERN, "Boot 4.2 doesn't configure path "
                + "matching (spring.mvc.pathmatch.matching-strategy is deprecated and can only be path-pattern-parser): Spring MVC's "
                + "PathPatternParser, with no trailing-slash or suffix option",
                evidence(extraction, SpringWeb.WEB_MVC_PATHMATCH, "matchingStrategy", "WebMvcProperties.MatchingStrategy has only "
                        + "PATH_PATTERN_PARSER, and nothing reads it (4.2.0)"),
                parserSince(extraction), trailingGone(extraction), parserCase(extraction)));
        refusedMatchingStrategy(extraction);
    });

    /**
     * Boot 4.2 still binds {@code spring.mvc.pathmatch.matching-strategy}, to an enum with only PATH_PATTERN_PARSER: any
     * other value fails to bind and the application doesn't start ({@code STARTUP_REFUSED}; "No enum constant"). For
     * sure where the value is one Boot can't bind and its document every profile reads; maybe for a placeholder or a
     * profile-specific document.
     */
    private static void refusedMatchingStrategy(Extraction extraction) {
        for (Property declared : values(extraction, SpringWeb.MVC_MATCHING_STRATEGY)) {
            String canonical = declared.value().replaceAll("[^A-Za-z0-9]", "").toLowerCase(Locale.ROOT);
            if (canonical.equals("pathpatternparser")) {
                continue;
            }
            Tri sure = declared.value().contains("${") || declared.document().profileSpecific() ? Tri.UNKNOWN : Tri.TRUE;
            StartupRefused.of(sure, declared.key() + "=" + declared.value() + " in " + declared.document().render(), "Boot 4.2 binds it to "
                    + "WebMvcProperties.MatchingStrategy, which has only PATH_PATTERN_PARSER (IllegalArgumentException: No enum constant)",
                    "if that document applies and the value isn't path-pattern-parser", declared.source()).ifPresent(extraction::diagnose);
        }
    }

    // AntPathMatcher itself.
    /** spring-core 5.3 (5.3.31): the end of a pattern after {@code **} is matched without comparing trailing slashes. */
    static final FactStrategy ANT_FIVE = ant("5.3", VersionRange.between("5.3", "6.0"), PathDialect.ANT.withLegacyDoubleWildcard(true),
            "AntPathMatcher: case-sensitive; a pattern with ** before its last element matches with or without a trailing slash",
            "doMatch compares the elements after ** without checking that pattern and path both end in a slash (5.3.31; "
                    + "gh-27506, fixed in 6.0.0)");
    /** spring-core 6.0 on (6.0.0 to 7.1.0): a trailing slash must agree after {@code **} too. */
    static final FactStrategy ANT_SIX = ant("6.0", VersionRange.atLeast("6.0"), PathDialect.ANT,
            "AntPathMatcher: case-sensitive; a trailing slash must agree, after ** too",
            "doMatch checks that pattern and path both end in a slash, or neither, after ** too (6.0.0 to 7.1.0, gh-27506)");

    // WebFlux: always a PathPatternParser.
    static final FactStrategy WEBFLUX_FIVE = webflux("5.3", VersionRange.between("5.3", "6.0"), PATH_PATTERN_TRAILING,
            "PathPatternParser.matchOptionalTrailingSeparator defaults to true (5.3.31)");
    static final FactStrategy WEBFLUX_SIX = webflux("6.0", VersionRange.between("6.0", "7.0"), PathDialect.PATH_PATTERN,
            "PathPatternParser.matchOptionalTrailingSeparator defaults to false (6.0.0, 6.0.23, 6.1.0, 6.1.21, 6.2.19)");
    static final FactStrategy WEBFLUX_SEVEN = webflux("7.0", VersionRange.atLeast("7.0"), PathDialect.PATH_PATTERN,
            "PathPatternParser has no trailing-separator option (7.0.0, 7.1.0)");

    private PathMatching() {
    }

    public static List<RelationDef<?>> relations() {
        return List.of(MVC_PATH_MATCHING, ANT_PATH_MATCHING, WEBFLUX_PATH_MATCHING);
    }

    public static List<FactStrategy> strategies() {
        return List.of(MVC_FRAMEWORK_FIVE, MVC_FRAMEWORK_SIX, MVC_FRAMEWORK_SEVEN, MVC_BOOT_TWO, MVC_BOOT_THREE, MVC_BOOT_FOUR_TWO,
                ANT_FIVE, ANT_SIX, WEBFLUX_FIVE, WEBFLUX_SIX, WEBFLUX_SEVEN);
    }

    // ---- For the facts built on these ----

    /**
     * The dialects MVC reads paths in, for a strategy stamping handler mappings or {@code MvcRequestMatcher}s, with the
     * labels a row built from one should carry. A declaration in a document every profile reads replaces the default (the
     * last one, in Boot's precedence order); one in a profile-specific document makes each dialect UNKNOWN, saying when.
     * One fact, labelled as its row, when every candidate reads alike.
     */
    public static List<Fact<PathDialect>> mvcDialects(FactAccess facts) {
        List<Fact<MvcPathMatching>> rows = facts.rows(MVC_PATH_MATCHING).stream().filter(row -> row.truth() != Tri.FALSE).toList();
        Map<Property, List<Fact<MvcPathMatching>>> everywhere = new LinkedHashMap<>();
        List<Fact<MvcPathMatching>> profiled = new ArrayList<>();
        List<Fact<MvcPathMatching>> defaults = new ArrayList<>();
        for (Fact<MvcPathMatching> row : rows) {
            Property declaration = row.value().declaration();
            if (declaration == null) {
                defaults.add(row);
            } else if (declaration.document().profileSpecific()) {
                profiled.add(row);
            } else {
                everywhere.computeIfAbsent(declaration, key -> new ArrayList<>()).add(row);
            }
        }
        List<Fact<MvcPathMatching>> base = everywhere.isEmpty() ? defaults : List.copyOf(everywhere.values()).getLast();
        List<Fact<MvcPathMatching>> all = new ArrayList<>(base);
        all.addAll(profiled);
        if (all.stream().map(row -> row.value().dialect()).distinct().count() <= 1) {
            return base.stream().map(row -> row.withValue(row.value().dialect())).limit(1).toList();
        }
        Map<PathDialect, Fact<PathDialect>> out = new LinkedHashMap<>();
        for (Fact<MvcPathMatching> row : all) {
            String when = row.value().declaration() == null || !row.value().declaration().document().profileSpecific()
                    ? "unless a profile-specific document's " + row.value().key() + " applies"
                    : "when " + row.value().declaration().document().render() + " applies";
            out.putIfAbsent(row.value().dialect(), row.withValue(row.value().dialect()).withTruth(Tri.UNKNOWN)
                    .because(new Evidence("MVC reads paths as " + row.value().dialect().render() + " " + when, row.value().source())));
        }
        return List.copyOf(out.values());
    }

    /** How AntPathMatcher reads patterns at this version, for a strategy stamping Security's Ant matchers; labelled as its rows. */
    public static List<Fact<PathDialect>> antDialects(FactAccess facts) {
        return facts.rows(ANT_PATH_MATCHING).stream().filter(row -> row.truth() != Tri.FALSE).map(row -> row.withValue(row.value().dialect()))
                .toList();
    }

    /** The dialects WebFlux reads paths in, labelled as their rows. */
    public static List<Fact<PathDialect>> webfluxDialects(FactAccess facts) {
        return facts.rows(WEBFLUX_PATH_MATCHING).stream().filter(row -> row.truth() != Tri.FALSE)
                .map(row -> row.withValue(row.value().dialect())).toList();
    }

    // ---- Strategies ----

    /** A strategy that is the relations' body for {@code range} of {@code component}, where {@code also} holds too. */
    private record Body(String id, Applicability applicability, List<RelationDef<?>> produces, List<Applicability.InRange> covers,
            Consumer<Extraction> body) implements FactStrategy {
        @Override
        public void extract(Extraction extraction) {
            body.accept(extraction);
        }

        @Override
        public String toString() {
            return id;
        }
    }

    private static FactStrategy mvc(String id, Component component, VersionRange range, Applicability.Requirement also, Consumer<Extraction> body) {
        Applicability.InRange versions = new Applicability.InRange(component, range);
        return new Body("web.mvc-path-matching." + id, new Applicability(List.of(versions, MVC, also)), List.of(MVC_PATH_MATCHING),
                List.of(versions), body);
    }

    private static FactStrategy ant(String id, VersionRange range, PathDialect dialect, String reason, String fact) {
        Applicability.InRange versions = new Applicability.InRange(FRAMEWORK, range);
        return new Body("web.ant-path-matching." + id, new Applicability(List.of(versions)), List.of(ANT_PATH_MATCHING), List.of(versions),
                extraction -> extraction.add(ANT_PATH_MATCHING, Fact.of(new AntPathMatching(dialect, MatchingBasis.DEFAULT, reason,
                        at(extraction, SpringWeb.ANT_PATH_MATCHER, "doMatch")), evidence(extraction, SpringWeb.ANT_PATH_MATCHER, "doMatch", fact))
                        .because(antCase(extraction))));
    }

    private static FactStrategy webflux(String id, VersionRange range, PathDialect dialect, String trailing) {
        Applicability.InRange versions = new Applicability.InRange(FRAMEWORK, range);
        return new Body("web.webflux-path-matching." + id, new Applicability(List.of(versions, WEBFLUX)), List.of(WEBFLUX_PATH_MATCHING),
                List.of(versions), extraction -> {
                    String key = String.join(", ", extraction.scan().vocabulary().resolve(SpringWeb.WEBFLUX_BASE_PATH).names());
                    List<String> basePaths = values(extraction, SpringWeb.WEBFLUX_BASE_PATH).stream().map(Property::value).distinct().toList();
                    Fact<WebFluxPathMatching> row = Fact.of(new WebFluxPathMatching(dialect, MatchingBasis.DEFAULT, "WebFlux always matches "
                            + "with a PathPatternParser" + (dialect.trailingSlash() ? ", a trailing slash matched" : ", no trailing slash"), key,
                            String.join(", ", basePaths), at(extraction, SpringWeb.WEBFLUX_HANDLER_MAPPING, "patternParser")),
                            evidence(extraction, SpringWeb.WEBFLUX_HANDLER_MAPPING, "patternParser", "WebFlux's AbstractHandlerMapping has a "
                                    + "new PathPatternParser (5.3.31 to 7.1.0)"));
                    row = row.because(evidence(extraction, SpringWeb.PATH_PATTERN_PARSER, "matchOptionalTrailingSeparator", trailing))
                            .because(parserCase(extraction));
                    if (!key.isEmpty() && extraction.scan().vocabulary().present(SpringWeb.HTTP_HANDLER_AUTO_CONFIGURATION) != Tri.FALSE) {
                        row = row.because(evidence(extraction, SpringWeb.HTTP_HANDLER_AUTO_CONFIGURATION, null, key + " is a context path: "
                                + "HttpHandlerAutoConfiguration wraps the handler in a ContextPathCompositeHandler (2.7.18, 3.0.0, 3.5.16, 4.0.0, 4.2.0)"));
                    }
                    extraction.add(WEBFLUX_PATH_MATCHING, row);
                });
    }

    /** A default row, and one per declaration of the matching strategy, Ant or PathPattern as it says. */
    private static void boot(Extraction extraction, PathDialect pathPattern, PathDialect ant, boolean suffixProperty, List<Evidence> options) {
        Fact<MvcPathMatching> fallback = row(extraction, pathPattern, "Boot's matching strategy defaults to path-pattern-parser: a "
                + "PathPatternParser" + (pathPattern.trailingSlash() ? ", a trailing slash matched" : ", no trailing slash"),
                evidence(extraction, SpringWeb.WEB_MVC_PATHMATCH, "matchingStrategy", "WebMvcProperties.Pathmatch.matchingStrategy defaults "
                        + "to PATH_PATTERN_PARSER, which WebMvcAutoConfiguration applies (2.7.18, 3.0.0, 3.5.16, 4.0.0, 4.1.0, 4.1.2)"));
        for (Evidence option : options) {
            fallback = fallback.because(option);
        }
        extraction.add(MVC_PATH_MATCHING, fallback.because(parserCase(extraction)));
        String key = String.join(", ", extraction.scan().vocabulary().resolve(SpringWeb.MVC_MATCHING_STRATEGY).names());
        List<Property> suffixes = suffixProperty ? values(extraction, SpringWeb.MVC_USE_SUFFIX_PATTERN).stream()
                .filter(property -> property.value().trim().equalsIgnoreCase("true")).toList() : List.of();
        PathDialect declaredAnt = suffixes.isEmpty() ? ant : ant.withSuffixPatterns(true);
        for (Property declared : values(extraction, SpringWeb.MVC_MATCHING_STRATEGY)) {
            String canonical = declared.value().replaceAll("[^A-Za-z0-9]", "").toLowerCase(Locale.ROOT);
            Evidence where = new Evidence(declared.key() + "=" + declared.value() + " in " + declared.document().render(), declared.source());
            if (canonical.equals("antpathmatcher")) {
                Fact<MvcPathMatching> row = Fact.of(new MvcPathMatching(declaredAnt, MatchingBasis.DECLARED, "declared ant-path-matcher: an "
                        + "AntPathMatcher" + (ant.trailingSlash() ? ", a trailing slash matched" : ", no trailing slash")
                        + (suffixes.isEmpty() ? "" : ", suffix patterns (" + suffixes.getFirst().key() + "=true)"), key, declared.value(), declared,
                        declared.source()), where).because(antCase(extraction));
                for (Property suffix : suffixes) {
                    row = row.because(new Evidence(suffix.key() + "=" + suffix.value() + " in " + suffix.document().render(), suffix.source()));
                }
                extraction.add(MVC_PATH_MATCHING, row);
            } else if (canonical.equals("pathpatternparser")) {
                extraction.add(MVC_PATH_MATCHING, Fact.of(new MvcPathMatching(pathPattern, MatchingBasis.DECLARED, "declared "
                        + "path-pattern-parser: a PathPatternParser", key, declared.value(), declared, declared.source()), where));
            } else {
                // A placeholder, or a value Boot can't bind: either matcher, as far as the files show.
                for (PathDialect either : List.of(pathPattern, declaredAnt)) {
                    extraction.add(MVC_PATH_MATCHING, Fact.of(new MvcPathMatching(either, MatchingBasis.DECLARED, "declared " + declared.value()
                            + ", which the files don't make one of the matching strategies", key, declared.value(), declared, declared.source()), where)
                            .withTruth(Tri.UNKNOWN));
                }
            }
        }
    }

    /** A default row with the matching-strategy key as this Boot spells it (none without Boot's), citing {@code evidence}. */
    private static Fact<MvcPathMatching> row(Extraction extraction, PathDialect dialect, String reason, Evidence... evidence) {
        String key = String.join(", ", extraction.scan().vocabulary().resolve(SpringWeb.MVC_MATCHING_STRATEGY).names());
        Fact<MvcPathMatching> row = Fact.of(new MvcPathMatching(dialect, MatchingBasis.DEFAULT, reason, key, "", null, evidence[0].at()));
        for (Evidence each : evidence) {
            row = row.because(each);
        }
        return row;
    }

    private static Evidence parserSince(Extraction extraction) {
        return evidence(extraction, SpringWeb.MVC_HANDLER_MAPPING, "patternParser", "AbstractHandlerMapping has a new PathPatternParser "
                + "(6.0.0 to 7.1.0)");
    }

    private static Evidence trailingOffSix(Extraction extraction) {
        return evidence(extraction, SpringWeb.PATH_PATTERN_PARSER, "matchOptionalTrailingSeparator", "PathPatternParser"
                + ".matchOptionalTrailingSeparator and RequestMappingHandlerMapping.useTrailingSlashMatch default to false, and "
                + "useSuffixPatternMatch to false (6.0.0 to 6.2.19); Framework 7 has none of them (7.0.0, 7.1.0)");
    }

    private static Evidence trailingGone(Extraction extraction) {
        return evidence(extraction, SpringWeb.PATH_PATTERN_PARSER, null, "PathPatternParser has no matchOptionalTrailingSeparator, and "
                + "RequestMappingHandlerMapping neither useTrailingSlashMatch nor useSuffixPatternMatch (7.0.0, 7.1.0)");
    }

    private static Evidence parserCase(Extraction extraction) {
        return evidence(extraction, SpringWeb.PATH_PATTERN_PARSER, "caseSensitive", "PathPatternParser.caseSensitive defaults to true "
                + "(5.3.31 to 7.1.0)");
    }

    private static Evidence antCase(Extraction extraction) {
        return evidence(extraction, SpringWeb.ANT_PATH_MATCHER, "caseSensitive", "AntPathMatcher.caseSensitive defaults to true (5.3.31 "
                + "to 7.1.0)");
    }

    private static Evidence evidence(Extraction extraction, Symbol.TypeSym type, String member, String fact) {
        return new Evidence(fact, at(extraction, type, member));
    }

    /** Where a Spring class (or one of its members) is, by the name this scan's vocabulary gives it. */
    private static Location at(Extraction extraction, Symbol.TypeSym type, String member) {
        String name = extraction.scan().vocabulary().resolve(type).names().stream().findFirst().orElse(type.candidates().getFirst().name());
        return member == null ? Location.type(name) : Location.member(name, member);
    }

    /** The application's config entries for a property, by its relaxed name, in Boot's precedence order. */
    private static List<Property> values(Extraction extraction, Symbol.PropertySym property) {
        List<String> keys = extraction.scan().vocabulary().resolve(property).names().stream().map(PropertyKey::canonical).toList();
        return extraction.rows(ConfigFacts.PROPERTY).stream().map(Fact::value).filter(entry -> keys.contains(entry.canonicalKey())).toList();
    }
}
