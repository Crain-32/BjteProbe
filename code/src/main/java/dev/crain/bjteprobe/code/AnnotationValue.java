package dev.crain.bjteprobe.code;

import java.util.List;
import java.util.stream.Collectors;

/** A value of an annotation element, as stored in the class file (before a framework merges or aliases it). */
public sealed interface AnnotationValue
        permits AnnotationValue.Str, AnnotationValue.Prim, AnnotationValue.EnumConst, AnnotationValue.ClassLit,
                AnnotationValue.Nested, AnnotationValue.Arr {

    /** Java source spelling. */
    String render();

    /** A string. */
    record Str(String value) implements AnnotationValue {
        @Override
        public String render() {
            return '"' + value.replace("\\", "\\\\").replace("\"", "\\\"") + '"';
        }
    }

    /** A boolean, number or char, boxed. */
    record Prim(Object value) implements AnnotationValue {
        @Override
        public String render() {
            return value instanceof Character c ? "'" + c + "'" : String.valueOf(value);
        }
    }

    /** An enum constant: its enum type and the constant's name. */
    record EnumConst(TypeName type, String name) implements AnnotationValue {
        @Override
        public String render() {
            return type.simpleName() + "." + name;
        }
    }

    /** A class literal ({@code String.class}, {@code int.class}). */
    record ClassLit(JvmType type) implements AnnotationValue {
        @Override
        public String render() {
            return type.render() + ".class";
        }
    }

    /** An annotation given as the value of another annotation's element. */
    record Nested(AnnotationInfo annotation) implements AnnotationValue {
        @Override
        public String render() {
            return annotation.render();
        }
    }

    /** An array of values, in the order written. */
    record Arr(List<AnnotationValue> values) implements AnnotationValue {
        public Arr {
            values = List.copyOf(values);
        }

        @Override
        public String render() {
            return values.stream().map(AnnotationValue::render).collect(Collectors.joining(", ", "{", "}"));
        }
    }
}
