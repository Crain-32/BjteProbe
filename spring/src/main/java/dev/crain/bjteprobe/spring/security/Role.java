package dev.crain.bjteprobe.spring.security;

import dev.crain.bjteprobe.query.schema.Attr;
import dev.crain.bjteprobe.query.schema.EntityType;
import dev.crain.bjteprobe.query.schema.PartialOrder;
import dev.crain.bjteprobe.query.schema.Prim;
import java.util.Optional;

/**
 * A role, as Spring's role hierarchy compares them: the authority's name, prefix included ({@code ROLE_ADMIN}), in the
 * application's role hierarchies. {@code role("ADMIN")} is the authority {@code hasRole("ADMIN")} checks, the role
 * prefix added; {@code authority("ROLE_ADMIN")} the authority as written; a hierarchy's edges are pairs of roles.
 *
 * <p>The type is ordered by the hierarchies ({@link RoleHierarchies}): ADMIN > USER when a path of edges leads from
 * ADMIN to USER. {@code <} and {@code >} follow it, UNKNOWN for roles no path joins, and {@code orderedBy} lists roles
 * below others first, labelling incomparable ones UNKNOWN.
 *
 * @param name        the authority, prefix included
 * @param hierarchies the scan's role hierarchies, which order it
 */
public record Role(String name, RoleHierarchies hierarchies) {
    public static final EntityType<Role> TYPE = EntityType.of("Role", Role.class, Role::name).ordered(new PartialOrder<>() {
        @Override
        public int compare(Role left, Role right) {
            return left.hierarchies().compare(left.name(), right.name());
        }

        @Override
        public Optional<String> undetermined(Role left, Role right) {
            return left.hierarchies() == right.hierarchies() ? left.hierarchies().undetermined(left.name(), right.name())
                    : Optional.of(left.name() + " and " + right.name() + " are roles of different scans");
        }
    });
    public static final Attr<Role, String> NAME = TYPE.attr("name", Prim.STRING, Role::name);
}
