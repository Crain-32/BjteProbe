package dev.crain.bjteprobe.cli;

import dev.crain.bjteprobe.core.Scan;
import dev.crain.bjteprobe.query.eval.Checker;
import dev.crain.bjteprobe.query.schema.Domains;
import dev.crain.bjteprobe.query.schema.Schema;
import dev.crain.bjteprobe.query.syntax.Problem;
import dev.crain.bjteprobe.query.syntax.SourceText;
import dev.crain.bjteprobe.query.syntax.Span;
import dev.crain.bjteprobe.query.text.Library;
import dev.crain.bjteprobe.query.text.Parsed;
import dev.crain.bjteprobe.query.text.Parser;
import dev.crain.bjteprobe.query.tree.Document;
import dev.crain.bjteprobe.query.tree.Node;
import dev.crain.bjteprobe.query.tree.QueryNode;
import dev.crain.bjteprobe.query.tree.Statement;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * The query file with the command line's settings around it. With {@code --with W} and {@code --assume A}, the
 * document runs as
 *
 * <pre>
 * &lt;the file's imports&gt;
 * with domain &lt;every domain the file names&gt; {
 *     assumptions &lt;cli&gt; = A
 *     with assumptions &lt;cli&gt;, W {
 *         &lt;the file's statements&gt;
 *     }
 * }
 * </pre>
 *
 * The configuration is switched on inside the file's domains, because the checker reads a configuration's assumptions
 * with the domains of the block that switches it on: {@code --assume 'profiles("prod")'} then works on a file that says
 * {@code with domain spring { ... }}. A file that names no domain has no outer block, so a domain's assumption needs
 * {@code --with 'domain spring'}, and the error says so against the flag. Without {@code --assume} there is no outer
 * block either: {@code --with W} alone wraps the file's statements in {@code with W { ... }}. The domains are those
 * the file's {@code with domain} settings name, at any depth, that the schema knows (an unknown one is the file's own
 * error, reported once, where it is written).
 *
 * <p>The configuration's name is {@code <cli>}, which the grammar can't write, so no name the file declares or switches
 * on can clash with it: the wrap is a tree, never text. A header prints {@code assumptions <cli> = ...}, which doesn't
 * parse if copied back into a file. A file that switches on {@code cli} without declaring it gets its own
 * {@code UNKNOWN_ASSUMPTIONS} error.
 *
 * <p>The flags are parsed as the grammar's setting list and assumption list ({@link Parser#settings},
 * {@link Parser#assumptions}), never spliced in as text, so a flag that would close the block or add a statement is a
 * usage error. The file's own {@code with} and {@code assumptions} nest inside, where the language's nesting decides:
 * an inner {@code with} overrides a setting, and {@code domain} adds.
 *
 * <p>Problems keep their own coordinates: one in the file is reported at the file's line and column, one in a flag
 * against the flag ({@code <--with>:1:9}). The flags' nodes are given spans past the end of the file's text, and a
 * problem is mapped back to the text its span falls in.
 */
public final class QueryDocument {
    /** A text a span may point into, and where its offsets start in the combined spans. */
    private record Segment(SourceText source, int base) {
        boolean holds(Span span) {
            return span.start() >= base && span.start() <= base + source.text().length();
        }
    }

    private final Parsed parsed;
    private final Document document;
    private final Map<Node, Span> spans;
    private final List<Segment> segments;
    private final Optional<String> configuration;
    private final List<Problem> syntax;

    private QueryDocument(Parsed parsed, List<Problem> syntax, Document document, Map<Node, Span> spans, List<Segment> segments,
            Optional<String> configuration) {
        this.parsed = parsed;
        this.syntax = List.copyOf(syntax);
        this.document = document;
        this.spans = spans;
        this.segments = List.copyOf(segments);
        this.configuration = configuration;
    }

    /**
     * Parses {@code file} and the flags. A syntax error in a flag is a {@link UsageException} naming the flag; one in
     * the file is left for {@link #syntaxProblems()}.
     */
    public static QueryDocument of(SourceText file, Optional<String> with, Optional<String> assume) {
        Parsed parsed = Parser.parse(file);
        return of(parsed, parsed.document(), Map.of(), parsed.problems(), with, assume);
    }

    /**
     * Part of a parsed file, with the flags around it: the TUI's statement at the cursor, which is {@code document}
     * (built from {@code parsed}'s own nodes, so its problems keep the file's lines and columns), with
     * {@code extraSpans} for the nodes made anew (a {@code with} block holding fewer statements) and
     * {@code syntax} the file's syntax problems that concern it.
     */
    public static QueryDocument of(Parsed parsed, Document document, Map<Node, Span> extraSpans, List<Problem> syntax, Optional<String> with,
            Optional<String> assume) {
        SourceText file = parsed.source();
        Optional<Parser.Fragment<List<Statement.Setting>>> settings = with.map(text -> flag(Parser.settings(new SourceText("<--with>", text))));
        Optional<Parser.Fragment<List<QueryNode.Assume>>> assumptions = assume.map(text -> flag(Parser.assumptions(new SourceText("<--assume>", text))));
        List<Segment> segments = new ArrayList<>();
        segments.add(new Segment(file, 0));
        Map<Node, Span> spans;
        if (extraSpans.isEmpty()) {
            spans = parsed.spans();
        } else {
            spans = new IdentityHashMap<>(parsed.spans());
            spans.putAll(extraSpans);
        }
        if (settings.isEmpty() && assumptions.isEmpty()) {
            return new QueryDocument(parsed, syntax, document, spans, segments, Optional.empty());
        }
        spans = new IdentityHashMap<>(spans);
        int base = file.text().length() + 1;
        List<Statement.Setting> blockSettings = new ArrayList<>();
        Optional<String> configuration = Optional.empty();
        List<Statement> outer = new ArrayList<>();
        if (assumptions.isPresent()) {
            Parser.Fragment<List<QueryNode.Assume>> fragment = assumptions.get();
            configuration = Optional.of(CONFIGURATION);
            outer.add(new Statement.Assumptions(CONFIGURATION, fragment.value()));
            blockSettings.add(new Statement.Setting(Schema.ASSUMPTIONS, new Statement.Word(CONFIGURATION)));
            base = shift(fragment, spans, segments, base);
        }
        if (settings.isPresent()) {
            Parser.Fragment<List<Statement.Setting>> fragment = settings.get();
            blockSettings.addAll(fragment.value());
            base = shift(fragment, spans, segments, base);
        }
        outer.add(new Statement.With(blockSettings, document.statements()));
        List<String> domains = assumptions.isPresent() ? domains(parsed.document()) : List.of();
        List<Statement> statements = domains.isEmpty() ? outer
                : List.of(new Statement.With(List.of(new Statement.Setting(Schema.DOMAIN.name(), new Domains(domains).write())), outer));
        return new QueryDocument(parsed, syntax, new Document(document.imports(), statements), spans, segments, configuration);
    }

    /** The name of the configuration {@code --assume} declares: one the grammar can't write, so nothing in a file clashes. */
    public static final String CONFIGURATION = "<cli>";

    private static <T> Parser.Fragment<T> flag(Parser.Fragment<T> fragment) {
        Optional<Problem> error = fragment.problems().stream().filter(Problem::isError).findFirst();
        if (error.isPresent()) {
            throw new UsageException(error.get().render(fragment.source()).lines().findFirst().orElse(""));
        }
        return fragment;
    }

    /** Adds the fragment's spans after {@code base}, so they can't be taken for the file's; returns the next base. */
    private static int shift(Parser.Fragment<?> fragment, Map<Node, Span> spans, List<Segment> segments, int base) {
        fragment.spans().forEach((node, span) -> spans.put(node, span.isNone() ? span : new Span(span.start() + base, span.end() + base)));
        segments.add(new Segment(fragment.source(), base));
        return base + fragment.source().text().length() + 1;
    }

    /**
     * Every domain the file's {@code with domain} settings name, at any depth, in the order first written, that the
     * installed schema knows. The whole file's, also for the TUI's statement at the cursor, so it runs as in the buffer.
     */
    static List<String> domains(Document document) {
        Set<String> named = new LinkedHashSet<>();
        collect(document.statements(), named);
        Schema schema = Schema.installed();
        return named.stream().filter(schema::isDomain).toList();
    }

    private static void collect(List<Statement> statements, Set<String> named) {
        for (Statement statement : statements) {
            if (statement instanceof Statement.With with) {
                for (Statement.Setting setting : with.settings()) {
                    if (setting.name().equals(Schema.DOMAIN.name())) {
                        try {
                            named.addAll(Schema.DOMAIN.read(setting.value()).written());
                        } catch (IllegalArgumentException malformed) {
                            // The file's own block reports it.
                        }
                    }
                }
                collect(with.body(), named);
            }
        }
    }

    /** The query file as read. */
    public SourceText file() {
        return parsed.source();
    }

    /** The document that runs: the file's, wrapped when a flag is given. */
    public Document document() {
        return document;
    }

    /** The name of the configuration {@code --assume} declares, if it was given. */
    public Optional<String> configuration() {
        return configuration;
    }

    /** The file's syntax problems (errors and warnings); with an error, nothing is checked or run. */
    public List<Problem> syntaxProblems() {
        return syntax;
    }

    /** Whether {@link #syntaxProblems()} holds an error. */
    public boolean hasSyntaxErrors() {
        return syntax.stream().anyMatch(Problem::isError);
    }

    /** The file as parsed: its whole tree, spans and syntax problems. */
    public Parsed parsed() {
        return parsed;
    }

    /** Type-checks the document with the installed schema; {@code scan} lets the checker warn about classes it lacks. */
    public Checker.Checked check(Optional<Scan> scan, Library library) {
        Checker.Checked checked = Checker.check(document, spans, Schema.installed(), scan, library);
        if (segments.size() == 1) {
            return checked;
        }
        return new Checker.Checked(checked.statements(), checked.definitions(), checked.problems().stream().map(this::advised).toList());
    }

    /**
     * A problem in a flag whose message says to {@code add 'with domain X'} says how to do that from the command line
     * instead: the wrap's blocks aren't text the user can edit.
     */
    private Problem advised(Problem problem) {
        java.util.regex.Matcher listed = LISTED.matcher(problem.message());
        if (configuration.isPresent() && problem.code().equals("UNKNOWN_ASSUMPTIONS") && listed.find()) {
            // The configurations a file can switch on: not <cli>, which it can't write.
            List<String> names = java.util.Arrays.stream(listed.group(2).split(", ")).filter(name -> !name.equals(CONFIGURATION)).toList();
            String message = problem.message().substring(0, listed.start()) + "named " + listed.group(1) + (names.isEmpty()
                    ? "; declare one before the block: assumptions " + listed.group(1) + " = ..."
                    : "; the configurations are " + String.join(", ", names));
            return new Problem(problem.severity(), problem.code(), message, problem.span());
        }
        if (segment(problem.span()).base() == 0) {
            return problem;
        }
        java.util.regex.Matcher advice = BRING_IN.matcher(problem.message());
        if (!advice.find()) {
            return problem;
        }
        String domain = advice.group(1);
        String message = problem.message().substring(0, advice.start()) + ": pass --with 'domain " + domain + "', or name the domain in the query file: with domain "
                + domain + " { ... }";
        return new Problem(problem.severity(), problem.code(), message, problem.span());
    }

    private static final java.util.regex.Pattern LISTED = java.util.regex.Pattern.compile("named (\\S+); the configurations are (.*)$");

    private static final java.util.regex.Pattern BRING_IN = java.util.regex.Pattern.compile(": add 'with domain ([^']+)'$");

    /** {@code name:line:column: severity CODE: message}, the line and a caret, against the text the problem is in. */
    public String render(Problem problem) {
        Segment segment = segment(problem.span());
        return local(problem, segment).render(segment.source());
    }

    /** Where the problem is: {@code name:line:column}, or the file's name for a problem with no position. */
    public String location(Problem problem) {
        Segment segment = segment(problem.span());
        Span span = local(problem, segment).span();
        if (span.isNone()) {
            return segment.source().name();
        }
        SourceText source = segment.source();
        return source.name() + ":" + source.line(span.start()) + ":" + source.column(span.start());
    }

    private Segment segment(Span span) {
        if (span.isNone()) {
            return segments.getFirst();
        }
        for (int i = segments.size() - 1; i >= 0; i--) {
            if (segments.get(i).holds(span)) {
                return segments.get(i);
            }
        }
        return segments.getFirst();
    }

    private static Problem local(Problem problem, Segment segment) {
        Span span = problem.span();
        if (span.isNone() || segment.base() == 0) {
            return problem;
        }
        int length = segment.source().text().length();
        Span shifted = new Span(Math.min(span.start() - segment.base(), length), Math.min(Math.max(span.end() - segment.base(), span.start() - segment.base()), length));
        return new Problem(problem.severity(), problem.code(), problem.message(), shifted);
    }
}
