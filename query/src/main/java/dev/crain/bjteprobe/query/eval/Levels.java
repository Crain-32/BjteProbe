package dev.crain.bjteprobe.query.eval;

import dev.crain.bjteprobe.core.Tri;
import dev.crain.bjteprobe.query.schema.Attr;
import dev.crain.bjteprobe.query.schema.CoarseKey;
import dev.crain.bjteprobe.query.schema.FunctionDef;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Stream;

/**
 * What a query's where clause says about each of its bindings, in the order the evaluator binds them, worked out from
 * the plan alone. A conjunct of the where clause holds for every row the query gives (a row where it is FALSE is
 * dropped), so it may restrict what a binding reads, as long as reading less changes nothing but cost.
 *
 * <p><b>Partitions.</b> A binding over a {@link dev.crain.bjteprobe.query.schema.RelationDef#partitioned
 * partitioned} relation is restricted to one partition when a conjunct equates its partition key with a value known
 * before it is bound ({@code s.key == c.key}, {@code s.key == key} for a definition's parameter): only rows of
 * that partition can make the where clause TRUE, so what the read may be missing is that partition's. The restriction
 * is found in the plan, not declared by the query. The binding is read once for each row of the bindings before it,
 * before the where clause is evaluated, so also for rows the where clause then drops, and each of those reads counts
 * towards the statement's completeness: {@code from r c, r s where c.kind == "a" and s.key == c.key} reads the
 * partition of every row of {@code c}, not only of those whose kind is {@code "a"}, and is partial if any of those
 * partitions is. A conjunct equating an attribute the partitions share with a value narrows that read (below), and
 * the binding is read only for the rows of an earlier binding whose source has only the rows wanted (a subquery or a
 * definition).
 *
 * <p><b>Narrowed to partitions.</b> Without a key, a read is still narrowed by a conjunct that equates an attribute the
 * relation's partitions share ({@link dev.crain.bjteprobe.query.schema.RelationDef#sharing}) with values known before
 * it is bound, or an {@code or} of such equalities on one attribute ({@code s.format == "a"},
 * {@code (s.format == "a" or s.format == "b")}): only partitions with those values can make the where clause TRUE.
 * And a conjunct that equates the head's attribute with its value ({@code c.kind == "HEAD"}, {@link
 * dev.crain.bjteprobe.query.schema.RelationDef#headedBy}) reads only rows no partition misses. The same rules as a
 * key's: a top-level conjunct, written with variables, attributes and literals.
 *
 * <p><b>Coarse keys.</b> The last binding is bucketed when a conjunct calls a {@link
 * dev.crain.bjteprobe.query.schema.Fn2#keyed keyed} function on a value of its row alone and a value known before
 * it: its rows are grouped by their argument's bucket once, and each earlier row meets only the rows of its own bucket
 * and of {@code ANY}. The rows skipped are those the function is FALSE for, so the where clause drops them anyway;
 * for the answer to be the same, nothing skipped may have done anything else. So the call's argument on the binding's
 * row and every conjunct before it read only rows (see {@link #pure}), and only the last binding is bucketed, since
 * skipping an earlier one would skip reading the sources after it, whose completeness and diagnostics the statement
 * reports. The argument known before the binding may look something up ({@code matches(e.pattern, s.path)},
 * {@code pattern} a {@link dev.crain.bjteprobe.query.schema.Family#lookup lookup} attribute of {@code e}): it is read
 * once per earlier row to find its bucket, and the call would read the same value for any of the rows skipped. Reading
 * it once more is the same as reading it again for another row, except where no row would have read it at all (no row
 * reaches the call); so where that read reports anything the statement hadn't yet (a setting, a diagnostic, a partial
 * read), the evaluator takes it back and binds every row, as without buckets. An equality's two sides must both read
 * only rows. A function that covers versions of a library ({@code covers}) isn't bucketed: without a body for the
 * scan's version its call is undetermined, not FALSE, whatever the buckets say.
 *
 * <p><b>Hash joins.</b> An equality {@code x == y} is a key of its own, under the same rules: one side reads only the
 * last binding's row, the other only what is known before it, and both read only rows. Its bucket is the value's hash:
 * values whose hashes differ aren't equal, so {@code ==} is FALSE between them. A value that may equal one of another
 * hash for all the bucket knows is {@code ANY}: no value (UNKNOWN against anything) and the {@code Bool} UNKNOWN
 * (UNKNOWN against a Bool). {@code ===} on two values is the same {@link Plan.Equals}; {@code ==} between an entity
 * and a symbol is a {@link Plan.Match}, which matches subtypes, and is never bucketed. In short: at the last binding,
 * by {@code hashCode()}, no value and the {@code Bool} UNKNOWN in {@code ANY}, never on a type's {@code ==}.
 *
 * <p><b>Alternatives.</b> A conjunct narrows a read by the rows it allows: an equality on an attribute of the row, an
 * {@code or} of conjuncts (either side's rows), an {@code and} (both sides'). So {@code s.key == c.key and
 * (s.kind == "Guard" and matches(..) or s.kind == "HEAD" and ..)} reads chain {@code c}'s
 * {@code Guard} steps and its head, and is as complete as those; the scope attribute
 * ({@link dev.crain.bjteprobe.query.schema.RelationDef#scopedBy}) narrows as a shared one and the head's do. The
 * narrowing to partitions above is the case of one equality or an {@code or} of them. Without {@code and}s inside an
 * {@code or}, each read would need a top-level conjunct of its own, with the query split to give it one:
 * a definition that checks a chain would read its head and its guards in two {@code exists}.
 */
