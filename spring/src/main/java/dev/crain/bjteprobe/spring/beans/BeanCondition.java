package dev.crain.bjteprobe.spring.beans;

import dev.crain.bjteprobe.code.TypeName;
import dev.crain.bjteprobe.codequery.CodeTypes;
import dev.crain.bjteprobe.core.StableId;
import dev.crain.bjteprobe.query.schema.Attr;
import dev.crain.bjteprobe.query.schema.EntityType;
import dev.crain.bjteprobe.query.schema.Prim;

/** A row of the {@code condition} relation: one condition on a bean; {@code holds(c)} says whether it holds. */
public record BeanCondition(StableId id, Bean bean, Condition condition) {
    public static final EntityType<BeanCondition> TYPE = EntityType.of("Condition", BeanCondition.class, item -> item.condition().render());
    public static final Attr<BeanCondition, String> ID = TYPE.attr("id", Prim.STRING, item -> item.id().value());
    public static final Attr<BeanCondition, Bean> BEAN = TYPE.attr("bean", Bean.TYPE, BeanCondition::bean);
    public static final Attr<BeanCondition, TypeName> ANNOTATION = TYPE.attr("annotation", CodeTypes.TYPE, item -> item.condition().annotation());
    public static final Attr<BeanCondition, String> TEXT = TYPE.attr("text", Prim.STRING, item -> item.condition().render());
}
