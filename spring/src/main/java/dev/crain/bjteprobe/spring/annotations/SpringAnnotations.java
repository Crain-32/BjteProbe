package dev.crain.bjteprobe.spring.annotations;

import dev.crain.bjteprobe.code.CodeIndex;
import dev.crain.bjteprobe.code.TypeName;
import dev.crain.bjteprobe.code.annotations.AnnotationMerger;
import dev.crain.bjteprobe.code.annotations.MergeRules;
import dev.crain.bjteprobe.code.annotations.MergedAnnotations;
import dev.crain.bjteprobe.core.Scan;
import dev.crain.bjteprobe.core.Tri;
import dev.crain.bjteprobe.query.schema.FactAccess;
import dev.crain.bjteprobe.spring.vocabulary.SpringFramework;
import java.util.List;

/** Spring's merged annotations for a scan, with the rules of the scanned service's Framework version. */
public final class SpringAnnotations {
    /** Spring's {@code AnnotationFilter.PLAIN}, plus Kotlin's metadata annotation. */
    private static final List<String> IGNORED = List.of("java.lang.", "org.springframework.lang.", "kotlin.");
    private static final Object MERGED = new Object();

    private SpringAnnotations() {
    }

    /**
     * The scan's merged annotations in the current version context: its facet if it has one, otherwise built once
     * from its code index and the {@code annotationSemantics} rows. If the version is unknown, convention overrides
     * are kept when any strategy might honour them: they only add values.
     */
    public static MergedAnnotations of(FactAccess facts) {
        return facts.scan().facet(MergedAnnotations.class).orElseGet(() -> facts.memo(MERGED, () -> {
            boolean conventionOverrides = facts.rows(AnnotationFacts.ANNOTATION_SEMANTICS).stream()
                    .anyMatch(row -> row.truth() != Tri.FALSE && row.value().conventionOverrides() == Tri.TRUE);
            return create(facts.scan(), conventionOverrides);
        }));
    }

    public static AnnotationMerger create(Scan scan, boolean conventionOverrides) {
        String aliasFor = SpringFramework.ALIAS_FOR.candidates().getFirst().name();
        return new AnnotationMerger(scan.require(CodeIndex.class), new MergeRules(TypeName.of(aliasFor), IGNORED, conventionOverrides));
    }
}
