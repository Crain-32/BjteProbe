package dev.crain.bjteprobe.code;

import java.util.Optional;

/**
 * Where a nested class sits. {@code outer} is the declaring class of a member class; {@code enclosingMethod} is set
 * for local and anonymous classes (including Kotlin and Groovy closures compiled to classes). {@code nestHost} is the
 * top-level class whose private members this one may use (Java 11 and later; older code uses access$ methods).
 */
public record Nesting(Optional<TypeName> outer, Optional<String> simpleName, boolean isStatic,
        Optional<TypeName> enclosingClass, Optional<MethodKey> enclosingMethod, Optional<TypeName> nestHost) {
    public static final Nesting TOP_LEVEL = new Nesting(Optional.empty(), Optional.empty(), true, Optional.empty(), Optional.empty(),
            Optional.empty());

    public boolean isTopLevel() {
        return outer.isEmpty() && enclosingClass.isEmpty();
    }

    public boolean isAnonymous() {
        return enclosingClass.isPresent() && simpleName.isEmpty();
    }
}
