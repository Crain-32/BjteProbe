package dev.crain.bjteprobe.query.dsl;

import dev.crain.bjteprobe.query.tree.Expr;
import java.util.List;

/**
 * {@code orderedBy} keys of one type {@code V}, merged with {@code and} into one order: {@code Ordering.by(a).and(b)}
 * is {@code a and b}. Javac checks the merged keys have one type, as the type checker does for text. Chains build
 * left-nested, as the parser does ({@code a and b and c}).
 */
public final class Ordering<V> implements OrderKey {
    private final Expr node;
    private final List<Def> uses;

    private Ordering(Expr node, List<Def> uses) {
        this.node = node;
        this.uses = List.copyOf(uses);
    }

    /** One key, to merge others with. */
    public static <V> Ordering<V> by(Term<V> key) {
        return new Ordering<>(key.node(), key.uses());
    }

    /** {@code this and other}: both keys' values in one order; this one's where a row has both. */
    public Ordering<V> and(Term<V> other) {
        return and(by(other));
    }

    public Ordering<V> and(Ordering<V> other) {
        return new Ordering<>(merge(node, other.node), Term.usesOf(List.of(this, other)));
    }

    /** {@code left and right}, re-associated to the left: {@code a and (b and c)} is {@code (a and b) and c}. */
    private static Expr merge(Expr left, Expr right) {
        return right instanceof Expr.Merge merge ? new Expr.Merge(merge(left, merge.left()), merge.right()) : new Expr.Merge(left, right);
    }

    /** The merged key as the tree writes it. */
    public Expr node() {
        return node;
    }

    @Override
    public List<Expr> keys() {
        return List.of(node);
    }

    @Override
    public List<Def> uses() {
        return uses;
    }

    /**
     * Keys chained with {@code then}: {@code a.then(b)} is the select's keys {@code a, b}, a comma in text and
     * {@code then} meaning the same. Built by {@link OrderKey#then}.
     */
    public static final class Chain implements OrderKey {
        private final List<Expr> keys;
        private final List<Def> uses;

        private Chain(List<Expr> keys, List<Def> uses) {
            this.keys = List.copyOf(keys);
            this.uses = List.copyOf(uses);
        }

        static Chain of(OrderKey first, OrderKey next) {
            List<Expr> keys = new java.util.ArrayList<>(first.keys());
            keys.addAll(next.keys());
            return new Chain(keys, Term.usesOf(List.of(first, next)));
        }

        @Override
        public List<Expr> keys() {
            return keys;
        }

        @Override
        public List<Def> uses() {
            return uses;
        }
    }
}
