package dev.crain.bjteprobe.spring.beans;

import dev.crain.bjteprobe.code.TypeName;
import dev.crain.bjteprobe.codequery.CodeTypes;
import dev.crain.bjteprobe.query.schema.Attr;
import dev.crain.bjteprobe.query.schema.EntityType;
import dev.crain.bjteprobe.query.schema.Prim;

/**
 * A row of the {@code componentScan} relation: where scanning starts, one row per base package of a class carrying
 * {@code @ComponentScan} (often through {@code @SpringBootApplication}).
 */
public record ComponentScan(TypeName declaredOn, String basePackage) {
    public static final EntityType<ComponentScan> TYPE = EntityType.of("ComponentScan", ComponentScan.class,
            scan -> scan.declaredOn().simpleName() + " " + scan.basePackage());
    public static final Attr<ComponentScan, TypeName> DECLARED_ON = TYPE.attr("declaredOn", CodeTypes.TYPE, ComponentScan::declaredOn);
    public static final Attr<ComponentScan, String> BASE_PACKAGE = TYPE.attr("basePackage", Prim.STRING, ComponentScan::basePackage);
}