final class Levels {
    /**
     * A join at a binding through a key: the value that reads only the binding's row ({@code inner}), the one known
     * before it ({@code outer}), and the buckets of each. {@code outerPure}: whether the outer value reads only rows
     * ({@link #pure}); a keyed call's outer argument may look something up, and the evaluator then uses the buckets
     * only where reading it once reported nothing new.
     */
    record Bucketing(Plan.Value inner, Plan.Value outer, Key key, boolean outerPure) {
    }

    /** Each side's bucket: values whose buckets differ make the conjunct FALSE; {@link CoarseKey#ANY} may match any. */
    sealed interface Key permits Through, Equality {
        Object inner(Object value);

        Object outer(Object value);
    }

    /** A keyed function's coarse key: argument {@code inner} reads the binding's row, {@code outer} what is known before. */
    record Through(FunctionDef function, int inner, int outer) implements Key {
        @Override
        public Object inner(Object value) {
            return function.bucket(inner, value);
        }

        @Override
        public Object outer(Object value) {
            return function.bucket(outer, value);
        }
    }

    /** {@code ==} between two values: the value's hash, or {@code ANY} where the comparison may be UNKNOWN. */
    enum Equality implements Key {
        EQUALITY;

        @Override
        public Object inner(Object value) {
            return bucket(value);
        }

        @Override
        public Object outer(Object value) {
            return bucket(value);
        }

        private static Object bucket(Object value) {
            return value == null || value == Tri.UNKNOWN ? CoarseKey.ANY : value.hashCode();
        }
    }

    /**
     * What a binding's read of a partitioned relation is restricted to: the one partition whose key equals {@code key},
     * if a conjunct says so; and {@code filters}, one per top-level conjunct that says something of the row's own
     * attributes: the alternatives it allows, each a list of constraints that all hold ("the attribute is one of these
     * values"). A row the where clause keeps satisfies some alternative of every filter. An alternative with no
     * constraint allows any row. Which attributes matter (those the partitions share, the head's, the scope) is the
     * evaluator's to judge, with the values. Empty where nothing restricts the read.
     */
    record Restriction(Optional<Plan.Value> key, List<List<List<Shared>>> filters) {
        static final Restriction NONE = new Restriction(Optional.empty(), List.of());

        Restriction {
            filters = filters.stream().map(filter -> filter.stream().map(List::copyOf).toList()).toList();
        }

        boolean none() {
            return key.isEmpty() && filters.isEmpty();
        }
    }

    /** A constraint on a row: its {@code attribute} is one of {@code values}. */
    record Shared(Attr<?, ?> attribute, List<Plan.Value> values) {
        Shared {
            values = List.copyOf(values);
        }
    }

    /** At most this many alternatives per conjunct: past it, an {@code and} of {@code or}s restricts nothing. */
    private static final int ALTERNATIVES = 32;

    private final List<Restriction> partitions;
    private final List<Optional<Bucketing>> buckets;

    private Levels(List<Restriction> partitions, List<Optional<Bucketing>> buckets) {
        this.partitions = List.copyOf(partitions);
        this.buckets = List.copyOf(buckets);
    }

