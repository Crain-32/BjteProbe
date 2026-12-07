package dev.crain.bjteprobe.code;

import dev.crain.bjteprobe.code.input.Origin;
import java.lang.reflect.AccessFlag;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * A class, interface, enum, record or annotation type, read from its class file. Members are in class file order,
 * which is source order for javac; that matters to a framework that handles annotated methods in declaration order.
 *
 * @param source            the class source it came from ({@code acme-lib-1.4.2.jar}, {@code BOOT-INF/classes})
 * @param classFileMajor    the class file major version: 52 is Java 8, 65 is Java 21
 * @param superclass        absent only for {@code java.lang.Object}; an interface's is {@code java.lang.Object}, as its
 *                          class file says
 */
public record TypeInfo(TypeName name, Origin origin, String source, Kind kind, Language language, Set<AccessFlag> flags,
        Optional<TypeName> superclass, List<TypeName> interfaces, List<GenericType.Parameter> typeParameters,
        Optional<GenericType> genericSuperclass, List<GenericType> genericInterfaces, List<AnnotationInfo> annotations,
        List<FieldInfo> fields, List<MethodInfo> methods, List<RecordComponent> recordComponents, List<TypeName> permittedSubclasses,
        Nesting nesting, Optional<String> sourceFile, int classFileMajor) {

    /** What kind of type it is. */
    public enum Kind { CLASS, INTERFACE, ENUM, RECORD, ANNOTATION }

    /** The language that compiled it, as far as the class file tells: Kotlin and Groovy leave marks. */
    public enum Language { JAVA, KOTLIN, GROOVY }

    public TypeInfo {
        flags = Set.copyOf(flags);
        interfaces = List.copyOf(interfaces);
        typeParameters = List.copyOf(typeParameters);
        genericInterfaces = List.copyOf(genericInterfaces);
        annotations = List.copyOf(annotations);
        fields = List.copyOf(fields);
        methods = List.copyOf(methods);
        recordComponents = List.copyOf(recordComponents);
        permittedSubclasses = List.copyOf(permittedSubclasses);
    }

    public boolean is(AccessFlag flag) {
        return flags.contains(flag);
    }

    /**
     * The modifiers its source declared: a nested class's from its {@code InnerClasses} entry
     * ({@link Nesting#flags()}), where alone {@code private}, {@code protected} and {@code static} are recorded; a
     * top-level class's from its class file.
     */
    public Set<AccessFlag> declaredFlags() {
        return nesting.flags().orElse(flags);
    }

    public boolean isInterface() {
        return kind == Kind.INTERFACE || kind == Kind.ANNOTATION;
    }

    public Optional<MethodInfo> method(MethodKey key) {
        return methods.stream().filter(method -> method.key().equals(key)).findFirst();
    }

    public List<MethodInfo> methods(String name) {
        return methods.stream().filter(method -> method.name().equals(name)).toList();
    }

    public Optional<FieldInfo> field(String name) {
        return fields.stream().filter(field -> field.name().equals(name)).findFirst();
    }

    /** The annotation of this type written directly on the class, if any. */
    public Optional<AnnotationInfo> annotation(TypeName type) {
        return annotations.stream().filter(annotation -> annotation.type().equals(type)).findFirst();
    }
}
