package dev.crain.bjteprobe.cli;

import static org.assertj.core.api.Assertions.assertThat;

import dev.crain.bjteprobe.codequery.LiveCodeContributor;
import dev.crain.bjteprobe.query.schema.SchemaProvider;
import dev.crain.bjteprobe.testkit.Fixtures;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.FileTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.ServiceLoader;
import java.util.concurrent.TimeUnit;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** cli/build/bprobe, as built by ./gradlew :cli:bprobe: a shell header in front of a runnable jar. */
class ExecutableTest {
    static final Path EXECUTABLE = Path.of(System.getProperty("bprobe.executable"));
    static final String JAVA_HOME = System.getProperty("java.home");
    static final String QUERY = "with domain spring { from bean b where b.name == \"greetingController\" select b.name }\n";

    @TempDir
    Path dir;

    record Process(int status, String out, String err) {
    }

    private Process run(String stdin, List<String> command) throws IOException, InterruptedException {
        return run(stdin, command, Map.of());
    }

    /** Runs {@code command} in {@code dir}, with {@code variables} set in its environment (and no other JVM options). */
    private Process run(String stdin, List<String> command, Map<String, String> variables) throws IOException, InterruptedException {
        ProcessBuilder builder = new ProcessBuilder(command).directory(dir.toFile());
        Map<String, String> environment = builder.environment();
        environment.put("JAVA_HOME", JAVA_HOME);
        environment.remove("BPROBE_OPTS");
        environment.remove("JDK_JAVA_OPTIONS");
        environment.remove("JAVA_TOOL_OPTIONS");
        environment.putAll(variables);
        Path out = dir.resolve("stdout");
        Path err = dir.resolve("stderr");
        builder.redirectOutput(out.toFile()).redirectError(err.toFile());
        java.lang.Process process = builder.start();
        process.getOutputStream().write(stdin.getBytes(StandardCharsets.UTF_8));
        process.getOutputStream().close();
        assertThat(process.waitFor(5, TimeUnit.MINUTES)).isTrue();
        return new Process(process.exitValue(), Files.readString(out, StandardCharsets.UTF_8), Files.readString(err, StandardCharsets.UTF_8));
    }

    @Test
    void isOneExecutableFileWithTheHeader() throws IOException {
        assertThat(Files.isExecutable(EXECUTABLE)).isTrue();
        assertThat(new String(Files.readAllBytes(EXECUTABLE), 0, HEADER.length(), StandardCharsets.ISO_8859_1)).isEqualTo(HEADER);
    }

    /** The header: the AOT cache beside the file, unless the user's JVM options choose one or turn sharing off. */
    static final String HEADER = """
            #!/bin/sh
            java="${JAVA_HOME:+$JAVA_HOME/bin/}java"
            case " $BPROBE_OPTS $JDK_JAVA_OPTIONS $JAVA_TOOL_OPTIONS $_JAVA_OPTIONS " in
            *-XX:AOT* | *-XX:SharedArchiveFile* | *-XX:ArchiveClassesAtExit* | *-Xshare* | *-XX:-UseSharedSpaces* | \\
            *-XX:DumpLoadedClassList* | *-XX:SharedClassListFile* | *-XX:VMOptionsFile* | *-XX:Flags=* | *@* ) ;;
            *) [ -f "$0.aot" ] && exec "$java" "-XX:AOTCache=$0.aot" -Xlog:aot=off $BPROBE_OPTS -jar "$0" "$@" ;;
            esac
            exec "$java" $BPROBE_OPTS -jar "$0" "$@"
            PK""";

    @Test
    void help() throws Exception {
        Process help = run("", List.of(EXECUTABLE.toString(), "--help"));
        assertThat(help.status()).isZero();
        assertThat(help.out()).isEqualTo(Arguments.USAGE);
        assertThat(help.err()).isEmpty();
    }

