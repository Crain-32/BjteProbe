package dev.crain.bjteprobe.spring.security;

import static org.assertj.core.api.Assertions.assertThat;

import dev.crain.bjteprobe.core.Fact;
import dev.crain.bjteprobe.core.Location;
import dev.crain.bjteprobe.core.Tri;
import dev.crain.bjteprobe.query.Queries;
import dev.crain.bjteprobe.query.eval.Result;
import dev.crain.bjteprobe.spring.FixtureScan;
import dev.crain.bjteprobe.spring.grammar.AuthorityEffect.Implication;
import dev.crain.bjteprobe.testkit.Fixture;
import dev.crain.bjteprobe.testkit.FixtureSource;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;

/**
 * Roles ordered by the application's role hierarchies: ADMIN > USER when a path of edges leads from ADMIN to USER, and
 * roles no path joins incomparable, so {@code <} on them is UNKNOWN and {@code orderedBy} labels them.
 */
class RolesTest {
    private static final Location HERE = Location.type("fixture.Here");
    private static final Location THERE = Location.type("fixture.There");

    /** {@code A > B} lines as edges. */
    private static List<Implication> edges(String... lines) {
        return Arrays.stream(lines).map(line -> line.split(" > ")).map(pair -> new Implication(pair[0], pair[1])).toList();
    }

    private static RoleHierarchies.Hierarchy hierarchy(Location at, String... lines) {
        return RoleHierarchies.hierarchy(at, edges(lines), Optional.empty());
    }

    @Test
    void aPathOfEdgesOrdersTwoRoles() {
        RoleHierarchies one = new RoleHierarchies(List.of(hierarchy(HERE, "ADMIN > STAFF", "STAFF > USER", "STAFF > GUEST")));
        assertThat(one.undetermined("ADMIN", "USER")).isEmpty();
        assertThat(one.compare("USER", "ADMIN")).isNegative();
        assertThat(one.compare("ADMIN", "USER")).isPositive();
        assertThat(one.undetermined("ADMIN", "ADMIN")).isEmpty();
        assertThat(one.compare("ADMIN", "ADMIN")).isZero();
        assertThat(one.undetermined("USER", "GUEST")).hasValueSatisfying(why -> assertThat(why).startsWith("no path of edges joins USER and GUEST"));
        assertThat(one.undetermined("ADMIN", "AUDITOR")).isPresent();
        // Listed by how many roles are known to be below each, then by name: GUEST and USER, then STAFF, then ADMIN.
        assertThat(List.of("ADMIN", "USER", "STAFF", "GUEST").stream().sorted(one::compare).toList()).containsExactly("GUEST", "USER", "STAFF",
                "ADMIN");
    }

    /** No hierarchy: every two roles are unrelated. One that can't be read decides nothing. A cycle is Spring's startup error. */
    @Test
    void withoutAReadableHierarchyNothingIsOrdered() {
        assertThat(new RoleHierarchies(List.of()).undetermined("ADMIN", "USER"))
                .contains("the application declares no role hierarchy, so neither of ADMIN and USER implies the other");
        RoleHierarchies unread = new RoleHierarchies(List.of(hierarchy(HERE, "ADMIN > USER"),
                RoleHierarchies.hierarchy(THERE, List.of(), Optional.of("its text isn't a constant the code shows"))));
        assertThat(unread.undetermined("ADMIN", "USER")).hasValueSatisfying(why -> assertThat(why).contains("can't be read (its text isn't a constant"));
        RoleHierarchies cycle = new RoleHierarchies(List.of(hierarchy(HERE, "ADMIN > USER", "USER > ADMIN")));
        assertThat(cycle.undetermined("ADMIN", "USER")).hasValueSatisfying(why -> assertThat(why).contains("CycleInRoleHierarchyException"));
    }

