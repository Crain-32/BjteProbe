package dev.crain.bjteprobe.cli;

import dev.crain.bjteprobe.query.schema.Schema;
import dev.crain.bjteprobe.query.syntax.Problem;
import dev.crain.bjteprobe.query.syntax.Span;
import dev.crain.bjteprobe.query.text.Parsed;
import dev.crain.bjteprobe.query.tree.Document;
import dev.crain.bjteprobe.query.tree.Expr;
import dev.crain.bjteprobe.query.tree.Import;
import dev.crain.bjteprobe.query.tree.Node;
import dev.crain.bjteprobe.query.tree.QueryNode;
import dev.crain.bjteprobe.query.tree.Statement;
import java.lang.reflect.RecordComponent;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * The statement at the cursor (Ctrl-E), found from the parse's spans, and the document that runs it alone: the file's
 * symbol imports, the {@code def}s it uses (transitively, with the imports that bring them), the {@code assumptions} its
 * blocks switch on, and the {@code with} blocks around it and around those declarations. Nothing after it, and nothing
 * it doesn't use. Its nodes are the parse's own, so a problem in it is reported at the buffer's line and column; a
 * {@code with} block or an import made anew, holding less, takes the original's span.
 *
 * <p>An error in anything the statement depends on stops it: the statement itself and what it chains into, the
 * definitions it uses, the configurations it switches on, and the blocks around it. Errors elsewhere are shown and
 * don't stop it.
 * <ul>
 *   <li>A type-checking error stops it when the sub-document's own check has it: the sub-document holds exactly the
 *       dependencies above, so an error in a definition or configuration it doesn't use isn't there.
 *   <li>A syntax error stops it when it lies in a dependency's region ({@link #holds}). The grammar has no
 *       statement-to-statement chaining ({@code then} and {@code ,} join {@code orderedBy} keys and columns inside one
 *       statement), but a typo can make the parser read on into the next statement's text ({@code select b.}, then
 *       {@code from type t ...} on the next line, parses as {@code b.from}) or drop a statement and resume at the next.
 *       So a statement's region runs from its start past its end, to the start of the next statement, definition,
 *       configuration, block or import the parser kept (else the end of the text): an error there, before anything
 *       else begins, may be its chain. It stops earlier at a word that begins something of its own ({@code from},
 *       {@code exists}, {@code flow}, {@code def}, {@code with}, {@code assumptions}, {@code import}) or a closing
 *       brace, comments skipped: text the parser dropped from there was another statement, and its errors aren't this
 *       one's. A block's region is its header, up to its opening brace. A definition or configuration the parser
 *       dropped is found by the {@code def name} or {@code assumptions name} before its error. Symbol imports are in
 *       every statement's scope (a failed one can change which class a simple name means), so their errors stop it.
 *   <li>The blocks it keeps (around it, and around the declarations it uses) switch their configurations on in the
 *       sub-document too, so those configurations are kept, to a fixed point.
 * </ul>
 */
record TuiStatement(Statement.Run run, Span span, Document document, Map<Node, Span> extraSpans, List<Span> regions) {

    /** The statement at {@code offset}, or why there is none. */
    sealed interface Found permits Ok, None {
    }

    record Ok(TuiStatement statement) implements Found {
    }

    record None(String reason) implements Found {
    }

