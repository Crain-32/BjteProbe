package dev.crain.bjteprobe.spring.security;

import dev.crain.bjteprobe.core.Applicability;
import dev.crain.bjteprobe.core.Component;
import dev.crain.bjteprobe.core.Evidence;
import dev.crain.bjteprobe.core.Fact;
import dev.crain.bjteprobe.core.Location;
import dev.crain.bjteprobe.core.VersionRange;
import dev.crain.bjteprobe.query.schema.Attr;
import dev.crain.bjteprobe.query.schema.EntityType;
import dev.crain.bjteprobe.query.schema.EnumType;
import dev.crain.bjteprobe.query.schema.Extraction;
import dev.crain.bjteprobe.query.schema.FactStrategy;
import dev.crain.bjteprobe.query.schema.Prim;
import dev.crain.bjteprobe.query.schema.RelationDef;
import dev.crain.bjteprobe.spring.platform.SpringComponents;
import dev.crain.bjteprobe.spring.vocabulary.SpringSecurity;
import java.util.List;

/**
 * How Security's {@code MvcRequestMatcher} matches a request no handler mapping maps, by Security version: the version
 * fact {@code mvcMatcherFallback}. {@code request} ({@link MatcherRequests}) reads it: an {@code MVC} matcher reads a
 * handler's request (a mapped one) in the MVC dialect exactly, and anything else, where the version falls back, both as
 * MVC and as this fallback, one of which holds, as {@code MVC_OR_ANT} is read.
 *
 * <p>javap of {@code spring-security-web}: {@code MvcRequestMatcher.matches} asks
 * {@code HandlerMappingIntrospector.getMatchableHandlerMapping}, and where that gives none, or throws (a mapping that
 * isn't a {@code MatchableHandlerMapping}: {@code getMapping} catches {@code Throwable}), matches with its
 * {@code DefaultMatcher}: {@code new AntPathMatcher()} on {@code UrlPathHelper.getLookupPathForRequest}, the path within
 * the servlet, the servlet path checked apart as for the MVC reading. The same in 5.7.11, 5.8.16, 6.0.0, 6.4.13 and
 * 6.5.11. Security 7 (7.0.0, 7.1.0, 7.2.0) has no {@code MvcRequestMatcher}.
 */
public final class MvcMatcherFallbacks {
    /** What {@code MvcRequestMatcher} reads a request no handler mapping maps with. */
    public enum Fallback {
        /** {@code AntPathMatcher}, spring-core's at this version ({@code antPathMatching}). */
        ANT,
        /** No {@code MvcRequestMatcher} in this version. */
        NONE
    }

    /** A row of {@code mvcMatcherFallback}. */
    public record MvcMatcherFallback(Fallback fallback, String reason) {
        public static final EntityType<MvcMatcherFallback> TYPE = EntityType.of("MvcMatcherFallback", MvcMatcherFallback.class,
                row -> row.fallback().name());
        public static final Attr<MvcMatcherFallback, Fallback> FALLBACK = TYPE.attr("fallback", EnumType.of(Fallback.class),
                MvcMatcherFallback::fallback);
        public static final Attr<MvcMatcherFallback, String> REASON = TYPE.attr("reason", Prim.STRING, MvcMatcherFallback::reason);
    }

    public static final RelationDef<MvcMatcherFallback> MVC_MATCHER_FALLBACK = RelationDef.of("mvcMatcherFallback", MvcMatcherFallback.TYPE);

    private static final Component SECURITY = SpringComponents.SPRING_SECURITY;

    /** 5.7 to 6.5 (javap 5.7.11, 5.8.16, 6.0.0, 6.4.13, 6.5.11): AntPathMatcher on the lookup path. */
    static final FactStrategy ANT_FALLBACK = FactStrategy.body("security.mvc-matcher-fallback.5.7",
            new Applicability.InRange(SECURITY, VersionRange.between("5.7", "7.0")), List.of(MVC_MATCHER_FALLBACK),
            extraction -> row(extraction, Fallback.ANT, "MvcRequestMatcher matches a request no MatchableHandlerMapping maps with its "
                    + "DefaultMatcher: AntPathMatcher on the lookup path (5.7.11, 5.8.16, 6.0.0, 6.4.13, 6.5.11)", "matches"));
    /** 7.0 on (7.0.0, 7.1.0, 7.2.0): the class is gone. */
    static final FactStrategy NO_MVC_MATCHER = FactStrategy.body("security.mvc-matcher-fallback.7.0",
            new Applicability.InRange(SECURITY, VersionRange.atLeast("7.0")), List.of(MVC_MATCHER_FALLBACK),
            extraction -> row(extraction, Fallback.NONE, "Security 7 has no MvcRequestMatcher (7.0.0, 7.1.0, 7.2.0)", null));

    private MvcMatcherFallbacks() {
    }

    public static List<RelationDef<?>> relations() {
        return List.of(MVC_MATCHER_FALLBACK);
    }

    public static List<FactStrategy> strategies() {
        return List.of(ANT_FALLBACK, NO_MVC_MATCHER);
    }

    private static void row(Extraction extraction, Fallback fallback, String reason, String member) {
        String type = extraction.scan().vocabulary().resolve(SpringSecurity.MVC_REQUEST_MATCHER).names().stream().findFirst()
                .orElse(SpringSecurity.MVC_REQUEST_MATCHER.candidates().getFirst().name());
        Location at = member == null ? Location.type(type) : Location.member(type, member);
        extraction.add(MVC_MATCHER_FALLBACK, Fact.of(new MvcMatcherFallback(fallback, reason), new Evidence(reason, at)));
    }
}
