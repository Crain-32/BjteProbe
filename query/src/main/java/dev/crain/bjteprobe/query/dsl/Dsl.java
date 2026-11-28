package dev.crain.bjteprobe.query.dsl;

import dev.crain.bjteprobe.core.Tri;
import dev.crain.bjteprobe.query.schema.Builtins;
import dev.crain.bjteprobe.query.schema.ListType;
import dev.crain.bjteprobe.query.schema.Prim;
import dev.crain.bjteprobe.query.schema.QType;
import dev.crain.bjteprobe.query.tree.Expr;
import dev.crain.bjteprobe.query.tree.QueryNode;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;

/**
 * Entry points of the Java DSL, meant for static import:
 *
 * <pre>
 * Var&lt;Bean&gt; b = BEAN.as("b");
 * Query&lt;Tri&gt; q = exists(from(b).where(b.get(NAME).eq("userService")));
 * </pre>
 */
public final class Dsl {
    private Dsl() {
    }

    public static FromClause from(Var<?>... vars) {
        return new FromClause(Arrays.asList(vars), Optional.empty());
    }

    public static Query<Tri> exists(FromClause from) {
        return Query.of(new QueryNode.Exists(from.node(), List.of()), List.of(), from.uses(List.of()), values -> null);
    }

    /** {@code count()}: in a select, how many of a group's rows are TRUE (see {@link Query#groupedBy}). */
    public static Term<Long> count() {
        return Term.call(dev.crain.bjteprobe.query.schema.Schema.COUNT, Prim.INT, List.of());
    }

    /** {@code list[index]}: the element at {@code index}, counting from 0; past the end there is none, and the row drops. */
    public static <E> Term<E> at(Term<List<E>> list, long index) {
        return new Term<>(new Expr.Index(list.node(), new Expr.At(index)), elements(list), list.uses());
    }

    /**
     * {@code list*}, the spread: one row per element. As a column or key of a select, each row the where clause keeps
     * gives a row per element ({@code from(m).select(m, spread(tags))} is a row {@code (m, tag)} per tag); bound,
     * {@code spread(tags).as("t")}, a variable over the elements, which a where clause can filter. An empty list gives no
     * rows.
     */
    public static <E> Spread<E> spread(Term<List<E>> list) {
        return new Spread<>(list, elements(list));
    }

    /** {@code list[from:to]}: the elements from {@code from} up to {@code to}, exclusive, as a list; the bounds stop at the end. */
    public static <E> Term<List<E>> slice(Term<List<E>> list, long from, long to) {
        return slice(list, Optional.of(from), Optional.of(to));
    }

    /** {@code list[from:]}: the elements from {@code from} on. */
    public static <E> Term<List<E>> sliceFrom(Term<List<E>> list, long from) {
        return slice(list, Optional.of(from), Optional.empty());
    }

    /** {@code list[:to]}: the elements before {@code to}. */
    public static <E> Term<List<E>> sliceTo(Term<List<E>> list, long to) {
        return slice(list, Optional.empty(), Optional.of(to));
    }

    private static <E> Term<List<E>> slice(Term<List<E>> list, Optional<Long> from, Optional<Long> to) {
        return new Term<>(new Expr.Index(list.node(), new Expr.Slice(from, to)), list.type(), list.uses());
    }

    private static <E> QType<E> elements(Term<List<E>> list) {
        return ((ListType<E>) list.type()).element();
    }

    /**
     * {@code value in list}: whether an element of the list equals the value, as {@code ==} between values decides
     * (text also writes it list first, {@code list *= value}, and prints it with {@code in}). FALSE for an empty list;
     * UNKNOWN where the list is undetermined or, short of a match, the value or an element is; FALSE where the value or
     * the list doesn't exist (an element past the end, a call with no value). A static method, so javac checks the value has the elements' type.
     */
    public static <V> Term<Tri> in(Term<V> value, Term<List<V>> list) {
        return Term.compare(Expr.Op.IN, value, list);
    }

    /** {@code "x" in list}: {@link #in(Term, Term)} with a literal. */
    public static <V> Term<Tri> in(V value, Term<List<V>> list) {
        return in(Term.literal(value, elements(list)), list);
    }

    /**
     * {@code left < right}: between {@code Int}s, UNKNOWN when either has no value; or between two values of a type with a
     * partial order (one that declares a {@code PartialOrder} with {@code EntityType.ordered}: the spring domain's
     * {@code BeanRegistration} and {@code Role}), TRUE or FALSE where the order decides and UNKNOWN where it leaves them
     * undetermined ({@code registered(x) < registered(y)}). javac checks both sides have one type; a type that is
     * neither is rejected here, as the checker would reject the text.
     */
    public static <V> Term<Tri> lt(Term<V> left, Term<V> right) {
        return Term.compare(Expr.Op.LT, ordered(left), right);
    }

