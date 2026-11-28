package dev.crain.bjteprobe.code;

import java.lang.reflect.AccessFlag;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * A method or constructor ({@code <init>}). {@code annotationDefault} is present on annotation type elements that
 * declare a default.
 */
public record MethodInfo(MethodRef ref, Set<AccessFlag> flags, JvmType returnType, Optional<GenericType> genericReturnType,
        List<GenericType.Parameter> typeParameters, List<ParamInfo> params, List<TypeName> exceptions,
        List<AnnotationInfo> annotations, Optional<AnnotationValue> annotationDefault, boolean hasCode) {
    public MethodInfo {
        flags = Set.copyOf(flags);
        typeParameters = List.copyOf(typeParameters);
        params = List.copyOf(params);
        exceptions = List.copyOf(exceptions);
        annotations = List.copyOf(annotations);
    }

    public String name() {
        return ref.name();
    }

    public MethodKey key() {
        return ref.key();
    }

    public boolean is(AccessFlag flag) {
        return flags.contains(flag);
    }

    public boolean isConstructor() {
        return name().equals("<init>");
    }

    public boolean isStatic() {
        return is(AccessFlag.STATIC);
    }

    /** Bridges and other compiler-made methods, which no source declared. */
    public boolean isSynthetic() {
        return is(AccessFlag.SYNTHETIC) || is(AccessFlag.BRIDGE);
    }
}
