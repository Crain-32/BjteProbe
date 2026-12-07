package dev.crain.bjteprobe.code.ir;

import dev.crain.bjteprobe.code.JvmType;
import dev.crain.bjteprobe.code.MethodKey;
import dev.crain.bjteprobe.code.MethodRef;
import dev.crain.bjteprobe.code.TypeName;
import java.util.List;
import java.util.Optional;
import java.util.stream.Collectors;

/** What computes a value. Operands are always {@link Var}s, so every expression is one step. */
public sealed interface Expr {
    String render();

    /** Values this expression reads. */
    List<Var> operands();

    /** A literal: Integer, Long, Float, Double, String, or null for {@code aconst_null}. */
    record Const(Object value, JvmType type) implements Expr {
        @Override
        public String render() {
            if (value == null) {
                return "null";
            }
            return value instanceof String string ? '"' + string.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n") + '"' : value.toString();
        }

        @Override
        public List<Var> operands() {
            return List.of();
        }
    }

    /** A class literal loaded with {@code ldc}: {@code String.class}. */
    record ClassConst(JvmType type) implements Expr {
        @Override
        public String render() {
            return type.render() + ".class";
        }

        @Override
        public List<Var> operands() {
            return List.of();
        }
    }

    /** A method handle, method type or dynamic constant loaded with ldc. */
    record OtherConst(String description) implements Expr {
        @Override
        public String render() {
            return "const(" + description + ")";
        }

        @Override
        public List<Var> operands() {
            return List.of();
        }
    }

    /**
     * The instruction a call is: {@code invokevirtual}, {@code invokeinterface}, {@code invokespecial} or
     * {@code invokestatic}.
     */
    enum InvokeKind { VIRTUAL, INTERFACE, SPECIAL, STATIC }

    /** A call. {@code method} is the class and method the call site names, not the one that runs. */
    record Invoke(InvokeKind kind, MethodRef method, Optional<Var> receiver, List<Var> args) implements Expr {
        public Invoke {
            args = List.copyOf(args);
        }

        @Override
        public String render() {
            return kind.name().toLowerCase(java.util.Locale.ROOT) + " " + method.render()
                    + receiver.map(value -> " on " + value).orElse("") + list(args);
        }

        @Override
        public List<Var> operands() {
            List<Var> all = new java.util.ArrayList<>();
            receiver.ifPresent(all::add);
            all.addAll(args);
            return all;
        }
    }

    /** An object allocation together with its constructor call ({@code new} + {@code invokespecial <init>}). */
    record New(TypeName type, MethodKey constructor, List<Var> args) implements Expr {
        public New {
            args = List.copyOf(args);
        }

        @Override
        public String render() {
            return "new " + type.binaryName() + constructor.descriptor() + list(args);
        }

        @Override
        public List<Var> operands() {
            return args;
        }
    }

    /** A new array of {@code component}, one length per dimension it creates. */
    record NewArray(JvmType component, List<Var> lengths) implements Expr {
        @Override
        public String render() {
            return "newarray " + component.render() + list(lengths);
        }

        @Override
        public List<Var> operands() {
            return lengths;
        }
    }

    /** An instance field read ({@code getfield}) from {@code base}. */
    record GetField(Var base, FieldRef field) implements Expr {
        @Override
        public String render() {
            return "getfield " + base + "." + field.render();
        }

        @Override
        public List<Var> operands() {
            return List.of(base);
        }
    }

    /** A static field read ({@code getstatic}). */
    record GetStatic(FieldRef field) implements Expr {
        @Override
        public String render() {
            return "getstatic " + field.render();
        }

        @Override
        public List<Var> operands() {
            return List.of();
        }
    }

    /** An array element read. */
    record ArrayGet(Var array, Var index) implements Expr {
        @Override
        public String render() {
            return array + "[" + index + "]";
        }

        @Override
        public List<Var> operands() {
            return List.of(array, index);
        }
    }

