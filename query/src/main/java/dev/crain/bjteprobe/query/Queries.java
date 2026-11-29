package dev.crain.bjteprobe.query;

import dev.crain.bjteprobe.core.Scan;
import dev.crain.bjteprobe.query.eval.Checker;
import dev.crain.bjteprobe.query.eval.Evaluator;
import dev.crain.bjteprobe.query.eval.Plan;
import dev.crain.bjteprobe.query.eval.Result;
import dev.crain.bjteprobe.query.schema.Primer;
import dev.crain.bjteprobe.query.schema.RelationDef;
import dev.crain.bjteprobe.query.schema.Rows;
import dev.crain.bjteprobe.query.schema.Schema;
import dev.crain.bjteprobe.query.syntax.Problem;
import dev.crain.bjteprobe.query.syntax.SourceText;
import dev.crain.bjteprobe.query.text.Library;
import dev.crain.bjteprobe.query.text.Parsed;
import dev.crain.bjteprobe.query.text.Parser;
import dev.crain.bjteprobe.query.tree.Document;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.ServiceLoader;
import java.util.stream.Collectors;

/**
 * Parse, check and run queries. Text goes through {@link #parse}; a Java DSL query is already a {@link Document}.
 * Nothing runs while a document has errors: syntax errors first, then type errors, all reported together.
 *
 * <h2>Cancelling a statement</h2>
 *
 * A front end stops a statement it started on a thread by interrupting that thread ({@link Thread#interrupt}). The
 * contract:
 *
 * <ul>
 *   <li><b>What throws.</b> {@link #run} and {@link Evaluator#run} end with
 *       {@link dev.crain.bjteprobe.core.Cancellation.Cancelled} (a {@link RuntimeException}) at the statement's next
 *       check site, or at once if it is waiting for the scan's lock (another statement, or a prime's unit of work). Catch
 *       it before a general {@code catch (RuntimeException e)}: it isn't an engine failure. {@link #run} with several
 *       statements stops at the cancelled one; the results before it are lost with it, so a front end that wants them
 *       runs the {@link Checker.Checked#statements()} one at a time with {@link Evaluator#run}.</li>
 *   <li><b>The interrupt doesn't outlive the call.</b> The cancelled call consumes it (clears the thread's interrupt). An
 *       interrupt that comes while a statement runs always cancels it, even after its last check site (it is checked once
 *       more before the result is returned); one set before the call cancels it before it starts. So a front end that
 *       interrupts its worker only while a statement of its own is inside {@code run} (deciding that under the same lock
 *       its worker takes to mark the statement finished) never leaves an interrupt for the next statement; one that may
 *       interrupt late clears it with {@link Thread#interrupted()} before the next.</li>
 *   <li><b>The evaluator stays usable.</b> What the statement finished building stays (nested memos, indexed methods,
 *       extracted relations); the memo or strategy it was computing is not stored, and the next statement that needs it
 *       builds it again. The next statement's answer is the one it would have given with no cancel.</li>
 *   <li><b>Primes are separate.</b> A statement's interrupt reaches only its own thread. A statement that carries a
 *       scan's call-site index on (a {@link Prime} not finished yet) keeps the methods it indexed, and the prime resumes
 *       from there. A prime is stopped by {@link Prime#cancel()} or by interrupting the prime's own thread, never by a
 *       statement's cancel.</li>
 *   <li><b>Parsing and checking</b> ({@link #parse}, {@link #check}) are not cancellable: they read no scan, and are
 *       fast.</li>
 * </ul>
 *
 * Where the engine checks (its check sites): {@link dev.crain.bjteprobe.core.Cancellation}.
 */
public final class Queries {
    private Queries() {
    }

    /** Thrown when a document has errors; {@link #getMessage()} renders each, pointing into the text. */
    public static final class QueryException extends RuntimeException {
        private final List<Problem> problems;

        QueryException(SourceText source, List<Problem> problems) {
            super(problems.stream().map(problem -> problem.render(source)).collect(Collectors.joining("\n")));
            this.problems = List.copyOf(problems);
        }

        public List<Problem> problems() {
            return problems;
        }
    }

