package dev.crain.bjteprobe.cli;

import dev.crain.bjteprobe.core.Cancellation;
import dev.crain.bjteprobe.core.Rendering;
import dev.crain.bjteprobe.core.Scan;
import dev.crain.bjteprobe.query.Queries;
import dev.crain.bjteprobe.query.eval.Checker;
import dev.crain.bjteprobe.query.eval.Evaluator;
import dev.crain.bjteprobe.query.eval.Plan;
import dev.crain.bjteprobe.query.eval.Result;
import dev.crain.bjteprobe.query.syntax.Problem;
import dev.crain.bjteprobe.query.text.Library;
import java.io.PrintStream;
import java.io.UncheckedIOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.Function;

/**
 * A document run on scans in turn, printed as the one-shot command prints it: the syntax errors, or per scan its check
 * errors or its warnings and results, in text ({@code == scan ==} banners when there is more than one scan) or jsonl.
 * {@link Main} and the TUI both print through here, so the TUI's results pane shows the bytes the one-shot command
 * writes for the same buffer and scans.
 */
public final class ScanRun {
    private ScanRun() {
    }

    /** A scan to run on: its name, the path it was read from, and a way to use it (load and close, or borrow a loaded one). */
    public interface Target {
        String name();

        Path path();

        /** Applies {@code body} to the scan; a failure to read it is an {@link UncheckedIOException} or a {@link UsageException}. */
        <T> T use(Function<Scan, T> body);

        /** A {@code --sources} path: loaded for the run, closed after it. */
        static Target of(Source source) {
            return new Target() {
                @Override
                public String name() {
                    return source.name();
                }

                @Override
                public Path path() {
                    return source.path();
                }

                @Override
                public <T> T use(Function<Scan, T> body) {
                    try (LoadedScan scan = source.load()) {
                        return body.apply(scan.scan());
                    }
                }
            };
        }
    }

    /**
     * A statement was cancelled (the TUI interrupted its thread): what the statements before it printed is in the
     * output, as the one-shot command prints those statements; {@code statement} is the cancelled one's index, of
     * {@code statements}, on {@code scan}.
     */
    public static final class Cancelled extends RuntimeException {
        private final String scan;
        private final int statement;
        private final int statements;

        Cancelled(String scan, int statement, int statements, Cancellation.Cancelled cause) {
            super("cancelled in statement " + (statement + 1) + " of " + statements + " on " + scan, cause, false, false);
            this.scan = scan;
            this.statement = statement;
            this.statements = statements;
        }

        public String scan() {
            return scan;
        }

        public int statement() {
            return statement;
        }

        public int statements() {
            return statements;
        }
    }

    /** Told each scan's results as they are printed, while its scan is in use: the TUI's table view reads them. */
    @FunctionalInterface
    public interface Listener {
        Listener NONE = (target, scan, ran, warnings) -> { };

        /** {@code warnings} are the run's warnings as the text format writes their first lines. */
        void printed(String target, Scan scan, Queries.Ran ran, List<String> warnings);
    }

    /**
     * As {@link #run(QueryDocument, Library, List, Arguments.Format, Output, PrintStream, Listener)}, telling no one.
     */
    public static int run(QueryDocument document, Library library, List<? extends Target> targets,
            Arguments.Format format, Output output,
            PrintStream err) {
        return run(document, library, targets, format, output, err, Listener.NONE);
    }

    /**
     * Runs {@code document} on each target in order and prints it to {@code output} (results) and {@code err}
     * (problems, internal errors). Returns {@link Main#OK}, {@link Main#QUERY_ERRORS} (it stops at the first scan whose
     * check has errors) or {@link Main#INTERNAL}; throws {@link UsageException} for an I/O failure (exit 2). A statement
     * cancelled by an interrupt (only the TUI sends one) throws {@link Cancelled}, after printing the statements before
     * it; a cancel outside a statement throws {@link Cancellation.Cancelled}. {@code listener} is told what each scan
     * printed, the cancelled scan's statements before the cancel too.
     */
    public static int run(QueryDocument document, Library library, List<? extends Target> targets, Arguments.Format format, Output output,
            PrintStream err, Listener listener) {
        return run(document, library, targets, format, Optional.empty(), output, err, listener);
    }