    /**
     * Several hierarchies: an order holds only where every one says it, since which one Spring uses isn't modelled.
     */
    @Test
    void severalHierarchiesOrderOnlyWhatTheyAllOrder() {
        RoleHierarchies two = new RoleHierarchies(List.of(hierarchy(HERE, "ADMIN > USER", "USER > GUEST"), hierarchy(THERE, "ADMIN > GUEST")));
        assertThat(two.undetermined("ADMIN", "GUEST")).isEmpty();
        assertThat(two.compare("GUEST", "ADMIN")).isNegative();
        assertThat(two.undetermined("ADMIN", "USER")).hasValueSatisfying(why -> assertThat(why).startsWith("the role hierarchies disagree on ADMIN and USER"));
    }

    /**
     * In each generation's fixture, the hierarchy's edges are roles that {@code <} and {@code >} compare, and
     * {@code role("ADMIN")} adds the declared prefix, which is empty: the authority ADMIN, which the hierarchy doesn't name.
     */
    @ParameterizedTest
    @FixtureSource
    void hierarchyEdgesAreOrderedRoles(Fixture fixture) {
        try (FixtureScan scan = FixtureScan.of(fixture, true)) {
            Result.Table table = (Result.Table) Queries.run("t", """
                    with domain spring {
                        from trace s, s.edge h
                        where s.grammar == "authority"
                        select h.higher.name, h.lower.name, h.higher > h.lower, authority("ROLE_ADMIN") > h.lower, role("ADMIN") > h.lower, role("ADMIN").name
                    }
                    """, scan.scan()).results().getFirst();
            assertThat(table.rows()).hasSize(3).allSatisfy(row -> {
                assertThat(row.value().subList(2, 4)).containsOnly(Tri.TRUE);
                assertThat(row.value().get(4)).isEqualTo(Tri.UNKNOWN);
                assertThat(row.value().get(5)).isEqualTo("ADMIN");
            });
            assertThat(table.rows()).extracting(row -> row.value().get(0) + " > " + row.value().get(1)).contains("ROLE_ADMIN > ROLE_STAFF");
            Result.Table ordered = (Result.Table) Queries.run("t", """
                    with domain spring {
                        from trace s, s.edge h
                        where s.grammar == "authority"
                        select h.lower.name
                        orderedBy h.lower
                    }
                    """, scan.scan()).results().getFirst();
            assertThat(ordered.rows()).extracting(row -> row.value().getFirst() + " " + row.truth()).containsExactlyElementsOf(fixture.bootMajor() == 3
                    ? List.of("ROLE_GUEST UNKNOWN", "ROLE_USER UNKNOWN", "ROLE_STAFF TRUE")
                    : List.of("ROLE_GUEST TRUE", "ROLE_USER TRUE", "ROLE_STAFF TRUE"));
            assertThat(ordered.rows().getFirst().evidence()).extracting(evidence -> evidence.render()).allMatch(line -> fixture.bootMajor() != 3
                    || line.startsWith("no path of edges joins ROLE_GUEST and ROLE_USER"));
        }
    }

    /** role(..) says which prefix it added, and why. */
    @ParameterizedTest
    @FixtureSource
    void roleAddsTheDeclaredPrefix(Fixture fixture) {
        try (FixtureScan scan = FixtureScan.of(fixture, true)) {
            Fact<?> admin = Roles.ROLE.def().apply(List.of("ADMIN"), List.of(Location.NOWHERE), scan.facts());
            assertThat(admin.value()).isInstanceOfSatisfying(Role.class, role -> {
                assertThat(role.name()).isEqualTo("ADMIN");
                assertThat(role.hierarchies().hierarchies()).hasSize(1).allSatisfy(each -> assertThat(each.edges()).hasSize(3));
            });
            assertThat(admin.evidence()).extracting(evidence -> evidence.render()).singleElement().satisfies(line -> assertThat(line)
                    .startsWith("hasRole(\"ADMIN\") checks the authority ADMIN: the GrantedAuthorityDefaults bean grantedAuthorityDefaults sets the role prefix \"\""));
            Fact<?> prefixed = Roles.ROLE.def().apply(List.of("ROLE_ADMIN"), List.of(Location.NOWHERE), scan.facts());
            assertThat(((Role) prefixed.value()).name()).as("the empty prefix adds nothing").isEqualTo("ROLE_ADMIN");
        }
    }
}
