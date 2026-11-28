package dev.crain.bjteprobe.spring.flow;

import static org.assertj.core.api.Assertions.assertThat;

import dev.crain.bjteprobe.classfile.Inputs;
import dev.crain.bjteprobe.code.MethodRef;
import dev.crain.bjteprobe.code.TypeName;
import dev.crain.bjteprobe.codequery.LiveCode;
import dev.crain.bjteprobe.codequery.LiveCodeContributor;
import dev.crain.bjteprobe.jackson.JacksonLiveCode;
import dev.crain.bjteprobe.jpa.JpaLiveCode;
import dev.crain.bjteprobe.query.Queries;
import dev.crain.bjteprobe.query.schema.Domain;
import dev.crain.bjteprobe.query.schema.Domains;
import dev.crain.bjteprobe.query.schema.Schema;
import dev.crain.bjteprobe.query.schema.SchemaProvider;
import dev.crain.bjteprobe.servlet.ServletLiveCode;
import dev.crain.bjteprobe.spring.FixtureScan;
import dev.crain.bjteprobe.springdata.SpringDataLiveCode;
import dev.crain.bjteprobe.testkit.Fixture;
import dev.crain.bjteprobe.testkit.FixtureSource;
import dev.crain.bjteprobe.validation.ValidationLiveCode;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Collectors;
import javax.tools.ToolProvider;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;

/**
 * The SPI ({@link LiveCodeContributor}), its {@code ServiceLoader} discovery, when a contributor runs (only under
 * {@code ignoreDeadCode}, only for the domains in scope), its rounds, and the spring provider's "where a name isn't
 * constant, nothing is dead". The fixture's answers are {@link LiveCodeFixtureTest}'s.
 */
class LiveCodeContributorTest {
    private static MethodRef method(String owner, String name, String descriptor) {
        return MethodRef.of(TypeName.of(owner), name, descriptor);
    }

    private static final MethodRef SPEL_VAL = method("fixture.ignores.live.SpelUtil", "val", "()Ljava/lang/String;");
    private static final MethodRef CONTEXT_THING = method("fixture.ignores.live.ContextThing", "afterPropertiesSet", "()V");
    private static final MethodRef INITIALIZE = method("fixture.ignores.live.LiveInitializer", "initialize",
            "(Lorg/springframework/context/ConfigurableApplicationContext;)V");
    private static final MethodRef DEAD = method("fixture.ignores.live.Makes", "dead", "()V");
    private static final MethodRef DEAD_CHAIN = method("fixture.ignores.live.Makes", "deadChain", "()V");

    /** ServiceLoader finds spring's provider (spring's META-INF/services entry), under the domain spring. */
    @Test
    void springsProviderIsInstalledByServiceLoader() {
        assertThat(LiveCode.installed()).hasAtLeastOneElementOfType(SpringLiveCode.class);
        assertThat(LiveCode.installed().stream().filter(SpringLiveCode.class::isInstance).map(LiveCodeContributor::domain)).containsExactly("spring");
    }

    /**
     * Each library domain's provider is installed by its own module's {@code META-INF/services} entry, and spring
     * includes them: {@code with domain spring} runs all six, {@code with domain jackson} jackson's only.
     */
    @Test
    void eachLibraryDomainsProviderIsInstalledAndSpringBringsThemIn() {
        Map<String, Class<?>> byDomain = new TreeMap<>(Map.of("spring", SpringLiveCode.class, "jackson", JacksonLiveCode.class, "servlet", ServletLiveCode.class,
                "validation", ValidationLiveCode.class, "jpa", JpaLiveCode.class, "springData", SpringDataLiveCode.class));
        for (Map.Entry<String, Class<?>> each : byDomain.entrySet()) {
            assertThat(LiveCode.installed().stream().filter(each.getValue()::isInstance).map(LiveCodeContributor::domain)).containsExactly(each.getKey());
        }
        assertThat(LiveCode.active(LiveCode.installed(), Domains.of("spring")).stream().map(LiveCodeContributor::domain).sorted())
                .containsExactly("jackson", "jpa", "servlet", "spring", "springData", "validation");
        // An area of spring runs spring's provider, so what spring includes too.
        assertThat(LiveCode.active(LiveCode.installed(), Domains.of("spring.dataflow")).stream().map(LiveCodeContributor::domain).sorted())
                .containsExactly("jackson", "jpa", "servlet", "spring", "springData", "validation");
        assertThat(LiveCode.active(LiveCode.installed(), Domains.of("jackson")).stream().map(LiveCodeContributor::domain)).containsExactly("jackson");
        assertThat(LiveCode.active(LiveCode.installed(), Domains.of("jackson", "servlet")).stream().map(LiveCodeContributor::domain).sorted())
                .containsExactly("jackson", "servlet");
    }

