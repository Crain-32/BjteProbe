package dev.crain.bjteprobe.query.schema;

import dev.crain.bjteprobe.core.Tri;
import java.util.function.Function;

/** The built-in value types: strings, integers and three-valued booleans. */
public final class Prim<V> implements QType<V> {
    public static final Prim<String> STRING = new Prim<>("String", String.class, Prim::quote);
    public static final Prim<Long> INT = new Prim<>("Int", Long.class, String::valueOf);
    public static final Prim<Tri> BOOL = new Prim<>("Bool", Tri.class, Tri::name);
    /** The type checker's type for an expression it couldn't type; never shown, so one mistake is reported once. */
    public static final Prim<Object> ERROR = new Prim<>("<error>", Object.class, String::valueOf);

    private final String name;
    private final Class<V> javaType;
    private final Function<V, String> renderer;

    private Prim(String name, Class<V> javaType, Function<V, String> renderer) {
        this.name = name;
        this.javaType = javaType;
        this.renderer = renderer;
    }

    @Override
    public String name() {
        return name;
    }

    @Override
    public Class<V> javaType() {
        return javaType;
    }

    @Override
    public String render(V value) {
        return renderer.apply(value);
    }

    @Override
    public String toString() {
        return name;
    }

    private static String quote(String value) {
        return '"' + value.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n") + '"';
    }
}
