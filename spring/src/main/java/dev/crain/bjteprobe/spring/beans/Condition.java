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
 *
 * <p>An annotation that can't be read through ({@code readable} false: its class isn't in a scan whose libraries are
 * incomplete) may be a condition; it is one here, with the attributes written on the element, and it holds UNKNOWN.
 */
public record Condition(TypeName annotation, SortedMap<String, AnnotationValue> attributes, boolean readable) {
    public Condition {
        attributes = Collections.unmodifiableSortedMap(new TreeMap<>(attributes));
    }

    public Condition(TypeName annotation, SortedMap<String, AnnotationValue> attributes) {
        this(annotation, attributes, true);
    }

    public String render() {
        return "@" + annotation.simpleName() + attributes.entrySet().stream()
                .map(entry -> entry.getKey() + "=" + entry.getValue().render())
                .collect(Collectors.joining(", ", "(", ")"));
    }
}
