package dev.crain.bjteprobe.spring.annotations;

import dev.crain.bjteprobe.core.Applicability;
import dev.crain.bjteprobe.core.Fact;
import dev.crain.bjteprobe.core.Tri;
import dev.crain.bjteprobe.core.VersionRange;
import dev.crain.bjteprobe.query.schema.Extraction;
import dev.crain.bjteprobe.query.schema.FactStrategy;
import dev.crain.bjteprobe.query.schema.RelationDef;
import dev.crain.bjteprobe.spring.platform.SpringComponents;
import java.util.List;

/** Framework before 7.0 honours convention-based overrides (6.x logs a deprecation warning when it does). */
public final class ConventionOverridesStrategy implements FactStrategy {
    static final VersionRange RANGE = VersionRange.below("7.0");

    @Override
    public String id() {
        return "annotations.convention-overrides";
    }

    @Override
    public Applicability applicability() {
        return Applicability.inRange(SpringComponents.SPRING_FRAMEWORK, RANGE);
    }

    @Override
    public List<RelationDef<?>> produces() {
        return List.of(AnnotationFacts.ANNOTATION_SEMANTICS);
    }

    @Override
    public void extract(Extraction extraction) {
        extraction.add(AnnotationFacts.ANNOTATION_SEMANTICS, Fact.of(new AnnotationSemantics(Tri.TRUE)));
    }
}
