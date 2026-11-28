package dev.crain.bjteprobe.query.dsl;

import dev.crain.bjteprobe.core.Fact;
import dev.crain.bjteprobe.core.Scan;
import dev.crain.bjteprobe.query.Queries;
import dev.crain.bjteprobe.query.eval.Checker;
import dev.crain.bjteprobe.query.eval.Result;
import dev.crain.bjteprobe.query.schema.Domains;
import dev.crain.bjteprobe.query.schema.QType;
import dev.crain.bjteprobe.query.schema.Schema;
import dev.crain.bjteprobe.query.text.Printer;
import dev.crain.bjteprobe.query.tree.Document;
import dev.crain.bjteprobe.query.tree.QueryNode;
import dev.crain.bjteprobe.query.tree.Statement;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.SequencedSet;
import java.util.function.Function;

/**
 * A query built with the Java DSL. {@code R} is what each row holds: {@link Row1} to {@link Row4}, a {@link Row} of
 * any number of columns, or {@link dev.crain.bjteprobe.core.Tri} for {@code exists}.
 *
 * <p>{@link #document()} is the query with the definitions it calls, the same tree the text parser builds from
 * {@link #toText()}. A query keeps the {@link Settings} in force when it was built, and its document wraps it in a
 * {@code with} block for them, which brings in the domains its handles come from ({@code with domain spring}).
 */
public final class Query<R> {
    private final QueryNode node;
    private final List<QType<?>> columns;
    private final List<Def> uses;
    private final Function<List<Object>, R> row;
    private final List<Statement.Setting> settings;
    /** The assumption configurations the settings switch on, declared before the block ({@link Settings#assumptions}). */
    private final List<Statement.Assumptions> declared;

    private Query(QueryNode node, List<QType<?>> columns, List<Def> uses, Function<List<Object>, R> row, List<Statement.Setting> settings,
            List<Statement.Assumptions> declared) {
        this.node = node;
        this.columns = List.copyOf(columns);
        this.uses = List.copyOf(uses);
        this.row = row;
        this.settings = List.copyOf(settings);
        this.declared = List.copyOf(declared);
    }

    /**
     * A query over {@code node}, built now: it keeps the current {@link Settings}. For DSL entry points in other
     * modules ({@code Flow.of(...)}); {@code row} turns a result row's values into {@code R}.
     */
    public static <R> Query<R> of(QueryNode node, List<QType<?>> columns, List<Def> uses, Function<List<Object>, R> row) {
        return new Query<>(node, columns, uses, row, Settings.current().nodes(), Settings.current().declarations());
    }

    public Query<R> assuming(Assumed... assumptions) {
        List<QueryNode.Assume> all = new ArrayList<>(node.assuming());
        Arrays.stream(assumptions).map(Assumed::node).forEach(all::add);
        return new Query<>(node.assuming(all), columns, uses, row, settings, declared);
    }

    /**
     * {@code groupedBy k, ...}: each row of the select is a group of rows with equal keys, and each column is one of
     * these keys (the same term) or {@link Dsl#count()}. Only a select is grouped. A second call adds keys.
     */
    public Query<R> groupedBy(Term<?>... keys) {
        if (!(node instanceof QueryNode.Select select)) {
            throw new IllegalArgumentException("Only a select is grouped");
        }
        return new Query<>(select.groupedBy(Arrays.stream(keys).map(Term::node).toList()), columns, uses(keys), row, settings, declared);
    }

    /**
     * {@code orderedBy k, ...}: the rows ordered by these keys, ascending: by the first; the ties among them, and the rows
     * it has no value for, by the next, and so on. A key is a term, or keys combined: {@code k1.then(k2)}, which is
     * {@code k1, k2}, or {@code Ordering.by(k1).and(k2)}. Only a select is ordered; in a grouped one, a key is a
     * {@code groupedBy} key or {@link Dsl#count()}. A second call adds keys.
     */
    public Query<R> orderedBy(OrderKey... keys) {
        if (!(node instanceof QueryNode.Select select)) {
            throw new IllegalArgumentException("Only a select is ordered");
        }
        return new Query<>(select.orderedBy(Arrays.stream(keys).flatMap(key -> key.keys().stream()).toList()), columns, uses(keys), row, settings, declared);
    }

    /** This query's definitions, then those {@code terms} call. */
    private List<Def> uses(OrderKey... terms) {
        SequencedSet<Def> all = new LinkedHashSet<>(uses);
        Arrays.stream(terms).forEach(term -> all.addAll(term.uses()));
        return new ArrayList<>(all);
    }

    public QueryNode node() {
        return node;
    }

    /** The settings this query was built with, as a {@code with} block writes them. */
    public List<Statement.Setting> settings() {
        return settings;
    }

    /** The column types; empty for {@code exists}. */
    public List<QType<?>> columns() {
        return columns;
    }

    public List<Def> uses() {
        return uses;
    }