    /** One query on a fixture's .classpath, run as ./bprobe and as java -jar bprobe: the same output as Main.run. */
    @Test
    void aQueryOnAClasspathFile() throws Exception {
        Path classpath = Cli.classpath(Fixtures.named("boot-4.2"), "main", dir);
        Cli.write(dir.resolve("q.query"), QUERY);
        List<String> args = List.of("--sources", classpath.toString(), "--query-file", "q.query");
        String expected = Cli.run(dir, "", args.toArray(String[]::new)).out();
        assertThat(expected).contains("\"greetingController\"");

        List<String> direct = new ArrayList<>(List.of(EXECUTABLE.toString()));
        direct.addAll(args);
        Process executable = run("", direct);
        assertThat(executable.err()).isEmpty();
        assertThat(executable.status()).isZero();
        assertThat(executable.out()).isEqualTo(expected);

        List<String> jar = new ArrayList<>(List.of(Path.of(JAVA_HOME, "bin", "java").toString(), "-jar", EXECUTABLE.toString()));
        jar.addAll(args);
        Process javaJar = run("", jar);
        assertThat(javaJar.err()).isEmpty();
        assertThat(javaJar.status()).isZero();
        assertThat(javaJar.out()).isEqualTo(expected);

        // Standard input, jsonl, and exit 2 for a usage error, through the process too.
        Process stdin = run(QUERY, List.of(EXECUTABLE.toString(), "--sources", classpath.toString(), "--output-format", "jsonl"));
        assertThat(stdin.status()).isZero();
        assertThat(stdin.out()).contains("{\"kind\":\"row\",\"scan\":\"boot-4.2\",\"index\":0,\"values\":[\"greetingController\"]");
        Process usage = run("", List.of(EXECUTABLE.toString(), "--sources"));
        assertThat(usage.status()).isEqualTo(2);
        assertThat(usage.err()).isEqualTo("bprobe: --sources needs at least one path (see bprobe --help)\n");
    }

    /**
     * A flow through a chain of 1000 calls (each fixture's generated {@code fixture.deep.Chain}), run by the executable
     * with no JVM options of the user's: it answers as the chain of 3 does, and the statement after it reads as usual.
     * The default Java stack holds about 160 nested summaries; bprobe evaluates on a thread with a stack of its own.
     */
    @Test
    void aChainOf1000CallsAnswersWithTheDefaultJvmOptions() throws Exception {
        for (dev.crain.bjteprobe.testkit.Fixture fixture : Fixtures.all()) {
            Path classpath = Cli.classpath(fixture, "deep", dir);
            String flow = "from (flow fixture.deep.Account#secret source fixture.deep.AccountRepository#findById(..) sink fixture.deep.DeepController#%s(..)"
                    + " return) f select f.start, f.kind\n";
            Cli.write(dir.resolve("q.query"), "with domain spring {\n" + flow.formatted("deep") + flow.formatted("shallow")
                    + "from method m where m.owner == fixture.deep.Chain and m.name == \"d999\" select m\n}\n");
            Process ran = run("", List.of(EXECUTABLE.toString(), "--sources", classpath.toString(), "--query-file", "q.query"));
            assertThat(ran.err()).as(fixture.name()).isEmpty();
            assertThat(ran.status()).as(fixture.name()).isZero();
            List<String> results = List.of(ran.out().split("\n\n"));
            assertThat(results).as(fixture.name()).hasSize(3);
            String deep = results.get(0).substring(results.get(0).indexOf("\n-- ")).replace("#deep", "#ENDPOINT").replaceAll("@Chain#d999@L\\d+", "@Chain#LAST");
            String shallow = results.get(1).substring(results.get(1).indexOf("\n-- ")).replace("#shallow", "#ENDPOINT")
                    .replaceAll("@Chain#s2@L\\d+", "@Chain#LAST");
            assertThat(deep).as(fixture.name()).contains("-- 1 row, complete").isEqualTo(shallow);
            assertThat(results.get(2)).as(fixture.name()).contains("-- 1 row, complete");
        }
    }

    /** The AOT cache :cli:bprobeAot trains, beside the executable. */
    static final Path CACHE = Path.of(EXECUTABLE + ".aot");

    /**
     * A copy of the executable in {@code into}, keeping its time (as {@code cp -p}), so the cache trained for the
     * original still matches it; with the cache beside it when {@code cache}.
     */
    private static Path install(Path into, boolean cache) throws IOException {
        Files.createDirectories(into);
        Path copy = Files.copy(EXECUTABLE, into.resolve("bprobe"), StandardCopyOption.COPY_ATTRIBUTES);
        if (cache) {
            Files.copy(CACHE, into.resolve("bprobe.aot"), StandardCopyOption.COPY_ATTRIBUTES);
        }
        return copy;
    }

    /** How many of bjteprobe's own classes a run loaded from the AOT cache, from its class-loading log. */
    private static long fromCache(Path log) throws IOException {
        return Files.readAllLines(log).stream().filter(line -> line.contains(" dev.crain.bjteprobe.") && line.contains("source: shared objects file"))
                .count();
    }

