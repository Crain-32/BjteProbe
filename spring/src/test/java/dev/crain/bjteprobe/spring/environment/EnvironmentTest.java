package dev.crain.bjteprobe.spring.environment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.crain.bjteprobe.core.Diagnostic;
import dev.crain.bjteprobe.core.Evidence;
import dev.crain.bjteprobe.core.Fact;
import dev.crain.bjteprobe.core.Resolved;
import dev.crain.bjteprobe.core.Tri;
import dev.crain.bjteprobe.query.schema.Rows;
import dev.crain.bjteprobe.spring.FixtureScan;
import dev.crain.bjteprobe.spring.QueryFile;
import dev.crain.bjteprobe.spring.environment.ConfigAssumptions.ActiveProfiles;
import dev.crain.bjteprobe.spring.environment.ConfigAssumptions.ConfigClosed;
import dev.crain.bjteprobe.spring.vocabulary.SpringBoot;
import dev.crain.bjteprobe.testkit.Fixture;
import dev.crain.bjteprobe.testkit.FixtureSource;
import dev.crain.bjteprobe.testkit.Golden;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;

class EnvironmentTest {
    @ParameterizedTest
    @FixtureSource
    void readsTheApplicationsFilesInBootsOrder(Fixture fixture) {
        try (FixtureScan scan = FixtureScan.of(fixture, true)) {
            Golden.assertMatches("queries/environment/" + fixture.name() + ".txt", QueryFile.run(scan, "environment.query"));
        }
    }

    @ParameterizedTest
    @FixtureSource
    void resolvesPropertiesForEachProfile(Fixture fixture) {
        try (FixtureScan scan = FixtureScan.of(fixture, true)) {
            List<ConfigDocument> documents = scan.relation(ConfigFacts.CONFIG_DOCUMENT).values();
            Environment defaults = Environment.of(documents, List.of());
            Environment staging = Environment.of(documents, List.of("staging"));
            assertThat(defaults.activeProfiles()).containsExactly("default");

            // The redis prefix moved in Boot 3.0: the vocabulary says which one this service uses.
            Resolved redis = scan.vocabulary().resolve(SpringBoot.REDIS);
            String prefix = redis.names().first();
            assertThat(prefix).isEqualTo(fixture.bootMajor() >= 3 ? "spring.data.redis." : "spring.redis.");
            assertThat(defaults.get(prefix + "host")).map(Environment.Resolution::value).contains("cache.internal");
            assertThat(staging.get(prefix + "host")).map(Environment.Resolution::value).contains("cache.staging.internal");

            // Placeholders, resolved per profile (application-staging.properties overrides the URL).
            assertThat(defaults.get("fixture.users-endpoint")).map(Environment.Resolution::value).contains("http://users-service/users");
            assertThat(staging.get("fixture.users-endpoint")).map(Environment.Resolution::value).contains("http://users-service.staging/users");
            assertThat(defaults.get("fixture.users-endpoint").orElseThrow().consulted()).containsExactly("fixture.usersendpoint", "fixture.usersurl");
            // application.properties beats application.yml, and maxAttempts is max-attempts.
            assertThat(defaults.get("fixture.retry.maxAttempts")).map(Environment.Resolution::value).contains("5");
            assertThat(defaults.resolve("${fixture.unknown:fallback}-${fixture.missing}").unresolved()).containsExactly("fixture.missing");
        }
    }

    /** Boot 2.7 still reads the legacy spring.profiles key; Boot 3.0 refuses to start on it. */
    @ParameterizedTest
    @FixtureSource
    void theLegacyProfilesKeyWorksOnlyBeforeBoot3(Fixture fixture) {
        try (FixtureScan scan = FixtureScan.of(fixture, true)) {
            Rows<ConfigDocument> documents = scan.relation(ConfigFacts.CONFIG_DOCUMENT);
            Environment legacy = Environment.of(documents.values(), List.of("legacy"));
            boolean boot2 = fixture.bootMajor() == 2;
            assertThat(legacy.get("fixture.feature")).map(Environment.Resolution::value).contains(boot2 ? "on" : "off");
            assertThat(documents.diagnostics().stream().map(Diagnostic::code).toList().contains("REJECTED_ACTIVATION_KEY")).isEqualTo(!boot2);
            assertThat(scan.relation(ConfigFacts.ACTIVATION_KEY).strategies()).extracting(Rows.Ran::strategy)
                    .containsExactly(boot2 ? "profile-activation.with-legacy-key" : "profile-activation.on-profile-only");
        }
    }

