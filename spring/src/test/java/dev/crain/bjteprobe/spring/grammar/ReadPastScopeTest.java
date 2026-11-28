package dev.crain.bjteprobe.spring.grammar;

import static org.assertj.core.api.Assertions.assertThat;

import dev.crain.bjteprobe.classfile.Inputs;
import dev.crain.bjteprobe.core.Completeness;
import dev.crain.bjteprobe.core.Diagnostic;
import dev.crain.bjteprobe.core.Location;
import dev.crain.bjteprobe.query.Queries;
import dev.crain.bjteprobe.query.schema.Rows;
import dev.crain.bjteprobe.spring.FixtureScan;
import dev.crain.bjteprobe.testkit.Fixture;
import dev.crain.bjteprobe.testkit.FixtureSource;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import javax.tools.ToolProvider;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;

/**
 * A read-past is partial only where it could reach. A security chain that read past calls none of
 * which can set its request matcher (the {@code matcherWriter} fact) is partial in every kind of step but its
 * {@code SecurityMatcher}s, so reads of its matchers are complete, and reads of its rules aren't.
 */
class ReadPastScopeTest {
    /** Each chain's steps of one kind, read by the chain's root: complete or partial, per (chain, kind). */
    private static final String PER_KIND = """
            with domain spring {
            def kindIn(root: Location, kind: String) = exists trace s where s.root == root and s.kind == kind
            def kindCalled(root: Location, kind: String, call: String) = exists trace s where s.root == root and s.kind == kind and s.call == call
            from trace c
            where c.outcome == "ROOT" and (c.method.name == "dispatch" or c.method.name == "channelChain" or c.method.name == "webChain")
            select c.grammar, c.method.name, kindIn(c.root, "SecurityMatcher"), kindCalled(c.root, "SecurityMatcher", "nope"),
                kindCalled(c.root, "Access", "nope"), kindIn(c.root, "Nope")
            exists trace s where s.grammar == "httpSecurity" and s.kind == "Nope"
            }
            """;

    /**
     * On the main scans: {@code dispatch} reads past {@code withObjectPostProcessor(NoPostProcessing.NONE)} on the
     * authorize registry (an ObjectPostProcessor, which the library gives only what a configurer builds), and on 2.7 and
     * 3.5 {@code channelChain} reads past {@code requiresChannel()}'s registry; 2.7's reactive {@code webChain} reads
     * past {@code hsts()}/{@code frameOptions()}. Each chain's {@code SecurityMatcher} steps are complete; every other
     * kind stays partial. Were the chain partial in every kind, {@code not exists} over its matchers would be UNKNOWN.
     */
    @ParameterizedTest
    @FixtureSource
    void aReadPastThatCantSetTheMatcherLeavesTheMatchersComplete(Fixture fixture) {
        try (FixtureScan scan = FixtureScan.of(fixture, true)) {
            List<String> results = Queries.run("t", PER_KIND, scan.scan()).results().stream().map(result -> rows(result.render())).toList();
            boolean channelReadsPast = fixture.bootMajor() < 4;
            String partial = "UNKNOWN  [partial]";
            // Per chain: has a SecurityMatcher; has none called "nope" (complete); has no Access called "nope" (partial
            // where the chain read past); has no step of kind Nope (likewise).
            assertThat(results.get(0)).isEqualTo(String.join("\n",
                    "-- 4 rows, partial",
                    "\"httpSecurity\" | \"webChain\" | TRUE | FALSE | FALSE | FALSE",
                    "\"httpSecurity\" | \"dispatch\" | TRUE | FALSE | UNKNOWN | " + partial,
                    "\"httpSecurity\" | \"channelChain\" | TRUE | FALSE | " + (channelReadsPast ? "UNKNOWN | " + partial : "FALSE | FALSE"),
                    "\"serverHttpSecurity\" | \"webChain\" | TRUE | FALSE | " + (fixture.bootMajor() == 2 ? "UNKNOWN | " + partial : "FALSE | FALSE")));
            // dispatch (and channelChain) are still partial in kinds other than SecurityMatcher.
            assertThat(results.get(1)).isEqualTo("-- UNKNOWN, partial");

            Rows<TraceStep<?>> rows = scan.relation(GrammarFacts.TRACE);
            Location dispatch = rows.values().stream().filter(step -> step.method().name().equals("dispatch")).findFirst().orElseThrow().root();
            assertThat(rows.partitions().orElseThrow().incomplete()).contains(dispatch);
            assertThat(rows.partitions().orElseThrow().completeIn(dispatch)).isEqualTo(Set.of("SecurityMatcher"));
            assertThat(rows.diagnostics()).filteredOn(diagnostic -> diagnostic.code().equals("TRACE_READ_PAST"))
                    .extracting(Diagnostic::message).allMatch(message -> message.endsWith("so its SecurityMatcher steps are complete"));
        }
    }

    /** The statement's summary (count and completeness) and its rows, without columns, diagnostics or evidence. */
    private static String rows(String rendered) {
        return rendered.lines().filter(line -> line.startsWith("-- ") || line.startsWith("\""))
                .map(line -> line.startsWith("-- ") ? line.replaceFirst(":.*", "") : line).collect(Collectors.joining("\n"));
    }

