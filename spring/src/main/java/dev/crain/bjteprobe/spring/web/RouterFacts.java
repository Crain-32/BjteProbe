package dev.crain.bjteprobe.spring.web;

import dev.crain.bjteprobe.core.Applicability;
import dev.crain.bjteprobe.core.Evidence;
import dev.crain.bjteprobe.core.Fact;
import dev.crain.bjteprobe.core.Location;
import dev.crain.bjteprobe.core.Tri;
import dev.crain.bjteprobe.core.VersionRange;
import dev.crain.bjteprobe.query.schema.Attr;
import dev.crain.bjteprobe.query.schema.EntityType;
import dev.crain.bjteprobe.query.schema.Extraction;
import dev.crain.bjteprobe.query.schema.FactStrategy;
import dev.crain.bjteprobe.query.schema.Prim;
import dev.crain.bjteprobe.query.schema.RelationDef;
import dev.crain.bjteprobe.spring.platform.SpringComponents;
import dev.crain.bjteprobe.spring.vocabulary.SpringFramework;
import java.util.List;

/**
 * Whether WebMvc.fn's {@code RouterFunctionMapping} is a {@code MatchableHandlerMapping}, by Framework version: the
 * version fact {@code routerFunctionsMatchable}. Security's {@code MvcRequestMatcher} asks
 * {@code HandlerMappingIntrospector.getMatchableHandlerMapping} for the mapping that maps a request. Where that mapping
 * is a {@code MatchableHandlerMapping} with a {@code PathPatternParser} (as {@code RouterFunctionMapping} always has
 * one: {@code afterPropertiesSet} sets a {@code new PathPatternParser()} when none is given), the introspector wraps it
 * in a {@code PathPatternMatchableHandlerMapping}, which parses the matcher's pattern with that parser and matches the
 * path within the application. Where it isn't, the introspector throws
 * ({@code "HandlerMapping is not a MatchableHandlerMapping"}), and the matcher falls back to Ant
 * ({@code mvcMatcherFallback}). So where this fact says so, a route's request is mapped
 * ({@link RequestPattern#mapped}), as an annotated handler's is, and an MVC matcher reads it in MVC's dialect only
 * ({@link FunctionalHandlers}).
 *
 * <p>javap of {@code spring-webmvc}, every release from 5.3.0 to 7.1.0: {@code RouterFunctionMapping implements
 * MatchableHandlerMapping} in 6.0.17 to 6.0.23, 6.1.4 to 6.1.21, 6.2.0 to 6.2.19 and 7.0.0 to 7.0.11; not in 5.3.0 to
 * 5.3.39, 6.0.0 to 6.0.16, 6.1.0 to 6.1.3, or 7.1.0, which has no {@code MatchableHandlerMapping} and no
 * {@code HandlerMappingIntrospector} at all.
 */
public final class RouterFacts {
    /** A row of {@code routerFunctionsMatchable}. */
    public record RouterFunctionsMatchable(boolean matchable, String reason) {
        public static final EntityType<RouterFunctionsMatchable> TYPE = EntityType.of("RouterFunctionsMatchable", RouterFunctionsMatchable.class,
                row -> Boolean.toString(row.matchable()));
        /** Whether {@code RouterFunctionMapping} is a {@code MatchableHandlerMapping}: a route's request is then mapped. */
        public static final Attr<RouterFunctionsMatchable, Tri> MATCHABLE = TYPE.attr("matchable", Prim.BOOL, row -> Tri.of(row.matchable()));
        public static final Attr<RouterFunctionsMatchable, String> REASON = TYPE.attr("reason", Prim.STRING, RouterFunctionsMatchable::reason);
    }

    public static final RelationDef<RouterFunctionsMatchable> ROUTER_FUNCTIONS_MATCHABLE = RelationDef.of("routerFunctionsMatchable",
            RouterFunctionsMatchable.TYPE);

    private static final String YES = "RouterFunctionMapping implements MatchableHandlerMapping, with a PathPatternParser: "
            + "HandlerMappingIntrospector matches an MvcRequestMatcher's pattern with it";
    private static final String NO = "RouterFunctionMapping isn't a MatchableHandlerMapping: HandlerMappingIntrospector throws for a "
            + "request it maps, and an MvcRequestMatcher falls back";

    static final FactStrategy NO_5_3 = strategy("5.3", VersionRange.between("5.3", "6.0.17"), false, NO + " (5.3.0 to 5.3.39, 6.0.0 to 6.0.16)");
    static final FactStrategy YES_6_0_17 = strategy("6.0.17", VersionRange.between("6.0.17", "6.1"), true, YES + " (6.0.17 to 6.0.23)");
    static final FactStrategy NO_6_1 = strategy("6.1", VersionRange.between("6.1", "6.1.4"), false, NO + " (6.1.0 to 6.1.3)");
    static final FactStrategy YES_6_1_4 = strategy("6.1.4", VersionRange.between("6.1.4", "7.1"), true, YES
            + " (6.1.4 to 6.1.21, 6.2.0 to 6.2.19, 7.0.0 to 7.0.11)");
    static final FactStrategy NO_7_1 = strategy("7.1", VersionRange.atLeast("7.1"), false, "7.1 has no MatchableHandlerMapping and no "
            + "HandlerMappingIntrospector (7.1.0)");

    private RouterFacts() {
    }

    public static List<RelationDef<?>> relations() {
        return List.of(ROUTER_FUNCTIONS_MATCHABLE);
    }

    public static List<FactStrategy> strategies() {
        return List.of(NO_5_3, YES_6_0_17, NO_6_1, YES_6_1_4, NO_7_1);
    }

    /**
     * Whether a route's request is mapped on this scan: every row there may be says so (none: not mapped, the weaker
     * reading, as an MVC matcher then reads it both ways).
     */
    static boolean matchable(Extraction extraction) {
        List<Fact<RouterFunctionsMatchable>> rows = extraction.rows(ROUTER_FUNCTIONS_MATCHABLE).stream().filter(row -> row.truth() != Tri.FALSE).toList();
        return !rows.isEmpty() && rows.stream().allMatch(row -> row.value().matchable());
    }

    private static FactStrategy strategy(String from, VersionRange range, boolean matchable, String reason) {
        return FactStrategy.body("web.router-functions-matchable." + from, new Applicability.InRange(SpringComponents.SPRING_FRAMEWORK, range),
                List.of(ROUTER_FUNCTIONS_MATCHABLE), extraction -> row(extraction, matchable, reason));
    }

    private static void row(Extraction extraction, boolean matchable, String reason) {
        String type = extraction.scan().vocabulary().resolve(SpringFramework.ROUTER_FUNCTION_MAPPING).names().stream().findFirst()
                .orElse(SpringFramework.ROUTER_FUNCTION_MAPPING.candidates().getFirst().name());
        extraction.add(ROUTER_FUNCTIONS_MATCHABLE, Fact.of(new RouterFunctionsMatchable(matchable, reason), new Evidence(reason, Location.type(type))));
    }
}
