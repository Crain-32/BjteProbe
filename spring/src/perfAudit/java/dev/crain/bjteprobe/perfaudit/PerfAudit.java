package dev.crain.bjteprobe.perfaudit;

import dev.crain.bjteprobe.core.Scan;
import dev.crain.bjteprobe.query.eval.Plan;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.lang.management.ManagementFactory;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.SequencedSet;
import java.util.TreeMap;
import java.util.function.Supplier;
import java.util.stream.Collectors;

/**
 * The benchmark: scan cost and query timings, cold and warm, on the projects {@link Projects} names (a small
 * pure-Java project, the fixture generations, and with {@code -PperfAudit.corpus=<dir>} an external corpus). Prints
 * markdown tables to standard output and writes them to {@code build/perf-audit/results-<time>.md}; see
 * docs/performance.md.
 *
 * <pre>
 * ./gradlew :spring:perfAudit                                  every section, default repetitions
 * ./gradlew :spring:perfAudit -PperfAudit.args="--quick"       fewer repetitions and sizes, for a smoke run
 * ./gradlew :spring:perfAudit -PperfAudit.args="--sections=cold,scan --reps=20"
 * ./gradlew :spring:perfAudit -PperfAudit.corpus=../corpus     the fixtures and every .classpath file in ../corpus
 *                                                              (relative to the repository root)
 * </pre>
 *
 * Options: {@code --sections=env,cold,scan,queries,synthetic,memo,heap,profile} (default all); {@code --reps=N} warm
 * repetitions after {@code --warmup=N}; {@code --cold-runs=N} JVMs per cold measurement; {@code --cold-warm=start} or
 * {@code background} to call {@code Queries.warmUp()} before the scan or beside it (default {@code none});
 * {@code --scan-reps=N}; {@code --limit=N} the most binding combinations a shape may visit before it is skipped
 * (estimated from row counts); {@code --sizes=10,100,...} the synthetic series; {@code --projects=a,b} to restrict the
 * projects.
 */
public final class PerfAudit {
    private final Map<String, String> options = new LinkedHashMap<>();
    private final StringBuilder report = new StringBuilder();

    private PerfAudit(String[] args) {
        for (String arg : args) {
            String[] parts = arg.replaceFirst("^--", "").split("=", 2);
            options.put(parts[0], parts.length > 1 ? parts[1] : "true");
        }
    }

    public static void main(String[] args) throws IOException {
        new PerfAudit(args).run();
    }

    private boolean quick() {
        return options.containsKey("quick");
    }

    private int option(String name, int normal, int quick) {
        return Optional.ofNullable(options.get(name)).map(Integer::parseInt).orElse(quick() ? quick : normal);
    }

    private boolean section(String name) {
        return !options.containsKey("sections") || Arrays.asList(options.get("sections").split(",")).contains(name);
    }

    private List<String> projects() {
        List<String> all = new ArrayList<>(List.of("small", "fixture:boot-2.7", "fixture:boot-3.5", "fixture:boot-4.2"));
        Projects.corpusNames().forEach(name -> all.add("corpus:" + name));
        if (Projects.corpusNames().size() > 1) {
            all.add("corpus:all");
        }
        if (options.containsKey("projects")) {
            List<String> chosen = Arrays.asList(options.get("projects").split(","));
            all.removeIf(project -> !chosen.contains(project));
        }
        return all;
    }

    private void out(String text) {
        System.out.print(text);
        System.out.flush();
        report.append(text);
    }

    private void line(String text) {
        out(text + "\n");
    }