    /** Arithmetic, comparison, conversion and {@code arraylength}, named by the JVM operation ({@code iadd}, {@code l2i}). */
    record Op(String operator, List<Var> inputs) implements Expr {
        @Override
        public String render() {
            return operator + list(inputs);
        }

        @Override
        public List<Var> operands() {
            return inputs;
        }
    }

    /** A {@code checkcast} of {@code value} to {@code type}. */
    record Cast(JvmType type, Var value) implements Expr {
        @Override
        public String render() {
            return "(" + type.render() + ") " + value;
        }

        @Override
        public List<Var> operands() {
            return List.of(value);
        }
    }

    /** An {@code instanceof} test of {@code value} against {@code type}. */
    record InstanceOf(JvmType type, Var value) implements Expr {
        @Override
        public String render() {
            return value + " instanceof " + type.render();
        }

        @Override
        public List<Var> operands() {
            return List.of(value);
        }
    }

    /** How a lambda's or method reference's implementation method is invoked, from its method handle's kind. */
    enum RefKind { STATIC, VIRTUAL, INTERFACE, SPECIAL, CONSTRUCTOR, OTHER }

    /**
     * A lambda or method reference ({@code LambdaMetafactory}): an instance of {@code iface} whose {@code method}
     * runs {@code impl} with {@code captured} values first, then the call's own arguments. {@code markers} are the
     * further interfaces an intersection cast gives it ({@code (Runnable & Hook) () -> {}}, through
     * {@code altMetafactory}'s marker interfaces): the object is one of each too.
     */
    record FnRef(TypeName iface, String method, MethodRef impl, RefKind kind, List<Var> captured, List<TypeName> markers) implements Expr {
        public FnRef {
            captured = List.copyOf(captured);
            markers = List.copyOf(markers);
        }

        @Override
        public String render() {
            return "fn " + iface.binaryName() + markers.stream().map(marker -> " & " + marker.binaryName()).collect(java.util.stream.Collectors.joining())
                    + "." + method + " -> " + kind.name().toLowerCase(java.util.Locale.ROOT) + " " + impl.render()
                    + (captured.isEmpty() ? "" : " capturing" + list(captured));
        }

        @Override
        public List<Var> operands() {
            return captured;
        }
    }

    /** String concatenation, from {@code StringConcatFactory} or a {@code StringBuilder} chain. */
    record Concat(List<Part> parts) implements Expr {
        public Concat {
            parts = List.copyOf(parts);
        }

        /** A piece of a concatenation. */
        public sealed interface Part permits Literal, Value {
        }

        /** Constant text. */
        public record Literal(String text) implements Part {
        }

        /** A value, converted to a string. */
        public record Value(Var value) implements Part {
        }

        @Override
        public String render() {
            return "concat" + parts.stream().map(part -> switch (part) {
                case Literal literal -> new Const(literal.text(), null).render();
                case Value value -> value.value().toString();
            }).collect(Collectors.joining(", ", "(", ")"));
        }

        @Override
        public List<Var> operands() {
            return parts.stream().filter(Value.class::isInstance).map(part -> ((Value) part).value()).toList();
        }
    }

    /** The exception a handler receives; {@code type} is empty for {@code finally} (any throwable). */
    record Caught(Optional<TypeName> type) implements Expr {
        @Override
        public String render() {
            return "caught " + type.map(TypeName::binaryName).orElse("any");
        }

        @Override
        public List<Var> operands() {
            return List.of();
        }
    }

    /** Something the lifter does not model (an unknown invokedynamic); its inputs are kept for provenance. */
    record Opaque(String reason, List<Var> inputs) implements Expr {
        @Override
        public String render() {
            return "opaque(" + reason + ")" + list(inputs);
        }

        @Override
        public List<Var> operands() {
            return inputs;
        }
    }

    private static String list(List<Var> args) {
        return args.stream().map(Var::toString).collect(Collectors.joining(", ", "(", ")"));
    }
}
