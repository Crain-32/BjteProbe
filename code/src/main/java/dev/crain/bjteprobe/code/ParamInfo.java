package dev.crain.bjteprobe.code;

import java.lang.reflect.AccessFlag;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * A method parameter. Where its name came from matters: a framework may read names only from the
 * {@code MethodParameters} attribute ({@code javac -parameters}), or also fall back to the local variable table,
 * and which of the two it does can change between its versions.
 */
public record ParamInfo(Optional<String> name, NameSource nameSource, JvmType type, Optional<GenericType> genericType,
        Set<AccessFlag> flags, List<AnnotationInfo> annotations) {
    public ParamInfo {
        flags = Set.copyOf(flags);
        annotations = List.copyOf(annotations);
    }

    /** Where a parameter's name was read from. */
    public enum NameSource {
        /** The {@code MethodParameters} attribute, written by {@code javac -parameters} and by Kotlin. */
        METHOD_PARAMETERS,
        /** The {@code LocalVariableTable}, written by {@code javac -g}. Only methods with code have one. */
        LOCAL_VARIABLE_TABLE,
        /** Neither: the class file records no name for it. */
        NONE
    }
}