    /** What running a document gave: one result per query statement, and the checker's warnings. */
    public record Ran(List<Result> results, List<Problem> warnings) {
        public Ran {
            results = List.copyOf(results);
            warnings = List.copyOf(warnings);
        }

        /**
         * The text goldens and the CLI print: each warning's first line ({@code flow.query:7:6: warning CODE: ...}), then a
         * blank line, then each result's {@link Result#render()}, joined by a line break. With no warnings, the results only.
         */
        public String render(SourceText source) {
            return render(problem -> problem.render(source));
        }

        /** As {@link #render(SourceText)}, rendering each warning with {@code problem} (whose first line is kept). */
        public String render(java.util.function.Function<Problem, String> problem) {
            String shown = warnings.stream().map(warning -> problem.apply(warning).lines().findFirst().orElse("") + "\n")
                    .collect(Collectors.joining());
            return (shown.isEmpty() ? "" : shown + "\n") + results.stream().map(Result::render).collect(Collectors.joining("\n"));
        }
    }

    public static Parsed parse(String name, String text) {
        return Parser.parse(new SourceText(name, text));
    }

    /** The tree of {@code text}; syntax errors throw. */
    public static Document parse(String text) {
        Parsed parsed = parse("<query>", text);
        if (parsed.hasErrors()) {
            throw new QueryException(parsed.source(), parsed.problems());
        }
        return parsed.document();
    }

    public static Checker.Checked check(Parsed parsed, Schema schema, Optional<Scan> scan) {
        return Checker.check(parsed.document(), parsed.spans(), schema, scan);
    }

    /** As {@link #check(Parsed, Schema, Optional)}, reading the files {@code import def} names from {@code library}. */
    public static Checker.Checked check(Parsed parsed, Schema schema, Optional<Scan> scan, Library library) {
        return Checker.check(parsed.document(), parsed.spans(), schema, scan, library);
    }

    /** Parses, checks with the installed schema, and runs every query statement of {@code text}. */
    public static Ran run(String name, String text, Scan scan) {
        return run(name, text, scan, Library.NONE);
    }

    /** As {@link #run(String, String, Scan)}, reading the files {@code import def} names from {@code library}. */
    public static Ran run(String name, String text, Scan scan, Library library) {
        Parsed parsed = parse(name, text);
        if (parsed.hasErrors()) {
            throw new QueryException(parsed.source(), parsed.problems());
        }
        return run(parsed.source(), Checker.check(parsed.document(), parsed.spans(), Schema.installed(), Optional.of(scan), library), scan);
    }

    /**
     * Loads what the first statement in a JVM would otherwise load: the installed schema (every provider's domains,
     * relations, functions and types, ~1,260 classes once the spring domain is installed), the parser and the checker.
     * A REPL calls it at start-up and a CLI before its first query, so that statement costs what later ones do. It
     * reads no scan, and calling it again costs nothing. It is an explicit call, rather than a pre-load at scan creation
     * or on each domain's first use.
     */
    public static void warmUp() {
        Schema schema = Schema.installed();
        // A statement no schema can check: it runs the lexer, parser and checker as far as an unknown relation, whose problem is dropped.
        Parsed parsed = parse("<warm-up>", "from noRelation r where r.x == 1 select r");
        Checker.check(parsed.document(), parsed.spans(), schema, Optional.empty());
    }

    /**
     * A prime of {@code scan} for statements with default settings and no assumptions: see
     * {@link #prime(Scan, String, String)}.
     */
    public static Prime prime(Scan scan) {
        return prime(scan, "", "");
    }