    /**
     * The statement whose span holds {@code offset}; else, with the cursor between statements, the last one that starts
     * before it, else the first. With the cursor in a {@code def} or an {@code assumptions} declaration, none.
     */
    static Found at(Parsed parsed, int offset) {
        List<Statement.Run> runs = new ArrayList<>();
        collect(parsed.document().statements(), runs);
        Optional<Statement> declaration = declarationAt(parsed, parsed.document().statements(), offset);
        Statement.Run chosen = null;
        for (Statement.Run run : runs) {
            if (contains(parsed.span(run), offset)) {
                chosen = run;
            }
        }
        if (chosen == null && declaration.isPresent()) {
            return new None(switch (declaration.get()) {
                case Statement.Definition definition -> "the cursor is in def " + definition.name() + ", not a statement; put it on a from, exists or flow";
                case Statement.Assumptions assumptions -> "the cursor is in assumptions " + assumptions.name()
                        + ", not a statement; put it on a from, exists or flow";
                default -> "no statement at the cursor";
            });
        }
        if (chosen == null) {
            for (Statement.Run run : runs) {
                Span span = parsed.span(run);
                if (!span.isNone() && span.start() <= offset) {
                    chosen = run;
                }
            }
        }
        if (chosen == null && !runs.isEmpty()) {
            chosen = runs.getFirst();
        }
        if (chosen == null) {
            return new None(parsed.hasErrors() ? "no statement parsed; see the syntax errors (F5)" : "the buffer has no statement to run");
        }
        // What it uses: its definitions, transitively (those declared before it, as the checker reads them in order), and
        // the configurations the blocks around it switch on.
        List<Statement.With> enclosing = new ArrayList<>();
        enclosing(parsed.document().statements(), chosen, enclosing);
        Set<String> used = new HashSet<>();
        called(chosen.query(), used);
        List<Statement.Definition> before = new ArrayList<>();
        definitionsBefore(parsed.document().statements(), chosen, before);
        for (boolean grew = true; grew; ) {
            grew = false;
            for (Statement.Definition definition : before) {
                if (used.contains(definition.name())) {
                    Set<String> more = new HashSet<>();
                    called(definition.body(), more);
                    grew |= used.addAll(more);
                }
            }
        }
        // The configurations the blocks it keeps switch on: those around it, and those around a definition or
        // configuration it keeps, which switch theirs on in the sub-document too; so to a fixed point.
        Set<String> switched = new HashSet<>();
        enclosing.forEach(with -> switched.addAll(switchedOn(with)));
        Map<Node, Span> extra;
        List<Statement> statements;
        List<Node> depended;
        while (true) {
            extra = new IdentityHashMap<>();
            statements = new ArrayList<>();
            depended = new ArrayList<>();
            depended.add(chosen);
            depended.addAll(enclosing);
            keep(parsed, parsed.document().statements(), chosen, used, switched, statements, extra, depended);
            Set<String> more = new HashSet<>();
            blocks(statements, more);
            if (!switched.addAll(more)) {
                break;
            }
        }
        List<Import> imports = new ArrayList<>();
        for (Import item : parsed.document().imports()) {
            if (item.kind() != Import.Kind.DEFINITIONS) {
                imports.add(item);
                depended.add(item);
                continue;
            }
            List<String> members = item.members().stream().filter(used::contains).toList();
            if (members.isEmpty()) {
                continue;
            }
            Import kept = members.size() == item.members().size() ? item : new Import(item.path(), item.kind(), members);
            if (kept != item) {
                extra.put(kept, parsed.span(item));
            }
            imports.add(kept);
            depended.add(item);
        }
        List<Span> regions = new ArrayList<>(regions(parsed, depended));
        regions.addAll(dropped(parsed, used, switched));
        return new Ok(new TuiStatement(chosen, parsed.span(chosen), new Document(imports, statements), extra, List.copyOf(regions)));
    }

    /** {@code def name} or {@code assumptions name}, as a declaration the parser dropped starts. */
    private static final java.util.regex.Pattern DECLARATION = java.util.regex.Pattern.compile("(?<![\\w$])(def|assumptions)\\s+([A-Za-z_$][\\w$]*)");

    /**
     * Each syntax error in text the parser dropped (no node holds it) where the dropped text is the declaration of a
     * definition the statement uses or a configuration it switches on: the nearest {@code def name} or
     * {@code assumptions name} before the error, with no node starting between the two. A definition with a typo is
     * dropped, and the statement that calls it then fails its check anyway; this marks the typo as the reason.
     */
    private static List<Span> dropped(Parsed parsed, Set<String> used, Set<String> switched) {
        List<Span> spans = new ArrayList<>();
        parsed.document().imports().forEach(item -> spans.add(parsed.span(item)));
        nodes(parsed, parsed.document().statements(), spans);
        String text = parsed.source().text();
        List<Span> regions = new ArrayList<>();
        for (Problem problem : parsed.problems()) {
            int at = problem.span().start();
            // An error at a node's first token may be the dropped text's before it (a def ending in 'then', say).
            if (problem.span().isNone() || !problem.isError() || spans.stream().anyMatch(span -> !span.isNone() && span.start() < at && at < span.end())) {
                continue;
            }
            int from = spans.stream().filter(span -> !span.isNone() && span.end() <= at).mapToInt(Span::end).max().orElse(0);
            java.util.regex.Matcher declaration = DECLARATION.matcher(text.substring(from, Math.min(at, text.length())));
            String kind = null;
            String name = null;
            while (declaration.find()) {
                kind = declaration.group(1);
                name = declaration.group(2);
            }
            if (name != null && (kind.equals("def") ? used : switched).contains(name)) {
                regions.add(new Span(at, at + 1));
            }
        }
        return regions;
    }

    /** The spans of every statement, at any depth, except blocks (whose spans cover what the parser dropped inside them). */
    private static void nodes(Parsed parsed, List<Statement> statements, List<Span> spans) {
        for (Statement statement : statements) {
            if (statement instanceof Statement.With with) {
                nodes(parsed, with.body(), spans);
            } else {
                spans.add(parsed.span(statement));
            }
        }
    }

