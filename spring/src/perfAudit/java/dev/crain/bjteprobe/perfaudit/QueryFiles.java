package dev.crain.bjteprobe.perfaudit;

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
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * The shipped query files' statements, timed as a user runs them: per project, one scan; {@code --passes=N} passes
 * over each file (default 5), each a fresh evaluator on that scan. Pass 1 is "first" (the statement's memos are cold,
 * though what earlier statements of the file computed is shared, as in one {@code bprobe} run), the rest "warm"
 * (median). Each statement's rows and a hash of its rendering, so two trees' answers can be compared; then each file's
 * totals.
 * <p>
 * Options: {@code --files=a.query,b.query} (default every {@code .query} file in the directory);
 * {@code --queries=DIR} (default {@code src/test/resources/queries}, imports read from the same directory);
 * {@code --projects=} (default: the corpus's scans, or the fixture generations); {@code --extract} reads every harness
 * relation before the first pass, so "first" is the statements' own work; {@code --dump=DIR} writes each statement's
 * first rendering.
 * <p>
 * {@code ./gradlew :spring:perfAudit -PperfAudit.main=dev.crain.bjteprobe.perfaudit.QueryFiles -PperfAudit.args="--files=security-endpoints.query"}.
 */
public final class QueryFiles {
    private QueryFiles() {
    }

    static final Path QUERIES = Path.of("src/test/resources/queries");

    /** Query files read from {@code dir}, as {@code bprobe} reads imports beside a file. */
    static Library library(Path dir) {
        return name -> {
            Path file = dir.resolve(name);
            try {
                return Files.isRegularFile(file) ? Optional.of(Files.readString(file)) : Optional.empty();
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        };
    }

    /** Every {@code .query} file in {@code dir}, sorted by name. */
    static List<String> files(Path dir) {
        try (Stream<Path> list = Files.list(dir)) {
            return list.map(path -> path.getFileName().toString()).filter(name -> name.endsWith(".query")).sorted().toList();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    public static void main(String[] args) {
        Map<String, String> options = Options.parse(args);
        Path dir = Path.of(options.getOrDefault("queries", QUERIES.toString()));
        Library library = library(dir);
        int passes = Integer.parseInt(options.getOrDefault("passes", "5"));
        List<String> files = Options.list(options, "files", String.join(",", files(dir)));
        List<String> totals = new ArrayList<>();
        System.out.println("## Statements: " + passes + " passes per file, each a fresh evaluator on one scan" + (options.containsKey("extract")
                ? " with every harness relation read first" : "") + "; first = pass 1, warm = median of the rest");
        System.out.println();
        System.out.println("| project | file | # | statement | rows | hash | first | warm | warm min | warm max |");
        System.out.println("|---|---|---:|---|---:|---|---:|---:|---:|---:|");
        for (String name : Options.list(options, "projects", String.join(",", Projects.real()))) {
            Projects.Project project = Projects.named(name);
            try (Scans.Built built = Scans.build(project)) {
                if (options.containsKey("extract")) {
                    Scans.relations(project).forEach(relation -> Queries.rows(built.scan(), relation));
                }
                for (String file : files) {
                    String text = library.read(file).orElseThrow(() -> new IllegalArgumentException("no query file " + file + " in " + dir));
                    Parsed parsed = Queries.parse(file, text);
                    Checker.Checked checked = Queries.check(parsed, Schema.installed(), Optional.of(built.scan()), library);
                    if (checked.hasErrors()) {
                        System.out.println("| " + name + " | " + file + " | – | does not check: " + checked.problems().getFirst().message().replace("|", "\\|")
                                + " ||||||");
                        continue;
                    }
                    List<Plan.Statement> statements = checked.statements();
                    double[][] times = new double[statements.size()][passes];
                    String[] hashes = new String[statements.size()];
                    int[] rows = new int[statements.size()];
                    for (int pass = 0; pass < passes; pass++) {
                        Evaluator evaluator = Evaluator.of(built.scan());
                        for (int i = 0; i < statements.size(); i++) {
                            Plan.Statement statement = statements.get(i);
                            Measure.Timed<Result> ran = Measure.time(() -> Measure.notTimedOut(evaluator.run(statement)));
                            times[i][pass] = ran.sample().nanos() / 1e6;
                            // The rows, completeness and diagnostics, not the statement's own text.
                            String rendered = ran.value().render().lines().filter(l -> !l.startsWith("from ") && !l.startsWith("where "))
                                    .collect(Collectors.joining("\n"));
                            String hash = Integer.toHexString(rendered.hashCode());
                            if (hashes[i] != null && !hashes[i].equals(hash)) {
                                hash = hashes[i] + "!=" + hash;
                            }
                            hashes[i] = hash;
                            if (pass == 0 && options.containsKey("dump")) {
                                try {
                                    Path to = Path.of(options.get("dump"), name.replace(':', '-') + "-" + file + "-" + (i + 1) + ".txt");
                                    Files.createDirectories(to.getParent());
                                    Files.writeString(to, ran.value().render());
                                } catch (IOException e) {
                                    throw new UncheckedIOException(e);
                                }
                            }
                            rows[i] = ran.value() instanceof Result.Table table ? table.rows().size() : 1;
                        }
                    }
                    double first = 0;
                    double[] warmTotals = new double[Math.max(1, passes - 1)];
                    for (int i = 0; i < statements.size(); i++) {
                        double[] warm = Arrays.copyOfRange(times[i], Math.min(1, passes - 1), passes);
                        for (int pass = 0; pass < warm.length; pass++) {
                            warmTotals[pass] += warm[pass];
                        }
                        first += times[i][0];
                        Arrays.sort(warm);
                        System.out.println("| " + name + " | " + file + " | " + (i + 1) + " | " + label(statements.get(i).text()) + " | " + rows[i] + " | "
                                + hashes[i] + " | " + Measure.ms(times[i][0]) + " | " + Measure.ms(Measure.median(warm)) + " | " + Measure.ms(warm[0])
                                + " | " + Measure.ms(warm[warm.length - 1]) + " |");
                    }
                    totals.add("| " + name + " | " + file + " | " + statements.size() + " | " + Measure.ms(first) + " | " + Measure.ms(Measure.median(warmTotals))
                            + " |");
                }
                Queries.release(built.scan());
            }
        }
        System.out.println();
        System.out.println("## Files: every statement of the file, first pass and the median warm pass");
        System.out.println();
        System.out.println("| project | file | statements | first | warm |");
        System.out.println("|---|---|---:|---:|---:|");
        totals.forEach(System.out::println);
        System.out.println();
    }

    private static String label(String text) {
        String line = text.lines().map(String::strip).filter(l -> !l.isEmpty() && !l.startsWith("//")).findFirst().orElse("");
        line = line.replace("|", "\\|");
        return "`" + (line.length() > 60 ? line.substring(0, 60) + "…" : line) + "`";
    }
}
