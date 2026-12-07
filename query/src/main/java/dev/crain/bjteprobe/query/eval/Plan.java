package dev.crain.bjteprobe.query.eval;

import dev.crain.bjteprobe.core.Assumption;
import dev.crain.bjteprobe.query.schema.Attr;
import dev.crain.bjteprobe.query.schema.AttrSym;
import dev.crain.bjteprobe.query.schema.Builtins;
import dev.crain.bjteprobe.query.schema.Domain;
import dev.crain.bjteprobe.query.schema.FlowDef;
import dev.crain.bjteprobe.query.schema.FunctionDef;
import dev.crain.bjteprobe.query.schema.Matcher;
import dev.crain.bjteprobe.query.schema.MultiAttr;
import dev.crain.bjteprobe.query.schema.Prim;
import dev.crain.bjteprobe.query.schema.QType;
import dev.crain.bjteprobe.query.schema.RelationDef;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * What the type checker makes of a syntax tree: every name resolved (to a variable, an attribute, a function, a
 * relation, a definition or a symbol) and every value typed. The evaluator runs this, never the syntax tree. Plans
 * are records, so a text query and its Java DSL twin check to equal plans even where they spell a name differently.
 */
public final class Plan {
    private Plan() {
    }

    /**
     * A statement ready to run. {@code text} is the query in canonical form, for results to echo. {@code assumptions}
     * are those in force, one per intent, wherever stated; {@code configurations} say which of them came from which
     * configuration a {@code with} switched on, for the result's header.
     */
    public record Statement(String text, Query query, List<Assumption> assumptions, List<Configured> configurations, Map<String, Object> settings) {
        public Statement {
            assumptions = List.copyOf(assumptions);
            configurations = List.copyOf(configurations);
            settings = Map.copyOf(settings);
        }

        public Statement(String text, Query query, List<Assumption> assumptions, Map<String, Object> settings) {
            this(text, query, assumptions, List.of(), settings);
        }
    }

    /**
     * An assumption configuration in force for a statement ({@code with assumptions noTx}), with those of its
     * assumptions still in force there, one per intent: {@code noTx = notAutoconfigured("TransactionAutoConfiguration")}.
     */
    public record Configured(String name, List<Assumption> assumptions) {
        public Configured {
            assumptions = List.copyOf(assumptions);
        }

        /** {@code noTx = notAutoconfigured("TransactionAutoConfiguration"), config closed}. */
        public String render() {
            return name + " = " + assumptions.stream().map(Assumption::render).collect(java.util.stream.Collectors.joining(", "));
        }
    }

    /**
     * A checked query: a {@link Select} or an {@link Exists}, its variables bound in turn and filtered by {@code
     * where}.
     */
    public sealed interface Query permits Select, Exists {
        List<Binding> bindings();

        Optional<Value> where();
    }

    /**
     * A {@code select}. When {@link #grouped()}, each row is a group of the rows the bindings and {@code where} give,
     * with equal {@code groupedBy} values, and the columns and {@code orderedBy} keys are {@link GroupKey}s and
     * {@link Count}s; otherwise they are values of each row.
     *
     * @param spreads the spreads its columns and keys write ({@code m.tags*}), each a variable over {@link Elements}
     *                named as text writes the spread, bound in turn for each row the where clause keeps: a row per
     *                element of each, so a row per combination of them
     */
    public record Select(List<Binding> bindings, Optional<Value> where, List<Value> groupedBy, List<Value> columns, List<String> columnNames,
            List<Order> orderedBy, List<Binding> spreads) implements Query {
        public Select {
            bindings = List.copyOf(bindings);
            groupedBy = List.copyOf(groupedBy);
            columns = List.copyOf(columns);
            columnNames = List.copyOf(columnNames);
            orderedBy = List.copyOf(orderedBy);
            spreads = List.copyOf(spreads);
        }

        /** With no spreads. */
        public Select(List<Binding> bindings, Optional<Value> where, List<Value> groupedBy, List<Value> columns, List<String> columnNames,
                List<Order> orderedBy) {
            this(bindings, where, groupedBy, columns, columnNames, orderedBy, List.of());
        }

        /** Neither grouped nor ordered. */
        public Select(List<Binding> bindings, Optional<Value> where, List<Value> columns, List<String> columnNames) {
            this(bindings, where, List.of(), columns, columnNames, List.of());
        }

        /** Whether a row is a group: there are {@code groupedBy} keys, or a column counts. */
        public boolean grouped() {
            return !groupedBy.isEmpty() || columns.stream().anyMatch(Count.class::isInstance);
        }
    }

