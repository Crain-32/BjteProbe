package dev.crain.bjteprobe.spring.security;

import dev.crain.bjteprobe.core.Applicability;
import dev.crain.bjteprobe.core.Evidence;
import dev.crain.bjteprobe.core.Fact;
import dev.crain.bjteprobe.core.Location;
import dev.crain.bjteprobe.core.Tri;
import dev.crain.bjteprobe.core.VersionRange;
import dev.crain.bjteprobe.query.schema.Attr;
import dev.crain.bjteprobe.query.schema.Builtins;
import dev.crain.bjteprobe.query.schema.EntityType;
import dev.crain.bjteprobe.query.schema.EnumType;
import dev.crain.bjteprobe.query.schema.Extraction;
import dev.crain.bjteprobe.query.schema.FactStrategy;
import dev.crain.bjteprobe.query.schema.Prim;
import dev.crain.bjteprobe.query.schema.RelationDef;
import dev.crain.bjteprobe.spring.grammar.SecurityEffect.Api;
import dev.crain.bjteprobe.spring.platform.SpringComponents;
import dev.crain.bjteprobe.spring.vocabulary.SpringSecurity;
import java.util.List;

/**
 * What a servlet chain's authorization does with a request none of its rules matches, by version: the
 * {@code unmatchedRequest} relation, one row per authorization API ({@code authorizeRequests}'s expressions,
 * {@code authorizeHttpRequests}'s managers) this version has. A chain with no authorization at all lets every request
 * through, in every version; WebFlux's {@code authorizeExchange} denies an unmatched exchange in every version
 * ({@code DelegatingReactiveAuthorizationManager}, 5.7.11, 6.5.11, 7.2.0), which is no row here.
 *
 * <p>The evidence is javap of spring-security-web and -core: {@code RequestMatcherDelegatingAuthorizationManager}
 * abstains (returns null) when no mapping matches in 5.7.11, 5.8.0 and 5.8.16, and returns {@code DENY} from 6.0.0 (6.5.11,
 * 7.2.0); {@code AuthorizationFilter} lets a null decision through in all of them. {@code AbstractSecurityInterceptor}
 * treats a request {@code FilterSecurityInterceptor}'s source has no attributes for as public, and lets it through,
 * {@code rejectPublicInvocations} being false by default (5.7.11, 6.5.11); 7 has no {@code authorizeRequests}.
 */
public final class UnmatchedRequests {
    /**
     * A row of {@code unmatchedRequest}.
     *
     * @param api     the authorization API: {@code EXPRESSIONS} ({@code authorizeRequests}) or {@code MANAGER}
     *                ({@code authorizeHttpRequests})
     * @param granted whether a request no rule of the chain matches is let through
     */
    public record UnmatchedRequest(Api api, Tri granted, String reason, Location source) {
        public static final EntityType<UnmatchedRequest> TYPE = EntityType.of("UnmatchedRequest", UnmatchedRequest.class,
                row -> row.api() + (row.granted() == Tri.TRUE ? " lets it through" : " denies it"));
        public static final Attr<UnmatchedRequest, Api> API = TYPE.attr("api", EnumType.of(Api.class), UnmatchedRequest::api);
        public static final Attr<UnmatchedRequest, Tri> GRANTED = TYPE.attr("granted", Prim.BOOL, UnmatchedRequest::granted);
        public static final Attr<UnmatchedRequest, String> REASON = TYPE.attr("reason", Prim.STRING, UnmatchedRequest::reason);
        public static final Attr<UnmatchedRequest, Location> SOURCE = TYPE.attr("source", Builtins.LOCATION, UnmatchedRequest::source);
    }

    public static final RelationDef<UnmatchedRequest> UNMATCHED_REQUEST = RelationDef.of("unmatchedRequest", UnmatchedRequest.TYPE);

    /** Security 5.7 and 5.8: both APIs let an unmatched request through. */
    static final FactStrategy ABSTAIN = strategy("5.7", VersionRange.between("5.7", "6.0"), true, true);
    /** Security 6: authorizeHttpRequests denies it, authorizeRequests still lets it through. */
    static final FactStrategy DENY = strategy("6.0", VersionRange.between("6.0", "7.0"), true, false);
    /** Security 7: only authorizeHttpRequests, which denies it. */
    static final FactStrategy MANAGER_ONLY = strategy("7.0", VersionRange.atLeast("7.0"), false, false);

    private UnmatchedRequests() {
    }

    public static List<RelationDef<?>> relations() {
        return List.of(UNMATCHED_REQUEST);
    }

    public static List<FactStrategy> strategies() {
        return List.of(ABSTAIN, DENY, MANAGER_ONLY);
    }

    /**
     * @param expressions whether this version has {@code authorizeRequests} (which lets an unmatched request through)
     * @param managerLets whether {@code authorizeHttpRequests} lets an unmatched request through
     */
    private static FactStrategy strategy(String id, VersionRange range, boolean expressions, boolean managerLets) {
        return FactStrategy.body("security.unmatched-request." + id, new Applicability.InRange(SpringComponents.SPRING_SECURITY, range),
                List.of(UNMATCHED_REQUEST), extraction -> {
                    if (expressions) {
                        Location interceptor = at(extraction, SpringSecurity.FILTER_SECURITY_INTERCEPTOR);
                        add(extraction, Api.EXPRESSIONS, Tri.TRUE, "FilterSecurityInterceptor finds no attributes for it, a public invocation, "
                                + "which it lets through (rejectPublicInvocations is false)", interceptor);
                    }
                    Location manager = at(extraction, SpringSecurity.REQUEST_MATCHER_DELEGATING_AUTHORIZATION_MANAGER);
                    add(extraction, Api.MANAGER, Tri.of(managerLets), managerLets
                            ? "RequestMatcherDelegatingAuthorizationManager abstains, and AuthorizationFilter lets a request with no decision through"
                            : "RequestMatcherDelegatingAuthorizationManager denies a request no mapping matches", manager);
                });
    }

    private static void add(Extraction extraction, Api api, Tri granted, String reason, Location source) {
        extraction.add(UNMATCHED_REQUEST, Fact.of(new UnmatchedRequest(api, granted, reason, source), new Evidence(reason, source)));
    }

    private static Location at(Extraction extraction, dev.crain.bjteprobe.core.Symbol.TypeSym type) {
        String name = extraction.scan().vocabulary().resolve(type).names().stream().findFirst().orElse(type.candidates().getFirst().name());
        return Location.type(name);
    }
}