    /**
     * Whether {@code problem}, a syntax problem of the buffer, lies where the statement depends on: in its region, or
     * in that of a definition it uses, a configuration it switches on, a block around it or one of those, or an import
     * it needs.
     */
    boolean holds(Problem problem) {
        if (problem.span().isNone()) {
            return false;
        }
        int at = problem.span().start();
        return regions.stream().anyMatch(region -> region.start() <= at && at < region.end());
    }

    /**
     * The regions of {@code depended}: each node's, from its start to the start of the next node of the file (an
     * import, a statement, a definition, a configuration or a block, at any depth), else past the end of the text. A
     * block's region so ends at its first statement, whose region is its own.
     */
    private static List<Span> regions(Parsed parsed, List<Node> depended) {
        List<Integer> starts = new ArrayList<>();
        parsed.document().imports().forEach(item -> start(parsed, item, starts));
        starts(parsed, parsed.document().statements(), starts);
        Collections.sort(starts);
        int end = parsed.source().text().length() + 1;
        List<Span> regions = new ArrayList<>();
        for (Node node : depended) {
            Span span = parsed.span(node);
            if (span.isNone()) {
                continue;
            }
            if (node instanceof Statement.With with) {
                regions.add(new Span(span.start(), header(parsed, with, span)));
            } else {
                int next = starts.stream().filter(start -> start > span.start()).findFirst().orElse(end);
                regions.add(new Span(span.start(), Math.max(span.end(), cut(parsed.source().text(), span.end(), next))));
            }
        }
        return List.copyOf(regions);
    }

    private static final java.util.regex.Pattern COMMENT = java.util.regex.Pattern.compile("//[^\\n]*");

    /** What starts a statement, a definition, a configuration, a block or an import; or ends a block. */
    private static final java.util.regex.Pattern BEGINS = java.util.regex.Pattern.compile("(?<![\\w$.])(from|exists|flow|def|with|assumptions|import)(?![\\w$])|}");

    /**
     * Where the text after a node, up to {@code next}, stops being its possible chain: at the first word that begins
     * something else ({@code from}, {@code def}, {@code with}, ...) or a closing brace, comments skipped. Text the parser
     * dropped there began a statement of its own, so its errors aren't this node's.
     */
    private static int cut(String text, int from, int next) {
        int to = Math.min(next, text.length());
        if (from >= to) {
            return next;
        }
        String gap = COMMENT.matcher(text.substring(from, to)).replaceAll(m -> " ".repeat(m.group().length()));
        java.util.regex.Matcher begins = BEGINS.matcher(gap);
        return begins.find() ? from + begins.start() : next;
    }

    /**
     * Where a block's header ends: just past the opening brace after its last setting. (A syntax error in a header drops
     * the whole block, so this matters little; a statement the parser dropped inside the block is not the block's.)
     */
    private static int header(Parsed parsed, Statement.With with, Span span) {
        int from = span.start();
        for (Statement.Setting setting : with.settings()) {
            Span at = parsed.span(setting);
            if (!at.isNone()) {
                from = Math.max(from, at.end());
            }
        }
        int brace = parsed.source().text().indexOf('{', from);
        return brace < 0 || brace >= span.end() ? span.end() : brace + 1;
    }

    private static void starts(Parsed parsed, List<Statement> statements, List<Integer> starts) {
        for (Statement statement : statements) {
            start(parsed, statement, starts);
            if (statement instanceof Statement.With with) {
                starts(parsed, with.body(), starts);
            }
        }
    }

    private static void start(Parsed parsed, Node node, List<Integer> starts) {
        Span span = parsed.span(node);
        if (!span.isNone()) {
            starts.add(span.start());
        }
    }

    private static boolean same(List<Statement> left, List<Statement> right) {
        if (left.size() != right.size()) {
            return false;
        }
        for (int i = 0; i < left.size(); i++) {
            if (left.get(i) != right.get(i)) {
                return false;
            }
        }
        return true;
    }

    private static boolean contains(Span span, int offset) {
        return !span.isNone() && span.start() <= offset && offset <= span.end();
    }

    private static void collect(List<Statement> statements, List<Statement.Run> runs) {
        for (Statement statement : statements) {
            switch (statement) {
                case Statement.Run run -> runs.add(run);
                case Statement.With with -> collect(with.body(), runs);
                default -> {
                }
            }
        }
    }

    private static Optional<Statement> declarationAt(Parsed parsed, List<Statement> statements, int offset) {
        for (Statement statement : statements) {
            switch (statement) {
                case Statement.Definition definition when contains(parsed.span(definition), offset) -> {
                    return Optional.of(definition);
                }
                case Statement.Assumptions assumptions when contains(parsed.span(assumptions), offset) -> {
                    return Optional.of(assumptions);
                }
                case Statement.With with -> {
                    Optional<Statement> inside = declarationAt(parsed, with.body(), offset);
                    if (inside.isPresent()) {
                        return inside;
                    }
                }
                default -> {
                }
            }
        }
        return Optional.empty();
    }

