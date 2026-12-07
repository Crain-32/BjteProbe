package dev.crain.bjteprobe.code;

import java.util.ArrayList;
import java.util.List;

/** An erased type as class files write it in descriptors: a primitive, a class, or an array. */
public sealed interface JvmType permits JvmType.Primitive, JvmType.Reference, JvmType.Array {
    Primitive VOID = new Primitive('V');
    Primitive BOOLEAN = new Primitive('Z');
    Primitive INT = new Primitive('I');
    Primitive LONG = new Primitive('J');
    Primitive DOUBLE = new Primitive('D');

    String descriptor();

    /** Java source spelling: {@code int}, {@code java.lang.String[]}. */
    String render();

    /** Longs and doubles take two local variable slots and two stack entries. */
    default boolean isCategory2() {
        return this instanceof Primitive primitive && (primitive.code() == 'J' || primitive.code() == 'D');
    }

    static Reference of(TypeName name) {
        return new Reference(name);
    }

    static JvmType parse(String descriptor) {
        int[] position = {0};
        JvmType type = parse(descriptor, position);
        if (position[0] != descriptor.length()) {
            throw new IllegalArgumentException("Trailing characters in descriptor " + descriptor);
        }
        return type;
    }

    /** Parameter types of a method descriptor such as {@code (Ljava/lang/String;I)V}. */
    static List<JvmType> parameters(String methodDescriptor) {
        List<JvmType> parameters = new ArrayList<>();
        int[] position = {1};
        while (methodDescriptor.charAt(position[0]) != ')') {
            parameters.add(parse(methodDescriptor, position));
        }
        return parameters;
    }

    static JvmType returnType(String methodDescriptor) {
        return parse(methodDescriptor.substring(methodDescriptor.indexOf(')') + 1));
    }

    private static JvmType parse(String descriptor, int[] position) {
        char first = descriptor.charAt(position[0]++);
        return switch (first) {
            case 'L' -> {
                int end = descriptor.indexOf(';', position[0]);
                String internal = descriptor.substring(position[0], end);
                position[0] = end + 1;
                yield new Reference(TypeName.ofInternal(internal));
            }
            case '[' -> new Array(parse(descriptor, position));
            case 'V', 'Z', 'B', 'C', 'S', 'I', 'J', 'F', 'D' -> new Primitive(first);
            default -> throw new IllegalArgumentException("Bad descriptor " + descriptor);
        };
    }

    /** A primitive type or {@code void}, by its descriptor character ({@code I}, {@code V}). */
    record Primitive(char code) implements JvmType {
        @Override
        public String descriptor() {
            return String.valueOf(code);
        }

        @Override
        public String render() {
            return switch (code) {
                case 'V' -> "void";
                case 'Z' -> "boolean";
                case 'B' -> "byte";
                case 'C' -> "char";
                case 'S' -> "short";
                case 'I' -> "int";
                case 'J' -> "long";
                case 'F' -> "float";
                case 'D' -> "double";
                default -> throw new IllegalStateException("Not a primitive: " + code);
            };
        }
    }

    /** A class or interface type. */
    record Reference(TypeName name) implements JvmType {
        @Override
        public String descriptor() {
            return "L" + name.internalName() + ";";
        }

        @Override
        public String render() {
            return name.binaryName();
        }
    }

    /** An array type, by its component type. */
    record Array(JvmType component) implements JvmType {
        @Override
        public String descriptor() {
            return "[" + component.descriptor();
        }

        @Override
        public String render() {
            return component.render() + "[]";
        }
    }
}
