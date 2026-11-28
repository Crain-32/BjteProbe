package dev.crain.bjteprobe.spring.vocabulary;

import static org.assertj.core.api.Assertions.assertThat;

import dev.crain.bjteprobe.classfile.ClassFileCodeIndex;
import dev.crain.bjteprobe.classfile.ClassFileTypeReferences;
import dev.crain.bjteprobe.classfile.Inputs;
import dev.crain.bjteprobe.code.CodeIndex;
import dev.crain.bjteprobe.code.input.Input;
import dev.crain.bjteprobe.code.vocabulary.ClasspathVocabulary;
import dev.crain.bjteprobe.core.Candidate;
import dev.crain.bjteprobe.core.Platform;
import dev.crain.bjteprobe.core.Resolved;
import dev.crain.bjteprobe.core.Symbol;
import dev.crain.bjteprobe.core.Tri;
import dev.crain.bjteprobe.core.Version;
import dev.crain.bjteprobe.core.Vocabulary;
import dev.crain.bjteprobe.spring.platform.SpringPlatform;
import dev.crain.bjteprobe.testkit.Fixture;
import dev.crain.bjteprobe.testkit.FixtureSource;
import dev.crain.bjteprobe.testkit.Golden;
import dev.crain.bjteprobe.testkit.TreeText;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;

class SpringVocabularyTest {
    private Input input;

    @AfterEach
    void close() {
        if (input != null) {
            input.close();
        }
    }

    private record Scan(Platform platform, CodeIndex index, Vocabulary vocabulary) {
    }

    private Scan scan(Fixture.SourceSet sourceSet, boolean withLibraries) {
        Inputs.Builder builder = Inputs.builder();
        sourceSet.classes().forEach(builder::application);
        builder.application(sourceSet.resources());
        if (withLibraries) {
            sourceSet.jars().forEach(library -> builder.library(library.path()));
            builder.librariesComplete(true);
        }
        input = builder.build();
        Platform platform = SpringPlatform.detect(input, ClassFileTypeReferences.of(input));
        CodeIndex index = ClassFileCodeIndex.of(input);
        return new Scan(platform, index, new ClasspathVocabulary(platform, index));
    }

    @ParameterizedTest
    @FixtureSource
    void resolvesEverySymbolAgainstEachGeneration(Fixture fixture) {
        Vocabulary vocabulary = scan(fixture.main(), true).vocabulary();
        TreeText out = new TreeText();
        for (Symbol symbol : SpringVocabulary.symbols()) {
            out.line(vocabulary.resolve(symbol).render());
        }
        Golden.assertMatches("vocabulary/" + fixture.name() + ".txt", out.toString());
    }

    /**
     * The tables against the real jars: a name found where its expected range says it can't be is a wrong table.
     * (A name missing where it could be is normal: the fixture may not include that module.) A name a symbol lists
     * more than once for a component is expected in the union of its ranges.
     */
    @ParameterizedTest
    @FixtureSource
    void noCandidateIsPresentOutsideItsExpectedRange(Fixture fixture) {
        Scan scan = scan(fixture.main(), true);
        List<String> wrong = new ArrayList<>();
        for (Symbol symbol : SpringVocabulary.symbols()) {
            if (!(symbol instanceof Symbol.TypeSym || symbol instanceof Symbol.MethodSym)) {
                continue;
            }
            for (Candidate candidate : symbol.candidates()) {
                Optional<Version> version = scan.platform().version(candidate.component());
                if (version.isEmpty() || expectedAt(symbol, candidate, version.get())) {
                    continue;
                }
                Symbol alone = switch (symbol) {
                    case Symbol.TypeSym type -> new Symbol.TypeSym(type.id(), List.of(candidate));
                    case Symbol.MethodSym method -> new Symbol.MethodSym(method.id(), method.owner(), List.of(candidate));
                    default -> throw new IllegalStateException();
                };
                if (new ClasspathVocabulary(scan.platform(), scan.index()).present(alone) == Tri.TRUE) {
                    wrong.add(candidate.render() + " is present at " + version.get());
                }
            }
        }
        assertThat(wrong).isEmpty();
    }

    /** Whether any of {@code symbol}'s candidates with this name and component expects it at {@code version}. */
    private static boolean expectedAt(Symbol symbol, Candidate candidate, Version version) {
        return symbol.candidates().stream()
                .filter(other -> other.name().equals(candidate.name()) && other.component().equals(candidate.component()))
                .anyMatch(other -> other.expected().contains(version));
    }