    /**
     * As {@link #run(QueryDocument, Library, List, Arguments.Format, Output, PrintStream, Listener)}, every result shown
     * at {@code verbosity} where it is given ({@code --verbosity}), whatever its statement's own setting says.
     */
    public static int run(QueryDocument document, Library library, List<? extends Target> targets, Arguments.Format format,
            Optional<Rendering.Verbosity> verbosity, Output output, PrintStream err, Listener listener) {
        boolean jsonl = format == Arguments.Format.JSONL;
        if (document.hasSyntaxErrors()) {
            return errors(document, document.syntaxProblems(), Optional.empty(), format, output, err);
        }
        boolean banner = targets.size() > 1;
        for (int s = 0; s < targets.size(); s++) {
            Target target = targets.get(s);
            boolean first = s == 0;
            try {
                int status = target.use(scan -> {
                    Checker.Checked checked;
                    try {
                        checked = document.check(Optional.of(scan), library);
                    } catch (UncheckedIOException e) {
                        throw new UsageException(e.getMessage(), e);
                    }
                    if (checked.hasErrors()) {
                        return errors(document, checked.problems(), Optional.of(target.name()), format, output, err);
                    }
                    Evaluator evaluator = Evaluator.of(scan);
                    List<Result> results = new ArrayList<>();
                    // One at a time (the engine's advice), so a cancel keeps the statements before it.
                    for (Plan.Statement statement : checked.statements()) {
                        try {
                            Result result = evaluator.run(statement);
                            results.add(verbosity.map(result::withVerbosity).orElse(result));
                        } catch (Cancellation.Cancelled cancelled) {
                            // What the one-shot command prints up to the cancelled statement: the document's warnings (the
                            // check's, whichever statement they are about), then the results before it.
                            Queries.Ran ran = new Queries.Ran(results, checked.problems());
                            print(document, target, scan, ran, jsonl, banner, first, output);
                            listener.printed(target.name(), scan, ran, warnings(document, ran));
                            throw new Cancelled(target.name(), results.size(), checked.statements().size(), cancelled);
                        }
                    }
                    Queries.Ran ran = new Queries.Ran(results, checked.problems());
                    print(document, target, scan, ran, jsonl, banner, first, output);
                    listener.printed(target.name(), scan, ran, warnings(document, ran));
                    return Main.OK;
                });
                if (status != Main.OK) {
                    return status;
                }
            } catch (UsageException | Cancelled | Cancellation.Cancelled e) {
                throw e;
            } catch (UncheckedIOException e) {
                throw new UsageException("reading " + target.path() + ": " + Main.reason(e.getCause()), e);
            } catch (RuntimeException | StackOverflowError e) {
                err.println("bprobe: internal error on scan " + target.name() + ": " + e);
                e.printStackTrace(err);
                return Main.INTERNAL;
            }
        }
        return Main.OK;
    }

    private static List<String> warnings(QueryDocument document, Queries.Ran ran) {
        return ran.warnings().stream().map(warning -> document.render(warning).lines().findFirst().orElse("")).toList();
    }

    /** One scan's warnings and results, as the goldens print them (with a banner when there are several scans). */
    private static void print(QueryDocument document, Target target, Scan scan, Queries.Ran ran, boolean jsonl, boolean banner, boolean first,
            Output output) {
        if (jsonl) {
            for (Problem warning : ran.warnings()) {
                output.line(JsonlWriter.problem("warning", Optional.of(target.name()), warning, document::location));
            }
            for (int i = 0; i < ran.results().size(); i++) {
                for (String line : JsonlWriter.result(target.name(), scan, i, ran.results().get(i))) {
                    output.line(line);
                }
            }
        } else {
            if (banner) {
                output.text((first ? "" : "\n") + "== " + target.name() + " ==\n");
            }
            output.text(ran.render(document::render));
        }
    }

    /** Each problem on {@code err}, against its source, and in jsonl an error line each in the output; exit 1. */
    static int errors(QueryDocument document, List<Problem> problems, Optional<String> scan, Arguments.Format format, Output output,
            PrintStream err) {
        for (Problem problem : problems) {
            err.println(document.render(problem));
            if (format == Arguments.Format.JSONL) {
                output.line(JsonlWriter.problem(problem.isError() ? "error" : "warning", scan, problem, document::location));
            }
        }
        return Main.QUERY_ERRORS;
    }
}
