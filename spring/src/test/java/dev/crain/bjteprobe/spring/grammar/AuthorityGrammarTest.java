package dev.crain.bjteprobe.spring.grammar;

import static org.assertj.core.api.Assertions.assertThat;

import dev.crain.bjteprobe.core.Location;
import dev.crain.bjteprobe.spring.FixtureScan;
import dev.crain.bjteprobe.spring.grammar.AuthorityEffect.Implication;
import dev.crain.bjteprobe.testkit.Fixture;
import dev.crain.bjteprobe.testkit.FixtureSource;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.params.ParameterizedTest;

/**
 * The {@code authority} grammar, traced into {@code trace}: the JWT converters' setters and role hierarchies, with the
 * attributes it declares. Each fixture's {@code fixture.security.auth.AuthChainsConfig} configures a converter and a
 * hierarchy with the API its generation has.
 */
class AuthorityGrammarTest {
    private static List<TraceStep<?>> steps(FixtureScan scan) {
        return scan.relation(GrammarFacts.TRACE).values().stream().filter(step -> step.grammar().equals("authority")).toList();
    }

    /**
     * Each setter is a {@code Set} step on the object it configures, which is where that object is constructed: the
     * authorities converter's setters share one object, and the authentication converter's
     * {@code setJwtGrantedAuthoritiesConverter} names it as its {@code valueObject}.
     */
    @ParameterizedTest
    @FixtureSource
    void theConvertersSettersAreSetSteps(Fixture fixture) {
        try (FixtureScan scan = FixtureScan.of(fixture, true)) {
            List<TraceStep<?>> sets = steps(scan).stream().filter(step -> step.kind().equals("Set")).toList();
            // The 4.2 fixture leaves the delimiter at its default, as 2.7 must (5.7 has no setter).
            List<String> expected = fixture.bootMajor() != 3
                    ? List.of("setAuthoritiesClaimName", "setAuthorityPrefix", "setJwtGrantedAuthoritiesConverter", "setPrincipalClaimName")
                    : List.of("setAuthoritiesClaimName", "setAuthorityPrefix", "setAuthoritiesClaimDelimiter", "setJwtGrantedAuthoritiesConverter",
                            "setPrincipalClaimName");
            assertThat(sets).extracting(TraceStep::call).containsExactlyElementsOf(expected);
            assertThat(sets).extracting(step -> AuthorityGrammar.VALUE.getFrom(step, scan.facts())).startsWith("roles", "ROLE_");
            Location authorities = AuthorityGrammar.OBJECT.getFrom(sets.getFirst(), scan.facts());
            assertThat(authorities).isNotNull();
            assertThat(sets.subList(0, expected.size() - 2)).allSatisfy(step -> {
                assertThat(step.state()).isEqualTo("GRANTED_AUTHORITIES");
                assertThat(AuthorityGrammar.OBJECT.getFrom(step, scan.facts())).isEqualTo(authorities);
            });
            TraceStep<?> given = sets.get(expected.size() - 2);
            assertThat(given.state()).isEqualTo("JWT_CONVERTER");
            assertThat(AuthorityGrammar.VALUE.getFrom(given, scan.facts())).as("not a literal").isNull();
            assertThat(AuthorityGrammar.VALUE_OBJECT.getFrom(given, scan.facts())).isEqualTo(authorities);
            assertThat(AuthorityGrammar.VALUE_TYPE.getFrom(given, scan.facts()).simpleName()).isEqualTo("JwtGrantedAuthoritiesConverter");
            assertThat(AuthorityGrammar.OBJECT.getFrom(given, scan.facts())).isNotEqualTo(authorities);
        }
    }

    /**
     * A chain's {@code jwtAuthenticationConverter(..)} argument is the converter its bean method constructs: the
     * {@code httpSecurity} setting's {@code argObject} is the {@code authority} steps' {@code object}.
     */
    @ParameterizedTest
    @FixtureSource
    void aChainsConverterJoinsItsSettersByWhereItIsMade(Fixture fixture) {
        try (FixtureScan scan = FixtureScan.of(fixture, true)) {
            TraceStep<?> setting = scan.relation(GrammarFacts.TRACE).values().stream()
                    .filter(step -> step.grammar().equals("httpSecurity") && step.call().equals("jwtAuthenticationConverter")).findFirst().orElseThrow();
            Location argument = WebSecurityEffect.ARG_OBJECT.getFrom(setting, scan.facts());
            assertThat(WebSecurityEffect.ARG_TYPE.getFrom(setting, scan.facts()).simpleName()).isEqualTo("JwtAuthenticationConverter");
            assertThat(steps(scan)).filteredOn(step -> argument.equals(AuthorityGrammar.OBJECT.getFrom(step, scan.facts())))
                    .extracting(TraceStep::call).containsExactly("setJwtGrantedAuthoritiesConverter", "setPrincipalClaimName");
        }
    }

    /**
     * The hierarchy's implications, as Spring builds them, from the API each generation has: 2.7's setHierarchy text, 3.5's
     * builder (each role with the default ROLE_ prefix), 4.2's fromHierarchy text block. The same hierarchy each time.
     */
    @ParameterizedTest
    @FixtureSource
    void theHierarchyGivesItsImplications(Fixture fixture) {
        try (FixtureScan scan = FixtureScan.of(fixture, true)) {
            List<TraceStep<?>> hierarchy = steps(scan).stream().filter(step -> step.method().name().equals("roleHierarchy") && !step.kind().isEmpty())
                    .toList();
            List<String> kinds = switch (fixture.bootMajor()) {
                case 2, 4 -> List.of("Hierarchy");
                default -> List.of("RolePrefix", "Role", "Implies", "Role", "Implies");
            };
            assertThat(hierarchy).extracting(TraceStep::kind).containsExactlyElementsOf(kinds);
            List<Implication> implications = hierarchy.stream().flatMap(step -> step.effect().map(AuthorityEffect.class::cast)
                    .flatMap(AuthorityEffect::implications).orElseThrow().stream()).toList();
            assertThat(implications).extracting(each -> each.higher() + " > " + each.lower())
                    .containsExactly("ROLE_ADMIN > ROLE_STAFF", "ROLE_STAFF > ROLE_USER", fixture.bootMajor() == 3 ? "ROLE_STAFF > ROLE_GUEST"
                            : "ROLE_USER > ROLE_GUEST");
            // A builder's steps share the object its factory made.
            assertThat(hierarchy).extracting(step -> Optional.ofNullable(AuthorityGrammar.OBJECT.getFrom(step, scan.facts()))).allMatch(Optional::isPresent)
                    .extracting(Optional::get).containsOnly(AuthorityGrammar.OBJECT.getFrom(hierarchy.getFirst(), scan.facts()));
            if (fixture.bootMajor() == 3) {
                assertThat(hierarchy).extracting(step -> AuthorityGrammar.VALUE.getFrom(step, scan.facts()))
                        .containsExactly("ROLE_", "ADMIN", null, "STAFF", null);
                assertThat(AuthorityGrammar.IMPLIED.getFrom(hierarchy.getLast(), scan.facts())).containsExactly("USER", "GUEST");
            }
        }
    }
}
