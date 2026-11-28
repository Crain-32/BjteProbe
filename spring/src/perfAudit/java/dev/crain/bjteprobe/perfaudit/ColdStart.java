package dev.crain.bjteprobe.perfaudit;

import dev.crain.bjteprobe.query.Queries;
import dev.crain.bjteprobe.query.eval.Checker;
import dev.crain.bjteprobe.query.schema.Schema;
import dev.crain.bjteprobe.query.text.Parsed;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.lang.management.ManagementFactory;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Supplier;

/**
 * Where the first statement's cost goes in a fresh JVM, apart from scanning: loading the installed schema, then the
 * first parse and check. Every run measures three modes, each for a code and a spring statement: {@code first} checks
 * the statement cold, as {@code Queries.run} does; {@code warm} calls {@code Queries.warmUp()} first, as a REPL or CLI
 * would at start-up, and times the same statement after it; {@code schema} loads only the installed schema first. Each
 * mode runs in {@code --runs=N} fresh JVMs (default 9); the table gives medians.
 * {@code ./gradlew :spring:perfAudit -PperfAudit.main=dev.crain.bjteprobe.perfaudit.ColdStart}.
 */
public final class ColdStart {
    private ColdStart() {
    }

    static final String SPRING = "with domain spring {\nfrom bean b where b.class has @RestController select b.name\n}";
    static final String CODE = "from method m where m.params == 0 select m, m.owner";

    public static void main(String[] args) throws IOException, InterruptedException {
        Map<String, String> options = new LinkedHashMap<>();
        for (String arg : args) {
            String[] parts = arg.replaceFirst("^--", "").split("=", 2);
            options.put(parts[0], parts.length > 1 ? parts[1] : "true");
        }
        if (options.containsKey("child")) {
            child(options.get("child"));
            return;
        }
        int runs = Integer.parseInt(options.getOrDefault("runs", "9"));
        System.out.println("## Cold start: the first statement in a fresh JVM, apart from scanning; medians of " + runs + " JVMs");
        System.out.println();
        System.out.println("| mode | query | warm-up | parse | check | first statement (parse + check) | classes loaded |");
        System.out.println("|---|---|---:|---:|---:|---:|---:|");
        for (String mode : List.of("first", "schema", "warm")) {
            for (String query : List.of("code", "spring")) {
                Map<String, List<Double>> phases = new LinkedHashMap<>();
                for (int i = 0; i < runs; i++) {
                    run(mode + ":" + query).forEach((phase, value) -> phases.computeIfAbsent(phase, k -> new ArrayList<>()).add(value));
                }
                java.util.function.Function<String, String> med = phase -> phases.containsKey(phase)
                        ? Measure.ms(Measure.median(phases.get(phase).stream().mapToDouble(Double::doubleValue).toArray())) : "–";
                List<Double> first = new ArrayList<>();
                for (int i = 0; i < runs; i++) {
                    first.add(phases.get("parse").get(i) + phases.get("check").get(i));
                }
                System.out.println("| " + mode + " | " + query + " | " + med.apply("warmUp") + " | " + med.apply("parse") + " | " + med.apply("check")
                        + " | **" + Measure.ms(Measure.median(first.stream().mapToDouble(Double::doubleValue).toArray())) + "** | "
                        + (int) Measure.median(phases.get("classes").stream().mapToDouble(Double::doubleValue).toArray()) + " |");
            }
        }
    }

    private static void child(String what) {
        String[] parts = what.split(":");
        Map<String, Double> phases = new LinkedHashMap<>();
        if (parts[0].equals("warm")) {
            phases.put("warmUp", millis(() -> {
                Queries.warmUp();
                return null;
            }));
        }
        if (parts[0].equals("schema")) {
            phases.put("warmUp", millis(Schema::installed));
        }
        String text = parts[1].equals("spring") ? SPRING : CODE;
        Parsed[] parsed = new Parsed[1];
        phases.put("parse", millis(() -> parsed[0] = Queries.parse("<cold>", text)));
        phases.put("check", millis(() -> {
            Checker.Checked checked = Checker.check(parsed[0].document(), parsed[0].spans(), Schema.installed(), Optional.empty());
            if (checked.hasErrors()) {
                throw new IllegalStateException(checked.problems().toString());
            }
            return checked;
        }));
        phases.put("classes", (double) ManagementFactory.getClassLoadingMXBean().getTotalLoadedClassCount());
        StringBuilder line = new StringBuilder("COLDSCHEMA");
        phases.forEach((phase, value) -> line.append(' ').append(phase).append('=').append(value));
        System.out.println(line);
    }

    private static double millis(Supplier<?> work) {
        long start = System.nanoTime();
        work.get();
        return (System.nanoTime() - start) / 1e6;
    }

    private static Map<String, Double> run(String what) throws IOException, InterruptedException {
        List<String> command = new ArrayList<>();
        command.add(Path.of(System.getProperty("java.home"), "bin", "java").toString());
        ManagementFactory.getRuntimeMXBean().getInputArguments().stream().filter(arg -> arg.startsWith("-X") || arg.startsWith("-D")).forEach(command::add);
        command.add("-cp");
        command.add(System.getProperty("java.class.path"));
        command.add(ColdStart.class.getName());
        command.add("--child=" + what);
        Process process = new ProcessBuilder(command).redirectErrorStream(true).start();
        Map<String, Double> phases = new LinkedHashMap<>();
        StringBuilder all = new StringBuilder();
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                all.append(line).append('\n');
                if (line.startsWith("COLDSCHEMA ")) {
                    for (String part : line.substring("COLDSCHEMA ".length()).split(" ")) {
                        String[] pair = part.split("=");
                        phases.put(pair[0], Double.parseDouble(pair[1]));
                    }
                }
            }
        }
        if (process.waitFor() != 0 || phases.isEmpty()) {
            throw new IllegalStateException("The cold run failed:\n" + all);
        }
        return phases;
    }
}
