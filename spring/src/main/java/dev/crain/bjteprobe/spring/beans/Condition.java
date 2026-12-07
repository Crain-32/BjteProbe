package dev.crain.bjteprobe.spring.beans;

import dev.crain.bjteprobe.code.AnnotationValue;
import dev.crain.bjteprobe.code.TypeName;
import java.util.Collections;
import java.util.SortedMap;
import java.util.TreeMap;
import java.util.stream.Collectors;

/**
 * A condition on a bean as written: an annotation meta-annotated with {@code @Conditional}, or a bare
 * {@code @Conditional(X.class)}, with its merged attributes. Whether it holds depends on a statement's assumptions;
 * see {@link Enabled}.
 */
public record Condition(TypeName annotation, SortedMap<String, AnnotationValue> attributes) {
    public Condition {
        attributes = Collections.unmodifiableSortedMap(new TreeMap<>(attributes));
    }

    public String render() {
        return "@" + annotation.simpleName() + attributes.entrySet().stream()
                .map(entry -> entry.getKey() + "=" + entry.getValue().render())
                .collect(Collectors.joining(", ", "(", ")"));
    }
}
