package dev.crain.bjteprobe.codequery;

import java.lang.reflect.AccessFlag;
import java.util.Set;

/**
 * Who may use a class or member, as its source declared: {@code public}, {@code protected}, no modifier
 * ({@code PACKAGE}) or {@code private}. Declared in the order of decreasing access, so {@code orderedBy} lists the most
 * visible first.
 */
public enum Visibility {
    PUBLIC, PROTECTED, PACKAGE, PRIVATE;

    /** The visibility a set of access flags records. */
    public static Visibility of(Set<AccessFlag> flags) {
        if (flags.contains(AccessFlag.PUBLIC)) {
            return PUBLIC;
        }
        if (flags.contains(AccessFlag.PROTECTED)) {
            return PROTECTED;
        }
        return flags.contains(AccessFlag.PRIVATE) ? PRIVATE : PACKAGE;
    }
}