    /**
     * The cache is used when it is beside the file and current; a stale cache (the file changed since it was trained)
     * or a missing one gives the same output and nothing more on standard error. Odd BPROBE_OPTS: an AOT option of the
     * user's own, sharing off, a path with spaces.
     */
    @Test
    void theAotCacheIsUsedWhenCurrentAndAStaleOrMissingOneChangesNothing() throws Exception {
        assertThat(CACHE).isRegularFile();
        assertThat(Files.size(CACHE)).isGreaterThan(10_000_000L);
        Path classpath = Cli.classpath(Fixtures.named("boot-4.2"), "main", dir);
        Cli.write(dir.resolve("q.query"), QUERY);
        List<String> args = List.of("--sources", classpath.toString(), "--query-file", "q.query");
        String expected = Cli.run(dir, "", args.toArray(String[]::new)).out();
        Path log = dir.resolve("classes.log");
        Map<String, String> logged = Map.of("BPROBE_OPTS", "-Xlog:class+load:file=" + log);

        // Current: moved with its cache, both keeping their times, into a directory with a space in its name.
        Path current = install(dir.resolve("with space"), true);
        Process used = run("", command(current, args), logged);
        assertThat(used.status()).isZero();
        assertThat(used.out()).isEqualTo(expected);
        assertThat(used.err()).isEmpty();
        assertThat(fromCache(log)).as("classes from the cache").isGreaterThan(1000);

        // Stale: the file changed after the cache was trained (its time, as a rebuild's would).
        Path stale = install(dir.resolve("stale"), true);
        Files.setLastModifiedTime(stale, FileTime.fromMillis(Files.getLastModifiedTime(stale).toMillis() + 60_000));
        Process fallback = run("", command(stale, args), logged);
        assertThat(fallback.status()).isZero();
        assertThat(fallback.out()).isEqualTo(expected);
        assertThat(fallback.err()).isEmpty();
        assertThat(fromCache(log)).as("classes from a stale cache").isZero();

        // Missing: no cache beside it.
        Path missing = install(dir.resolve("missing"), false);
        Process without = run("", command(missing, args), logged);
        assertThat(without.status()).isZero();
        assertThat(without.out()).isEqualTo(expected);
        assertThat(without.err()).isEmpty();
        assertThat(fromCache(log)).isZero();

        // The user's own AOT option wins: the header adds none (AOTCache beside AOTCacheOutput would be fatal).
        Path own = dir.resolve("own.aot");
        Process training = run("", command(current, args), Map.of("BPROBE_OPTS", "-XX:AOTCacheOutput=" + own));
        assertThat(training.status()).isZero();
        assertThat(training.out()).startsWith(expected);
        assertThat(own).isRegularFile();
        // Options the JVM refuses beside -XX:AOTCache: the header adds none, wherever they are given, also in a file of
        // options, which it can't read.
        Path sharing = Cli.write(dir.resolve("sharing.args"), "-Xshare:off\n");
        for (Map<String, String> options : List.of(Map.of("BPROBE_OPTS", "-XX:AOTMode=off -Xlog:class+load:file=" + log),
                Map.of("BPROBE_OPTS", "-Xshare:off -Xlog:class+load:file=" + log),
                Map.of("JDK_JAVA_OPTIONS", "-XX:AOTMode=off", "BPROBE_OPTS", "-Xlog:class+load:file=" + log),
                Map.of("_JAVA_OPTIONS", "-Xshare:off", "BPROBE_OPTS", "-Xlog:class+load:file=" + log),
                Map.of("BPROBE_OPTS", "-XX:DumpLoadedClassList=" + dir.resolve("classes.list") + " -Xlog:class+load:file=" + log),
                Map.of("BPROBE_OPTS", "@" + sharing + " -Xlog:class+load:file=" + log))) {
            Process off = run("", command(current, args), options);
            assertThat(off.status()).as(options.toString()).isZero();
            assertThat(off.out()).as(options.toString()).isEqualTo(expected);
            assertThat(off.err().lines().filter(line -> !line.matches("(NOTE: )?Picked up [_A-Z]*OPTIONS: .*"))).as(options.toString()).isEmpty();
            assertThat(fromCache(log)).as(options.toString()).isZero();
        }
        // Another cache the user names is used instead of the one beside the file.
        Process named = run("", command(current, args), Map.of("BPROBE_OPTS", "-XX:AOTCache=" + own + " -Xlog:class+load:file=" + log));
        assertThat(named.status()).isZero();
        assertThat(named.out()).isEqualTo(expected);
        assertThat(fromCache(log)).isGreaterThan(1000);
    }

    private static List<String> command(Path executable, List<String> args) {
        List<String> command = new ArrayList<>(List.of(executable.toString()));
        command.addAll(args);
        return command;
    }

