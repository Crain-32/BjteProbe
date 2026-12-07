package dev.crain.bjteprobe.spring.beans;

import dev.crain.bjteprobe.code.GenericType;
import dev.crain.bjteprobe.core.Location;
import dev.crain.bjteprobe.core.StableId;
import dev.crain.bjteprobe.core.Tri;
import dev.crain.bjteprobe.query.schema.Attr;
import dev.crain.bjteprobe.query.schema.Builtins;
import dev.crain.bjteprobe.query.schema.EntityType;
import dev.crain.bjteprobe.query.schema.Prim;
import java.util.Optional;

/**
 * A row of the {@code injection} relation: something a bean needs injected.
 *
 * @param member the constructor, method or field name
 * @param index  the parameter index, or -1 for a field
 * @param value  a {@code @Value} expression, as written; {@code resolve(i.value)} resolves its placeholders under a
 *               statement's assumptions, and {@code evaluate(i.value)} also evaluates its {@code #{...}} SpEL, which
 *               is what Spring injects. Their evidence cites {@code source}, where the value was read.
 * @param source the field, or the method or constructor whose parameter it is
 */
public record Injection(StableId id, Bean bean, Kind kind, String member, int index, GenericType type, Optional<String> qualifier,
        boolean required, Optional<String> value, Location source) {
    /** Where the injected value goes: a constructor's parameter, a method's parameter, or a field. */
    public enum Kind { CONSTRUCTOR_PARAMETER, METHOD_PARAMETER, FIELD }

    public static final EntityType<Injection> TYPE = EntityType.of("Injection", Injection.class,
            injection -> injection.member() + (injection.index() >= 0 ? "[" + injection.index() + "]" : ""));
    public static final Attr<Injection, String> ID = TYPE.attr("id", Prim.STRING, injection -> injection.id().value());
    public static final Attr<Injection, Bean> BEAN = TYPE.attr("bean", Bean.TYPE, Injection::bean);
    public static final Attr<Injection, String> KIND = TYPE.attr("kind", Prim.STRING, injection -> injection.kind().name());
    public static final Attr<Injection, String> MEMBER = TYPE.attr("member", Prim.STRING, Injection::member);
    public static final Attr<Injection, Long> INDEX = TYPE.attr("index", Prim.INT, injection -> (long) injection.index());
    public static final Attr<Injection, String> TYPE_NAME = TYPE.attr("type", Prim.STRING, injection -> injection.type().render());
    public static final Attr<Injection, String> QUALIFIER = TYPE.attr("qualifier", Prim.STRING, injection -> injection.qualifier().orElse(""));
    public static final Attr<Injection, Tri> REQUIRED = TYPE.attr("required", Prim.BOOL, injection -> Tri.of(injection.required()));
    public static final Attr<Injection, String> VALUE = TYPE.attr("value", Prim.STRING, injection -> injection.value().orElse(""),
            Injection::source);
    public static final Attr<Injection, Location> SOURCE = TYPE.attr("source", Builtins.LOCATION, Injection::source);
}
