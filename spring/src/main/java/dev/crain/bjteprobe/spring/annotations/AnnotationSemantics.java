package dev.crain.bjteprobe.spring.annotations;

import dev.crain.bjteprobe.core.Tri;
import dev.crain.bjteprobe.query.schema.Attr;
import dev.crain.bjteprobe.query.schema.EntityType;
import dev.crain.bjteprobe.query.schema.Prim;

/**
 * How the scanned service's Spring merges annotations: one row of the {@code annotationSemantics} relation. Only one
 * thing varies across the supported versions: convention-based attribute overrides (Framework 5.3 and 6.x;
 * deprecated in 6.0, removed in 7.0).
 */
public record AnnotationSemantics(Tri conventionOverrides) {
    public static final EntityType<AnnotationSemantics> TYPE = EntityType.of("AnnotationSemantics", AnnotationSemantics.class,
            semantics -> "conventionOverrides=" + semantics.conventionOverrides());
    public static final Attr<AnnotationSemantics, Tri> CONVENTION_OVERRIDES = TYPE.attr("conventionOverrides", Prim.BOOL,
            AnnotationSemantics::conventionOverrides);
}