    /**
     * The files settle what they say, once the profiles that could change it are fixed. In Boot 2.7 the legacy
     * profile's document sets fixture.feature, so with the runtime choosing profiles its value is UNKNOWN; Boot 3
     * rejects that document, so the files alone decide.
     */
    @ParameterizedTest
    @FixtureSource
    void aValueAProfileCouldChangeIsUnknownUntilTheProfilesAreDecided(Fixture fixture) {
        try (FixtureScan scan = FixtureScan.of(fixture, true)) {
            Fact<Optional<String>> open = ConfigView.of(scan.facts(), List.of()).value("fixture.feature");
            assertThat(open.truth()).isEqualTo(fixture.bootMajor() == 2 ? Tri.UNKNOWN : Tri.TRUE);
            assertThat(open.value()).contains("off");

            Fact<Optional<String>> closed = ConfigView.of(scan.facts(), List.of(new ConfigClosed())).value("fixture.feature");
            assertThat(closed.truth()).isEqualTo(Tri.TRUE);
            assertThat(closed.assumptions()).hasSize(fixture.bootMajor() == 2 ? 1 : 0);

            Fact<Optional<String>> unset = ConfigView.of(scan.facts(), List.of(new ActiveProfiles(List.of("staging")))).value("fixture.audit.enabled");
            assertThat(unset.truth()).isEqualTo(Tri.UNKNOWN);
            assertThat(ConfigView.of(scan.facts(), List.of(new ConfigClosed())).value("fixture.audit.enabled").value()).isEmpty();
        }
    }

    /**
     * A default written in a placeholder decides a key the files leave unset, with no assumption, as a value in the
     * files would; the evidence says the default was used.
     */
    @ParameterizedTest
    @FixtureSource
    void aDefaultDecidesAKeyTheFilesDontSet(Fixture fixture) {
        try (FixtureScan scan = FixtureScan.of(fixture, true)) {
            String text = "${fixture.unknown:fallback}-${fixture.retry.max-attempts:1}";
            for (List<ConfigClosed> assumptions : List.of(List.<ConfigClosed>of(), List.of(new ConfigClosed()))) {
                Fact<String> resolved = ConfigView.of(scan.facts(), assumptions).resolve(text);
                assertThat(resolved.value()).isEqualTo("fallback-5");
                assertThat(resolved.truth()).isEqualTo(Tri.TRUE);
                assertThat(resolved.assumptions()).isEmpty();
                assertThat(resolved.evidence()).extracting(Evidence::fact)
                        .containsExactly(text + " uses the default for fixture.unknown, which the config files don't set");
            }

            // A default that isn't used changes nothing.
            assertThat(ConfigView.of(scan.facts(), List.of()).resolve("${fixture.retry.max-attempts:1}")).satisfies(set -> {
                assertThat(set.truth()).isEqualTo(Tri.TRUE);
                assertThat(set.assumptions()).isEmpty();
                assertThat(set.evidence()).isEmpty();
            });
            // Without a default, the runtime decides an unset key.
            assertThat(ConfigView.of(scan.facts(), List.of()).resolve("${fixture.unknown}").truth()).isEqualTo(Tri.UNKNOWN);
        }
    }

    /** Framework 6.2 replaced PropertyPlaceholderHelper's parsing with PlaceholderParser; Boot 2.7 runs on 5.3. */
    @ParameterizedTest
    @FixtureSource
    void placeholdersAreReadWithTheScannedFrameworksRules(Fixture fixture) {
        try (FixtureScan scan = FixtureScan.of(fixture, true)) {
            Rows<PlaceholderSyntax> syntax = scan.relation(ConfigFacts.PLACEHOLDER_SYNTAX);
            boolean boot2 = fixture.bootMajor() == 2;
            assertThat(syntax.values()).containsExactly(boot2 ? PlaceholderSyntax.PROPERTY_PLACEHOLDER_HELPER : PlaceholderSyntax.PLACEHOLDER_PARSER);
            assertThat(syntax.strategies()).filteredOn(ran -> ran.applicability() == Tri.TRUE).extracting(Rows.Ran::strategy)
                    .containsExactly(boot2 ? "placeholders.property-placeholder-helper" : "placeholders.placeholder-parser");
            Fact<String> unclosed = ConfigView.of(scan.facts(), List.of()).resolve("${a ${fixture.retry.max-attempts}");
            assertThat(unclosed.value()).isEqualTo(boot2 ? "${a ${fixture.retry.max-attempts}" : "${a 5");
            assertThat(unclosed.truth()).isEqualTo(Tri.TRUE);
        }
    }

