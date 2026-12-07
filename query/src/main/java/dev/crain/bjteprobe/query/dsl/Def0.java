package dev.crain.bjteprobe.query.dsl;

import dev.crain.bjteprobe.query.schema.QType;
import dev.crain.bjteprobe.query.tree.QueryNode;
import dev.crain.bjteprobe.query.tree.Statement;
import java.util.List;
import java.util.function.Supplier;

/**
 * A definition with no parameters that returns rows of {@code T}: {@code def restHandlers() = ...}. Its body is built
 * when first needed, so a domain's provider can register it ({@code Schema.Area.definition}) before the schema its
 * handles consult exists.
 */
public final class Def0<T> implements Def {
    private final Defined<Query<Row1<T>>> defined;

    private Def0(String name, Supplier<Query<Row1<T>>> body) {
        this.defined = new Defined<>(name, List.of(), params -> body.get());
    }

    public static <T> Def0<T> def(String name, Supplier<Query<Row1<T>>> body) {
        return new Def0<>(name, body);
    }

    @SuppressWarnings("unchecked")
    public Source<T> call() {
        return new Source<>(new QueryNode.Invoke(Defined.written(this), List.of()), (QType<T>) defined.body().columns().getFirst(), List.of(this));
    }

    @Override
    public String name() {
        return defined.name();
    }

    @Override
    public Statement.Definition definition() {
        return defined.definition(defined.body().node());
    }

    @Override
    public List<Def> uses() {
        return defined.body().uses();
    }
}
