package dev.crain.bjteprobe.code;

import java.util.List;
import java.util.Optional;

public record RecordComponent(String name, JvmType type, Optional<GenericType> genericType, List<AnnotationInfo> annotations) {
    public RecordComponent {
        annotations = List.copyOf(annotations);
    }
}