    /** A contributor runs where its domain, one of its areas, or the namespace above it is in scope; else not. */
    @Test
    void aContributorRunsOnlyForTheDomainsInScope() {
        LiveCodeContributor spring = new SpringLiveCode();
        LiveCodeContributor beans = contributor("spring.beans", round -> { });
        LiveCodeContributor other = contributor("messaging", round -> { });
        List<LiveCodeContributor> all = List.of(spring, beans, other);
        Schema none = Schema.of(List.of());
        assertThat(LiveCode.active(all, Domains.NONE, none)).isEmpty();
        assertThat(LiveCode.active(all, Domains.of("spring"), none)).containsExactly(spring, beans);
        assertThat(LiveCode.active(all, Domains.of("spring.web"), none)).containsExactly(spring);
        assertThat(LiveCode.active(all, Domains.of("spring.beans"), none)).containsExactly(spring, beans);
        assertThat(LiveCode.active(all, Domains.of("messaging", "spring.web"), none)).containsExactly(spring, other);
    }

    /**
     * A domain brings in what it declares at registration, transitively, and what a namespace above it
     * declares; an included domain's areas run too. Nothing else does: an included domain doesn't bring in its includer.
     */
    @Test
    void aDomainBringsInWhatItDeclaresTransitively() {
        LiveCodeContributor a = contributor("a", round -> { });
        LiveCodeContributor b = contributor("b", round -> { });
        LiveCodeContributor bArea = contributor("b.x", round -> { });
        LiveCodeContributor c = contributor("c", round -> { });
        LiveCodeContributor d = contributor("d", round -> { });
        List<LiveCodeContributor> all = List.of(a, b, bArea, c, d);
        Schema schema = Schema.of(List.<SchemaProvider>of(builder -> builder.domain("a").includes("b"), builder -> builder.domain("b").includes("c"),
                builder -> builder.domain("d")));
        assertThat(schema.included(Domain.of("a"))).extracting(Domain::path).containsExactly("b", "c");
        assertThat(schema.included(Domain.of("a.web"))).extracting(Domain::path).containsExactly("b", "c");
        assertThat(LiveCode.active(all, Domains.of("a"), schema)).containsExactly(a, b, bArea, c);
        assertThat(LiveCode.active(all, Domains.of("a.web"), schema)).containsExactly(a, b, bArea, c);
        assertThat(LiveCode.active(all, Domains.of("b"), schema)).containsExactly(b, bArea, c);
        assertThat(LiveCode.active(all, Domains.of("c"), schema)).containsExactly(c);
        assertThat(LiveCode.active(all, Domains.of("d"), schema)).containsExactly(d);
        // A cycle ends.
        Schema cycle = Schema.of(List.<SchemaProvider>of(builder -> builder.domain("a").includes("b"), builder -> builder.domain("b").includes("a")));
        assertThat(LiveCode.active(all, Domains.of("b"), cycle)).containsExactly(a, b, bArea);
    }

