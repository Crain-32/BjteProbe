package dev.crain.bjteprobe.perfaudit;

import dev.crain.bjteprobe.core.Cancellation;
import dev.crain.bjteprobe.query.Queries;
import dev.crain.bjteprobe.query.eval.Checker;
import dev.crain.bjteprobe.query.eval.Evaluator;
import dev.crain.bjteprobe.query.eval.Plan;
import dev.crain.bjteprobe.query.eval.Result;
import dev.crain.bjteprobe.query.schema.Schema;
import dev.crain.bjteprobe.query.text.Library;
import dev.crain.bjteprobe.query.text.Parsed;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Random;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.locks.LockSupport;

/**
 * Cancellation, measured. The cases: every shipped query file on each fixture generation, and on each scan of the
 * corpus ({@code -PperfAudit.corpus=}) its security files and the slow shapes (the first {@code targets(c)} and
 * {@code m.callers}, the joins). Modes:
 * <ul>
 * <li>{@code ttc [seed]}: each statement, cold in file order, is interrupted at a moment drawn uniformly from its
 * uncancelled time, and the time from the interrupt to the call's end is its time to cancel;</li>
 * <li>{@code gaps}: the longest stretch between two check sites in every statement (the worst time to cancel each
 * can have), and where it ended (needs the test build's timing, switched on here);</li>
 * <li>{@code worst-ttc} and {@code worst-gaps}: the same on the heaviest cases, the whole classpath read by the code
 * relations ({@code scope All}) and the first {@code targets(c)} over every call site, on {@code --project=} (default:
 * the corpus as one scan, or the newest fixture generation);</li>
 * <li>{@code answers <points> [seed]}: time to cancel at {@code points} random moments of every statement, and the gate:
 * the answer after a cancel (the statement run again on the same evaluator) equals a fresh, uncancelled run's;</li>
 * <li>{@code checks}: how many check sites each case's statements pass, cold and warm (the test build's counter), and
 * {@code checkcost}: one check's cost with no cancel, for the checks' share of the time.</li>
 * </ul>
 * {@code --projects=} limits the cases to some projects. {@code ./gradlew :spring:perfAudit
 * -PperfAudit.main=dev.crain.bjteprobe.perfaudit.CancelLatency -PperfAudit.args="ttc 1"}.
 */
public final class CancelLatency {
    private CancelLatency() {
    }

    static final Path QUERIES = QueryFiles.QUERIES;
    static final Library LIBRARY = QueryFiles.library(QUERIES);

