package dev.crain.bjteprobe.code;

import java.lang.reflect.AccessFlag;
import java.util.Optional;
import java.util.Set;

/**
 * Where a nested class sits. {@code outer} is the declaring class of a member class; {@code enclosingMethod} is set
 * for local and anonymous classes (including Kotlin and Groovy closures compiled to classes). {@code nestHost} is the
 * top-level class whose private members this one may use (Java 11 and later; older code uses access$ methods).
 * {@code flags} are the modifiers its source declared, from its own {@code InnerClasses} entry: a nested class's
 * {@code private}, {@code protected} and {@code static} are recorded only there (its class file's own flags say
 * package-private or public). Absent when the class file has no such entry.
 */
public record Nesting(Optional<TypeName> outer, Optional<String> simpleName, boolean isStatic,
        Optional<TypeName> enclosingClass, Optional<MethodKey> enclosingMethod, Optional<TypeName> nestHost,
        Optional<Set<AccessFlag>> flags) {
    public static final Nesting TOP_LEVEL = new Nesting(Optional.empty(), Optional.empty(), true, Optional.empty(), Optional.empty(),
            Optional.empty(), Optional.empty());

    public Nesting {
        flags = flags.map(Set::copyOf);
    }

    public boolean isTopLevel() {
        return outer.isEmpty() && enclosingClass.isEmpty();
    }

    public boolean isAnonymous() {
        return enclosingClass.isPresent() && simpleName.isEmpty();
    }
}
