package dev.crain.bjteprobe.spring.beans;

import dev.crain.bjteprobe.query.schema.Attr;
import dev.crain.bjteprobe.query.schema.EntityType;
import dev.crain.bjteprobe.query.schema.Prim;

/**
 * A row of the {@code defaultOrder} relation: the order Spring gives an object that has no {@code @Order}, no
 * {@code @Priority} and isn't {@code Ordered}, which sorts it after every ordered one. A version fact, so a scan of a
 * Framework no strategy covers has no row, and is incomplete, saying so ({@code NO_BODY}); {@code order(b)} is then
 * undetermined for an unordered bean rather than defaulted.
 *
 * @param value    the order, as {@code OrderComparator.getOrder(Object)} returns it
 * @param constant the constant Spring writes it as
 */
public record DefaultOrder(long value, String constant) {
    public static final EntityType<DefaultOrder> TYPE = EntityType.of("DefaultOrder", DefaultOrder.class,
            order -> order.constant() + " = " + order.value());
    public static final Attr<DefaultOrder, Long> VALUE = TYPE.attr("value", Prim.INT, DefaultOrder::value);
    public static final Attr<DefaultOrder, String> CONSTANT = TYPE.attr("constant", Prim.STRING, DefaultOrder::constant);
}
