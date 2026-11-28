package dev.crain.bjteprobe.perfaudit;

import dev.crain.bjteprobe.query.Prime;
import dev.crain.bjteprobe.query.Queries;
import dev.crain.bjteprobe.query.eval.Result;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * The call-site prime's cost: the first {@code targets(c)} on a scan nothing primed, against the first after
 * {@code Queries.prime} finished, and how long the prime takes, warm and in a fresh JVM, on {@code --project=}
 * (default: the corpus's first scan, or the newest fixture generation). Arguments:
 * <ul>
 * <li>{@code fresh <shape> cold|primed|beside}: one JVM's first scan, after {@code Queries.warmUp()}: the shape's first
 * statement on it, alone, after a prime ({@code prime} is its time), or as soon as a prime started on a thread of its own
 * ({@code waited}: the statement's time);</li>
 * <li>{@code warm <rounds>}: after two rounds to warm up, each round a fresh scan per case.</li>
 * </ul>
 * Shapes: {@code one} (the anchor class's calls), {@code all} (every application call site), {@code callers}
 * ({@code m.callers} of the anchor class's methods). {@code ./gradlew :spring:perfAudit
 * -PperfAudit.main=dev.crain.bjteprobe.perfaudit.CliIndexCheck -PperfAudit.args="warm 10"}.
 */
public final class CliIndexCheck {
    private CliIndexCheck() {
    }

    static final List<String> SHAPES = List.of("one", "all", "callers");

    /** A shape's text on {@code project}: {@code one} and {@code callers} read its anchor class. */
    static String shape(String name, Projects.Project project) {
        String anchor = project.anchors().simpleName();
        return switch (name) {
            case "one" -> "with domain spring { from method m, m.calls c where m.owner.simpleName == \"" + anchor + "\" select m, c.target, targets(c) }";
            case "all" -> "with domain spring { from method m, m.calls c select targets(c) }";
            case "callers" -> "with domain spring { from method m, m.callers c where m.owner.simpleName == \"" + anchor + "\" select m, c }";
            default -> throw new IllegalArgumentException("No shape " + name + "; shapes are " + SHAPES);
        };
    }

    public static void main(String[] args) throws Exception {
        List<String> positional = java.util.Arrays.stream(args).filter(arg -> !arg.startsWith("--")).toList();
        Map<String, String> options = Options.parse(java.util.Arrays.stream(args).filter(arg -> arg.startsWith("--")).toArray(String[]::new));
        Projects.Project project = Projects.named(options.getOrDefault("project", CliCheck.defaultProject()));
        Queries.warmUp();
        switch (positional.isEmpty() ? "" : positional.get(0)) {
            case "fresh" -> {
                String shape = shape(positional.get(1), project);
                String mode = positional.get(2);
                try (Scans.Built built = Scans.build(project)) {
                    Map<String, Double> out = new LinkedHashMap<>();
                    Prime prime = null;
                    if (mode.equals("primed")) {
                        Prime made = Queries.prime(built.scan());
                        out.put("prime", ms(made::run));
                        prime = made;
                    } else if (mode.equals("beside")) {
                        prime = Queries.prime(built.scan()).start();
                    }
                    String[] rendered = new String[1];
                    double first = ms(() -> rendered[0] = render(shape, built));
                    out.put(mode.equals("beside") ? "waited" : "first", first);
                    if (prime != null) {
                        prime.await();
                        out.put("units", (double) prime.progress().total());
                    }
                    out.put("second", ms(() -> render(shape, built)));
                    System.out.println("CLIINDEX fresh " + project.name() + " " + positional.get(1) + " " + mode + " " + out + " hash=" + rendered[0].hashCode());
                }
            }
            case "warm" -> {
                int rounds = Integer.parseInt(positional.get(1));
                Map<String, List<Double>> times = new LinkedHashMap<>();
                for (int round = 0; round < rounds + 2; round++) {
                    Map<String, Double> one = new LinkedHashMap<>();
                    for (String name : SHAPES) {
                        String shape = shape(name, project);
                        try (Scans.Built built = Scans.build(project)) {
                            one.put(name + ": cold first", ms(() -> render(shape, built)));
                            one.put(name + ": warm (second)", ms(() -> render(shape, built)));
                            Queries.release(built.scan());
                        }
                        try (Scans.Built built = Scans.build(project)) {
                            Prime prime = Queries.prime(built.scan());
                            one.put(name + ": prime", ms(prime::run));
                            one.put(name + ": first after prime", ms(() -> render(shape, built)));
                            Queries.release(built.scan());
                        }
                        try (Scans.Built built = Scans.build(project)) {
                            Prime prime = Queries.prime(built.scan()).start();
                            one.put(name + ": first beside a prime just started", ms(() -> render(shape, built)));
                            prime.await();
                            Queries.release(built.scan());
                        }
                    }
                    if (round >= 2) {
                        one.forEach((key, value) -> times.computeIfAbsent(key, ignored -> new ArrayList<>()).add(value));
                    }
                }
                times.forEach((key, values) -> {
                    List<Double> sorted = values.stream().sorted().toList();
                    System.out.printf("CLIINDEX warm %s %-45s median %8.1f ms  min %8.1f  max %8.1f%n", project.name(), key, sorted.get(sorted.size() / 2),
                            sorted.getFirst(), sorted.getLast());
                });
            }
            default -> throw new IllegalArgumentException("fresh <shape> cold|primed|beside, or warm <rounds>; --project=<project>");
        }
    }

    private static String render(String shape, Scans.Built built) {
        return Queries.run("q", shape, built.scan()).results().stream().map(Result::render).collect(Collectors.joining("\n"));
    }

    private static double ms(Runnable work) {
        long start = System.nanoTime();
        work.run();
        return (System.nanoTime() - start) / 1e6;
    }
}