    /** Adds the {@code with} blocks around {@code chosen} to {@code into}, outermost first; returns whether it was found. */
    private static boolean enclosing(List<Statement> statements, Statement.Run chosen, List<Statement.With> into) {
        for (Statement statement : statements) {
            if (statement == chosen) {
                return true;
            }
            if (statement instanceof Statement.With with) {
                into.add(with);
                if (enclosing(with.body(), chosen, into)) {
                    return true;
                }
                into.removeLast();
            }
        }
        return false;
    }

    /** Adds the definitions declared before {@code chosen}, at any depth, in order; returns whether it was reached. */
    private static boolean definitionsBefore(List<Statement> statements, Statement.Run chosen, List<Statement.Definition> into) {
        for (Statement statement : statements) {
            switch (statement) {
                case Statement.Run run when run == chosen -> {
                    return true;
                }
                case Statement.Definition definition -> into.add(definition);
                case Statement.With with -> {
                    if (definitionsBefore(with.body(), chosen, into)) {
                        return true;
                    }
                }
                default -> {
                }
            }
        }
        return false;
    }

    /** Adds the configurations every block of {@code statements} switches on, at any depth. */
    private static void blocks(List<Statement> statements, Set<String> into) {
        for (Statement statement : statements) {
            if (statement instanceof Statement.With with) {
                into.addAll(switchedOn(with));
                blocks(with.body(), into);
            }
        }
    }

    /** The configurations a block's {@code assumptions} setting names. */
    private static Set<String> switchedOn(Statement.With with) {
        Set<String> names = new HashSet<>();
        for (Statement.Setting setting : with.settings()) {
            if (setting.name().equals(Schema.ASSUMPTIONS)) {
                switch (setting.value()) {
                    case Statement.Word word -> names.add(word.word());
                    case Statement.Items items -> items.items().forEach(item -> {
                        if (item instanceof Statement.Word word) {
                            names.add(word.word());
                        }
                    });
                    default -> {
                    }
                }
            }
        }
        return names;
    }

    /**
     * Adds the names {@code node} calls, at any depth: a call in an expression ({@code f(x)}) and a source or endpoint
     * that invokes one ({@code from f(x) r}), the two ways a definition is used. Read through the records' components,
     * so a node kind the grammar adds later is walked too.
     */
    static void called(Object node, Set<String> into) {
        switch (node) {
            case Expr.Call call -> into.add(call.function());
            case QueryNode.Invoke invoke -> into.add(invoke.function());
            default -> {
            }
        }
        switch (node) {
            case Record record -> {
                for (RecordComponent component : record.getClass().getRecordComponents()) {
                    try {
                        called(component.getAccessor().invoke(record), into);
                    } catch (ReflectiveOperationException e) {
                        throw new IllegalStateException("reading " + component + " of " + record.getClass().getName(), e);
                    }
                }
            }
            case Collection<?> items -> items.forEach(item -> called(item, into));
            case Optional<?> optional -> optional.ifPresent(item -> called(item, into));
            case null, default -> {
            }
        }
    }

    /**
     * Adds to {@code into} what of {@code statements} the chosen statement depends on, up to it: the definitions it uses
     * and the configurations it switches on, the blocks before it holding those, and the block holding it. Notes each
     * declaration kept, and each block kept for one, in {@code depended}. Returns whether the chosen statement was
     * reached.
     */
    private static boolean keep(Parsed parsed, List<Statement> statements, Statement.Run chosen, Set<String> used, Set<String> switched,
            List<Statement> into, Map<Node, Span> extra, List<Node> depended) {
        for (Statement statement : statements) {
            switch (statement) {
                case Statement.Run run when run == chosen -> {
                    into.add(run);
                    return true;
                }
                case Statement.Run run -> {
                }
                case Statement.With with -> {
                    List<Statement> body = new ArrayList<>();
                    boolean reached = keep(parsed, with.body(), chosen, used, switched, body, extra, depended);
                    if (!body.isEmpty()) {
                        Statement.With kept = same(body, with.body()) ? with : new Statement.With(with.settings(), body);
                        if (kept != with) {
                            extra.put(kept, parsed.span(with));
                        }
                        into.add(kept);
                        if (!reached) {
                            // A block around a definition or configuration it uses: a definition reads its domains there.
                            depended.add(with);
                        }
                    }
                    if (reached) {
                        return true;
                    }
                }
                case Statement.Definition definition -> {
                    if (used.contains(definition.name())) {
                        into.add(definition);
                        depended.add(definition);
                    }
                }
                case Statement.Assumptions assumptions -> {
                    if (switched.contains(assumptions.name())) {
                        into.add(assumptions);
                        depended.add(assumptions);
                    }
                }
            }
        }
        return false;
    }
}