    static Levels of(List<Plan.Binding> bindings, Optional<Plan.Value> where) {
        List<Plan.Value> conjuncts = conjuncts(where);
        List<Restriction> partitions = new ArrayList<>();
        List<Optional<Bucketing>> buckets = new ArrayList<>();
        for (int index = 0; index < bindings.size(); index++) {
            partitions.add(partition(bindings, index, conjuncts));
            buckets.add(index == bindings.size() - 1 ? bucketing(bindings, index, conjuncts) : Optional.empty());
        }
        return new Levels(partitions, buckets);
    }

    /** What binding {@code index}'s read of a partitioned relation is restricted to, by the where clause's conjuncts. */
    Restriction partition(int index) {
        return partitions.get(index);
    }

    /** How binding {@code index}'s rows are bucketed, if they are. */
    Optional<Bucketing> bucket(int index) {
        return buckets.get(index);
    }

    private static Optional<Bucketing> bucketing(List<Plan.Binding> bindings, int index, List<Plan.Value> conjuncts) {
        String name = bindings.get(index).name();
        Set<String> later = names(bindings.subList(index, bindings.size()));
        for (Plan.Value conjunct : conjuncts) {
            // Only the inner argument, which is read for each row of the binding, must read only rows: rows skipped
            // would have read it. The outer one is read once per earlier row to find its bucket, as the call would read
            // it for any row; the evaluator checks that reading it so reports nothing the statement hadn't.
            if (conjunct instanceof Plan.Call call && call.function().keyed() && call.function().covers().isEmpty() && call.args().size() == 2) {
                for (int inner = 0; inner < 2; inner++) {
                    Plan.Value outer = call.args().get(1 - inner);
                    if (variables(call.args().get(inner)).equals(Set.of(name)) && variables(outer).stream().noneMatch(later::contains)
                            && pure(call.args().get(inner))) {
                        return Optional.of(new Bucketing(call.args().get(inner), outer, new Through(call.function(), inner, 1 - inner), pure(outer)));
                    }
                }
            }
            if (conjunct instanceof Plan.Equals equals && !equals.negated() && pure(equals)) {
                for (Plan.Value[] sides : List.of(new Plan.Value[] {equals.left(), equals.right()}, new Plan.Value[] {equals.right(), equals.left()})) {
                    if (variables(sides[0]).equals(Set.of(name)) && variables(sides[1]).stream().noneMatch(later::contains)) {
                        return Optional.of(new Bucketing(sides[0], sides[1], Equality.EQUALITY, true));
                    }
                }
            }
            // Rows skipped would not have evaluated what comes after a conjunct, but would have evaluated this one.
            if (!pure(conjunct)) {
                return Optional.empty();
            }
        }
        return Optional.empty();
    }

    private static Restriction partition(List<Plan.Binding> bindings, int index, List<Plan.Value> conjuncts) {
        if (!(bindings.get(index).source() instanceof Plan.RelationScan scan) || scan.relation().partition().isEmpty()) {
            return Restriction.NONE;
        }
        String name = bindings.get(index).name();
        Set<String> later = names(bindings.subList(index, bindings.size()));
        Attr<?, ?> key = scan.relation().partition().get();
        Optional<Plan.Value> keyed = Optional.empty();
        List<List<List<Shared>>> filters = new ArrayList<>();
        for (Plan.Value conjunct : conjuncts) {
            Optional<Shared> equated = equated(conjunct, name, later);
            if (equated.isPresent() && equated.get().attribute() == key && equated.get().values().size() == 1 && keyed.isEmpty()) {
                keyed = Optional.of(equated.get().values().getFirst());
                continue;
            }
            List<List<Shared>> alternatives = alternatives(conjunct, name, later);
            // A conjunct one of whose alternatives allows any row restricts nothing.
            if (alternatives.stream().noneMatch(List::isEmpty)) {
                filters.add(alternatives);
            }
        }
        return new Restriction(keyed, filters);
    }

