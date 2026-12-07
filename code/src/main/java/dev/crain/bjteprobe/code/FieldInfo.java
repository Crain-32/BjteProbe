package dev.crain.bjteprobe.code;

import java.lang.reflect.AccessFlag;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * A field as its class file declares it. {@code constantValue} is a compile-time constant (a {@code static final}
 * primitive or string).
 */
public record FieldInfo(String name, JvmType type, Optional<GenericType> genericType, Set<AccessFlag> flags,
        List<AnnotationInfo> annotations, Optional<Object> constantValue) {
    public FieldInfo {
        flags = Set.copyOf(flags);
        annotations = List.copyOf(annotations);
    }

    public boolean is(AccessFlag flag) {
        return flags.contains(flag);
    }
}
