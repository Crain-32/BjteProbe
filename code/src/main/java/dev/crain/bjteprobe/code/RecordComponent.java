package dev.crain.bjteprobe.code;

import java.util.List;
import java.util.Optional;

/** A record's component, as its class file's {@code Record} attribute declares it, with its annotations. */
public record RecordComponent(String name, JvmType type, Optional<GenericType> genericType, List<AnnotationInfo> annotations) {
    public RecordComponent {
        annotations = List.copyOf(annotations);
    }
}