    /**
     * Probes, compiled against each generation's libraries:
     * <ul>
     *   <li>{@code fixed}: a read-past on the authorize registry of a constant ObjectPostProcessor: its matchers are
     *       complete, and {@code not exists} a matcher for {@code /b/**} is FALSE;</li>
     *   <li>{@code handed}: the same, with an ObjectPostProcessor that captures the HttpSecurity: application code
     *       handed the builder, so the chain stays partial in every kind (UNKNOWN);</li>
     *   <li>{@code anyRequestKept}: {@code anyRequest()} on the chain's matcher configurer, read as a matcher of every
     *       request: {@code /a/**} and every request, complete, so there is no {@code /b/**} pattern matcher (FALSE),
     *       though the chain takes {@code /b/x}. Ignoring it would read the chain as complete with {@code /a/**} alone,
     *       which is wrong; keeping it unread would leave the chain partial ({@code TRACE_UNREAD_MATCHER}).</li>
     * </ul>
     */
    @ParameterizedTest
    @FixtureSource
    void onlyACallThatCanReachTheMatcherLeavesItPartial(Fixture fixture, @TempDir Path dir) throws IOException {
        String postProcessor = fixture.bootMajor() == 2 ? "org.springframework.security.config.annotation.ObjectPostProcessor"
                : "org.springframework.security.config.ObjectPostProcessor";
        String matchers = fixture.bootMajor() == 2 ? "requestMatchers(m -> m.antMatchers(\"/a/**\").anyRequest())"
                : "securityMatchers(m -> m.requestMatchers(\"/a/**\").anyRequest())";
        String source = """
                package probe;
                import org.springframework.security.config.annotation.web.builders.HttpSecurity;
                import %s;
                public class Probe {
                    static final ObjectPostProcessor<Object> NONE = new ObjectPostProcessor<Object>() {
                        public <O> O postProcess(O object) {
                            return object;
                        }
                    };
                    public static void fixed(HttpSecurity http) throws Exception {
                        http.%s("/a/**").authorizeHttpRequests(a -> a.withObjectPostProcessor(NONE).anyRequest().authenticated());
                    }
                    public static void handed(HttpSecurity http) throws Exception {
                        http.%s("/a/**").authorizeHttpRequests(a -> a.withObjectPostProcessor(new ObjectPostProcessor<Object>() {
                            public <O> O postProcess(O object) {
                                try {
                                    http.%s("/b/**");
                                } catch (Exception e) {
                                    throw new IllegalStateException(e);
                                }
                                return object;
                            }
                        }).anyRequest().authenticated());
                    }
                    public static void anyRequestKept(HttpSecurity http) throws Exception {
                        http.%s.authorizeHttpRequests(a -> a.anyRequest().authenticated());
                    }
                }
                """;
        String securityMatcher = fixture.bootMajor() == 2 ? "antMatcher" : "securityMatcher";
        try (FixtureScan scan = probe(fixture, dir, source.formatted(postProcessor, securityMatcher, securityMatcher, securityMatcher, matchers))) {
            String query = """
                    with domain spring {
                    def matcherFor(root: Location, pattern: String) = exists trace s
                        where s.root == root and s.grammar == "httpSecurity" and s.kind == "SecurityMatcher" and pattern in s.patterns
                    from trace c where c.outcome == "ROOT" and c.grammar == "httpSecurity" and c.method.owner.name == "probe.Probe"
                    select c.method.name, matcherFor(c.root, "/a/**"), matcherFor(c.root, "/b/**")
                    orderedBy c.method.name
                    }
                    """;
            assertThat(rows(Queries.run("t", query, scan.scan()).results().getFirst().render())).isEqualTo(String.join("\n",
                    "-- 3 rows, partial",
                    "\"anyRequestKept\" | TRUE | FALSE",
                    "\"fixed\" | TRUE | FALSE",
                    "\"handed\" | TRUE | UNKNOWN  [partial]"));
            Rows<TraceStep<?>> rows = scan.relation(GrammarFacts.TRACE);
            assertThat(rows.diagnostics()).extracting(Diagnostic::code).containsExactlyInAnyOrder("TRACE_READ_PAST", "TRACE_READ_PAST",
                    // handed's post-processor captures the HttpSecurity, and the library method it is given isn't followed.
                    "TRACE_HANDED");
            // The chain's anyRequest() is a SecurityMatcher of every request.
            assertThat(rows.values()).filteredOn(step -> step.method().name().equals("anyRequestKept") && step.kind().equals("SecurityMatcher"))
                    .extracting(step -> step.effect().orElseThrow().render())
                    .containsExactly(fixture.bootMajor() == 2 ? "SecurityMatcher(ANT, [\"/a/**\"])" : "SecurityMatcher(REQUEST, [\"/a/**\"])",
                            "SecurityMatcher(ANY_REQUEST)");
            assertThat(rows.diagnostics()).extracting(Diagnostic::message).anyMatch(message -> message.endsWith(
                    "and the chain's matchers aren't known either: withObjectPostProcessor is given the chain's value, and the tracer doesn't follow it there"));
        }
    }

    /** A scan of {@code source} (one class, {@code probe.Probe}) compiled against the fixture's libraries. */
    private static FixtureScan probe(Fixture fixture, Path dir, String source) throws IOException {
        Fixture.SourceSet main = fixture.main();
        Path file = Files.createDirectories(dir.resolve("src/probe")).resolve("Probe.java");
        Files.writeString(file, source);
        Path classes = Files.createDirectories(dir.resolve("classes"));
        String classpath = main.libraries().stream().map(library -> library.path().toString()).collect(Collectors.joining(File.pathSeparator));
        ByteArrayOutputStream errors = new ByteArrayOutputStream();
        int status = ToolProvider.getSystemJavaCompiler().run(null, null, errors, "-d", classes.toString(), "-classpath", classpath, "--release",
                Integer.toString(main.release()), "-g", "-parameters", "-proc:none", "-nowarn", file.toString());
        assertThat(status).as(errors.toString(StandardCharsets.UTF_8)).isZero();
        Inputs.Builder input = Inputs.builder().application(classes);
        main.libraries().forEach(library -> input.library(library.path()));
        return FixtureScan.of("probe-" + fixture.name(), input.librariesComplete(true).build());
    }
}