    /**
     * A prime of {@code scan}: builds what a statement inside {@code with <settings> { ... }}, assuming
     * {@code assumptions}, would build on first use, for each domain that has a {@link Primer} (the spring domain: its
     * call-site index, beans and advice, and {@code m.callers}' index), so a statement run after it finds them ready.
     * {@code settings} is a {@code with}'s setting list ({@code domain spring, flowDepth 32}) and {@code assumptions} a
     * list of assumptions ({@code profiles("prod"), config closed}), each blank for none: what a front end's
     * {@code --with} and {@code --assume} say. Nothing runs until {@link Prime#start()} or {@link Prime#run()}; with no
     * prime, nothing is built ahead. Throws {@link QueryException} where the settings or assumptions don't check.
     * A generic hook filled by the domains' {@link Primer}s.
     */
    public static Prime prime(Scan scan, String settings, String assumptions) {
        List<Prime.Part> parts = new ArrayList<>();
        for (Primer primer : primers()) {
            String text = primed(settings, assumptions, primer);
            Parsed parsed = parse("<prime>", text);
            if (parsed.hasErrors()) {
                throw new QueryException(parsed.source(), parsed.problems());
            }
            Checker.Checked checked = Checker.check(parsed.document(), parsed.spans(), Schema.installed(), Optional.of(scan));
            if (checked.hasErrors()) {
                throw new QueryException(parsed.source(), checked.problems());
            }
            if (checked.statements().size() != 1) {
                throw new IllegalArgumentException("Settings and assumptions only, not statements: " + text);
            }
            parts.add(new Prime.Part(checked.statements().getFirst(), primer.start()));
        }
        return new Prime(Evaluator.of(scan), parts);
    }

    /** The name the prime's assumptions are declared under: the document is the prime's own, so nothing else uses it. */
    private static final String PRIMED = "primed";

    /**
     * The prime's document: {@code with domain <d> { assumptions primed = <assumptions>  with assumptions primed, <settings>
     * { <query> } }}, so the query is checked as a statement in a front end's {@code with assumptions cli, <with> { ... }}
     * block, with the domain in scope, would be.
     */
    static String primed(String settings, String assumptions, Primer primer) {
        StringBuilder text = new StringBuilder("with domain ").append(primer.domain()).append(" {\n");
        List<String> with = new ArrayList<>();
        if (!assumptions.isBlank()) {
            text.append("assumptions ").append(PRIMED).append(" = ").append(assumptions).append('\n');
            with.add("assumptions " + PRIMED);
        }
        if (!settings.isBlank()) {
            with.add(settings);
        }
        if (with.isEmpty()) {
            return text.append(primer.query()).append("\n}\n").toString();
        }
        return text.append("with ").append(String.join(", ", with)).append(" {\n").append(primer.query()).append("\n}\n}\n").toString();
    }

    private static volatile List<Primer> primers;

    /** Every {@link Primer} on the class path, found once with {@link ServiceLoader}. */
    static List<Primer> primers() {
        List<Primer> found = primers;
        if (found == null) {
            synchronized (Queries.class) {
                found = primers;
                if (found == null) {
                    List<Primer> loaded = new ArrayList<>();
                    ServiceLoader.load(Primer.class, Queries.class.getClassLoader()).forEach(loaded::add);
                    found = List.copyOf(loaded);
                    primers = found;
                }
            }
        }
        return found;
    }

    /**
     * Drops {@code scan}: cancels its primes and forgets its evaluator and everything memoised for it, so the scan can
     * be collected once its caller lets it go. A front end calls it when it drops a scan. Returns whether the scan had
     * anything to drop.
     */
    public static boolean release(Scan scan) {
        return Evaluator.forget(scan);
    }

    /** A relation's rows for {@code scan}, with no assumptions: for Java code that reads facts directly. */
    public static <T> Rows<T> rows(Scan scan, RelationDef<T> relation) {
        return Evaluator.of(scan).rows(relation);
    }

    /** Facts and functions for Java code, under {@code assumptions}; see {@link Evaluator#context}. */
    public static dev.crain.bjteprobe.query.schema.FunctionContext context(Scan scan, dev.crain.bjteprobe.core.Assumption... assumptions) {
        return Evaluator.of(scan).context(List.of(assumptions));
    }

    /** Checks with the installed schema and runs a document, such as a Java DSL query's; returns one result per query. */
    public static List<Result> run(Document document, Scan scan) {
        return run(new SourceText("<java>", ""), Checker.check(document, Map.of(), Schema.installed(), Optional.of(scan)), scan).results();
    }

    private static Ran run(SourceText source, Checker.Checked checked, Scan scan) {
        if (checked.hasErrors()) {
            throw new QueryException(source, checked.problems());
        }
        Evaluator evaluator = Evaluator.of(scan);
        List<Result> results = new ArrayList<>();
        for (Plan.Statement statement : checked.statements()) {
            results.add(evaluator.run(statement));
        }
        return new Ran(results, checked.problems());
    }
}
