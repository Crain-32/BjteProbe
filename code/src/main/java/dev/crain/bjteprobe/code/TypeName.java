package dev.crain.bjteprobe.code;

/**
 * A class or interface, by binary name: {@code java.util.Map$Entry}, {@code fixture.web.GreetingController}.
 * Nested types keep their {@code $}, so a name maps to exactly one class file.
 */
public record TypeName(String binaryName) implements Comparable<TypeName> {
    public static final TypeName OBJECT = new TypeName("java.lang.Object");

    public TypeName {
        if (binaryName.isEmpty() || binaryName.indexOf('/') >= 0 || binaryName.startsWith("[")) {
            throw new IllegalArgumentException("Not a binary class name: " + binaryName);
        }
    }

    public static TypeName of(String binaryName) {
        return new TypeName(binaryName);
    }

    public static TypeName ofInternal(String internalName) {
        return new TypeName(internalName.replace('/', '.'));
    }

    public String internalName() {
        return binaryName.replace('.', '/');
    }

    public String packageName() {
        int dot = binaryName.lastIndexOf('.');
        return dot < 0 ? "" : binaryName.substring(0, dot);
    }

    /** {@code Map$Entry} → {@code Entry}. Anonymous classes keep their number. */
    public String simpleName() {
        String last = binaryName.substring(binaryName.lastIndexOf('.') + 1);
        return last.substring(last.lastIndexOf('$') + 1);
    }

    @Override
    public int compareTo(TypeName other) {
        return binaryName.compareTo(other.binaryName);
    }

    @Override
    public String toString() {
        return binaryName;
    }
}