    /** A spelling dropped and brought back is expected in each of its ranges and nowhere between them. */
    @Test
    void aSpellingListedTwiceIsExpectedInTheUnionOfItsRanges() {
        Candidate before = JakartaEe.RESOURCE.candidates().get(0);
        Candidate again = JakartaEe.RESOURCE.candidates().get(1);
        assertThat(before.name()).isEqualTo(again.name()).isEqualTo("javax.annotation.Resource");
        for (String version : List.of("5.3.39", "6.0.11", "6.0.23", "6.2.19")) {
            assertThat(expectedAt(JakartaEe.RESOURCE, before, Version.parse(version))).as(version).isTrue();
        }
        for (String version : List.of("6.0.0", "6.0.10", "7.0.0", "7.1.0")) {
            assertThat(expectedAt(JakartaEe.RESOURCE, before, Version.parse(version))).as(version).isFalse();
        }
        assertThat(expectedAt(JakartaEe.NAMED, JakartaEe.NAMED.candidates().getFirst(), Version.parse("6.0.23"))).isFalse();
        assertThat(expectedAt(JakartaEe.NAMED, JakartaEe.NAMED.candidates().getFirst(), Version.parse("6.1.0"))).isTrue();
        assertThat(expectedAt(JakartaEe.NAMED_QUALIFIER, JakartaEe.NAMED_QUALIFIER.candidates().getFirst(), Version.parse("6.1.11"))).isFalse();
        assertThat(expectedAt(JakartaEe.NAMED_QUALIFIER, JakartaEe.NAMED_QUALIFIER.candidates().getFirst(), Version.parse("6.1.12"))).isTrue();
    }

    /** Without libraries, spellings are predicted from the versions the application's references imply. */
    @ParameterizedTest
    @FixtureSource
    void predictsSpellingsFromApplicationClassesAlone(Fixture fixture) {
        Vocabulary vocabulary = scan(fixture.main(), false).vocabulary();
        Resolved scan = vocabulary.resolve(SpringBoot.SERVLET_COMPONENT_SCAN);
        assertThat(scan.how()).isEqualTo(Resolved.How.PREDICTED);
        assertThat(scan.names()).containsExactly(fixture.bootMajor() >= 4
                ? "org.springframework.boot.web.server.servlet.context.ServletComponentScan"
                : "org.springframework.boot.web.servlet.ServletComponentScan");

        Resolved registration = vocabulary.resolve(SpringBoot.AUTO_CONFIGURATION_REGISTRATION);
        if (fixture.bootMajor() == 2) {
            assertThat(registration.how()).isEqualTo(Resolved.How.PREDICTED);
            assertThat(registration.names()).hasSize(2);
        } else {
            assertThat(registration.names()).containsExactly("META-INF/spring/org.springframework.boot.autoconfigure.AutoConfiguration.imports");
        }
    }

    /** The security DSL's shape, generation by generation. */
    @ParameterizedTest
    @FixtureSource
    void theSecurityDslChangesShape(Fixture fixture) {
        Vocabulary vocabulary = scan(fixture.main(), true).vocabulary();
        Map<Symbol, List<Tri>> expected = Map.of(
                // Boot 2.7 / 3.5 / 4.2
                SpringSecurity.WEB_SECURITY_CONFIGURER_ADAPTER, List.of(Tri.TRUE, Tri.FALSE, Tri.FALSE),
                SpringSecurity.AUTHORIZE_REQUESTS, List.of(Tri.TRUE, Tri.TRUE, Tri.FALSE),
                SpringSecurity.AUTHORIZE_HTTP_REQUESTS, List.of(Tri.TRUE, Tri.TRUE, Tri.TRUE),
                SpringSecurity.ANT_MATCHERS, List.of(Tri.TRUE, Tri.FALSE, Tri.FALSE),
                SpringSecurity.REQUEST_MATCHERS_BY_PATTERN, List.of(Tri.FALSE, Tri.TRUE, Tri.TRUE),
                SpringSecurity.SECURITY_MATCHER, List.of(Tri.FALSE, Tri.TRUE, Tri.TRUE),
                SpringSecurity.PATH_PATTERN_REQUEST_MATCHER, List.of(Tri.FALSE, Tri.TRUE, Tri.TRUE),
                SpringSecurity.ANT_PATH_REQUEST_MATCHER, List.of(Tri.TRUE, Tri.TRUE, Tri.FALSE),
                SpringSecurity.EXPRESSION_NOT, List.of(Tri.TRUE, Tri.TRUE, Tri.FALSE),
                SpringSecurity.MANAGER_NOT, List.of(Tri.FALSE, Tri.TRUE, Tri.TRUE));
        int column = fixture.bootMajor() - 2;
        expected.forEach((symbol, byGeneration) ->
                assertThat(vocabulary.present(symbol)).as(symbol.id()).isEqualTo(byGeneration.get(column)));
        assertThat(vocabulary.resolve(SpringSecurity.NO_ARGUMENT_CONFIGURERS).names())
                .isEqualTo(fixture.bootMajor() >= 4 ? java.util.Set.of() : java.util.Set.of("authorizeHttpRequests()", "csrf()", "httpBasic()"));
        assertThat(vocabulary.resolve(SpringSecurity.ACCESS_RULES).names().containsAll(java.util.Set.of("hasAllRoles", "hasAllAuthorities")))
                .as("hasAllRoles and hasAllAuthorities, new in 7.0").isEqualTo(fixture.bootMajor() >= 4);
    }
}
