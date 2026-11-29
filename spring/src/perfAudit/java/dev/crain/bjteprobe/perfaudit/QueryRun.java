package dev.crain.bjteprobe.perfaudit;

import dev.crain.bjteprobe.core.Scan;
import dev.crain.bjteprobe.query.Queries;
import dev.crain.bjteprobe.query.eval.Checker;
import dev.crain.bjteprobe.query.eval.Evaluator;
import dev.crain.bjteprobe.query.eval.Plan;
import dev.crain.bjteprobe.query.eval.Result;
import dev.crain.bjteprobe.query.schema.Schema;
import dev.crain.bjteprobe.query.syntax.SourceText;
import dev.crain.bjteprobe.query.text.Parsed;
import dev.crain.bjteprobe.query.text.Printer;
import dev.crain.bjteprobe.query.tree.Document;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Supplier;
import java.util.stream.Collectors;

/**
 * One query, run phase by phase as {@link Queries#run} does, each phase timed. Text: parse, check, evaluate,
 * render. Java DSL: build (the DSL calls), document ({@code Query.document()}, which resolves names to find the
 * domains), print ({@code toText()}, not needed to run, timed for comparison), check, evaluate, render.
 */
final class QueryRun {
    private QueryRun() {
    }

    /** The time of each phase, what checking planned, and the results' renderings and row count. */
    record Ran(Map<String, Measure.Sample> phases, List<Plan.Statement> statements, List<String> rendered, int rows) {
        Measure.Sample total() {
            return phases.entrySet().stream().filter(entry -> !entry.getKey().equals("print")).map(Map.Entry::getValue)
                    .reduce(new Measure.Sample(0, 0), Measure.Sample::plus);
        }
    }

    static Ran text(String text, Scan scan) {
        Map<String, Measure.Sample> phases = new LinkedHashMap<>();
        Measure.Timed<Parsed> parsed = Measure.time(() -> Queries.parse("<perf>", text));
        phases.put("parse", parsed.sample());
        if (parsed.value().hasErrors()) {
            throw new IllegalStateException(parsed.value().problems().stream().map(problem -> problem.render(parsed.value().source()))
                    .collect(Collectors.joining("\n")));
        }
        Measure.Timed<Checker.Checked> checked = Measure.time(() -> Checker.check(parsed.value().document(), parsed.value().spans(),
                Schema.installed(), Optional.of(scan)));
        phases.put("check", checked.sample());
        return evaluate(phases, parsed.value().source(), checked.value(), scan);
    }

    static Ran java(Supplier<dev.crain.bjteprobe.query.dsl.Query<?>> build, Scan scan) {
        Map<String, Measure.Sample> phases = new LinkedHashMap<>();
        Measure.Timed<dev.crain.bjteprobe.query.dsl.Query<?>> query = Measure.time(build);
        phases.put("build", query.sample());
        Measure.Timed<Document> document = Measure.time(() -> query.value().document());
        phases.put("document", document.sample());
        phases.put("print", Measure.time(() -> Printer.print(document.value())).sample());
        Measure.Timed<Checker.Checked> checked = Measure.time(() -> Checker.check(document.value(), Map.of(), Schema.installed(), Optional.of(scan)));
        phases.put("check", checked.sample());
        return evaluate(phases, new SourceText("<java>", ""), checked.value(), scan);
    }

    private static Ran evaluate(Map<String, Measure.Sample> phases, SourceText source, Checker.Checked checked, Scan scan) {
        if (checked.hasErrors()) {
            throw new IllegalStateException(checked.problems().stream().map(problem -> problem.render(source)).collect(Collectors.joining("\n")));
        }
        Measure.Timed<List<Result>> results = Measure.time(() -> {
            Evaluator evaluator = Evaluator.of(scan);
            List<Result> all = new ArrayList<>();
            checked.statements().forEach(statement -> all.add(Measure.notTimedOut(evaluator.run(statement))));
            return all;
        });
        phases.put("evaluate", results.sample());
        Measure.Timed<List<String>> rendered = Measure.time(() -> results.value().stream().map(Result::render).toList());
        phases.put("render", rendered.sample());
        Result last = results.value().getLast();
        int rows = switch (last) {
            case Result.Table table -> table.rows().size();
            case Result.Truth truth -> 1;
        };
        return new Ran(phases, checked.statements(), rendered.value(), rows);
    }
}