    /** Without Framework's jar, a 3.5 classes-only scan could be on 6.1 or 6.2: where their rules disagree, UNKNOWN. */
    @ParameterizedTest
    @FixtureSource("boot-3.5")
    void anUnknownFrameworkVersionMakesTheRulesThatDifferUnknown(Fixture fixture) {
        try (FixtureScan scan = FixtureScan.of(fixture, false)) {
            ConfigView view = ConfigView.of(scan.facts(), List.of());
            assertThat(view.resolve("${fixture.retry.max-attempts}")).satisfies(agreed -> {
                assertThat(agreed.value()).isEqualTo("5");
                assertThat(agreed.truth()).isEqualTo(Tri.TRUE);
            });
            Fact<String> unclosed = view.resolve("${a ${fixture.retry.max-attempts}");
            assertThat(unclosed.truth()).isEqualTo(Tri.UNKNOWN);
            assertThat(unclosed.value()).isEqualTo("${a 5");
            assertThat(unclosed.evidence()).extracting(Evidence::fact).containsExactly("${a ${fixture.retry.max-attempts} reads differently with"
                    + " each version's placeholder rules: \"${a 5\" under version(\"spring-framework\", \"[6.2,)\");"
                    + " \"${a ${fixture.retry.max-attempts}\" under version(\"spring-framework\", \"(,6.2)\")");
        }
    }

    /** Boot 3.5's own metadata says spring.redis.* is gone and what replaced it. */
    @ParameterizedTest
    @FixtureSource("boot-3.5")
    void removedPropertiesAreReportedFromLibraryMetadata(Fixture fixture) {
        try (FixtureScan scan = FixtureScan.of(fixture, true)) {
            assertThat(scan.relation(ConfigFacts.CONFIG_DOCUMENT).diagnostics())
                    .filteredOn(diagnostic -> diagnostic.code().equals("PROPERTY_REMOVED"))
                    .singleElement()
                    .satisfies(diagnostic -> assertThat(diagnostic.message())
                            .isEqualTo("spring.redis.timeout is no longer read; use spring.data.redis.timeout (since 3.0.0)"));
        }
    }

    @Test
    void relaxedKeysCompareWithoutCaseDashesOrUnderscores() {
        assertThat(PropertyKey.canonical("fixture.retry.maxAttempts")).isEqualTo(PropertyKey.canonical("fixture.retry.max-attempts"))
                .isEqualTo(PropertyKey.canonical("FIXTURE.RETRY.MAX_ATTEMPTS")).isEqualTo("fixture.retry.maxattempts");
        assertThat(PropertyKey.canonical("servers[0].Host-Name")).isEqualTo("servers[0].hostname");
    }

    @Test
    void profileExpressionsFollowSpring() {
        Set<String> staging = Set.of("staging", "cloud");
        assertThat(ProfileExpression.matches("staging", staging)).isTrue();
        assertThat(ProfileExpression.matches("!staging", staging)).isFalse();
        assertThat(ProfileExpression.matches("staging & !legacy", staging)).isTrue();
        assertThat(ProfileExpression.matches("dev | cloud", staging)).isTrue();
        assertThat(ProfileExpression.matches("(dev | staging) & cloud", staging)).isTrue();
        assertThat(ProfileExpression.anyMatches(List.of("dev", "cloud"), staging)).isTrue();
        assertThatThrownBy(() -> ProfileExpression.matches("a & b | c", staging)).isInstanceOf(IllegalArgumentException.class)
                .hasMessage("""
                        profile expression:1:7: error MALFORMED_PROFILE_EXPRESSION: Mixed & and | without parentheses
                          a & b | c
                                ^""");
        assertThatThrownBy(() -> ProfileExpression.matches("(a & b", staging)).hasMessageContaining("Missing )");
        assertThatThrownBy(() -> ProfileExpression.matches("a &", staging)).hasMessageContaining("ends early");
    }
}
