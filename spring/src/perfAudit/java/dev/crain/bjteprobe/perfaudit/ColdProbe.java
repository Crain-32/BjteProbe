package dev.crain.bjteprobe.perfaudit;

import dev.crain.bjteprobe.query.Queries;
import java.lang.management.ManagementFactory;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * One cold run, in a JVM of its own: the first scan of a project and its first query, as a CLI invocation would
 * run them. Prints one line, {@code COLD jvm=<ms> phase=<nanos>/<bytes> ...}; JVM start-up is reported apart and
 * left out of the phases, and the wall time from {@code main} to the rendered result is reported apart too. Arguments: project, shape, {@code text} or {@code java}, and optionally when
 * {@code Queries.warmUp()} runs: {@code none} (the default: the first statement loads the schema), {@code start}
 * (before scanning, as a CLI would; its own phase, {@code warmUp}), or {@code background} (on a thread of its own
 * while the scan is built; {@code warmUp} is the time the query then waits for it).
 */
public final class ColdProbe {
    private ColdProbe() {
    }

    public static void main(String[] args) {
        long started = System.nanoTime();
        long jvmToMain = System.currentTimeMillis() - ManagementFactory.getRuntimeMXBean().getStartTime();
        Projects.Project project = Projects.named(args[0]);
        Shapes.Shape shape = Shapes.named(args[1]).orElseThrow();
        boolean text = args[2].equals("text");
        String warm = args.length > 3 ? args[3] : "none";
        Map<String, Measure.Sample> phases = new LinkedHashMap<>();
        if (warm.equals("start")) {
            phases.put("warmUp", Measure.time(Queries::warmUp));
        }
        Thread background = null;
        if (warm.equals("background")) {
            background = Thread.ofPlatform().daemon().start(Queries::warmUp);
        }
        try (Scans.Built built = Scans.build(project)) {
            phases.putAll(built.phases());
            if (background != null) {
                Thread waiting = background;
                phases.put("warmUp", Measure.time(() -> {
                    try {
                        waiting.join();
                    } catch (InterruptedException e) {
                        throw new IllegalStateException(e);
                    }
                }));
            }
            QueryRun.Ran ran = text ? QueryRun.text(shape.text().apply(project), built.scan())
                    : QueryRun.java(() -> shape.java().orElseThrow().apply(project), built.scan());
            phases.putAll(ran.phases());
            phases.put("rows", new Measure.Sample(ran.rows(), 0));
        }
        // Wall time from main to the rendered result: the phases leave out what runs between them (class loading, set-up).
        long wall = System.nanoTime() - started;
        System.out.println("COLD jvm=" + jvmToMain + " wall=" + wall + " " + phases.entrySet().stream()
                .map(entry -> entry.getKey() + "=" + entry.getValue().nanos() + "/" + entry.getValue().bytes()).collect(Collectors.joining(" ")));
    }
}