    /**
     * An {@code orderedBy} key: a value, or keys merged with {@code and}. A select's keys follow one another (a comma
     * or {@code then} in text): the rows ordered by the first; those it has no value for, and the ties among the rest,
     * by the next.
     */
    public sealed interface Order permits Key, Merge {
    }

    /** One key: {@code value}, read on each row (or group). */
    public record Key(Value value) implements Order {
    }

    /** {@code left and right}: one order over both keys' values, of one type; {@code left}'s where a row has both. */
    public record Merge(Order left, Order right) implements Order {
    }

    /**
     * An {@code exists}: TRUE where a row of its bindings has a {@code where} that is TRUE (see {@link Result.Truth}).
     */
    public record Exists(List<Binding> bindings, Optional<Value> where) implements Query {
        public Exists {
            bindings = List.copyOf(bindings);
        }
    }

    /**
     * A text or Java DSL definition: its parameters and its body.
     *
     * @param domains the domains the definition's body names, and those of the definitions it calls: a statement that
     *     calls it runs with them in scope too, for the {@code ignoreDeadCode} contributors
     */
    public record Definition(String name, List<FunctionDef.ParamDef> params, Query body, java.util.SortedSet<Domain> domains) {
        public Definition {
            params = List.copyOf(params);
            domains = java.util.Collections.unmodifiableSortedSet(new java.util.TreeSet<>(domains));
        }

        public Definition(String name, List<FunctionDef.ParamDef> params, Query body) {
            this(name, params, body, new java.util.TreeSet<>());
        }
    }

    /** {@code source name} in a from clause: a variable over the source's rows. */
    public record Binding(String name, Source source) {
    }

    /** What a binding ranges over; {@link #element()} is the type of its rows. */
    public sealed interface Source permits RelationScan, DefRows, Nested, FlowRows, Navigate, Elements, Guarded, Invalid {
        QType<?> element();
    }

    /**
     * The rows of a {@code flow}. A bare {@code flow} statement is a {@link Select} of these rows, one column, so a
     * definition can return them and {@code from (flow ...) f} can bind them.
     */
    public record FlowRows(FlowDef<?> flow, Value subject, Optional<Endpoint> source, List<Endpoint> through, FlowDef.Shape shape,
            Optional<Endpoint> sink, Optional<Integer> param, boolean returns) implements Source {
        public FlowRows {
            through = List.copyOf(through);
        }

        @Override
        public QType<?> element() {
            return flow.row();
        }
    }

    /**
     * A flow's source, waypoint or sink: a method reference, or the rows of a definition or subquery selecting methods
     * (or, for a source or a sink, parameters; for a waypoint, call sites).
     */
    public sealed interface Endpoint permits MethodReference, MethodRows, ParameterRows, CallRows {
    }

    /** A waypoint's rows: the schema's call sites. */
    public record CallRows(Source calls) implements Endpoint {
    }

    /** A source's or sink's rows of the schema's parameters. */
    public record ParameterRows(Source parameters) implements Endpoint {
    }

    /** One method reference: {@code A#x(..)}. */
    public record MethodReference(Value method) implements Endpoint {
    }

    /** The rows of a definition or subquery that selects methods. */
    public record MethodRows(Source methods) implements Endpoint {
    }

    /** Every row of a relation, as the scan's fact store holds it. */
    public record RelationScan(RelationDef<?> relation) implements Source {
        @Override
        public QType<?> element() {
            return relation.type();
        }
    }

    /** {@code m.annotation}: the rows of a multi-valued attribute of {@code target}'s value. */
    public record Navigate(Value target, MultiAttr<?, ?> attribute) implements Source {
        @Override
        public QType<?> element() {
            return attribute.element();
        }
    }

    /**
     * {@code m.tags*}: a row per element of {@code list}'s value, each the element, with the list's label. None for a list
     * that doesn't exist or is empty, or has no value with nothing in doubt; one with no element, UNKNOWN, for a list
     * whose value is undetermined (it may have elements).
     */
    public record Elements(Value list, QType<?> element) implements Source {
    }

    /**
     * A binding's {@code source} that reads what the where clause narrows an earlier binding to
     * ({@code from method m, m.annotation a, a.value* role where a == @Secured}), read only where {@code guard}, the
     * where clause's narrowing of those bindings, isn't FALSE. Every row the where clause keeps has the narrowing, so a
     * row it excludes is dropped anyway, and its source isn't read: it adds no diagnostics and leaves the result as
     * complete as it was.
     */
    public record Guarded(Value guard, Source source) implements Source {
        @Override
        public QType<?> element() {
            return source.element();
        }
    }

