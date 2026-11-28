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

/** Framework 7.0 and later: a meta-annotation attribute is overridden only through {@code @AliasFor}. */
public final class ExplicitAliasesStrategy implements FactStrategy {
    @Override
    public String id() {
        return "annotations.explicit-aliases-only";
    }

    @Override
    public Applicability applicability() {
        return Applicability.inRange(SpringComponents.SPRING_FRAMEWORK,
                VersionRange.atLeast(ConventionOverridesStrategy.RANGE.upper().orElseThrow().toString()));
    }

    @Override
    public List<RelationDef<?>> produces() {
        return List.of(AnnotationFacts.ANNOTATION_SEMANTICS);
    }

    @Override
    public void extract(Extraction extraction) {
        extraction.add(AnnotationFacts.ANNOTATION_SEMANTICS, Fact.of(new AnnotationSemantics(Tri.FALSE)));
    }
}
