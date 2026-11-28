package dev.crain.bjteprobe.spring.security;

import dev.crain.bjteprobe.query.schema.Attr;
import dev.crain.bjteprobe.query.schema.EntityType;

/**
 * One edge of a role hierarchy, a row of {@code s.edge} on an {@code authority} step: holding {@code higher} also grants
 * {@code lower}, in one step (Spring follows the edges transitively). Read from a hierarchy text's {@code A > B > C}
 * lines (A > B, B > C), or from the builder's {@code role(A).implies(B, C)} (A > B, A > C) with its prefix added, as
 * Spring builds them. Both ends are {@link Role}s, so {@code h.higher > h.lower} and {@code orderedBy h.lower} follow
 * the application's hierarchies.
 */
public record HierarchyEdge(Role higher, Role lower) {
    public static final EntityType<HierarchyEdge> TYPE = EntityType.of("HierarchyEdge", HierarchyEdge.class,
            edge -> edge.higher().name() + " > " + edge.lower().name());
    public static final Attr<HierarchyEdge, Role> HIGHER = TYPE.attr("higher", Role.TYPE, HierarchyEdge::higher);
    public static final Attr<HierarchyEdge, Role> LOWER = TYPE.attr("lower", Role.TYPE, HierarchyEdge::lower);
}
