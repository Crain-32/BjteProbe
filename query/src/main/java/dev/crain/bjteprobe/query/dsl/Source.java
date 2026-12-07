package dev.crain.bjteprobe.query.dsl;

import dev.crain.bjteprobe.query.schema.AttrUnion;
import dev.crain.bjteprobe.query.schema.QType;
import dev.crain.bjteprobe.query.tree.QueryNode;
import java.util.List;

/** Something rows come from, waiting for a variable name: {@code ANNOTATED_WITH.call(REST_CONTROLLER).as("c")}. */
public record Source<T>(QueryNode.Source node, QType<T> type, List<Def> uses) {
    public Source {
        uses = List.copyOf(uses);
    }

    public Var<T> as(String name) {
        return Var.bind(name, node, type, uses);
    }

    /**
     * These rows narrowed to the annotations of {@code union}, waiting for a variable name:
     * {@code m.get(METHOD_ANNOTATIONS).of(filters).as("a")} binds {@code a} where {@code a == @PreFilter or a ==
     * @PostFilter}, the where conjunct written first, as text writes it, so {@code a.get(filters)} reads their shared
     * attribute.
     */
    public Narrowed<T> of(AttrUnion<?> union) {
        return new Narrowed<>(this, union);
    }

    /** A source narrowed to a union of annotations ({@link #of}). */
    public record Narrowed<T>(Source<T> source, AttrUnion<?> union) {
        public Var<T> as(String name) {
            return Var.bind(name, source.node(), source.type(), source.uses(), union::condition);
        }
    }
}