    private void run() throws IOException {
        Instant started = Instant.now();
        line("# BjteProbe performance: harness results");
        line("");
        line("Run " + DateTimeFormatter.ISO_INSTANT.format(started) + ", options " + options + ".");
        line("");
        if (section("env")) {
            environment();
        }
        if (section("cold")) {
            cold();
        }
        if (section("scan")) {
            scans();
        }
        if (section("queries")) {
            queries();
        }
        if (section("synthetic")) {
            synthetic();
        }
        if (section("memo")) {
            memo();
        }
        if (section("heap")) {
            heap();
        }
        if (section("profile")) {
            profiles();
        }
        line("Finished in " + Measure.num((Instant.now().toEpochMilli() - started.toEpochMilli()) / 1000.0) + " s.");
        Path file = Projects.out().resolve("results-" + DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss").withZone(ZoneOffset.UTC).format(started) + ".md");
        Files.createDirectories(file.getParent());
        Files.writeString(file, report);
        System.out.println("Written to " + file);
    }

    // ---- environment ----

    private void environment() {
        line("## Environment");
        line("");
        Runtime runtime = Runtime.getRuntime();
        String cpu = read("/proc/cpuinfo").lines().filter(l -> l.startsWith("model name")).findFirst().map(l -> l.substring(l.indexOf(':') + 2)).orElse("?");
        String memory = read("/proc/meminfo").lines().filter(l -> l.startsWith("MemTotal")).findFirst().orElse("?");
        line("- CPU: " + cpu + ", " + runtime.availableProcessors() + " processors");
        line("- " + memory.replaceAll("\\s+", " "));
        line("- Load average at start: " + read("/proc/loadavg").strip());
        line("- JDK: " + System.getProperty("java.vm.name") + " " + System.getProperty("java.runtime.version"));
        line("- JVM flags: " + String.join(" ", ManagementFactory.getRuntimeMXBean().getInputArguments().stream()
                .filter(arg -> arg.startsWith("-X") || arg.startsWith("-XX")).toList()) + "; max heap " + Measure.bytes(runtime.maxMemory()));
        line("- GC: " + ManagementFactory.getGarbageCollectorMXBeans().stream().map(java.lang.management.GarbageCollectorMXBean::getName)
                .collect(Collectors.joining(", ")));
        line("");
    }

    private static String read(String file) {
        try {
            return Files.readString(Path.of(file));
        } catch (IOException e) {
            return "?";
        }
    }

    // ---- 1. cold ----

    /** The cold query per project: a code query for the small project, a spring one for the others. */
    private static String coldShape(Projects.Project project) {
        return project.spring() ? "bean-has" : "filter";
    }

    private void cold() {
        int runs = option("cold-runs", 5, 2);
        line("## 1. Cold path: a fresh JVM per run, first scan and first query");
        line("");
        line("Each row is the median of " + runs + " JVMs (min–max in brackets for the total). JVM start-up (to `main`) is left out of "
                + "the phases and shown apart. Shapes: `filter` (`from method m where m.params == 0 select m, m.owner`) for the small "
                + "project, `bean-has` (`from bean b where b.class has @RestController select b.name`) for the rest. `evaluate` includes "
                + "extracting the relations the query reads (and what they read). `total` is the sum of the phases; `wall` is the time "
                + "from `main` to the rendered result, which also counts what runs between phases (loading the harness's own classes).");
        line("");
        String warm = options.getOrDefault("cold-warm", "none");
        if (!warm.equals("none")) {
            line("`Queries.warmUp()` runs " + (warm.equals("start") ? "before the scan is built (`warm-up` is its time)"
                    : "on a thread of its own while the scan is built (`warm-up` is the time the query waits for it)") + ".");
            line("");
        }
        line("| project | mode | warm-up | input | platform | index | scan | parse / build | document | check | evaluate | render | total | wall | JVM start | rows |");
        line("|---|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|");
        for (String name : projects()) {
            Projects.Project project = Projects.named(name);
            for (String mode : List.of("text", "java")) {
                Map<String, List<Double>> phases = new LinkedHashMap<>();
                List<Double> jvm = new ArrayList<>();
                List<Double> wall = new ArrayList<>();
                List<Double> totals = new ArrayList<>();
                for (int i = 0; i < runs; i++) {
                    Map<String, Double> one = coldRun(name, coldShape(project), mode, warm);
                    jvm.add(one.remove("jvm"));
                    wall.add(one.remove("wall"));
                    double rows = one.remove("rows");
                    phases.computeIfAbsent("rows", k -> new ArrayList<>()).add(rows);
                    double total = one.entrySet().stream().filter(e -> !e.getKey().equals("print")).mapToDouble(Map.Entry::getValue).sum();
                    totals.add(total);
                    one.forEach((phase, ms) -> phases.computeIfAbsent(phase, k -> new ArrayList<>()).add(ms));
                }
                java.util.function.Function<String, String> med = phase -> phases.containsKey(phase)
                        ? Measure.ms(Measure.median(phases.get(phase).stream().mapToDouble(Double::doubleValue).toArray())) : "–";
                String first = mode.equals("text") ? med.apply("parse") : med.apply("build");
                Measure.Stats total = Measure.Stats.ofMillis(totals);
                line("| " + name + " | " + mode + " | " + med.apply("warmUp") + " | " + med.apply("input") + " | " + med.apply("platform") + " | " + med.apply("index") + " | "
                        + med.apply("scan") + " | " + first + " | " + med.apply("document") + " | " + med.apply("check") + " | " + med.apply("evaluate")
                        + " | " + med.apply("render") + " | **" + Measure.ms(total.medianMs()) + "** (" + Measure.num(total.minMs()) + "–"
                        + Measure.num(total.maxMs()) + ") | " + Measure.ms(Measure.median(wall.stream().mapToDouble(Double::doubleValue).toArray()))
                        + " | " + Measure.ms(Measure.median(jvm.stream().mapToDouble(Double::doubleValue).toArray()))
                        + " | " + (int) Measure.median(phases.get("rows").stream().mapToDouble(Double::doubleValue).toArray()) + " |");
            }
        }
        line("");
    }

    /** Runs {@link ColdProbe} in a new JVM with this JVM's class path and flags; phases in milliseconds. */
    private static Map<String, Double> coldRun(String project, String shape, String mode, String warm) {
        List<String> command = new ArrayList<>();
        command.add(Path.of(System.getProperty("java.home"), "bin", "java").toString());
        ManagementFactory.getRuntimeMXBean().getInputArguments().stream()
                .filter(arg -> arg.startsWith("-X") || arg.startsWith("-D")).forEach(command::add);
        command.add("-cp");
        command.add(System.getProperty("java.class.path"));
        command.add(ColdProbe.class.getName());
        command.add(project);
        command.add(shape);
        command.add(mode);
        command.add(warm);
        try {
            Process process = new ProcessBuilder(command).redirectErrorStream(true).start();
            String last = null;
            StringBuilder all = new StringBuilder();
            try (BufferedReader reader = new BufferedReader(new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    all.append(line).append('\n');
                    if (line.startsWith("COLD ")) {
                        last = line;
                    }
                }
            }
            if (process.waitFor() != 0 || last == null) {
                throw new IllegalStateException("Cold run failed: " + command + "\n" + all);
            }
            Map<String, Double> phases = new LinkedHashMap<>();
            for (String part : last.substring(5).split(" ")) {
                String[] kv = part.split("=");
                if (kv[0].equals("jvm")) {
                    phases.put("jvm", Double.parseDouble(kv[1]));
                } else if (kv[0].equals("wall")) {
                    phases.put("wall", Long.parseLong(kv[1]) / 1e6);
                } else if (kv[0].equals("rows")) {
                    phases.put("rows", Double.parseDouble(kv[1].split("/")[0]));
                } else {
                    phases.put(kv[0], Long.parseLong(kv[1].split("/")[0]) / 1e6);
                }
            }
            return phases;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }

    // ---- 2. scans ----

    private void scans() {
        int reps = option("scan-reps", 5, 2);
        line("## 2. Scans in a warm JVM: building a scan and extracting every relation");
        line("");
        line("A fresh scan per repetition (" + reps + ", after one discarded warm-up), in one JVM that has already run the engine: "
                + "what a REPL pays to load or reload a service. `extract` reads every relation the project has (code built-in; "
                + "plus the spring domain's for Spring projects), default settings, no assumptions. Median (min–max); heap in section 7.");
        line("");
        line("| project | app classes | jars | classes on classpath | input | platform | index | scan | extract | **total** | alloc (extract) |");
        line("|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|");
        Map<String, Map<String, Integer>> rowsByProject = new LinkedHashMap<>();
        Map<String, Map<String, List<Scans.StrategyTime>>> strategiesByProject = new LinkedHashMap<>();
        for (String name : projects()) {
            Projects.Project project = Projects.named(name);
            Map<String, List<Measure.Sample>> phases = new LinkedHashMap<>();
            Map<String, List<Scans.StrategyTime>> strategies = new TreeMap<>();
            Map<String, Integer> rows = Map.of();
            int appClasses = 0;
            int classes = 0;
            for (int i = 0; i <= reps; i++) {
                try (Scans.Built built = Scans.build(project)) {
                    Scans.Extraction extraction = Scans.extractAll(built.scan(), Scans.relations(project));
                    if (i == 0) {
                        continue;
                    }
                    built.phases().forEach((phase, sample) -> phases.computeIfAbsent(phase, k -> new ArrayList<>()).add(sample));
                    phases.computeIfAbsent("extract", k -> new ArrayList<>()).add(extraction.total());
                    extraction.strategies().forEach((id, time) -> strategies.computeIfAbsent(id, k -> new ArrayList<>()).add(time));
                    rows = extraction.rows();
                    appClasses = built.index().applicationTypes().size();
                    classes = built.index().classes().size();
                }
            }
            List<Measure.Sample> totals = new ArrayList<>();
            for (int i = 0; i < reps; i++) {
                int at = i;
                totals.add(phases.values().stream().map(list -> list.get(at)).reduce(new Measure.Sample(0, 0), Measure.Sample::plus));
            }
            line("| " + name + " | " + appClasses + " | " + project.libraries().size() + " | " + classes + " | " + range(phases.get("input")) + " | "
                    + range(phases.get("platform")) + " | " + range(phases.get("index")) + " | " + range(phases.get("scan")) + " | "
                    + range(phases.get("extract")) + " | **" + range(totals) + "** | " + Measure.Stats.of(phases.get("extract")).alloc() + " |");
            rowsByProject.put(name, rows);
            strategiesByProject.put(name, strategies);
        }
        line("");
        line("Rows per relation:");
        line("");
        SequencedSet<String> relations = new LinkedHashSet<>();
        rowsByProject.values().forEach(rows -> relations.addAll(rows.keySet()));
        line("| relation | " + String.join(" | ", rowsByProject.keySet()) + " |");
        line("|---|" + "---:|".repeat(rowsByProject.size()));
        for (String relation : relations) {
            line("| " + relation + " | " + rowsByProject.values().stream().map(rows -> rows.containsKey(relation) ? String.valueOf(rows.get(relation)) : "–")
                    .collect(Collectors.joining(" | ")) + " |");
        }
        line("");
        line("Each strategy's own time (median ms, excluding the strategies it read while running; `×n` when it ran more than once "
                + "per scan, once per value of a setting it depends on):");
        line("");
        SequencedSet<String> ids = new LinkedHashSet<>();
        strategiesByProject.values().forEach(strategies -> ids.addAll(strategies.keySet()));
        line("| strategy | " + String.join(" | ", strategiesByProject.keySet()) + " |");
        line("|---|" + "---:|".repeat(strategiesByProject.size()));
        for (String id : ids) {
            line("| " + id + " | " + strategiesByProject.values().stream().map(strategies -> {
                List<Scans.StrategyTime> times = strategies.get(id);
                if (times == null) {
                    return "–";
                }
                double ms = Measure.median(times.stream().mapToDouble(time -> time.exclusiveNanos() / 1e6).toArray());
                int runs = times.getFirst().runs();
                return Measure.num(ms) + (runs > 1 ? " ×" + runs : "");
            }).collect(Collectors.joining(" | ")) + " |");
        }
        line("");
    }

    private static String range(List<Measure.Sample> samples) {
        Measure.Stats stats = Measure.Stats.of(samples);
        return Measure.ms(stats.medianMs()) + " (" + Measure.num(stats.minMs()) + "–" + Measure.num(stats.maxMs()) + ")";
    }

    // ---- 3. query shapes ----

    /** Warm statistics for one shape on one scan, in one mode. */
    private record ShapeRun(Map<String, Measure.Stats> phases, Measure.Stats total, QueryRun.Ran last) {
    }

    private ShapeRun repeat(Supplier<QueryRun.Ran> run) {
        QueryRun.Ran first = run.get();
        double firstMs = first.total().nanos() / 1e6;
        int warmup = firstMs > 3000 ? 0 : firstMs > 300 ? 1 : option("warmup", 5, 2);
        int reps = firstMs > 3000 ? 3 : firstMs > 300 ? 5 : option("reps", 15, 5);
        for (int i = 0; i < warmup; i++) {
            run.get();
        }
        Map<String, List<Measure.Sample>> phases = new LinkedHashMap<>();
        List<Measure.Sample> totals = new ArrayList<>();
        QueryRun.Ran last = first;
        for (int i = 0; i < reps; i++) {
            last = run.get();
            last.phases().forEach((phase, sample) -> phases.computeIfAbsent(phase, k -> new ArrayList<>()).add(sample));
            totals.add(last.total());
        }
        Map<String, Measure.Stats> stats = new LinkedHashMap<>();
        phases.forEach((phase, samples) -> stats.put(phase, Measure.Stats.of(samples)));
        return new ShapeRun(stats, Measure.Stats.of(totals), last);
    }

    private static String phase(ShapeRun run, String phase) {
        return run == null || !run.phases().containsKey(phase) ? "–" : Measure.ms(run.phases().get(phase).medianMs());
    }

    private void queries() {
        double limit = Double.parseDouble(options.getOrDefault("limit", "3e7"));
        line("## 3. Query shapes, text and Java DSL, on a warm scan");
        line("");
        line("One scan per project with every relation already extracted, so `evaluate` is the evaluator's own work (plus any "
                + "function's first computation, which is memoised per scan). Each cell is the median of up to " + option("reps", 15, 5)
                + " runs after warm-up (fewer for slow shapes); `total` excludes `print`. `combinations` estimates the binding "
                + "combinations the nested loop visits, from row counts; a shape estimated above " + Measure.num(limit)
                + " is skipped. `plan` compares the checked plans (`=` equal, `≠` different); `result` the rendered results.");
        line("");
        for (String name : projects()) {
            Projects.Project project = Projects.named(name);
            try (Scans.Built built = Scans.build(project)) {
                Map<String, Integer> rows = Scans.extractAll(built.scan(), Scans.relations(project)).rows();
                line("### " + name);
                line("");
                line("| shape | combinations | rows | text total (p10–p90) | parse | check | evaluate | render | alloc | Java total (p10–p90) | build | document | print | check | evaluate | alloc | plan | result |");
                line("|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|:-:|:-:|");
                for (Shapes.Shape shape : Shapes.ALL) {
                    if (!shape.applies().test(project)) {
                        continue;
                    }
                    double combinations = shape.combinations().applyAsDouble(rows);
                    if (combinations > limit) {
                        line("| " + shape.id() + " | " + Measure.num(combinations) + " | skipped: over the limit |||||||||||||||");
                        continue;
                    }
                    String text = shape.text().apply(project);
                    Scan scan = built.scan();
                    ShapeRun textRun;
                    try {
                        textRun = repeat(() -> QueryRun.text(text, scan));
                    } catch (RuntimeException failed) {
                        line("| " + shape.id() + " | " + Measure.num(combinations) + " | failed: " + failed.getMessage().lines().findFirst().orElse("")
                                + " |||||||||||||||");
                        continue;
                    }
                    ShapeRun javaRun = shape.java().map(java -> repeat(() -> QueryRun.java(() -> java.apply(project), scan))).orElse(null);
                    String plan = javaRun == null ? "n/a" : samePlan(textRun.last().statements(), javaRun.last().statements());
                    String result = javaRun == null ? "n/a" : sameResult(textRun.last().rendered(), javaRun.last().rendered());
                    line("| " + shape.id() + " | " + Measure.num(combinations) + " | " + textRun.last().rows() + " | **" + textRun.total().render() + "** | "
                            + phase(textRun, "parse") + " | " + phase(textRun, "check") + " | " + phase(textRun, "evaluate") + " | " + phase(textRun, "render")
                            + " | " + Measure.bytes(textRun.total().medianBytes()) + " | "
                            + (javaRun == null ? "n/a" : "**" + javaRun.total().render() + "**") + " | " + phase(javaRun, "build") + " | "
                            + phase(javaRun, "document") + " | " + phase(javaRun, "print") + " | " + phase(javaRun, "check") + " | "
                            + phase(javaRun, "evaluate") + " | " + (javaRun == null ? "–" : Measure.bytes(javaRun.total().medianBytes())) + " | " + plan
                            + " | " + result + " |");
                }
                line("");
            }
        }
    }

    /** {@code =} when text and Java check to equal plans; {@code =q} when only the queries are equal (not the echoed text). */
    private static String samePlan(List<Plan.Statement> text, List<Plan.Statement> java) {
        if (text.equals(java)) {
            return "=";
        }
        if (text.size() == java.size() && text.getLast().query().equals(java.getLast().query())) {
            return "=q";
        }
        return "≠";
    }

    private static String sameResult(List<String> text, List<String> java) {
        if (text.getLast().equals(java.getLast())) {
            return "=";
        }
        String a = text.getLast().substring(text.getLast().indexOf('\n') + 1);
        String b = java.getLast().substring(java.getLast().indexOf('\n') + 1);
        return a.equals(b) ? "=rows" : "≠";
    }

    // ---- 4. synthetic series ----

    private void synthetic() {
        double limit = Double.parseDouble(options.getOrDefault("limit", "3e7"));
        List<Integer> sizes = Arrays.stream(options.getOrDefault("sizes", quick() ? "10,100,1000" : "10,100,1000,10000,30000").split(","))
                .map(Integer::parseInt).toList();
        List<String> shapes = List.of("scan", "filter", "grouped", "ordered", "exists-false", "join2", "join2-sel", "def-rows", "subquery",
                "not-exists", "join3-sel");
        line("## 4. Synthetic scaling series: the code built-in");
        line("");
        line("N generated classes (3 fields, a constructor and 5 methods each; every 5th class and 10th method annotated), compiled "
                + "with javac once and scanned without libraries. Scan columns are one fresh scan (median of 3 for N ≤ 1000); "
                + "query columns are warm medians of the text form, end to end. `–` is skipped: estimated over " + Measure.num(limit)
                + " combinations. The last column is the evaluator's cost per binding combination for `join2` (evaluate ÷ types × methods).");
        line("");
        line("| N | types | methods | fields | input+index | extract code | " + String.join(" | ", shapes) + " | ns per combination (join2) |");
        line("|---:|---:|---:|---:|---:|---:|" + "---:|".repeat(shapes.size()) + "---:|");
        for (int n : sizes) {
            Measure.Timed<Projects.Project> generated = Measure.time(() -> Projects.synthetic(n));
            Projects.Project project = generated.value();
            int scanReps = n <= 1000 ? 3 : 1;
            List<Measure.Sample> indexing = new ArrayList<>();
            List<Measure.Sample> extracting = new ArrayList<>();
            Map<String, Integer> rows = Map.of();
            Scans.Built kept = null;
            for (int i = 0; i < scanReps; i++) {
                Scans.Built built = Scans.build(project);
                Scans.Extraction extraction = Scans.extractAll(built.scan(), Scans.CODE);
                indexing.add(built.phases().values().stream().reduce(new Measure.Sample(0, 0), Measure.Sample::plus));
                extracting.add(extraction.total());
                rows = extraction.rows();
                if (kept != null) {
                    kept.close();
                }
                kept = built;
            }
            StringBuilder row = new StringBuilder("| " + n + " | " + rows.get("type") + " | " + rows.get("method") + " | " + rows.get("field") + " | "
                    + Measure.ms(Measure.Stats.of(indexing).medianMs()) + " | " + Measure.ms(Measure.Stats.of(extracting).medianMs()) + " | ");
            String perCombination = "–";
            for (String id : shapes) {
                Shapes.Shape shape = Shapes.named(id).orElseThrow();
                double combinations = shape.combinations().applyAsDouble(rows);
                if (combinations > limit) {
                    row.append("– | ");
                    continue;
                }
                Scan scan = kept.scan();
                ShapeRun run = repeat(() -> QueryRun.text(shape.text().apply(project), scan));
                row.append(Measure.ms(run.total().medianMs())).append(" | ");
                if (id.equals("join2")) {
                    perCombination = Measure.num(run.phases().get("evaluate").medianMs() * 1e6 / combinations);
                }
            }
            line(row.append(perCombination).append(" |").toString());
            kept.close();
        }
        line("");
    }

    // ---- 5. memoisation ----

    private void memo() {
        line("## 5. What is computed once, and what again");
        line("");
        line("Each line runs a statement twice on one scan (facts already extracted unless said otherwise) and reports both "
                + "evaluations, or compares two statements that visit the same combinations.");
        line("");
        line("| project | what | first | second | note |");
        line("|---|---|---:|---:|---|");
        for (String name : projects()) {
            Projects.Project project = Projects.named(name);
            try (Scans.Built built = Scans.build(project)) {
                Scan scan = built.scan();
                // The first statement on a fresh scan: extraction of what it reads, then the same statement again.
                String first = project.spring() ? Shapes.named("bean-has").orElseThrow().text().apply(project) : "from method m select m";
                QueryRun.Ran a = QueryRun.text(first, scan);
                QueryRun.Ran b = QueryRun.text(first, scan);
                line("| " + name + " | first statement on a fresh scan, then again | " + ms(a, "evaluate") + " | " + ms(b, "evaluate")
                        + " | relations are extracted once per scan and settings value |");
                QueryRun.Ran scopeAll = QueryRun.text("with scope All { exists type t where t.name == \"no.Such\" }", scan);
                QueryRun.Ran scopeAgain = QueryRun.text("with scope All { exists type t where t.name == \"no.Such\" }", scan);
                line("| " + name + " | `type` under `scope All` (every class on the classpath), then again | " + ms(scopeAll, "evaluate") + " | "
                        + ms(scopeAgain, "evaluate") + " | another value of `scope`: extracted again, once |");
                if (project.spring()) {
                    Scans.extractAll(scan, Scans.relations(project));
                    if (project.anchors().flowSubject().isPresent()) {
                        String flow = Shapes.named("flow").orElseThrow().text().apply(project);
                        QueryRun.Ran f1 = QueryRun.text(flow, scan);
                        QueryRun.Ran f2 = QueryRun.text(flow, scan);
                        QueryRun.Ran f3 = QueryRun.text(flow.replaceFirst("with domain spring \\{", "with domain spring, ignoreDeadCode {"), scan);
                        line("| " + name + " | `flow` (" + f1.rows() + " rows), then again | " + ms(f1, "evaluate") + " | " + ms(f2, "evaluate")
                                + " | the flow search is memoised per scan, version context, assumptions and ignoreDeadCode; ignoreDeadCode: " + ms(f3, "evaluate") + " |");
                    }
                    String order = Shapes.named("bean-order").orElseThrow().text().apply(project);
                    QueryRun.Ran o1 = QueryRun.text(order, scan);
                    QueryRun.Ran o2 = QueryRun.text(order, scan);
                    line("| " + name + " | `orderedBy priorityOrdered(b) then order(b)`, then again | " + ms(o1, "evaluate") + " | " + ms(o2, "evaluate")
                            + " | getOrder is memoised per class; the rest per row, each time |");
                    String assuming = "with domain spring {\nfrom bean b where enabled(b) select b.name assuming profiles(\"prod\")\n}";
                    QueryRun.Ran p1 = QueryRun.text(assuming, scan);
                    QueryRun.Ran p2 = QueryRun.text(assuming, scan);
                    line("| " + name + " | `enabled(b)` assuming profiles(\"prod\"), then again | " + ms(p1, "evaluate") + " | " + ms(p2, "evaluate")
                            + " | an assumption is a version context only for version(); profiles reuse the scan's facts |");
                    String version = "with domain spring {\nfrom bean b select b.name assuming version(\"spring-boot\", \"3.2.0\")\n}";
                    QueryRun.Ran v1 = QueryRun.text(version, scan);
                    QueryRun.Ran v2 = QueryRun.text(version, scan);
                    line("| " + name + " | `bean` assuming version(\"spring-boot\", \"3.2.0\"), then again | " + ms(v1, "evaluate") + " | " + ms(v2, "evaluate")
                            + " | a new version context: a FactStore of its own, extracted again, once |");
                }
                if (!project.spring() || name.equals("fixture:boot-4.2")) {
                    Scans.extractAll(scan, Scans.CODE);
                    ShapeRun join = repeat(() -> QueryRun.text(Shapes.named("join2").orElseThrow().text().apply(project), scan));
                    ShapeRun def = repeat(() -> QueryRun.text(Shapes.named("def-rows").orElseThrow().text().apply(project), scan));
                    ShapeRun sub = repeat(() -> QueryRun.text(Shapes.named("subquery").orElseThrow().text().apply(project), scan));
                    line("| " + name + " | `join2` vs `def-rows` (same combinations: the definition's body runs once per type) | "
                            + phase(join, "evaluate") + " | " + phase(def, "evaluate") + " | definitions are not memoised: a call per outer row |");
                    line("| " + name + " | `join2` vs `subquery` (uncorrelated: same rows for every type) | " + phase(join, "evaluate") + " | "
                            + phase(sub, "evaluate") + " | a subquery binding is re-run per outer row, even uncorrelated |");
                }
            }
        }
        line("");
    }

    private static String ms(QueryRun.Ran ran, String phase) {
        return Measure.ms(ran.phases().get(phase).nanos() / 1e6);
    }

    // ---- heap: what a scan keeps, and whether a dropped one is released ----

    private void heap() {
        line("## 7. Heap: what a scan retains, and whether reloading releases it");
        line("");
        line("For each project: the heap in use after a full GC (`base`, with the evaluator cache expunged); with the scan built "
                + "and every relation extracted, still reachable (`with scan`); after dropping it (`dropped`); and after the next "
                + "`Evaluator.of` call on another scan, which expunges the evaluator cache's stale entry (`expunged`). Then the "
                + "heap (expunged) after each of 5 build-extract-drop cycles: a REPL that reloads a service needs it flat.");
        line("");
        line("| project | base | with scan | retained by scan | dropped | expunged | after each of 5 reloads |");
        line("|---|---:|---:|---:|---:|---:|---|");
        for (String name : projects()) {
            Projects.Project project = Projects.named(name);
            long base = expunged();
            long with;
            try (Scans.Built built = Scans.build(project)) {
                Scans.extractAll(built.scan(), Scans.relations(project));
                with = Measure.retainedHeap();
                java.lang.ref.Reference.reachabilityFence(built);
            }
            long dropped = Measure.retainedHeap();
            long expunged = expunged();
            List<String> reloads = new ArrayList<>();
            for (int i = 0; i < 5; i++) {
                reload(project);
                reloads.add(Measure.bytes(expunged()));
            }
            line("| " + name + " | " + Measure.bytes(base) + " | " + Measure.bytes(with) + " | **" + Measure.bytes(with - base) + "** | "
                    + Measure.bytes(dropped) + " | " + Measure.bytes(expunged) + " | " + String.join(", ", reloads) + " |");
        }
        line("");
    }

    /** Builds a scan and extracts it, in a frame of its own, so nothing on the caller's stack keeps the scan. */
    private static void reload(Projects.Project project) {
        try (Scans.Built built = Scans.build(project)) {
            Scans.extractAll(built.scan(), Scans.relations(project));
        }
    }

    /** The heap after a full GC, after an {@code Evaluator.of} call that lets the evaluator cache drop collected scans' entries. */
    private static long expunged() {
        Measure.retainedHeap();
        Scan dummy = Scan.of("expunge", null, null, Map.of());
        dev.crain.bjteprobe.query.eval.Evaluator.of(dummy);
        java.lang.ref.Reference.reachabilityFence(dummy);
        return Measure.retainedHeap();
    }

    // ---- 6. profiles ----

    private void profiles() {
        line("## 6. Profiles of the worst cases");
        line("");
        List<String> corpus = Projects.corpusNames();
        String big = corpus.isEmpty() ? "fixture:boot-4.2" : "corpus:" + corpus.getFirst();
        Projects.Project project = Projects.named(big);
        line(Profiler.profile("extract-" + big, () -> {
            for (int i = 0; i < 10; i++) {
                try (Scans.Built built = Scans.build(project)) {
                    Scans.extractAll(built.scan(), Scans.relations(project));
                }
            }
        }));
        Projects.Project synthetic = Projects.synthetic(1000);
        try (Scans.Built built = Scans.build(synthetic)) {
            Scans.extractAll(built.scan(), Scans.CODE);
            String join = Shapes.named("join2").orElseThrow().text().apply(synthetic);
            line(Profiler.profile("join2-synthetic-1000", () -> {
                for (int i = 0; i < 5; i++) {
                    QueryRun.text(join, built.scan());
                }
            }));
            String notExists = Shapes.named("not-exists").orElseThrow().text().apply(synthetic);
            line(Profiler.profile("not-exists-synthetic-1000", () -> {
                for (int i = 0; i < 5; i++) {
                    QueryRun.text(notExists, built.scan());
                }
            }));
        }
        try (Scans.Built built = Scans.build(project)) {
            Scans.extractAll(built.scan(), Scans.relations(project));
            String join3 = Shapes.named("bean-join3").orElseThrow().text().apply(project);
            line(Profiler.profile("bean-join3-" + big, () -> {
                for (int i = 0; i < 100; i++) {
                    QueryRun.text(join3, built.scan());
                }
            }));
            String has = Shapes.named("bean-has").orElseThrow().text().apply(project);
            line(Profiler.profile("check-and-run-bean-has-" + big, () -> {
                for (int i = 0; i < 2000; i++) {
                    QueryRun.text(has, built.scan());
                }
            }));
            Shapes.Shape hasShape = Shapes.named("bean-has").orElseThrow();
            line(Profiler.profile("java-bean-has-" + big, () -> {
                for (int i = 0; i < 2000; i++) {
                    QueryRun.java(() -> hasShape.java().orElseThrow().apply(project), built.scan());
                }
            }));
        }
    }
}
