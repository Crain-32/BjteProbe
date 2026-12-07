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

    /**
     * The profiles applications' config files activate profiles as Boot binds them (fixture.profiles), or none, so the
     * default profiles apply (fixture.profiles.fallback).
     */
    @ParameterizedTest
    @FixtureSource
    void activatesProfilesAsBootBindsThem(Fixture fixture) {
        try (FixtureScan scan = FixtureScan.of(fixture, "profiles")) {
            Golden.assertMatches("queries/profiles/" + fixture.name() + "-profiles.txt", QueryFile.run(scan, "profiles.query"));
        }
        try (FixtureScan scan = FixtureScan.of(fixture, "fallbackprofiles")) {
            Golden.assertMatches("queries/profiles/" + fixture.name() + "-fallbackprofiles.txt", QueryFile.run(scan, "profiles.query"));
        }
        try (FixtureScan scan = FixtureScan.of(fixture, true)) {
            Golden.assertMatches("queries/profiles/" + fixture.name() + ".txt", QueryFile.run(scan, "profiles.query"));
        }
    }

    /** The config files application's files, read as Boot reads them (fixture.configfiles). */
    @ParameterizedTest
    @FixtureSource
    void readsConfigFilesAsBootDoes(Fixture fixture) {
        try (FixtureScan scan = FixtureScan.of(fixture, "configfiles")) {
            Golden.assertMatches("queries/configfiles/" + fixture.name() + "-configfiles.txt", QueryFile.run(scan, "configfiles.query"));
        }
        try (FixtureScan scan = FixtureScan.of(fixture, true)) {
            Golden.assertMatches("queries/configfiles/" + fixture.name() + ".txt", QueryFile.run(scan, "configfiles.query"));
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
            // application.properties beats application.yml, and max-attempts, in canonical form, finds maxAttempts too.
            assertThat(defaults.get("fixture.retry.max-attempts")).map(Environment.Resolution::value).contains("5");
            // A name not in canonical form is looked up as written, as Spring does: only application.yml writes it so.
            assertThat(defaults.get("fixture.retry.maxAttempts")).map(Environment.Resolution::value).contains("3");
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

    /** Without Framework's jar the version is open, so an expression the two parsers read apart is UNKNOWN. */
    @ParameterizedTest
    @FixtureSource("boot-4.2")
    void anUnknownFrameworkVersionMakesProfileExpressionsTheParsersReadApartUnknown(Fixture fixture) {
        try (FixtureScan scan = FixtureScan.of(fixture, false)) {
            ConfigView view = ConfigView.of(scan.facts(), List.of(new ActiveProfiles(List.of("cloud"))));
            Fact<Tri> apart = view.profilesMatch(List.of("!!cloud & staging"), "@Profile(\"!!cloud & staging\")", dev.crain.bjteprobe.core.Location.NOWHERE);
            assertThat(apart.value()).isEqualTo(Tri.UNKNOWN);
            assertThat(apart.evidence()).extracting(Evidence::fact).first().asString().contains("reads differently");
            Fact<Tri> agreed = view.profilesMatch(List.of("cloud & !staging"), "@Profile(\"cloud & !staging\")", dev.crain.bjteprobe.core.Location.NOWHERE);
            assertThat(agreed.value()).isEqualTo(Tri.TRUE);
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

    /** The files' profiles as Boot binds them, from documents written here: {@code key=value} lines, one document each. */
    private static FileProfiles fileProfiles(String... lines) {
        java.util.TreeMap<String, PropertyEntry> entries = new java.util.TreeMap<>();
        for (String line : lines) {
            String key = line.substring(0, line.indexOf('='));
            entries.put(PropertyKey.canonical(key), new PropertyEntry(key, line.substring(line.indexOf('=') + 1),
                    dev.crain.bjteprobe.core.Location.NOWHERE));
        }
        ConfigDocument document = new ConfigDocument(dev.crain.bjteprobe.core.StableId.of("configDocument", "application.properties", "0"),
                "application.properties", 0, Optional.empty(), List.of(), Optional.empty(), Optional.empty(), Tri.FALSE, entries);
        return Environment.of(List.of(document), List.of()).fileProfiles();
    }

    /** A placeholder in the active profiles that the files resolve, or don't: only the runtime could fill the latter. */
    @Test
    void placeholdersInTheActiveProfilesResolveAgainstTheFiles() {
        assertThat(fileProfiles("spring.profiles.active=${stage}", "stage=prod")).satisfies(files -> {
            assertThat(files.active()).containsExactly("prod");
            assertThat(files.unresolved()).isEmpty();
            assertThat(files.defaulted()).isEmpty();
        });
        assertThat(fileProfiles("spring.profiles.active=${stage:dev}").active()).containsExactly("dev");
        // A group's members follow it, depth first, each once.
        assertThat(fileProfiles("spring.profiles.active=a, b", "spring.profiles.group.a=g, h", "spring.profiles.group.g=x, a").active())
                .containsExactly("a", "g", "x", "h", "b");
        assertThat(fileProfiles("spring.profiles.active=${stage}").unresolved()).extracting(Evidence::fact).containsExactly(
                "spring.profiles.active depends on [stage], which the config files don't set, so the runtime decides which profiles are active");
    }

    @Test
    void relaxedKeysCompareWithoutCaseDashesOrUnderscores() {
        assertThat(PropertyKey.canonical("fixture.retry.maxAttempts")).isEqualTo(PropertyKey.canonical("fixture.retry.max-attempts"))
                .isEqualTo(PropertyKey.canonical("FIXTURE.RETRY.MAX_ATTEMPTS")).isEqualTo("fixture.retry.maxattempts");
        assertThat(PropertyKey.canonical("servers[0].Host-Name")).isEqualTo("servers[0].hostname");
    }

    /** Boot's .properties documents: a separator beside a comment with the same prefix doesn't split. */
    @Test
    void propertiesFilesSplitAsBootSplitsThem() {
        java.util.function.Function<String, List<String>> split = text -> {
            String[] lines = text.split("\\R", -1);
            return ConfigFiles.propertiesDocuments(lines).stream()
                    .map(range -> String.join("|", java.util.Arrays.asList(lines).subList(range[0], range[1]))).toList();
        };
        assertThat(split.apply("k=base\n#---\nk2=x")).containsExactly("k=base", "k2=x");
        assertThat(split.apply("k=base\n!---\nk2=x")).containsExactly("k=base", "k2=x");
        assertThat(split.apply("k=base\n#---   \nk2=x")).containsExactly("k=base", "k2=x");
        // A comment before it with the same prefix: no split. With the other prefix: a split.
        assertThat(split.apply("k=base\n# note\n#---\nk2=x")).containsExactly("k=base|# note|#---|k2=x");
        assertThat(split.apply("k=base\n! note\n#---\nk2=x")).containsExactly("k=base|! note", "k2=x");
        // A comment right after it joins the documents again.
        assertThat(split.apply("k=base\n#---\n# note\nk2=x")).containsExactly("k=base|#---|# note|k2=x");
        // Not at the start of the line, or a value continued onto the line: no separator.
        assertThat(split.apply("k=base\n #---\nk2=x")).containsExactly("k=base| #---|k2=x");
        assertThat(split.apply("k=a\\\n#---\nk2=x")).containsExactly("k=a\\|#---|k2=x");
        // An empty document is dropped.
        assertThat(split.apply("k=base\n#---\n#---\nk2=x")).containsExactly("k=base", "k2=x");
    }

    /** Spring looks a name up relaxed only in Boot's canonical form; any other name only as written. */
    @Test
    void onlyCanonicalNamesAreLookedUpRelaxed() {
        assertThat(List.of("fixture.retry.max-attempts", "servers[0].host", "a.b[Key_X]", "a1.b-2")).allMatch(PropertyKey::isCanonicalForm);
        assertThat(List.of("fixture.retry.maxAttempts", "a.b_c", "A.B", "a.t ", "a..b", ".a", "a.", "a.-b", "a[0", ""))
                .noneMatch(PropertyKey::isCanonicalForm);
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

    /**
     * Framework 5.3 to 7.0 guess at what 7.1 refuses, and read !! differently: Profiles.of's answers on 6.2.19 and
     * 7.1.0 with profile a active, or an error.
     */
    @Test
    void profileExpressionsFollowEachFrameworksParser() {
        Set<String> a = Set.of("a");
        ProfileExpressionSyntax lenient = ProfileExpressionSyntax.LENIENT;
        ProfileExpressionSyntax strict = ProfileExpressionSyntax.STRICT;
        assertThat(ProfileExpression.matches("!!a & b", a, lenient)).isTrue();
        assertThat(ProfileExpression.matches("!!a & b", a, strict)).isFalse();
        assertThat(ProfileExpression.matches("a & & b", Set.of("a", "b"), lenient)).isTrue();
        assertThat(ProfileExpression.matches("a & & b", Set.of("a", "b"), strict)).isTrue();
        assertThat(ProfileExpression.matches("a b", Set.of("a b"), lenient)).isTrue();
        assertThat(ProfileExpression.matches("(a)(b)", Set.of("b"), lenient)).isTrue();
        assertThat(ProfileExpression.matches("a &", a, lenient)).isTrue();
        assertThat(ProfileExpression.matches("& a", a, lenient)).isTrue();
        assertThat(ProfileExpression.matches("a !b", Set.of(), lenient)).isTrue();
        assertThat(ProfileExpression.matches("a | (b", Set.of("b"), lenient)).isTrue();
        assertThat(ProfileExpression.matches("a) | b", Set.of("b"), lenient)).isTrue();
        assertThat(ProfileExpression.matches("!(a) b", Set.of("b"), lenient)).isTrue();
        for (String refused : List.of("a b", "a &", "& a", "(a)(b)", "a !b", "a | (b", "a) | b", "!(a) b")) {
            assertThatThrownBy(() -> ProfileExpression.matches(refused, a, strict)).as(refused)
                    .hasMessageContaining("MALFORMED_PROFILE_EXPRESSION");
        }
        assertThatThrownBy(() -> ProfileExpression.matches("a & b | c", a, lenient)).hasMessageContaining("Mixed & and |");
    }
}
