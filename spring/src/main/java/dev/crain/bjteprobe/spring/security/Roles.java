package dev.crain.bjteprobe.spring.security;

import dev.crain.bjteprobe.core.Applicability;
import dev.crain.bjteprobe.core.Completeness;
import dev.crain.bjteprobe.core.Diagnostic;
import dev.crain.bjteprobe.core.Evidence;
import dev.crain.bjteprobe.core.Fact;
import dev.crain.bjteprobe.core.Location;
import dev.crain.bjteprobe.core.Tri;
import dev.crain.bjteprobe.core.VersionRange;
import dev.crain.bjteprobe.query.schema.FactAccess;
import dev.crain.bjteprobe.query.schema.FunctionContext;
import dev.crain.bjteprobe.query.schema.Fn1;
import dev.crain.bjteprobe.query.schema.MultiAttr;
import dev.crain.bjteprobe.query.schema.Prim;
import dev.crain.bjteprobe.query.schema.Rows;
import dev.crain.bjteprobe.spring.grammar.AuthorityEffect;
import dev.crain.bjteprobe.spring.grammar.AuthorityEffect.Implication;
import dev.crain.bjteprobe.spring.grammar.TraceStep;
import dev.crain.bjteprobe.spring.platform.SpringComponents;
import dev.crain.bjteprobe.spring.security.SecurityDefaultRows.Basis;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;

/**
 * Roles, as the {@code spring.security} domain gives them to queries ({@link Role}): {@code role(name)},
 * {@code authority(name)}, and the {@code edge} rows of a role hierarchy's {@code authority} steps.
 *
 * <p><b>The prefix</b>. A hierarchy names authorities, prefix included
 * ({@code ROLE_ADMIN > ROLE_USER}; the builder adds its own prefix), while {@code hasRole("ADMIN")} adds the role prefix
 * to its argument. So there are two functions: {@code authority("ROLE_ADMIN")} takes the authority as written (as
 * {@code hasAuthority}, {@code @Secured} and hierarchy texts write it), and {@code role("ADMIN")} adds the prefix
 * {@code rolePrefix} says applies: a {@code GrantedAuthorityDefaults} bean's when the application declares one, else
 * Security's {@code ROLE_}; undetermined when the declared one can't be read or several disagree. An argument that
 * already starts with the prefix is kept, as SpEL's {@code hasRole} (SecurityExpressionRoot) keeps it; the DSL's
 * {@code hasRole} and {@code hasAnyRole} refuse such an argument at startup, in {@code authorizeRequests} and
 * {@code authorizeHttpRequests} alike ({@code STARTUP_REFUSED} on the chain). Which consumers honour a declared prefix, by version, isn't modelled (javap: authorizeRequests reads
 * GrantedAuthorityDefaults in 5.7.11 to 6.5.11, authorizeHttpRequests from 6.2.0); {@code rolePrefix} doesn't tell them
 * apart either.
 */
public final class Roles {
    /** The versions the functions were checked in: role hierarchies and the role prefix from Security 5.7. */
    private static final Applicability.InRange SECURITY = new Applicability.InRange(SpringComponents.SPRING_SECURITY, VersionRange.atLeast("5.7"));

    /** {@code authority(name)}: the authority as written, a role of the application's hierarchies. */
    public static final Fn1<String, Role> AUTHORITY = Fn1.of("authority", Role.TYPE, "name", Prim.STRING, Roles::authority).covering(SECURITY);

    /** {@code role(name)}: the authority {@code hasRole(name)} checks, the role prefix added. */
    public static final Fn1<String, Role> ROLE = Fn1.of("role", Role.TYPE, "name", Prim.STRING, Roles::role).covering(SECURITY);

    /**
     * {@code s.edge}: the edges an {@code authority} step's hierarchy text or {@code implies(..)} gives, as Spring builds
     * them; no rows for any other step. A text that isn't a constant gives none, and the rows are partial, saying so
     * ({@code HIERARCHY_UNREAD}). A navigation the security area gives {@code trace}'s steps, since an attribute of a
     * grammar's steps has one value.
     */
    public static final MultiAttr<TraceStep<?>, HierarchyEdge> EDGE = TraceStep.TYPE.many("edge", HierarchyEdge.TYPE, Roles::edges);

    private Roles() {
    }

    private static Fact<Role> authority(String name, FunctionContext context) {
        return Fact.of(new Role(name, RoleHierarchies.of(context)));
    }

    private static Fact<Role> role(String name, FunctionContext context) {
        List<Fact<SecurityDefaultRows.RolePrefix>> prefixes = context.rows(SecurityDefaults.ROLE_PREFIX).stream()
                .filter(row -> row.truth() != Tri.FALSE).toList();
        List<Fact<SecurityDefaultRows.RolePrefix>> declared = prefixes.stream().filter(row -> row.value().basis() == Basis.DECLARED).toList();
        List<Fact<SecurityDefaultRows.RolePrefix>> used = declared.isEmpty()
                ? prefixes.stream().filter(row -> row.value().basis() == Basis.DEFAULT).toList() : declared;
        String call = "hasRole(\"" + name + "\")";
        if (used.isEmpty()) {
            return Fact.<Role>of(null).<Role>undetermined().because(new Evidence("no role prefix is known for " + call, Location.NOWHERE));
        }
        Optional<Fact<SecurityDefaultRows.RolePrefix>> unread = used.stream().filter(row -> row.truth() == Tri.UNKNOWN).findFirst();
        if (unread.isPresent()) {
            return unread.get().<Role>withValue(null).<Role>undetermined().because(new Evidence("so which authority " + call + " checks isn't known",
                    unread.get().value().source()));
        }
        Set<String> distinct = used.stream().map(row -> row.value().prefix()).collect(Collectors.toCollection(TreeSet::new));
        if (distinct.size() > 1) {
            return Fact.<Role>of(null).<Role>undetermined().because(new Evidence("the GrantedAuthorityDefaults beans " + used.stream()
                    .map(row -> row.value().bean()).collect(Collectors.joining(", ")) + " set different prefixes, so which authority " + call
                    + " checks isn't known", used.getFirst().value().source()));
        }
        SecurityDefaultRows.RolePrefix prefix = used.getFirst().value();
        String authority = !prefix.prefix().isEmpty() && name.startsWith(prefix.prefix()) ? name : prefix.prefix() + name;
        String why = prefix.basis() == Basis.DECLARED ? "the GrantedAuthorityDefaults bean " + prefix.bean() + " sets the role prefix \"" + prefix.prefix() + "\""
                : "Security's role prefix is \"" + prefix.prefix() + "\"";
        return Fact.of(new Role(authority, RoleHierarchies.of(context)), new Evidence(call + " checks the authority " + authority + ": " + why,
                prefix.source()));
    }

    private static Rows<HierarchyEdge> edges(TraceStep<?> step, FactAccess facts) {
        if (!(step.effect().orElse(null) instanceof AuthorityEffect effect)) {
            return MultiAttr.complete(List.of());
        }
        Optional<List<Implication>> implications = effect.implications();
        if (implications.isEmpty()) {
            return new Rows<>(List.of(), Completeness.PARTIAL, List.of(Diagnostic.warning("HIERARCHY_UNREAD", "the role hierarchy "
                    + step.call() + " gives isn't a constant the code shows: " + step.args(), step.location())), List.of());
        }
        RoleHierarchies hierarchies = RoleHierarchies.of(facts);
        return MultiAttr.complete(implications.get().stream()
                .map(edge -> Fact.of(new HierarchyEdge(new Role(edge.higher(), hierarchies), new Role(edge.lower(), hierarchies)))).toList());
    }
}