    /**
     * What a row must satisfy for {@code condition} to hold, as alternatives of constraints on its own attributes: an
     * equality between an attribute of {@code name}'s row and a value known before the binding is one constraint; an
     * {@code or} allows either side's alternatives; an {@code and} each pair of its sides'. Anything else allows any
     * row: one alternative with no constraint. So {@code (s.kind == "Guard" and matches(..) or
     * s.kind == "HEAD" and ..)} allows a {@code Guard} row, or a head.
     */
    private static List<List<Shared>> alternatives(Plan.Value condition, String name, Set<String> later) {
        switch (condition) {
            case Plan.Or or -> {
                List<List<Shared>> both = new ArrayList<>(alternatives(or.left(), name, later));
                both.addAll(alternatives(or.right(), name, later));
                return both.size() > ALTERNATIVES ? List.of(List.of()) : both;
            }
            case Plan.And and -> {
                List<List<Shared>> left = alternatives(and.left(), name, later);
                List<List<Shared>> right = alternatives(and.right(), name, later);
                if (left.size() * right.size() > ALTERNATIVES) {
                    return List.of(List.of());
                }
                List<List<Shared>> each = new ArrayList<>();
                for (List<Shared> one : left) {
                    for (List<Shared> other : right) {
                        List<Shared> all = new ArrayList<>(one);
                        all.addAll(other);
                        each.add(all);
                    }
                }
                return each;
            }
            default -> {
                return single(condition, name, later).<List<List<Shared>>>map(shared -> List.of(List.of(shared))).orElse(List.of(List.of()));
            }
        }
    }

    /**
     * {@code conjunct} as "an attribute of {@code name}'s row is one of these values": an equality between the attribute
     * and a value known before the binding, or an {@code or} of such equalities on one attribute.
     */
    private static Optional<Shared> equated(Plan.Value conjunct, String name, Set<String> later) {
        if (conjunct instanceof Plan.Or or) {
            Optional<Shared> left = equated(or.left(), name, later);
            Optional<Shared> right = equated(or.right(), name, later);
            if (left.isEmpty() || right.isEmpty() || left.get().attribute() != right.get().attribute()) {
                return Optional.empty();
            }
            List<Plan.Value> both = new ArrayList<>(left.get().values());
            both.addAll(right.get().values());
            return Optional.of(new Shared(left.get().attribute(), both));
        }
        return single(conjunct, name, later);
    }

    /** {@code condition} as one equality between an attribute of {@code name}'s row and a value known before the binding. */
    private static Optional<Shared> single(Plan.Value condition, String name, Set<String> later) {
        if (condition instanceof Plan.Equals equals && !equals.negated()) {
            for (Plan.Value[] sides : List.of(new Plan.Value[] {equals.left(), equals.right()}, new Plan.Value[] {equals.right(), equals.left()})) {
                if (sides[0] instanceof Plan.Get get && get.target() instanceof Plan.Variable variable && variable.name().equals(name)
                        && !get.attribute().looksUp() && pure(sides[1]) && variables(sides[1]).stream().noneMatch(later::contains)) {
                    return Optional.of(new Shared(get.attribute(), List.of(sides[1])));
                }
            }
        }
        return Optional.empty();
    }

    static Set<String> names(List<Plan.Binding> bindings) {
        Set<String> names = new HashSet<>();
        bindings.forEach(binding -> names.add(binding.name()));
        return names;
    }

    /** The operands of the where clause's top-level {@code and}s, in order; each holds for every row the query gives. */
    static List<Plan.Value> conjuncts(Optional<Plan.Value> where) {
        List<Plan.Value> conjuncts = new ArrayList<>();
        where.ifPresent(condition -> collect(condition, conjuncts));
        return conjuncts;
    }

    private static void collect(Plan.Value condition, List<Plan.Value> conjuncts) {
        if (condition instanceof Plan.And and) {
            collect(and.left(), conjuncts);
            collect(and.right(), conjuncts);
        } else {
            conjuncts.add(condition);
        }
    }

    /**
     * The variables {@code query} reads from around it, in name order: those its sources and values read that none of
     * its own bindings bind there. A binding's source sees the bindings before it; the rest sees them all. A
     * definition's body sees only its parameters, so a call reads its arguments' variables.
     */
    static List<String> outside(Plan.Query query) {
        Set<String> outside = new TreeSet<>();
        Set<String> bound = new HashSet<>();
        for (Plan.Binding binding : query.bindings()) {
            outside(binding.source()).stream().filter(name -> !bound.contains(name)).forEach(outside::add);
            bound.add(binding.name());
        }
        List<Plan.Value> values = new ArrayList<>();
        query.where().ifPresent(values::add);
        if (query instanceof Plan.Select select) {
            // A spread is bound after the where clause, over a list its source reads from the bindings or from around.
            for (Plan.Binding spread : select.spreads()) {
                outside(spread.source()).stream().filter(name -> !bound.contains(name)).forEach(outside::add);
                bound.add(spread.name());
            }
            values.addAll(select.groupedBy());
            values.addAll(select.columns());
            select.orderedBy().forEach(order -> keys(order, values));
        }
        values.forEach(value -> variables(value).stream().filter(name -> !bound.contains(name)).forEach(outside::add));
        return List.copyOf(outside);
    }

