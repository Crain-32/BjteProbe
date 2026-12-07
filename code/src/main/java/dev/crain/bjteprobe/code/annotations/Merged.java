package dev.crain.bjteprobe.code.annotations;

import dev.crain.bjteprobe.code.AnnotationValue;
import dev.crain.bjteprobe.code.TypeName;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.SortedMap;
import java.util.TreeMap;
import java.util.stream.Collectors;

/**
 * An annotation as a framework that merges annotations sees it on an element: written directly ({@code distance} 0)
 * or reached through meta-annotations, with every attribute's effective value after aliases, overrides and defaults.
 *
 * @param metaPath   from the annotation written on the element down to this one
 * @param declaredOn where the annotation at the start of {@code metaPath} is written; with a hierarchy search, maybe
 *                   a supertype or an overridden method
 * @param complete   false when the annotation type (or one on the path) isn't on the classpath, so defaults and
 *                   aliases couldn't be applied
 */
public record Merged(TypeName type, SortedMap<String, AnnotationValue> values, List<TypeName> metaPath, int distance,
        Annotated declaredOn, boolean complete) {
    public Merged {
        values = Collections.unmodifiableSortedMap(new TreeMap<>(values));
        metaPath = List.copyOf(metaPath);
    }

    public Optional<AnnotationValue> value(String attribute) {
        return Optional.ofNullable(values.get(attribute));
    }

    /** A string attribute, or the first element of a string array attribute. */
    public Optional<String> string(String attribute) {
        List<String> strings = strings(attribute);
        return strings.isEmpty() ? Optional.empty() : Optional.of(strings.getFirst());
    }

    /** A string or string array attribute as a list. */
    public List<String> strings(String attribute) {
        return value(attribute).map(Merged::flatten).orElse(List.of()).stream()
                .filter(AnnotationValue.Str.class::isInstance)
                .map(value -> ((AnnotationValue.Str) value).value())
                .toList();
    }

    /** Enum constant names of an enum or enum array attribute. */
    public List<String> enumNames(String attribute) {
        return value(attribute).map(Merged::flatten).orElse(List.of()).stream()
                .filter(AnnotationValue.EnumConst.class::isInstance)
                .map(value -> ((AnnotationValue.EnumConst) value).name())
                .toList();
    }

    public Optional<Boolean> bool(String attribute) {
        return value(attribute).filter(AnnotationValue.Prim.class::isInstance)
                .map(value -> ((AnnotationValue.Prim) value).value())
                .filter(Boolean.class::isInstance)
                .map(Boolean.class::cast);
    }

    public String render() {
        return "@" + type.binaryName() + values.entrySet().stream()
                .map(entry -> entry.getKey() + "=" + entry.getValue().render())
                .collect(Collectors.joining(", ", "(", ")"))
                + (distance > 0 ? " via " + metaPath.subList(0, metaPath.size() - 1).stream().map(TypeName::simpleName).collect(Collectors.joining(" > ")) : "")
                + (complete ? "" : " (incomplete)");
    }

    private static List<AnnotationValue> flatten(AnnotationValue value) {
        return value instanceof AnnotationValue.Arr array ? array.values() : List.of(value);
    }
}