    /**
     * Off, nothing runs: {@link LiveCode#OFF} reaches everything. On with no domain in scope, only the engine's entry
     * points ({@code main}, static initializers); with spring in scope, its provider's too.
     */
    @ParameterizedTest
    @FixtureSource
    void theEnginesEntryPointsAreMainAndStaticInitializersAndSpringsProviderAddsTheRest(Fixture fixture, @TempDir Path dir) {
        try (FixtureScan scan = LiveCodeFixtureTest.alone(fixture, dir)) {
            int[] calls = new int[1];
            LiveCodeContributor counting = contributor("spring", round -> calls[0]++);
            assertThat(LiveCode.of(Queries.context(scan.scan()))).isSameAs(LiveCode.OFF);
            assertThat(LiveCode.OFF.reaches(DEAD)).isTrue();
            assertThat(calls[0]).isZero();

            // The core alone: LiveLauncher.main is reached, so the initializer it makes; what Spring makes isn't.
            LiveCode core = LiveCode.of(scan.scan(), List.of(counting));
            assertThat(core.all()).isFalse();
            assertThat(core.reaches(INITIALIZE)).isTrue();
            assertThat(core.reaches(CONTEXT_THING)).isFalse();
            assertThat(core.reaches(SPEL_VAL)).isFalse();
            assertThat(calls[0]).as("one call: nothing added, so no second round").isEqualTo(1);

            // With spring's provider: what Spring makes by name is reached; the dead helpers aren't.
            LiveCode spring = LiveCode.of(scan.scan(), List.of(new SpringLiveCode()));
            assertThat(spring.reaches(INITIALIZE)).isTrue();
            assertThat(spring.reaches(CONTEXT_THING)).isTrue();
            assertThat(spring.reaches(SPEL_VAL)).isTrue();
            assertThat(spring.reaches(DEAD)).isFalse();
            assertThat(spring.reaches(DEAD_CHAIN)).isFalse();
            // Computed once per scan and list of contributors (by identity: ServiceLoader's are one list per run).
            assertThat(LiveCode.of(scan.scan(), List.of(new SpringLiveCode()))).isNotSameAs(spring);
            LiveCodeContributor installed = LiveCode.installed().stream().filter(SpringLiveCode.class::isInstance).findFirst().orElseThrow();
            assertThat(LiveCode.of(scan.scan(), List.of(installed))).isSameAs(LiveCode.of(scan.scan(), List.of(installed)));
        }
    }

    /** A contributor is called again as reach grows, each time with what is new to it; what it adds is followed. */
    @ParameterizedTest
    @FixtureSource
    void aContributorIsCalledAgainAsReachGrows(Fixture fixture, @TempDir Path dir) {
        try (FixtureScan scan = LiveCodeFixtureTest.alone(fixture, dir)) {
            List<Integer> seen = new ArrayList<>();
            // Round 1 adds Makes.deadChain's caller; round 2 sees deadChain, reached through it, and adds nothing.
            LiveCodeContributor chain = contributor("test", round -> {
                seen.add(round.reachedSince().size());
                if (round.first()) {
                    assertThat(round.reached(DEAD_CHAIN)).isFalse();
                    round.entry(method("fixture.ignores.live.Makes", "deadCaller", "()V"));
                } else {
                    assertThat(round.reachedSince()).contains(DEAD_CHAIN);
                }
            });
            LiveCode live = LiveCode.of(scan.scan(), List.of(chain));
            assertThat(live.reaches(DEAD_CHAIN)).isTrue();
            assertThat(seen).hasSize(2);
            assertThat(seen.get(1)).isPositive();
            // "Nothing is dead" ends the walk: every method is reached.
            assertThat(LiveCode.of(scan.scan(), List.of(contributor("test2", round -> round.everything("a test")))).reaches(DEAD)).isTrue();
        }
    }