    private static Set<String> outside(Plan.Source source) {
        Set<String> names = new HashSet<>();
        switch (source) {
            case Plan.RelationScan ignored -> {
            }
            case Plan.Nested nested -> names.addAll(outside(nested.query()));
            case Plan.DefRows call -> call.args().forEach(arg -> names.addAll(variables(arg)));
            case Plan.Navigate navigate -> names.addAll(variables(navigate.target()));
            case Plan.Elements elements -> names.addAll(variables(elements.list()));
            case Plan.Guarded guarded -> {
                names.addAll(variables(guarded.guard()));
                names.addAll(outside(guarded.source()));
            }
            case Plan.FlowRows flow -> {
                names.addAll(variables(flow.subject()));
                Stream.of(flow.source().stream(), flow.through().stream(), flow.sink().stream()).flatMap(each -> each)
                        .forEach(endpoint -> names.addAll(switch (endpoint) {
                            case Plan.MethodReference reference -> variables(reference.method());
                            case Plan.MethodRows methods -> outside(methods.methods());
                            case Plan.ParameterRows parameters -> outside(parameters.parameters());
                            case Plan.CallRows calls -> outside(calls.calls());
                        }));
            }
            case Plan.Invalid ignored -> {
            }
        }
        return names;
    }

    private static void keys(Plan.Order order, List<Plan.Value> into) {
        switch (order) {
            case Plan.Key key -> into.add(key.value());
            case Plan.Merge merge -> {
                keys(merge.left(), into);
                keys(merge.right(), into);
            }
        }
    }

    /** The variables {@code value} reads. */
    static Set<String> variables(Plan.Value value) {
        Set<String> names = new HashSet<>();
        variables(value, names);
        return names;
    }

    private static void variables(Plan.Value value, Set<String> names) {
        if (value instanceof Plan.Variable variable) {
            names.add(variable.name());
        }
        children(value).forEach(child -> variables(child, names));
    }

    /**
     * Whether evaluating {@code value} out of its place reads nothing but its variables' rows: no function, definition,
     * matcher, or attribute looked up in the scan, any of which may read settings or relations, add diagnostics, or
     * carry evidence of their own.
     */
    static boolean pure(Plan.Value value) {
        boolean self = switch (value) {
            case Plan.Literal ignored -> true;
            case Plan.Variable ignored -> true;
            case Plan.Get get -> !get.attribute().looksUp();
            case Plan.VariantGet get -> get.attributes().values().stream().noneMatch(Attr::looksUp);
            case Plan.Element ignored -> true;
            case Plan.Slice ignored -> true;
            case Plan.Builtin ignored -> true;
            case Plan.And ignored -> true;
            case Plan.Or ignored -> true;
            case Plan.Not ignored -> true;
            case Plan.Equals ignored -> true;
            case Plan.Less ignored -> true;
            case Plan.In ignored -> true;
            default -> false;
        };
        return self && children(value).stream().allMatch(Levels::pure);
    }

    private static List<Plan.Value> children(Plan.Value value) {
        return switch (value) {
            case Plan.Literal ignored -> List.of();
            case Plan.Variable ignored -> List.of();
            case Plan.Get get -> List.of(get.target());
            case Plan.SymbolGet get -> List.of(get.target());
            case Plan.VariantGet get -> List.of(get.target());
            case Plan.Shorthand shorthand -> List.of(shorthand.read());
            case Plan.Element element -> List.of(element.list());
            case Plan.Slice slice -> List.of(slice.list());
            case Plan.Call call -> call.args();
            case Plan.Builtin builtin -> builtin.args();
            case Plan.OrUnknown call -> List.of(call.call());
            case Plan.DefTruth truth -> truth.args();
            case Plan.And and -> List.of(and.left(), and.right());
            case Plan.Or or -> List.of(or.left(), or.right());
            case Plan.Not not -> List.of(not.operand());
            case Plan.Equals equals -> List.of(equals.left(), equals.right());
            case Plan.Less less -> List.of(less.left(), less.right());
            case Plan.In in -> List.of(in.value(), in.list());
            case Plan.Match match -> List.of(match.value(), match.symbol());
            case Plan.GroupKey ignored -> List.of();
            case Plan.Count ignored -> List.of();
            case Plan.Invalid ignored -> List.of();
        };
    }
}