    public static Term<Tri> lt(Term<Long> left, long right) {
        return lt(left, Term.literal(right, Prim.INT));
    }

    /** {@code left > right}: {@code right < left}, as {@link #lt(Term, Term)} reads it. */
    public static <V> Term<Tri> gt(Term<V> left, Term<V> right) {
        return Term.compare(Expr.Op.GT, ordered(left), right);
    }

    public static Term<Tri> gt(Term<Long> left, long right) {
        return gt(left, Term.literal(right, Prim.INT));
    }

    /** {@code term}, whose type {@code <} and {@code >} compare: {@code Int}, or a type with a partial order. */
    private static <V> Term<V> ordered(Term<V> term) {
        if (term.type() != Prim.INT && term.type().order().isEmpty()) {
            throw new IllegalArgumentException("< and > compare Ints, or values of a type with a partial order; "
                    + term.type().name() + " has none");
        }
        return term;
    }

    /**
     * {@code type(x)}: the name of the type of x's value ({@code "Int"}, {@code "Spel"}), for a value of any type.
     * Text also passes it an attribute whose union members declare different types; Java reads such an attribute
     * qualified, so its type is one.
     */
    public static Term<String> type(Term<?> value) {
        return Term.call(Builtins.Function.TYPE.written(), Prim.STRING, List.of(value));
    }

    /**
     * {@code exists(x)}: whether x has a value. TRUE where it has one; FALSE where it doesn't exist (a call with no
     * value, {@code priorityOrdered(b)} of a bean that isn't {@code PriorityOrdered}; an element past the end); UNKNOWN
     * where it is undetermined. As a column it shows FALSE rather than dropping the row.
     */
    public static Term<Tri> exists(Term<?> value) {
        return Term.call(Builtins.Function.EXISTS.written(), Prim.BOOL, List.of(value));
    }

    /**
     * {@code size(list)}: how many elements the list has; no value where the list is undetermined, and none, dropping
     * the row, where it doesn't exist. {@code size(h.get(HTTP_METHODS)).eq(0L)} is "any method".
     */
    public static Term<Long> size(Term<? extends List<?>> list) {
        return Term.call(Builtins.Function.SIZE.written(), Prim.INT, List.of(list));
    }

    /** {@code str(x)}: x's value as text: a string as it is, anything else as a result prints it. */
    public static Term<String> str(Term<?> value) {
        return Term.call(Builtins.Function.STR.written(), Prim.STRING, List.of(value));
    }

    /**
     * {@code startsWith(s, prefix)}: whether {@code s} starts with {@code prefix}. Like the other string tests, UNKNOWN
     * where an argument is undetermined, and FALSE where one doesn't exist (an element past the end, a call with no
     * value).
     */
    public static Term<Tri> startsWith(Term<String> s, Term<String> prefix) {
        return stringTest(Builtins.Function.STARTS_WITH, s, prefix);
    }

    public static Term<Tri> startsWith(Term<String> s, String prefix) {
        return startsWith(s, Term.string(prefix));
    }

    /** {@code endsWith(s, suffix)}: whether {@code s} ends with {@code suffix}. */
    public static Term<Tri> endsWith(Term<String> s, Term<String> suffix) {
        return stringTest(Builtins.Function.ENDS_WITH, s, suffix);
    }

    public static Term<Tri> endsWith(Term<String> s, String suffix) {
        return endsWith(s, Term.string(suffix));
    }

    /** {@code contains(s, part)}: whether {@code part} occurs in {@code s}; for a list, {@link #in(Term, Term)}. */
    public static Term<Tri> contains(Term<String> s, Term<String> part) {
        return stringTest(Builtins.Function.CONTAINS, s, part);
    }

    public static Term<Tri> contains(Term<String> s, String part) {
        return contains(s, Term.string(part));
    }

    /**
     * {@code matches(s, regex)}: whether the Java regular expression finds a match in {@code s}, anchored only where it
     * says so ({@code "^/api/v[0-9]+/.*"}). A literal pattern that isn't one is a check error, {@code INVALID_REGEX}.
     */
    public static Term<Tri> matches(Term<String> s, Term<String> regex) {
        return stringTest(Builtins.Function.MATCHES, s, regex);
    }

    public static Term<Tri> matches(Term<String> s, String regex) {
        return matches(s, Term.string(regex));
    }

    private static Term<Tri> stringTest(Builtins.Function function, Term<String> s, Term<String> argument) {
        return Term.call(function.written(), Prim.BOOL, List.of(s, argument));
    }

    /** A variable over the rows of a one-column query: {@code from (from bean b select b.name) n ...}. */
    @SuppressWarnings("unchecked")
    public static <T> Var<T> subquery(Query<Row1<T>> query, String name) {
        return Var.bind(name, new QueryNode.Subquery(query.node()), (dev.crain.bjteprobe.query.schema.QType<T>) query.columns().getFirst(),
                query.uses());
    }
}
