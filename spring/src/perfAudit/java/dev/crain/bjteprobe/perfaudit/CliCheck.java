package dev.crain.bjteprobe.perfaudit;

import dev.crain.bjteprobe.classfile.ClassFileCodeIndex;
import dev.crain.bjteprobe.classfile.ClassFileTypeReferences;
import dev.crain.bjteprobe.classfile.Inputs;
import dev.crain.bjteprobe.code.CodeIndex;
import dev.crain.bjteprobe.code.vocabulary.ClasspathVocabulary;
import dev.crain.bjteprobe.core.Platform;
import dev.crain.bjteprobe.core.Scan;
import dev.crain.bjteprobe.spring.platform.SpringPlatform;
import dev.crain.bjteprobe.code.input.Input;
import dev.crain.bjteprobe.core.Assumption;
import dev.crain.bjteprobe.core.Diagnostic;
import dev.crain.bjteprobe.core.Evidence;
import dev.crain.bjteprobe.core.Fact;
import dev.crain.bjteprobe.core.Tri;
import dev.crain.bjteprobe.query.Prime;
import dev.crain.bjteprobe.query.Queries;
import dev.crain.bjteprobe.query.Queries.QueryException;
import dev.crain.bjteprobe.query.eval.Result;
import dev.crain.bjteprobe.query.schema.EntityType;
import dev.crain.bjteprobe.query.schema.EnumType;
import dev.crain.bjteprobe.query.schema.ListType;
import dev.crain.bjteprobe.query.schema.Prim;
import dev.crain.bjteprobe.query.schema.QType;
import dev.crain.bjteprobe.query.schema.UnionType;
import dev.crain.bjteprobe.query.syntax.Problem;
import dev.crain.bjteprobe.query.text.Library;
import dev.crain.bjteprobe.query.syntax.SourceText;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * What {@code bprobe} does, measured in-process: a scan loaded and primed as the TUI does it, several scans priming at
 * once, and reference answers to compare {@code bprobe}'s output with. The scans are the corpus's
 * ({@code -PperfAudit.corpus=}), or the fixture generations, each named as {@code bprobe} names a scan (the
 * {@code .classpath} file's name, or the generation). Arguments:
 * <ul>
 * <li>{@code index <shape> primed|cold|beside [delay ms]}: one fresh JVM, as the TUI does it: load the scan
 * {@code --project=} (default: the corpus's first scan, or the newest fixture generation), run
 * {@code Queries.warmUp()}, start the default prime on a thread of its own (the TUI's indexer), wait until it is
 * {@code DONE} (the scan list's {@code ready}), then time the first statement of the shape and a second. With
 * {@code primed}, it also reports when the indexing ended and what the warming did. {@code cold} runs the statement
 * with no prime; {@code beside} runs it as soon as the prime has started (or {@code delay} ms after), and reports where
 * the prime was when the statement started (indexing, or warming), what it waited, and when the prime finished. The
 * shapes are {@link CliIndexCheck}'s;</li>
 * <li>{@code parallel <pool> [shape]}: every scan loaded in turn on one thread and primed on a pool of {@code pool}
 * threads (1 is a single sequential indexer), the shape's first statement on {@code --project=} as soon as it is
 * {@code ready}, the time to all ready, CPU time and peak RSS (read from {@code /proc}, so Linux only);</li>
 * <li>{@code reference <queries dir> <out dir> [classpath|jar <jar dir>]}: every query file in the directory,
 * in-process ({@code Queries.run}, the files' imports read from the same directory) on each scan. {@code classpath}
 * (the default) builds the scan from its {@code .classpath} as the harness does; {@code jar} from
 * {@code <jar dir>/<name>.jar} through {@code Inputs.archive}, to trace a difference between bprobe's two sources to
 * its input. For each file it writes {@code <name>/<file>.txt} (the golden composition, {@code Ran.render}, as the
 * text output prints it; or {@code ERROR} and the problems) and {@code <name>/<file>.canon} (each statement, row and
 * value in the canonical form {@link #canon} describes, which can be made from bprobe's jsonl too).</li>
 * </ul>
 * {@code ./gradlew :spring:perfAudit -PperfAudit.main=dev.crain.bjteprobe.perfaudit.CliCheck -PperfAudit.args="index all primed"}.
 */
public final class CliCheck {
    private CliCheck() {
    }

    public static void main(String[] args) throws Exception {
        List<String> positional = java.util.Arrays.stream(args).filter(arg -> !arg.startsWith("--")).toList();
        Map<String, String> options = Options.parse(java.util.Arrays.stream(args).filter(arg -> arg.startsWith("--")).toArray(String[]::new));
        String project = options.getOrDefault("project", defaultProject());
        switch (positional.isEmpty() ? "" : positional.get(0)) {
            case "index" -> index(project, positional.get(1), positional.get(2), positional.size() > 3 ? Long.parseLong(positional.get(3)) : 0);
            case "reference" -> reference(Path.of(positional.get(1)), Path.of(positional.get(2)), positional.size() > 3 ? positional.get(3) : "classpath",
                    positional.size() > 4 ? Optional.of(Path.of(positional.get(4))) : Optional.empty());
            case "parallel" -> parallel(project, Integer.parseInt(positional.get(1)), positional.size() > 2 ? positional.get(2) : "all");
            default -> throw new IllegalArgumentException("index <shape> primed|cold|beside [delay ms], parallel <pool> [shape], "
                    + "reference <queries> <out> [classpath|jar <dir>]; --project=<project>");
        }
    }

    /** The corpus's first scan, or the newest fixture generation. */
    static String defaultProject() {
        List<String> corpus = Projects.corpusNames();
        return corpus.isEmpty() ? "fixture:" + Projects.GENERATIONS.getLast() : "corpus:" + corpus.getFirst();
    }

    /** The scans {@code bprobe} would load, each named as it names them: the corpus's, or the fixture generations. */
    static List<Projects.Project> scans() {
        List<String> corpus = Projects.corpusNames();
        if (corpus.isEmpty()) {
            return Projects.GENERATIONS.stream().map(generation -> Projects.fixture(generation).named(generation)).toList();
        }
        return corpus.stream().map(name -> Projects.corpus(name).named(name)).toList();
    }

    /** A project's name as {@code bprobe} names its scan: without the {@code corpus:} or {@code fixture:} prefix. */
    static String scanName(String project) {
        return project.substring(project.indexOf(':') + 1);
    }

    // ---- one scan, primed as the TUI primes it ----

    private static void index(String projectName, String shapeName, String mode, long delay) throws Exception {
        Projects.Project project = Projects.named(projectName).named(scanName(projectName));
        String shape = CliIndexCheck.shape(shapeName, project);
        Map<String, Object> out = new LinkedHashMap<>();
        long t0 = System.nanoTime();
        try (Scans.Built built = Scans.build(project)) {
            out.put("load", ms(t0));
            long w = System.nanoTime();
            Queries.warmUp();
            out.put("warmUp", ms(w));
            String rendered;
            switch (mode) {
                case "primed" -> {
                    long p = System.nanoTime();
                    Prime prime = Queries.prime(built.scan()).start();
                    // The TUI's scan list polls the prime's progress; "ready" is every prime DONE. The indexing ends
                    // (indexed), then the warming runs, as no statement has started.
                    double indexedAt = -1;
                    while (prime.progress().state() == Prime.State.WAITING || prime.progress().state() == Prime.State.RUNNING) {
                        if (indexedAt < 0 && prime.indexed()) {
                            indexedAt = ms(p);
                        }
                        Thread.sleep(1);
                    }
                    out.put("prime", ms(p));
                    out.put("indexedAt", indexedAt < 0 ? ms(p) : indexedAt);
                    out.put("state", prime.progress().state());
                    out.put("warming", prime.warming());
                    out.put("units", prime.progress().total());
                    long s = System.nanoTime();
                    rendered = render(shape, built);
                    out.put("first", ms(s));
                }
                case "cold" -> {
                    long s = System.nanoTime();
                    rendered = render(shape, built);
                    out.put("first", ms(s));
                }
                case "beside" -> {
                    long p = System.nanoTime();
                    Prime prime = Queries.prime(built.scan()).start();
                    if (delay > 0) {
                        Thread.sleep(delay);
                        out.put("doneAtStart", prime.progress().done() + "/" + prime.progress().total());
                    }
                    // Where the prime is when the statement starts (indexing, or warming), and what it did after.
                    out.put("phaseAtStart", prime.indexed() ? "warming:" + prime.warming() : "indexing");
                    long s = System.nanoTime();
                    rendered = render(shape, built);
                    out.put("waited", ms(s));
                    out.put("doneAtStatement", prime.progress().done() + "/" + prime.progress().total());
                    out.put("indexedAtStatementEnd", prime.indexed());
                    prime.await();
                    out.put("primeEnded", ms(p));
                    out.put("state", prime.progress().state());
                    out.put("warming", prime.warming());
                    out.put("indexed", prime.indexed());
                }
                default -> throw new IllegalArgumentException(mode);
            }
            long s = System.nanoTime();
            render(shape, built);
            out.put("second", ms(s));
            System.out.println("CLICHECK index " + shapeName + " " + mode + " " + out + " rows=" + rendered.lines().count() + " hash="
                    + Integer.toHexString(rendered.hashCode()));
        }
    }

    // ---- several scans priming at once ----

    /**
     * Every scan, as the TUI's {@code TuiScans} loads them: one loader thread loads each in turn (with
     * {@code Queries.warmUp()}), and hands its default prime to a pool of {@code pool} threads (1: a single sequential
     * indexer). The moment {@code first} is {@code ready} (its prime {@code DONE}), the main thread runs the shape on
     * it, while the others may still prime. Reports each scan's load end and ready time from the start, the shape's
     * first and second time, the time to all ready, the process's CPU time, and the peak RSS ({@code VmHWM}).
     */
    private static void parallel(String firstProject, int pool, String shapeName) throws Exception {
        List<Projects.Project> all = scans();
        String first = scanName(firstProject);
        Projects.Project measured = all.stream().filter(project -> project.name().equals(first)).findFirst()
                .orElseThrow(() -> new IllegalArgumentException("--project=" + firstProject + " is not one of the scans " + all.stream().map(Projects.Project::name).toList()));
        String shape = CliIndexCheck.shape(shapeName, measured);
        long t0 = System.nanoTime();
        long cpu0 = cpu();
        Map<String, Object> out = new LinkedHashMap<>();
        Map<String, Scans.Built> scans = new java.util.concurrent.ConcurrentHashMap<>();
        Map<String, Prime> primes = new java.util.concurrent.ConcurrentHashMap<>();
        Map<String, Double> loaded = new java.util.concurrent.ConcurrentSkipListMap<>();
        Map<String, Double> ready = new java.util.concurrent.ConcurrentSkipListMap<>();
        java.util.concurrent.CountDownLatch firstReady = new java.util.concurrent.CountDownLatch(1);
        java.util.concurrent.CountDownLatch allReady = new java.util.concurrent.CountDownLatch(all.size());
        java.util.concurrent.atomic.AtomicInteger running = new java.util.concurrent.atomic.AtomicInteger();
        java.util.concurrent.atomic.AtomicInteger mostAtOnce = new java.util.concurrent.atomic.AtomicInteger();
        java.util.concurrent.ExecutorService loader = java.util.concurrent.Executors.newSingleThreadExecutor();
        java.util.concurrent.ExecutorService indexer = java.util.concurrent.Executors.newFixedThreadPool(pool);
        for (Projects.Project project : all) {
            String name = project.name();
            loader.execute(() -> {
                Scans.Built built = Scans.build(project);
                Queries.warmUp();
                scans.put(name, built);
                loaded.put(name, ms(t0));
                Prime prime = Queries.prime(built.scan());
                primes.put(name, prime);
                indexer.execute(() -> {
                    mostAtOnce.accumulateAndGet(running.incrementAndGet(), Math::max);
                    try {
                        prime.run();
                    } finally {
                        running.decrementAndGet();
                    }
                    ready.put(name, ms(t0));
                    if (name.equals(first)) {
                        firstReady.countDown();
                    }
                    allReady.countDown();
                });
            });
        }
        firstReady.await();
        double firstAt = ms(t0);
        long notReady = allReady.getCount();
        long s = System.nanoTime();
        String rendered = render(shape, scans.get(first));
        out.put("first", ms(s));
        out.put("notReadyAtFirst", notReady);
        s = System.nanoTime();
        render(shape, scans.get(first));
        out.put("second", ms(s));
        allReady.await();
        out.put("allReady", ms(t0));
        out.put("cpu", Math.round((cpu() - cpu0) / 1e7) / 100.0);
        out.put("hwmMiB", hwm());
        out.put("measuredReady", firstAt);
        out.put("mostAtOnce", mostAtOnce.get());
        loader.shutdown();
        indexer.shutdown();
        for (Projects.Project project : all) {
            Prime.Progress p = primes.get(project.name()).progress();
            out.put(project.name(), "loaded " + loaded.get(project.name()) + " ready " + ready.get(project.name()) + " " + p.state() + "/" + p.warming() + "/"
                    + p.done() + "of" + p.total());
        }
        for (Scans.Built built : scans.values()) {
            Queries.release(built.scan());
            built.close();
        }
        System.out.println("CLICHECK parallel " + pool + " " + first + " " + shapeName + " " + out + " rows=" + rendered.lines().count() + " hash="
                + Integer.toHexString(rendered.hashCode()));
    }

    /** The process's CPU time, every thread, in ns. */
    private static long cpu() {
        return ((com.sun.management.OperatingSystemMXBean) java.lang.management.ManagementFactory.getOperatingSystemMXBean()).getProcessCpuTime();
    }

    /** The process's peak resident set ({@code VmHWM}), MiB. */
    private static long hwm() throws IOException {
        for (String line : Files.readAllLines(Path.of("/proc/self/status"))) {
            if (line.startsWith("VmHWM:")) {
                return Long.parseLong(line.replaceAll("[^0-9]", "")) / 1024;
            }
        }
        return -1;
    }

    private static String render(String shape, Scans.Built built) {
        return Queries.run("q", shape, built.scan()).results().stream().map(Result::render).collect(Collectors.joining("\n"));
    }

    private static double ms(long start) {
        return Math.round((System.nanoTime() - start) / 1e4) / 100.0;
    }

    // ---- reference answers ----

    /** {@link Scans#build} over a given input: what {@code bprobe}'s {@code LoadedScan.of} does. */
    private static Scans.Built build(Input input, String name) {
        Platform platform = SpringPlatform.detect(input, ClassFileTypeReferences.of(input));
        CodeIndex index = ClassFileCodeIndex.of(input);
        Scan scan = Scan.of(name, platform, new ClasspathVocabulary(platform, index), Map.of(CodeIndex.class, index));
        return new Scans.Built(input, index, scan, Map.of());
    }

    private static void reference(Path queries, Path outDir, String source, Optional<Path> jars) throws IOException {
        List<String> files;
        try (Stream<Path> list = Files.list(queries)) {
            files = list.map(path -> path.getFileName().toString()).filter(name -> name.endsWith(".query")).sorted().toList();
        }
        Library library = name -> {
            try {
                return Optional.of(Files.readString(queries.resolve(name), StandardCharsets.UTF_8));
            } catch (NoSuchFileException e) {
                return Optional.empty();
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        };
        Queries.warmUp();
        for (Projects.Project project : scans()) {
            String name = project.name();
            Path dir = outDir.resolve(name);
            Files.createDirectories(dir);
            Input input = source.equals("jar") ? Inputs.archive(jars.orElseThrow().resolve(name + ".jar")) : project.input();
            try (Scans.Built built = build(input, project.name())) {
                for (String file : files) {
                    String text = Files.readString(queries.resolve(file), StandardCharsets.UTF_8);
                    String rendered;
                    String canon;
                    try {
                        Queries.Ran ran = Queries.run(file, text, built.scan(), library);
                        rendered = ran.render(new SourceText(file, text));
                        canon = canon(ran);
                    } catch (QueryException e) {
                        rendered = "ERROR\n" + e.getMessage();
                        canon = e.problems().stream().map(problem -> "E " + problem.code() + "\n").collect(Collectors.joining());
                    }
                    Files.writeString(dir.resolve(file.replace(".query", ".txt")), rendered, StandardCharsets.UTF_8);
                    Files.writeString(dir.resolve(file.replace(".query", ".canon")), canon, StandardCharsets.UTF_8);
                }
            }
            System.out.println("CLICHECK reference " + name + " (" + source + ") " + files.size() + " files -> " + dir);
        }
    }

    /**
     * One line per warning, statement, row and diagnostic, with every field {@code bprobe}'s jsonl carries but the
     * entities' ids (those are compared between bprobe's runs): {@code W severity|code|message};
     * {@code S index|columns|types|settings|configurations|query}; {@code R index|truth|completeness|ambiguous|evidence|
     * assumptions|values}; {@code D index|severity|code|location|message}; {@code T index|rows|completeness}. A value is
     * typed: {@code ~} for UNKNOWN or null, {@code s:} a string or constant name, {@code n:} a number, {@code b:} a
     * Bool, {@code e:} an entity's rendered text, {@code [a,b]} a list. Text is escaped ({@code \\ \n \t | , [ ] ~}).
     */
    static String canon(Queries.Ran ran) {
        StringBuilder out = new StringBuilder();
        for (Problem warning : ran.warnings()) {
            out.append("W ").append(warning.severity().name().toLowerCase(Locale.ROOT)).append('|').append(warning.code()).append('|')
                    .append(escape(warning.message())).append('\n');
        }
        for (int index = 0; index < ran.results().size(); index++) {
            Result result = ran.results().get(index);
            List<Fact<?>> rows = new ArrayList<>();
            List<String> values = new ArrayList<>();
            List<String> columns;
            List<String> types;
            switch (result) {
                case Result.Table table -> {
                    columns = table.columns();
                    types = table.types().stream().map(QType::name).toList();
                    for (Fact<List<Object>> row : table.rows()) {
                        rows.add(row);
                        List<String> one = new ArrayList<>();
                        for (int c = 0; c < row.value().size(); c++) {
                            one.add(value(table.types().get(c), row.value().get(c)));
                        }
                        values.add(String.join(",", one));
                    }
                }
                case Result.Truth truth -> {
                    columns = List.of("truth");
                    types = List.of("Truth");
                    rows.add(truth.answer());
                    values.add("s:" + truth.answer().value().name());
                }
            }
            out.append("S ").append(index).append('|').append(list(columns)).append('|').append(list(types)).append('|')
                    .append(list(result.settings().entrySet().stream().map(e -> e.getKey() + "=" + e.getValue()).toList())).append('|')
                    .append(list(result.configurations().stream().map(c -> c.name() + "=" + list(c.assumptions().stream().map(Assumption::render).toList())).toList()))
                    .append('|').append(escape(result.query())).append('\n');
            for (int r = 0; r < rows.size(); r++) {
                Fact<?> fact = rows.get(r);
                out.append("R ").append(index).append('|').append(fact.truth().name()).append('|')
                        .append(fact.completeness().name().toLowerCase(Locale.ROOT)).append('|').append(fact.ambiguous()).append('|')
                        .append(list(fact.evidence().stream().map(Evidence::render).toList())).append('|')
                        .append(list(fact.assumptions().stream().map(Assumption::render).toList())).append('|').append(values.get(r)).append('\n');
            }
            for (Diagnostic diagnostic : result.diagnostics()) {
                out.append("D ").append(index).append('|').append(diagnostic.severity().name().toLowerCase(Locale.ROOT)).append('|')
                        .append(diagnostic.code()).append('|').append(escape(diagnostic.at().render())).append('|')
                        .append(escape(diagnostic.message())).append('\n');
            }
            out.append("T ").append(index).append('|').append(rows.size()).append('|').append(result.completeness().name().toLowerCase(Locale.ROOT))
                    .append('\n');
        }
        return out.toString();
    }

    private static String list(List<String> items) {
        return items.stream().map(CliCheck::escape).collect(Collectors.joining(",", "[", "]"));
    }

    /** As bprobe's jsonl types a value: by the member of the column's type it belongs to. */
    private static String value(QType<?> type, Object value) {
        if (value == null || value == Tri.UNKNOWN) {
            return "~";
        }
        QType<?> actual = UnionType.memberOf(type, value);
        return switch (actual) {
            case Prim<?> prim when value instanceof Tri tri -> tri == Tri.TRUE ? "b:true" : "b:false";
            case Prim<?> prim when value instanceof String text -> "s:" + escape(text);
            case Prim<?> prim when value instanceof Long number -> "n:" + number;
            case ListType<?> list -> ((List<?>) value).stream().map(item -> value(list.element(), item)).collect(Collectors.joining(",", "[", "]"));
            case EnumType<?> constants -> "s:" + escape(((Enum<?>) value).name());
            case EntityType<?> entity -> "e:" + escape(entity.renderObject(value));
            default -> "s:" + escape(actual.renderObject(value));
        };
    }

    static String escape(String text) {
        StringBuilder out = new StringBuilder();
        for (char c : text.toCharArray()) {
            switch (c) {
                case '\\' -> out.append("\\\\");
                case '\n' -> out.append("\\n");
                case '\t' -> out.append("\\t");
                case '|', ',', '[', ']', '~' -> out.append('\\').append(c);
                default -> out.append(c);
            }
        }
        return out.toString();
    }
}