    static String read(Path path) {
        try {
            return Files.readString(path);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    static List<String> files() {
        return QueryFiles.files(QUERIES);
    }

    static List<Plan.Statement> statements(String name, String text, Scans.Built built) {
        Parsed parsed = Queries.parse(name, text);
        if (parsed.hasErrors()) {
            return List.of();
        }
        Checker.Checked checked = Queries.check(parsed, Schema.installed(), Optional.of(built.scan()), LIBRARY);
        return checked.hasErrors() ? List.of() : checked.statements();
    }

    /** The slow shapes on a corpus scan: the first targets(c) and m.callers, the joins. */
    static List<String> shapes(Projects.Project project) {
        return List.of(
                "with domain spring { from method m, m.calls c select targets(c) }",
                "with domain spring { from method m, m.callers c where m.owner.simpleName == \"" + project.anchors().simpleName() + "\" select m, c }",
                "from type t, method m, field f where m.owner == t and f.owner == t select t, m, f",
                "with domain spring { from bean b, injection i, bean c where i.bean == b and c.type == i.type select b.name, c.name }",
                "from method m, method n where m.name == n.name and m != n select m, n");
    }

    static final List<String> CORPUS_FILES = List.of("security-findings.query", "security-endpoints.query");

    static final List<String> WORST = List.of(
            "with scope All { from method m select m }",
            "with scope All { from type t, method m where m.owner == t select t, m }",
            "with domain spring { from method m, m.calls c select targets(c) }");

    /** One case: a project, an id, and the query text (a file's, or one shape). */
    record Case(Projects.Project project, String id, String text) {
    }

    /** Every case: the files on each fixture generation; on each corpus scan, its security files and the slow shapes. */
    static List<Case> cases(Map<String, String> options) {
        List<String> chosen = Options.list(options, "projects", "");
        List<Case> cases = new ArrayList<>();
        for (String generation : Projects.GENERATIONS) {
            String name = "fixture:" + generation;
            if (chosen.isEmpty() || chosen.contains(name)) {
                Projects.Project project = Projects.fixture(generation);
                files().forEach(file -> cases.add(new Case(project, generation + "/" + file, read(QUERIES.resolve(file)))));
            }
        }
        for (String one : Projects.corpusNames()) {
            String name = "corpus:" + one;
            if (chosen.isEmpty() || chosen.contains(name)) {
                Projects.Project project = Projects.corpus(one);
                CORPUS_FILES.forEach(file -> cases.add(new Case(project, one + "/" + file, read(QUERIES.resolve(file)))));
                List<String> shapes = shapes(project);
                for (int i = 0; i < shapes.size(); i++) {
                    cases.add(new Case(project, one + "/shape" + i, shapes.get(i)));
                }
            }
        }
        return cases;
    }

    record Measured(String id, long nanos, boolean cancelled, String where) {
    }

    public static void main(String[] args) throws Exception {
        List<String> positional = Arrays.stream(args).filter(arg -> !arg.startsWith("--")).toList();
        Map<String, String> options = Options.parse(Arrays.stream(args).filter(arg -> arg.startsWith("--")).toArray(String[]::new));
        if (positional.isEmpty()) {
            throw new IllegalArgumentException("ttc [seed], gaps, worst-ttc, worst-gaps, answers <points> [seed], checks or checkcost");
        }
        String mode = positional.getFirst();
        if (mode.endsWith("gaps") || mode.equals("checks")) {
            // Before the engine's classes load: the test build's injection, whose timing and counter these read.
            System.setProperty("bjteprobe.cancellation.inject", "true");
        }
        switch (mode) {
            case "answers" -> {
                answers(cases(options), Integer.parseInt(positional.get(1)), positional.size() > 2 ? Long.parseLong(positional.get(2)) : 1);
                return;
            }
            case "checks" -> {
                checks(cases(options));
                return;
            }
            case "checkcost" -> {
                checkCost();
                return;
            }
            default -> {
            }
        }
        Queries.warmUp();
        long seed = positional.size() > 1 ? Long.parseLong(positional.get(1)) : 1;
        List<Measured> all = new ArrayList<>();
        if (mode.startsWith("worst-")) {
            String worstMode = mode.substring("worst-".length());
            List<String> real = Projects.real();
            String name = options.getOrDefault("project", Projects.corpusNames().isEmpty() ? real.getLast() : "corpus:all");
            Projects.Project project = Projects.named(name);
            for (String text : WORST) {
                for (int rep = 0; rep < 3; rep++) {
                    all.addAll(measure(worstMode, project, name + "/" + WORST.indexOf(text) + "/rep" + rep, text, seed + rep));
                }
            }
            all.addAll(measure(worstMode, project, name + "/security-findings.query", read(QUERIES.resolve("security-findings.query")), seed));
            report(mode, all);
            return;
        }
        for (Case one : cases(options)) {
            all.addAll(measure(mode, one.project(), one.id(), one.text(), seed));
        }
        report(mode, all);
    }

    /** One statement's answer, as the golden prints it and in the canonical form (rows, truth, evidence, assumptions, values). */
    private static String answer(Result result) {
        return result.render() + "\n--canon--\n" + CliCheck.canon(new Queries.Ran(List.of(result), List.of()));
    }

    /**
     * Time to cancel, and the answer after a cancel. For each case (a query file, or a
     * statement), its statements run uncancelled, cold in file order on a fresh scan: each one's time and answer is the
     * reference. Then {@code points} passes, each on a fresh scan: each statement, in file order, is interrupted at a
     * moment drawn uniformly from its reference time (as a front end does: under the lock the worker takes to finish,
     * only while the statement runs), the time from the interrupt to the call's end is its time to cancel, and then it
     * runs again uncancelled on the same evaluator: that answer (and, when the interrupt came too late to cancel, the
     * answer the call returned) must equal the reference. Prints one {@code CANCEL} line per point and a summary.
     */
    private static void answers(List<Case> cases, int points, long seed) throws Exception {
        Queries.warmUp();
        List<Long> ttc = new ArrayList<>();
        List<String> worst = new ArrayList<>();
        int compared = 0;
        int unequal = 0;
        int late = 0;
        java.util.concurrent.ExecutorService worker = java.util.concurrent.Executors.newSingleThreadExecutor();
        try {
            for (Case one : cases) {
                String id = one.id();
                Projects.Project project = one.project();
                List<Long> reference = new ArrayList<>();
                List<String> answers = new ArrayList<>();
                try (Scans.Built built = Scans.build(project)) {
                    dev.crain.bjteprobe.query.eval.Evaluator evaluator = dev.crain.bjteprobe.query.eval.Evaluator.of(built.scan());
                    for (var statement : statements(id, one.text(), built)) {
                        long start = System.nanoTime();
                        Result result = evaluator.run(statement);
                        reference.add(System.nanoTime() - start);
                        answers.add(answer(result));
                    }
                    Queries.release(built.scan());
                }
                java.util.Random random = new java.util.Random(seed * 31 + id.hashCode());
                for (int point = 0; point < points; point++) {
                    try (Scans.Built built = Scans.build(project)) {
                        dev.crain.bjteprobe.query.eval.Evaluator evaluator = dev.crain.bjteprobe.query.eval.Evaluator.of(built.scan());
                        var statements = statements(id, one.text(), built);
                        for (int i = 0; i < statements.size(); i++) {
                            var statement = statements.get(i);
                            java.util.concurrent.atomic.AtomicReference<Thread> thread = new java.util.concurrent.atomic.AtomicReference<>();
                            java.util.concurrent.atomic.AtomicLong ended = new java.util.concurrent.atomic.AtomicLong();
                            Object lock = new Object();
                            boolean[] inside = {false};
                            java.util.concurrent.Future<Result> run = worker.submit(() -> {
                                thread.set(Thread.currentThread());
                                synchronized (lock) {
                                    inside[0] = true;
                                }
                                Result result;
                                try {
                                    result = evaluator.run(statement);
                                } catch (dev.crain.bjteprobe.core.Cancellation.Cancelled stopped) {
                                    result = null;
                                }
                                ended.set(System.nanoTime());
                                synchronized (lock) {
                                    inside[0] = false;
                                }
                                Thread.interrupted();
                                return result;
                            });
                            while (thread.get() == null) {
                                Thread.onSpinWait();
                            }
                            long delay = (long) (random.nextDouble() * reference.get(i));
                            java.util.concurrent.locks.LockSupport.parkNanos(delay);
                            long interrupted;
                            boolean sent;
                            synchronized (lock) {
                                interrupted = System.nanoTime();
                                sent = inside[0];
                                if (sent) {
                                    thread.get().interrupt();
                                }
                            }
                            Result result = run.get(10, java.util.concurrent.TimeUnit.MINUTES);
                            String where = id + " #" + (i + 1) + " p" + point;
                            boolean cancelledHere = result == null;
                            if (cancelledHere) {
                                long nanos = ended.get() - interrupted;
                                ttc.add(nanos);
                                worst.add(nanos + " " + where + " (" + ms(reference.get(i)) + " ms cold, at " + ms(delay) + ")");
                                result = evaluator.run(statement);
                            } else {
                                late++;
                            }
                            compared++;
                            boolean equal = answer(result).equals(answers.get(i));
                            if (!equal) {
                                unequal++;
                            }
                            System.out.println("CANCEL " + where + " ref=" + ms(reference.get(i)) + " at=" + ms(delay)
                                    + " sent=" + sent + " cancelled=" + cancelledHere + " ttc=" + (cancelledHere ? ms(ttc.getLast()) : "-")
                                    + " equal=" + equal);
                        }
                        Queries.release(built.scan());
                    }
                }
            }
        } finally {
            worker.shutdownNow();
        }
        List<Long> sorted = ttc.stream().sorted().toList();
        System.out.println("## answers: " + compared + " points, " + sorted.size() + " cancelled, " + late
                + " ran to the end (the interrupt came after the last check site, or after the call), " + unequal + " answers unequal");
        if (!sorted.isEmpty()) {
            System.out.println("CANCELSUMMARY n=" + sorted.size() + " p50=" + ms(pct(sorted, 0.5)) + " p95="
                    + ms(pct(sorted, 0.95)) + " p99=" + ms(pct(sorted, 0.99)) + " max="
                    + ms(sorted.getLast()) + " mean=" + ms((long) sorted.stream().mapToLong(Long::longValue).average().orElse(0))
                    + " unequal=" + unequal + " compared=" + compared);
            worst.stream().sorted(java.util.Comparator.comparingLong((String line) -> Long.parseLong(line.substring(0, line.indexOf(' ')))).reversed())
                    .limit(15).forEach(line -> System.out.println("WORST " + ms(Long.parseLong(line.substring(0, line.indexOf(' ')))) + " ms "
                            + line.substring(line.indexOf(' ') + 1)));
        }
    }

    /**
     * The check sites a project's statements pass, cold in file order on a fresh scan (needs the test build's counter:
     * {@code -Dbjteprobe.cancellation.inject=true}, which {@code main} sets before the engine loads). With {@link #checkCost()}'s
     * cost of one check, an estimate of the checks' share of each file's cold time.
     */
    private static void checks(List<Case> cases) {
        Queries.warmUp();
        long all = 0;
        for (Case one : cases) {
            String id = one.id();
            try (Scans.Built built = Scans.build(one.project())) {
                dev.crain.bjteprobe.query.eval.Evaluator evaluator = dev.crain.bjteprobe.query.eval.Evaluator.of(built.scan());
                long before = dev.crain.bjteprobe.core.Cancellation.checked();
                for (var statement : statements(id, one.text(), built)) {
                    evaluator.run(statement);
                }
                long count = dev.crain.bjteprobe.core.Cancellation.checked() - before;
                long warm0 = dev.crain.bjteprobe.core.Cancellation.checked();
                for (var statement : statements(id, one.text(), built)) {
                    evaluator.run(statement);
                }
                long warm = dev.crain.bjteprobe.core.Cancellation.checked() - warm0;
                all += count;
                System.out.println("CHECKS " + id + " cold=" + count + " warm=" + warm);
                Queries.release(built.scan());
            }
        }
        System.out.println("CHECKS total cold=" + all);
    }

    /** The cost of one check site with no cancel (no test-build injection): a loop of 10^9 {@code Cancellation.check()}. */
    private static void checkCost() {
        long sink = 0;
        for (int round = 0; round < 7; round++) {
            long start = System.nanoTime();
            for (int i = 0; i < 1_000_000_000; i++) {
                dev.crain.bjteprobe.core.Cancellation.check();
                sink += i;
            }
            long empty = System.nanoTime();
            for (int i = 0; i < 1_000_000_000; i++) {
                sink += i;
            }
            long end = System.nanoTime();
            System.out.printf("CHECKCOST round %d: %.3f ns a check (the same loop without the check: %.3f ns)%n", round, (empty - start) / 1e9,
                    (end - empty) / 1e9);
        }
        System.out.println("sink " + sink);
    }

    private static List<Measured> measure(String mode, Projects.Project project, String id, String text, long seed) throws Exception {
        return switch (mode) {
            case "ttc" -> timeToCancel(project, id, text, seed);
            case "gaps" -> gaps(project, id, text);
            default -> throw new IllegalArgumentException("ttc [seed], gaps, worst-ttc, worst-gaps, answers <points> [seed], checks or checkcost");
        };
    }

    /**
     * Each statement of {@code text}, cold (in file order, on a scan of its own, as the goldens run): a reference scan
     * times each, then on a second scan each is interrupted at a moment drawn uniformly from its reference time, and the
     * time from the interrupt to the call's end is the time to cancel. The statement then runs uncancelled, so the next
     * starts where the goldens' would.
     */
    private static List<Measured> timeToCancel(Projects.Project project, String id, String text, long seed) throws Exception {
        List<Long> reference = new ArrayList<>();
        try (Scans.Built built = Scans.build(project)) {
            Evaluator evaluator = Evaluator.of(built.scan());
            for (Plan.Statement statement : statements(id, text, built)) {
                long start = System.nanoTime();
                evaluator.run(statement);
                reference.add(System.nanoTime() - start);
            }
            Queries.release(built.scan());
        }
        List<Measured> out = new ArrayList<>();
        Random random = new Random(seed * 31 + id.hashCode());
        ExecutorService worker = Executors.newSingleThreadExecutor();
        try (Scans.Built built = Scans.build(project)) {
            Evaluator evaluator = Evaluator.of(built.scan());
            List<Plan.Statement> statements = statements(id, text, built);
            for (int i = 0; i < statements.size(); i++) {
                Plan.Statement statement = statements.get(i);
                AtomicReference<Thread> thread = new AtomicReference<>();
                AtomicLong ended = new AtomicLong();
                Object lock = new Object();
                boolean[] inside = {false};
                Future<Boolean> run = worker.submit(() -> {
                    thread.set(Thread.currentThread());
                    synchronized (lock) {
                        inside[0] = true;
                    }
                    boolean cancelled;
                    try {
                        evaluator.run(statement);
                        cancelled = false;
                    } catch (Cancellation.Cancelled stopped) {
                        cancelled = true;
                    }
                    ended.set(System.nanoTime());
                    synchronized (lock) {
                        inside[0] = false;
                    }
                    Thread.interrupted();
                    return cancelled;
                });
                while (thread.get() == null) {
                    Thread.onSpinWait();
                }
                long delay = (long) (random.nextDouble() * reference.get(i));
                LockSupport.parkNanos(delay);
                long interrupted;
                synchronized (lock) {
                    interrupted = System.nanoTime();
                    if (inside[0]) {
                        thread.get().interrupt();
                    }
                }
                boolean cancelled = run.get(10, TimeUnit.MINUTES);
                if (cancelled) {
                    out.add(new Measured(id + " #" + (i + 1) + " (" + ms(reference.get(i)) + " ms cold)", ended.get() - interrupted, true, ""));
                    evaluator.run(statement);
                }
            }
            Queries.release(built.scan());
        } finally {
            worker.shutdownNow();
        }
        return out;
    }

    /** Each statement cold, in file order: the longest stretch between two check sites, and where it ended. */
    private static List<Measured> gaps(Projects.Project project, String id, String text) {
        List<Measured> out = new ArrayList<>();
        try (Scans.Built built = Scans.build(project)) {
            Evaluator evaluator = Evaluator.of(built.scan());
            List<Plan.Statement> statements = statements(id, text, built);
            for (int i = 0; i < statements.size(); i++) {
                Cancellation.startTiming();
                evaluator.run(statements.get(i));
                Cancellation.Longest longest = Cancellation.longest();
                out.add(new Measured(id + " #" + (i + 1), longest.nanos(), false, where(longest.endedAt())));
            }
            Queries.release(built.scan());
        }
        return out;
    }

    private static String where(Throwable at) {
        if (at == null) {
            return "the end of the call";
        }
        List<String> frames = new ArrayList<>();
        for (StackTraceElement frame : at.getStackTrace()) {
            String name = frame.getClassName();
            if (name.startsWith("dev.crain.bjteprobe") && !name.endsWith("Cancellation")) {
                frames.add(name.substring(name.lastIndexOf('.') + 1) + "." + frame.getMethodName() + ":" + frame.getLineNumber());
            }
            if (frames.size() == 6) {
                break;
            }
        }
        return String.join(" < ", frames);
    }

    private static void report(String mode, List<Measured> all) {
        List<Long> sorted = all.stream().map(Measured::nanos).sorted().toList();
        System.out.println("## " + mode + ": " + all.size() + " statements" + (mode.equals("ttc") ? " cancelled" : ""));
        if (sorted.isEmpty()) {
            return;
        }
        System.out.println("| p50 | p90 | p99 | max | mean |");
        System.out.println("|---|---|---|---|---|");
        System.out.printf("| %s ms | %s ms | %s ms | %s ms | %s ms |%n", ms(pct(sorted, 0.5)), ms(pct(sorted, 0.9)), ms(pct(sorted, 0.99)),
                ms(sorted.getLast()), ms((long) sorted.stream().mapToLong(Long::longValue).average().orElse(0)));
        System.out.println();
        System.out.println("The 15 longest:");
        System.out.println("| statement | ms | ended at |");
        System.out.println("|---|---|---|");
        all.stream().sorted(Comparator.comparingLong(Measured::nanos).reversed()).limit(15)
                .forEach(each -> System.out.printf("| %s | %s | %s |%n", each.id(), ms(each.nanos()), each.where()));
    }

    static long pct(List<Long> sorted, double p) {
        return sorted.get(Math.min(sorted.size() - 1, (int) Math.floor(p * sorted.size())));
    }

    static String ms(long nanos) {
        return String.format("%.3f", nanos / 1e6);
    }
}
