package dev.crain.bjteprobe.code;

import java.util.Collections;
import java.util.Optional;
import java.util.SortedMap;
import java.util.TreeMap;
import java.util.stream.Collectors;

/**
 * An annotation as written on an element: only the attributes given explicitly. Defaults live on the annotation
 * type's methods ({@link MethodInfo#annotationDefault()}); merging, meta-annotations and aliases are a
 * framework's semantics and are applied elsewhere.
 */
public record AnnotationInfo(TypeName type, SortedMap<String, AnnotationValue> values, boolean runtimeVisible) {
    public AnnotationInfo {
        values = Collections.unmodifiableSortedMap(new TreeMap<>(values));
    }

    public Optional<AnnotationValue> value(String attribute) {
        return Optional.ofNullable(values.get(attribute));
    }

    public String render() {
        String rendered = "@" + type.binaryName();
        if (values.isEmpty()) {
            return rendered;
        }
        return rendered + values.entrySet().stream()
                .map(entry -> entry.getKey() + "=" + entry.getValue().render())
                .collect(Collectors.joining(", ", "(", ")"));
    }
}
