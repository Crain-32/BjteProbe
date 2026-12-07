package dev.crain.bjteprobe.query.dsl;

import dev.crain.bjteprobe.core.Symbol.TypeSym;
import dev.crain.bjteprobe.core.Tri;
import dev.crain.bjteprobe.query.schema.Attr;
import dev.crain.bjteprobe.query.schema.AttrSym;
import dev.crain.bjteprobe.query.schema.AttrUnion;
import dev.crain.bjteprobe.query.schema.Builtins;
import dev.crain.bjteprobe.query.schema.Matcher;
import dev.crain.bjteprobe.query.schema.MultiAttr;
import dev.crain.bjteprobe.query.schema.Prim;
import dev.crain.bjteprobe.query.schema.QType;
import dev.crain.bjteprobe.query.schema.Schema;
import dev.crain.bjteprobe.query.tree.Expr;
import dev.crain.bjteprobe.query.tree.QueryNode;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.SequencedSet;

/**
 * A Java DSL expression of type {@code V}: a thin, typed wrapper around a syntax tree node. Mismatched types are
 * compile errors where Java can see them ({@code b.get(NAME).eq(42)}); the rest are caught by the type checker,
 * as they would be in text.
 */
public non-sealed class Term<V> implements OrderKey {
    private final Expr node;
    private final QType<V> type;
    private final List<Def> uses;

    Term(Expr node, QType<V> type, List<Def> uses) {
        this.node = node;
        this.type = type;
        this.uses = List.copyOf(uses);
    }

    /** A call of a Java function or a definition that returns a value; {@link dev.crain.bjteprobe.query.schema.Fn1} uses it. */
    public static <R> Term<R> call(String function, QType<R> result, List<? extends Term<?>> args) {
        return new Term<>(new Expr.Call(function, args.stream().map(Term::node).toList()), result, usesOf(args));
    }

    /**
     * {@code !function(args)}: a call whose "no value" is UNKNOWN, keeping the row, rather than dropping it;
     * {@link dev.crain.bjteprobe.query.schema.Fn1#callOrUnknown} uses it.
     */
    public static <R> Term<R> callOrUnknown(String function, QType<R> result, List<? extends Term<?>> args) {
        return new Term<>(new Expr.OrUnknown((Expr.Call) call(function, result, args).node()), result, usesOf(args));
    }

    /** {@code left op right}: a comparison the DSL types itself ({@code <} and {@code >} between Ints). */
    static Term<Tri> compare(Expr.Op op, Term<?> left, Term<?> right) {
        return left.binary(op, right);
    }

    /**
     * A name the query binds without a variable of its own over a source, such as a flow's named waypoint
     * ({@code through e as cache}), of type {@code type}.
     */
    public static <V> Term<V> named(String name, QType<V> type) {
        if (!dev.crain.bjteprobe.query.text.Parser.isName(name)) {
            throw new IllegalArgumentException("'" + name + "' can't be a name in a query");
        }
        return new Term<>(new Expr.Name(name), type, List.of());
    }

    /**
     * A literal: a string, a number, a boolean, an enum constant (written as its name), or a type symbol (written
     * {@code @Name}, or by name where {@code type} is {@link Builtins#TYPE_REF}).
     */
    public static <V> Term<V> literal(V value, QType<V> type) {
        return new Term<>(type == Builtins.TYPE_REF ? TypeRef.node(Schema.installed().symbols().shortestName((TypeSym) value))
                : literalNode(value), type, List.of());
    }

    public static Term<String> string(String value) {
        return literal(value, Prim.STRING);
    }

    public static Term<TypeSym> annotation(TypeSym symbol) {
        return literal(symbol, Builtins.ANNOTATION);
    }

    public Expr node() {
        return node;
    }

    /** As an {@code orderedBy} key, this one. */
    @Override
    public List<Expr> keys() {
        return List.of(node);
    }

    public QType<V> type() {
        return type;
    }

    /** The definitions this term calls, so a query can carry them into its document. */
    @Override
    public List<Def> uses() {
        return uses;
    }

    /**
     * {@code b.name}: an attribute declared on this term's type or a supertype of it, so an attribute a family of
     * variants declares ({@code Attr<TraceStep<? extends WebSecurityEffect>, W>}) reads on a variable of one member
     * ({@code Var<TraceStep<SecurityEffect>>}), and one a variant declares doesn't compile on another variant's.
     */
    public <W> Term<W> get(Attr<? super V, W> attribute) {
        return new Term<>(new Expr.Get(node, attribute.name()), attribute.type(), uses);
    }

    /**
     * {@code a.@PreAuthorize.value}: a typed attribute of the annotation this row is, written
     * {@code a.get(PreAuthorize.VALUE)}. The tree carries the attribute's annotation, since every single-element
     * annotation's element is {@code value}; the shared type checker verifies that the where clause narrows this
     * variable to that annotation, alone or in a union ({@code a.subtypeOf(PRE_AUTHORIZE)}). A row of another
     * annotation of the union has no value.
     */
    public <W> Term<W> get(AttrSym<W> attribute) {
        return new Term<>(new Expr.Qualified(node, Schema.installed().symbols().shortestName(attribute.owner()), attribute.name()),
                attribute.type(), uses);
    }

    /**
     * {@code a.value}, the attribute a union's annotations share ({@link AttrUnion}), on a variable narrowed to them where
     * it binds ({@code of(union)}): the bare attribute, which text reads on each row as the annotation it is.
     */
    public <W> Term<W> get(AttrUnion<W> union) {
        return new Term<>(new Expr.Get(node, union.name()), union.type(), uses);
    }

    /**
     * {@code m.annotation}: the rows of a multi-valued attribute, for a variable to range over after this one's:
     * {@code Var<MergedAnnotation> a = m.get(METHOD_ANNOTATIONS).as("a")}, then {@code from(m, a)}.
     */
    public <E> Source<E> get(MultiAttr<V, E> attribute) {
        return new Source<>(new QueryNode.Navigate(node, attribute.name()), attribute.element(), uses);
    }

    public Term<Tri> eq(V value) {
        return eq(literal(value, type));
    }

    public Term<Tri> eq(Term<V> other) {
        return binary(Expr.Op.EQ, other);
    }

    public Term<Tri> ne(V value) {
        return ne(literal(value, type));
    }

    public Term<Tri> ne(Term<V> other) {
        return binary(Expr.Op.NE, other);
    }

    /**
     * {@code x === Sym}: this entity is exactly the symbol's type (the node), as the schema's matcher for this type
     * decides; for an annotation row, {@code a === @Sym}: the annotation, written directly. On a term whose values are
     * themselves symbols ({@code Term<TypeSym>}) Java can't tell this from {@link #eq(Object)}; write
     * {@code eq(Term.annotation(symbol))} there.
     */
    public Term<Tri> eq(TypeSym symbol) {
        return binary(Expr.Op.IDENTICAL, symbol(symbol));
    }

    /** {@code x !== Sym}: the negation of {@link #eq(TypeSym)}. */
    public Term<Tri> ne(TypeSym symbol) {
        return binary(Expr.Op.NOT_IDENTICAL, symbol(symbol));
    }

    /**
     * {@code x == Sym}: this entity is the symbol's type or descends from it (the branch), UNKNOWN where the hierarchy
     * is incomplete. For an annotation row, {@code a == @Sym}: the annotation, written directly or through
     * meta-annotations.
     */
    public Term<Tri> subtypeOf(TypeSym symbol) {
        return binary(Expr.Op.EQ, symbol(symbol));
    }

    /** {@code x == ref}: the branch, against any symbol term (a type, method or field reference). */
    public Term<Tri> subtypeOf(Term<?> symbol) {
        return binary(Expr.Op.EQ, symbol);
    }

    /** {@code x === ref}: the node, against any symbol term (a type, method or field reference). */
    public Term<Tri> exactly(Term<?> symbol) {
        return binary(Expr.Op.IDENTICAL, symbol);
    }

    /** Whether this type carries the annotation, directly or through meta-annotations. */
    public Term<Tri> has(TypeSym annotation) {
        return has(annotation(annotation));
    }

    public Term<Tri> has(Term<TypeSym> annotation) {
        return binary(Expr.Op.HAS, annotation);
    }

    public Term<Tri> and(Term<Tri> other) {
        return binary(Expr.Op.AND, other);
    }

    public Term<Tri> or(Term<Tri> other) {
        return binary(Expr.Op.OR, other);
    }

    public Term<Tri> not() {
        return new Term<>(new Expr.Not(node), Prim.BOOL, uses);
    }

    /**
     * {@code symbol} as this term's matcher expects it: an annotation symbol ({@code @X}) when the installed schema
     * matches this type against annotations only, else a type symbol ({@code X}).
     */
    private Term<TypeSym> symbol(TypeSym symbol) {
        List<Matcher<?, ?>> matchers = Schema.installed().matchers(type);
        boolean annotations = matchers.stream().anyMatch(matcher -> matcher.symbolType() == Builtins.ANNOTATION)
                && matchers.stream().noneMatch(matcher -> matcher.symbolType() == Builtins.TYPE_REF);
        return annotations ? annotation(symbol) : TypeRef.of(symbol).term();
    }

    private Term<Tri> binary(Expr.Op op, Term<?> other) {
        return new Term<>(new Expr.Binary(op, node, other.node), Prim.BOOL, usesOf(List.of(this, other)));
    }

    static List<Def> usesOf(List<? extends OrderKey> terms) {
        SequencedSet<Def> all = new LinkedHashSet<>();
        terms.forEach(term -> all.addAll(term.uses()));
        return new ArrayList<>(all);
    }

    static Expr literalNode(Object value) {
        return switch (value) {
            case String string -> new Expr.Str(string);
            case Long number -> new Expr.Int(number);
            case Integer number -> new Expr.Int(number);
            case Boolean bool -> new Expr.Bool(bool);
            case Tri tri when tri != Tri.UNKNOWN -> new Expr.Bool(tri.isTrue());
            case TypeSym symbol -> new Expr.AnnotationRef(Schema.installed().symbols().shortestName(symbol));
            // A constant of an enum type is written as its name, which the checker reads back as the constant.
            case Enum<?> constant -> new Expr.Str(constant.name());
            default -> throw new IllegalArgumentException("A query can't write " + value + " as a literal");
        };
    }

    @Override
    public String toString() {
        return dev.crain.bjteprobe.query.text.Printer.print(node);
    }
}