    /**
     * The definitions this query calls, each after the ones it calls, then the query, in a {@code with} block for its
     * settings. The block brings in the domains its names come from, as the namespaces that bundle them
     * ({@code with domain spring}), with any the settings name; it holds the definitions too, since their bodies need
     * them. A definition a domain exports is the domain's, so the query calls it by name and doesn't copy it.
     */
    public Document document() {
        return document(false);
    }

    /**
     * {@link #document()}, or with {@code verbose}, the full print: the {@code with domain} block lists each area the
     * names come from ({@code with domain [spring.annotations, spring.beans]}), and every relation, function and
     * definition a domain registers is written qualified by its area ({@code beans.enabled(b)}). Both parse back to
     * the tree they print, and run alike.
     */
    public Document document(boolean verbose) {
        SequencedSet<Def> ordered = new LinkedHashSet<>();
        Schema schema = Schema.installed();
        uses.forEach(def -> addInOrder(def, ordered, schema));
        List<Statement> written = new ArrayList<>();
        ordered.forEach(def -> written.add(def.definition()));
        written.add(new Statement.Run(node));
        List<Statement.Setting> others = settings.stream().filter(setting -> !setting.name().equals(Schema.DOMAIN.name())).toList();
        Domains named = settings.stream().filter(setting -> setting.name().equals(Schema.DOMAIN.name())).findFirst()
                .map(setting -> Domains.read(setting.value())).orElse(Domains.NONE);
        // Where the names come from, read with every domain in scope: the handles qualify a name two domains share.
        List<Statement> resolved = new ArrayList<>(declared);
        resolved.addAll(others.isEmpty() ? written : List.of(new Statement.With(others, written)));
        Checker.Resolution resolution = Checker.resolve(new Document(List.of(), resolved), schema);
        Domains derived = new Domains(resolution.domains().stream().map(domain -> verbose ? domain.path() : domain.bundle()).toList());
        Domains domains = named.plus(derived);
        List<Statement> body = verbose ? written.stream().map(statement -> Qualify.statement(statement, resolution.names(), schema)).toList()
                : written;
        // The configurations an assumptions setting names come first, declared once, as text declares them.
        List<Statement> statements = new ArrayList<>(declared);
        if (domains.isEmpty()) {
            statements.addAll(body.subList(0, body.size() - 1));
            statements.add(others.isEmpty() ? body.getLast() : new Statement.With(others, List.of(body.getLast())));
            return new Document(List.of(), statements);
        }
        List<Statement.Setting> all = new ArrayList<>();
        all.add(new Statement.Setting(Schema.DOMAIN.name(), domains.write()));
        all.addAll(others);
        statements.add(new Statement.With(all, body));
        return new Document(List.of(), statements);
    }

    public String toText() {
        return Printer.print(document());
    }

    /** The full print: see {@link #document(boolean)}. */
    public String toText(boolean verbose) {
        return Printer.print(document(verbose));
    }

    /** Checks and runs the query against {@code scan}; type errors throw {@link Queries.QueryException}. */
    public Result evaluate(Scan scan) {
        return Queries.run(document(), scan).getLast();
    }

    /**
     * Checks and runs the query against {@code scan}: its rows, typed, beside the result they came from, so
     * {@code from(b).select(...).run(scan).rows()} are the rows' values and {@link Answer#facts()} keep each one's truth
     * and evidence.
     */
    public Answer<R> run(Scan scan) {
        Result result = evaluate(scan);
        return new Answer<>(typed(result), result);
    }

    /**
     * What {@link #run} gives: each row as a fact (its value typed; for {@code exists}, one fact holding the answer), and
     * the result, which says how complete the rows are, under which settings, with what diagnostics.
     */
    public record Answer<R>(List<Fact<R>> facts, Result result) {
        public Answer {
            facts = List.copyOf(facts);
        }

        /** The rows' values, in order: each row's {@code Row1}, {@link Row}, or for {@code exists} the answer. */
        public List<R> rows() {
            return facts.stream().map(Fact::value).toList();
        }
    }

    /** The rows, typed; for {@code exists}, one fact holding the answer. */
    public List<Fact<R>> rows(Scan scan) {
        return typed(evaluate(scan));
    }

    @SuppressWarnings("unchecked")
    private List<Fact<R>> typed(Result result) {
        return switch (result) {
            case Result.Table table -> table.rows().stream().map(fact -> fact.withValue(row.apply(fact.value()))).toList();
            case Result.Truth truth -> List.of((Fact<R>) truth.answer());
        };
    }

    @Override
    public String toString() {
        return toText();
    }

    /** {@code def}, after the definitions it calls; not one a domain exports, which the query calls by name. */
    private static void addInOrder(Def def, SequencedSet<Def> ordered, Schema schema) {
        if (ordered.contains(def) || schema.domainOf(def).isPresent()) {
            return;
        }
        def.uses().forEach(used -> addInOrder(used, ordered, schema));
        ordered.add(def);
    }
}