    /**
     * Where a name isn't a constant, nothing is dead: {@code Class.forName(s)} with a parameter {@code s}, a class
     * loader's {@code loadClass(s)}, Spring's {@code ClassUtils.forName(s, ..)}, and a selector that builds its names. A
     * constant name ({@code Class.forName("probe.Named")}) makes that class live, and leaves the rest dead.
     */
    @ParameterizedTest
    @FixtureSource
    void whereANameIsntConstantNothingIsDead(Fixture fixture, @TempDir Path dir) throws IOException {
        Map<String, String> common = new TreeMap<>();
        common.put("probe/App.java", "package probe; @org.springframework.boot.autoconfigure.SpringBootApplication public class App { }");
        common.put("probe/Named.java", "package probe; public class Named { public void named() { } }");
        common.put("probe/Dead.java", "package probe; public class Dead { public void dead() { } }");
        MethodRef named = method("probe.Named", "named", "()V");
        MethodRef dead = method("probe.Dead", "dead", "()V");
        Map<String, String> cases = Map.of(
                "constant", "Class.forName(\"probe.Named\")",
                "forName", "Class.forName(name)",
                "loadClass", "getClass().getClassLoader().loadClass(name)",
                "classUtils", "org.springframework.util.ClassUtils.forName(name, null)");
        for (Map.Entry<String, String> each : cases.entrySet()) {
            Map<String, String> sources = new TreeMap<>(common);
            sources.put("probe/Loader.java", "package probe; @org.springframework.stereotype.Component public class Loader { "
                    + "public Object load(String name) throws Exception { return " + each.getValue() + "; } }");
            try (FixtureScan scan = compiled(fixture, dir.resolve(each.getKey()), sources)) {
                LiveCode live = LiveCode.of(scan.scan(), List.of(new SpringLiveCode()));
                assertThat(live.reaches(named)).as(each.getKey()).isTrue();
                assertThat(live.all()).as(each.getKey()).isEqualTo(!each.getKey().equals("constant"));
                assertThat(live.reaches(dead)).as(each.getKey()).isEqualTo(!each.getKey().equals("constant"));
            }
        }
        // A selector: constant names and class literals' names are read; a name it builds makes nothing dead.
        for (Map.Entry<String, String> each : Map.of("selectorConstant", "new String[] {\"probe.Named\"}",
                "selectorLiteral", "new String[] {Named.class.getName()}",
                "selectorBuilt", "new String[] {\"probe.\" + m.getClassName()}").entrySet()) {
            Map<String, String> sources = new TreeMap<>(common);
            sources.put("probe/Cfg.java", "package probe; @org.springframework.context.annotation.Configuration "
                    + "@org.springframework.context.annotation.Import(Sel.class) public class Cfg { }");
            sources.put("probe/Sel.java", "package probe; public class Sel implements org.springframework.context.annotation.ImportSelector { "
                    + "public String[] selectImports(org.springframework.core.type.AnnotationMetadata m) { return " + each.getValue() + "; } }");
            try (FixtureScan scan = compiled(fixture, dir.resolve(each.getKey()), sources)) {
                LiveCode live = LiveCode.of(scan.scan(), List.of(new SpringLiveCode()));
                assertThat(live.reaches(named)).as(each.getKey()).isTrue();
                assertThat(live.all()).as(each.getKey()).isEqualTo(each.getKey().equals("selectorBuilt"));
            }
        }
    }

    private static LiveCodeContributor contributor(String domain, java.util.function.Consumer<LiveCode.Round> body) {
        return new LiveCodeContributor() {
            @Override
            public String domain() {
                return domain;
            }

            @Override
            public void contribute(LiveCode.Round round) {
                body.accept(round);
            }
        };
    }

    /** {@code sources} compiled against a generation's main libraries and scanned as an application. */
    private static FixtureScan compiled(Fixture fixture, Path dir, Map<String, String> sources) throws IOException {
        Fixture.SourceSet main = fixture.main();
        Path classes = Files.createDirectories(dir.resolve("classes"));
        String classpath = main.libraries().stream().map(library -> library.path().toString()).collect(Collectors.joining(File.pathSeparator));
        List<String> args = new ArrayList<>(List.of("-d", classes.toString(), "-g", "-parameters", "-proc:none", "-nowarn", "--release",
                Integer.toString(main.release()), "-classpath", classpath));
        for (Map.Entry<String, String> source : sources.entrySet()) {
            Path file = dir.resolve("src").resolve(source.getKey());
            Files.createDirectories(file.getParent());
            Files.writeString(file, source.getValue());
            args.add(file.toString());
        }
        ByteArrayOutputStream errors = new ByteArrayOutputStream();
        int status = ToolProvider.getSystemJavaCompiler().run(null, null, errors, args.toArray(String[]::new));
        assertThat(status).as(errors.toString(StandardCharsets.UTF_8)).isZero();
        Inputs.Builder input = Inputs.builder().application(classes);
        main.libraries().forEach(library -> input.library(library.path()));
        return FixtureScan.of("probe-livecode-" + fixture.name() + "-" + dir.getFileName(), input.librariesComplete(true).build());
    }
}
