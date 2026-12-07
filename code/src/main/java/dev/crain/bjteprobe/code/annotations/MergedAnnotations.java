package dev.crain.bjteprobe.code.annotations;

import dev.crain.bjteprobe.code.TypeName;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

/** Annotations with Spring's merging semantics: meta-annotations, {@code @AliasFor}, repeatable containers, defaults. */
public interface MergedAnnotations {
    /** Where {@link #all} looks for annotations. */
    enum Search {
        /** Only annotations written on the element and their meta-annotations. */
        DIRECT,
        /**
         * Also supertypes, overridden methods and their parameters, in Spring's order: the type, its interfaces,
         * then its superclass (each recursively).
         */
        TYPE_HIERARCHY
    }

    /**
     * Every annotation on the element, nearest first: by distance (direct before meta), then by where it was
     * found (the element before its supertypes), then in declaration order.
     */
    List<Merged> all(Annotated element, Search search);

    /** The nearest annotation of {@code type}, as Spring's {@code MergedAnnotations.get} chooses it. */
    default Optional<Merged> find(Annotated element, TypeName type, Search search) {
        return all(element, search).stream().filter(merged -> merged.type().equals(type)).findFirst();
    }

    /** The nearest annotation whose type is any of {@code types}, such as a vocabulary symbol's spellings. */
    default Optional<Merged> findAny(Annotated element, Collection<String> types, Search search) {
        return all(element, search).stream().filter(merged -> types.contains(merged.type().binaryName())).findFirst();
    }

    default boolean isPresent(Annotated element, TypeName type, Search search) {
        return find(element, type, search).isPresent();
    }
}