    /** The rows of a definition whose body is a one-column {@code select}. */
    public record DefRows(Definition definition, List<Value> args) implements Source {
        public DefRows {
            args = List.copyOf(args);
        }

        @Override
        public QType<?> element() {
            return ((Select) definition.body()).columns().getFirst().type();
        }
    }

    /** {@code from (from ... select x) v}: the rows of a one-column subquery. */
    public record Nested(Select query) implements Source {
        @Override
        public QType<?> element() {
            return query.columns().getFirst().type();
        }
    }

    /** A typed expression, evaluated on one row to a fact; {@link #type()} is its type. */
    public sealed interface Value permits Literal, Variable, Get, SymbolGet, VariantGet, Shorthand, Element, Slice, Call, Builtin, OrUnknown, DefTruth,
            And, Or, Not, Equals, Less, In, Match, GroupKey, Count, Invalid {
        QType<?> type();
    }

    /**
     * A constant of type {@code type}: a string, an Int, a Bool, an enum constant, a symbol, or a method or field
     * reference.
     */
    public record Literal(Object value, QType<?> type) implements Value {
    }

    /**
     * A name the statement binds (a variable, a spread such as {@code m.tags*}, a definition's parameter, a flow's
     * named waypoint): its value on the row.
     */
    public record Variable(String name, QType<?> type) implements Value {
    }

    /** {@code target.attribute}: an attribute of {@code target}'s value. */
    public record Get(Value target, Attr<?, ?> attribute) implements Value {
        @Override
        public QType<?> type() {
            return attribute.type();
        }
    }

    /**
     * A typed attribute of the symbol a narrowed variable is: {@code a.value} after {@code where a == @PreAuthorize}.
     * {@code attributes} holds the attribute of each symbol the where clause narrowed the variable to, in the order
     * it named them; {@code matcher} tells which one a row is, and reads it. {@code type} is the union of their types.
     */
    public record SymbolGet(Variable target, Matcher<?, ?> matcher, List<AttrSym<?>> attributes, QType<?> type) implements Value {
        public SymbolGet {
            attributes = List.copyOf(attributes);
        }
    }

    /**
     * An attribute of the variant a narrowed variable is: {@code s.matcherKind} after {@code where s.grammar ==
     * "httpSecurity"}, or {@code s.*httpSecurity.matcherKind}. {@code attributes} holds, by variant (the
     * {@code discriminator}'s value), the attribute each variant the variable may be reads, its own or its family's; a
     * row of a variant not listed has no value. {@code type} is their type, a union only as a mixed-type argument.
     */
    public record VariantGet(Variable target, Attr<?, String> discriminator, Map<String, Attr<?, ?>> attributes, QType<?> type) implements Value {
        public VariantGet {
            attributes = Map.copyOf(attributes);
        }
    }

    /**
     * {@code a.text} on a row narrowed to one annotation: {@code a.value.text}, the {@code accessor} of its
     * {@code value} ({@code read}). It holds only on an annotation that has one attribute, which the evaluator checks
     * against the scan; {@code written} and {@code meant} are how text writes it, short and in full, for its message.
     */
    public record Shorthand(SymbolGet read, Attr<?, ?> accessor, String written, String meant) implements Value {
        @Override
        public QType<?> type() {
            return accessor.type();
        }
    }

    /**
     * {@code list[index]}: the element at {@code index}, of type {@code type}; none past the end, which drops the row
     * where it is selected. In a comparison, an element past the end doesn't exist: it equals nothing ({@link Equals}).
     * An element the list holds with no value is UNKNOWN, {@code unset} saying why when given.
     */
    public record Element(Value list, long index, QType<?> type, Optional<String> unset) implements Value {
        public Element(Value list, long index, QType<?> type) {
            this(list, index, type, Optional.empty());
        }
    }

    /**
     * {@code list[from:to]}: the elements from {@code from} (0 when empty) up to {@code to} (the end when empty),
     * exclusive, as a list of type {@code type}; the bounds stop at the end.
     */
    public record Slice(Value list, Optional<Long> from, Optional<Long> to, QType<?> type) implements Value {
    }

    /**
     * A call of a schema function, {@code f(x, y)}; a call that answers no value drops the row where it is selected.
     */
    public record Call(FunctionDef function, List<Value> args) implements Value {
        public Call {
            args = List.copyOf(args);
        }

        @Override
        public QType<?> type() {
            return function.result();
        }
    }