    /**
     * The libraries' notices: the license texts under META-INF/licenses, --version naming the libraries the executable
     * holds, and THIRD-PARTY.md agreeing.
     */
    @Test
    void theNoticesAreInTheExecutableAndVersionNamesTheLibraries() throws Exception {
        Map<String, String> versions = new java.util.TreeMap<>();
        try (ZipFile zip = new ZipFile(EXECUTABLE.toFile())) {
            Path thirdParty = Path.of(System.getProperty("bprobe.thirdParty")).getParent().resolve("third-party");
            for (String file : List.of("lanterna/COPYING.LESSER", "lanterna/COPYING", "lanterna/README", "snakeyaml/LICENSE", "snakeyaml/README")) {
                ZipEntry entry = zip.getEntry("META-INF/licenses/" + file);
                assertThat(entry).as(file).isNotNull();
                try (InputStream in = zip.getInputStream(entry)) {
                    assertThat(in.readAllBytes()).as(file).isEqualTo(Files.readAllBytes(thirdParty.resolve(file)));
                }
            }
            assertThat(new String(Files.readAllBytes(thirdParty.resolve("lanterna/COPYING.LESSER")), StandardCharsets.UTF_8))
                    .contains("GNU LESSER GENERAL PUBLIC LICENSE", "Version 3, 29 June 2007");
            assertThat(new String(Files.readAllBytes(thirdParty.resolve("lanterna/COPYING")), StandardCharsets.UTF_8))
                    .contains("GNU GENERAL PUBLIC LICENSE", "Version 3, 29 June 2007");
            assertThat(new String(Files.readAllBytes(thirdParty.resolve("snakeyaml/LICENSE")), StandardCharsets.UTF_8))
                    .contains("Apache License", "Version 2.0, January 2004");
            for (String library : List.of("com.googlecode.lanterna/lanterna", "org.yaml/snakeyaml")) {
                try (InputStream in = zip.getInputStream(zip.getEntry("META-INF/maven/" + library + "/pom.properties"))) {
                    java.util.Properties properties = new java.util.Properties();
                    properties.load(in);
                    versions.put(library, properties.getProperty("version"));
                }
            }
            // Lanterna's classes are in it, and no Multi-Release attribute was needed for the notices.
            assertThat(zip.getEntry("com/googlecode/lanterna/TextColor.class")).isNotNull();
        }
        String line = "includes Lanterna " + versions.get("com.googlecode.lanterna/lanterna") + " (LGPL-3.0), SnakeYAML "
                + versions.get("org.yaml/snakeyaml") + " (Apache-2.0); see META-INF/licenses\n";
        Process version = run("", List.of(EXECUTABLE.toString(), "--version"));
        assertThat(version.status()).isZero();
        assertThat(version.err()).isEmpty();
        assertThat(version.out()).startsWith("bprobe ").endsWith("\n" + line);
        assertThat(version.out().lines()).hasSize(2);
        String table = Files.readString(Path.of(System.getProperty("bprobe.thirdParty")), StandardCharsets.UTF_8);
        assertThat(table).contains("| Lanterna (`com.googlecode.lanterna:lanterna`) | " + versions.get("com.googlecode.lanterna/lanterna") + " | LGPL-3.0",
                "| SnakeYAML (`org.yaml:snakeyaml`) | " + versions.get("org.yaml/snakeyaml") + " | Apache-2.0");
    }

    /**
     * The services files are merged, not first-wins: the executable lists every provider the test classpath's
     * ServiceLoader finds, for each interface.
     */
    @Test
    void servicesAreMerged() throws IOException {
        try (ZipFile zip = new ZipFile(EXECUTABLE.toFile())) {
            for (Class<?> service : List.of(SchemaProvider.class, LiveCodeContributor.class)) {
                List<String> found = ServiceLoader.load(service).stream().map(provider -> provider.type().getName()).toList();
                assertThat(found).hasSizeGreaterThanOrEqualTo(service == SchemaProvider.class ? 7 : 6);
                ZipEntry entry = zip.getEntry("META-INF/services/" + service.getName());
                assertThat(entry).as(service.getName()).isNotNull();
                try (InputStream in = zip.getInputStream(entry)) {
                    List<String> listed = new String(in.readAllBytes(), StandardCharsets.UTF_8).lines().map(String::strip)
                            .filter(line -> !line.isEmpty()).toList();
                    assertThat(listed).containsExactlyInAnyOrderElementsOf(found);
                }
            }
            assertThat(zip.stream().map(ZipEntry::getName)).noneMatch(name -> name.matches("META-INF/[^/]*\\.(SF|DSA|RSA|EC)"));
            assertThat(zip.getEntry("dev/crain/bjteprobe/cli/Main.class")).isNotNull();
        }
    }
}
