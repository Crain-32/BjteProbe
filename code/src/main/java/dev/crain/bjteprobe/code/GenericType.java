package dev.crain.bjteprobe.code;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;

/** A type as generic signatures write it: {@code List<Greeting>}, {@code T}, {@code ? extends Number}. */
public sealed interface GenericType
        permits GenericType.Declared, GenericType.Variable, GenericType.Wildcard, GenericType.ArrayOf, GenericType.Primitive {

    /** Java source spelling. */
    String render();

    /** Replaces type variables bound in {@code bindings}; unbound variables stay as they are. */
    GenericType substitute(Map<String, GenericType> bindings);

    /** The erasure's class name, if this is a class type. */
    default Optional<TypeName> erasure() {
        return this instanceof Declared declared ? Optional.of(declared.name()) : Optional.empty();
    }

    static Declared raw(TypeName name) {
        return new Declared(name, List.of());
    }

    /**
     * A class type. {@code outer} is the enclosing class type of an inner (non-static) class, as a signature writes it
     * when that class is generic: {@code HeadersConfigurer<H>.FrameOptionsConfig}, whose methods may return the
     * enclosing class's {@code H}. Empty for a top-level or static nested class, and where the signature gives the
     * enclosing class no type arguments.
     */
    record Declared(TypeName name, List<GenericType> arguments, Optional<Declared> outer) implements GenericType {
        public Declared {
            arguments = List.copyOf(arguments);
        }

        public Declared(TypeName name, List<GenericType> arguments) {
            this(name, arguments, Optional.empty());
        }

        @Override
        public String render() {
            String own = arguments.isEmpty() ? "" : arguments.stream().map(GenericType::render).collect(Collectors.joining(", ", "<", ">"));
            return outer.map(enclosing -> enclosing.render() + "." + name.simpleName()).orElse(name.binaryName()) + own;
        }

        @Override
        public Declared substitute(Map<String, GenericType> bindings) {
            if (arguments.isEmpty() && outer.isEmpty()) {
                return this;
            }
            return new Declared(name, arguments.stream().map(argument -> argument.substitute(bindings)).toList(),
                    outer.map(enclosing -> enclosing.substitute(bindings)));
        }
    }

    /** A type variable, by name: {@code T}. */
    record Variable(String name) implements GenericType {
        @Override
        public String render() {
            return name;
        }

        @Override
        public GenericType substitute(Map<String, GenericType> bindings) {
            return bindings.getOrDefault(name, this);
        }
    }

    /** {@code ?}, {@code ? extends B} or {@code ? super B}. */
    record Wildcard(Bound bound, Optional<GenericType> type) implements GenericType {
        /** Which bound a wildcard has. */
        public enum Bound { UNBOUNDED, EXTENDS, SUPER }

        @Override
        public String render() {
            return switch (bound) {
                case UNBOUNDED -> "?";
                case EXTENDS -> "? extends " + type.orElseThrow().render();
                case SUPER -> "? super " + type.orElseThrow().render();
            };
        }

        @Override
        public GenericType substitute(Map<String, GenericType> bindings) {
            return type.isEmpty() ? this : new Wildcard(bound, type.map(inner -> inner.substitute(bindings)));
        }
    }

    /** An array of a generic type: {@code T[]}, {@code List<String>[]}. */
    record ArrayOf(GenericType component) implements GenericType {
        @Override
        public String render() {
            return component.render() + "[]";
        }

        @Override
        public GenericType substitute(Map<String, GenericType> bindings) {
            return new ArrayOf(component.substitute(bindings));
        }
    }

    /** A primitive type. */
    record Primitive(JvmType.Primitive type) implements GenericType {
        @Override
        public String render() {
            return type.render();
        }

        @Override
        public GenericType substitute(Map<String, GenericType> bindings) {
            return this;
        }
    }

    /** {@code <T extends Comparable<T>>} */
    record Parameter(String name, List<GenericType> bounds) {
        public Parameter {
            bounds = List.copyOf(bounds);
        }

        public String render() {
            return bounds.isEmpty() ? name : name + " extends " + bounds.stream().map(GenericType::render).collect(Collectors.joining(" & "));
        }
    }
}