    /**
     * A built-in function: {@code type(x)} or {@code str(x)}, which take a value of any type, or a string test,
     * {@code startsWith(s, prefix)}, {@code endsWith(s, suffix)}, {@code contains(s, part)} or {@code matches(s, regex)},
     * a {@code Bool}: UNKNOWN where an argument is undetermined, FALSE where one doesn't exist (see {@link Equals}). {@code matches}'s
     * pattern is a Java regular expression, compiled where it runs; a literal one is checked first.
     */
    public record Builtin(Builtins.Function function, List<Value> args) implements Value {
        public Builtin {
            args = List.copyOf(args);
        }

        @Override
        public QType<?> type() {
            return function.result();
        }
    }

    /** {@code !f(x)}: the call, with "no value" (a FALSE fact) turned into UNKNOWN, so the row stays. */
    public record OrUnknown(Value call) implements Value {
        @Override
        public QType<?> type() {
            return call.type();
        }
    }

    /** A call of a definition whose body is {@code exists}: its answer. */
    public record DefTruth(Definition definition, List<Value> args) implements Value {
        public DefTruth {
            args = List.copyOf(args);
        }

        @Override
        public QType<?> type() {
            return Prim.BOOL;
        }
    }

    /** {@code left and right}, in three-valued logic. */
    public record And(Value left, Value right) implements Value {
        @Override
        public QType<?> type() {
            return Prim.BOOL;
        }
    }

    /** {@code left or right}, in three-valued logic. */
    public record Or(Value left, Value right) implements Value {
        @Override
        public QType<?> type() {
            return Prim.BOOL;
        }
    }

    /** {@code not operand}: TRUE and FALSE swap, UNKNOWN stays. */
    public record Not(Value operand) implements Value {
        @Override
        public QType<?> type() {
            return Prim.BOOL;
        }
    }

    /**
     * {@code left == right} between two values ({@code !=} when {@code negated}): UNKNOWN where either is undetermined.
     * A value that doesn't exist, with nothing in doubt, equals nothing: {@code ==} is FALSE and {@code !=} TRUE, as
     * {@link Less}, {@link Match}, {@link In} and the string tests are FALSE for it. That is an element past the end of
     * a list ({@link Element}), a call whose function answers no value for certain, a qualified attribute on another
     * annotation's or variant's row, or what is read from one; not an undetermined value, {@code !f(x)}, or a call
     * whose library is absent, which compare as UNKNOWN.
     */
    public record Equals(Value left, Value right, boolean negated) implements Value {
        @Override
        public QType<?> type() {
            return Prim.BOOL;
        }
    }

    /**
     * {@code left < right}, between two Ints or two values of one type with a partial order ({@code a > b} is
     * {@code b < a}): UNKNOWN when either is undetermined, or when the partial order leaves the two undetermined; FALSE
     * when either doesn't exist (see {@link Equals}).
     */
    public record Less(Value left, Value right) implements Value {
        @Override
        public QType<?> type() {
            return Prim.BOOL;
        }
    }

    /**
     * {@code value in list} (text's {@code list *= value} too): TRUE if an element equals the value, as {@link Equals}
     * decides between values; FALSE if the list has a value and none does, an empty list included; UNKNOWN if the list
     * is undetermined, or if none equals it but the value or an element is undetermined. A value or list that doesn't
     * exist (see {@link Equals}) makes it FALSE.
     */
    public record In(Value value, Value list) implements Value {
        @Override
        public QType<?> type() {
            return Prim.BOOL;
        }
    }

    /**
     * An entity compared with a symbol ({@code t == Repository}, {@code t === Repository}): the schema's matcher
     * decides, for the branch or the node.
     */
    public record Match(Matcher<?, ?> matcher, Value value, Value symbol, Matcher.Reach reach, boolean negated) implements Value {
        @Override
        public QType<?> type() {
            return Prim.BOOL;
        }
    }

    /** In a grouped select, the group's value of its {@code index}th {@code groupedBy} key. */
    public record GroupKey(int index, QType<?> type) implements Value {
    }

    /** {@code count()}: in a grouped select, how many of the group's rows are TRUE. */
    public record Count() implements Value {
        @Override
        public QType<?> type() {
            return Prim.INT;
        }
    }

    /** Stands in for something that failed to check, so checking carries on; a plan holding one never runs. */
    public record Invalid() implements Value, Source {
        @Override
        public QType<?> type() {
            return Prim.ERROR;
        }

        @Override
        public QType<?> element() {
            return Prim.ERROR;
        }
    }
}
