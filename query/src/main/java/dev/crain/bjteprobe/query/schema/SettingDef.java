package dev.crain.bjteprobe.query.schema;

import dev.crain.bjteprobe.core.Tri;
import dev.crain.bjteprobe.query.text.Printer;
import dev.crain.bjteprobe.query.tree.Expr;
import dev.crain.bjteprobe.query.tree.Statement;
import java.util.function.Function;

/**
 * A setting a {@code with} block may change: {@code flowDepth}, {@code scope}. Settings change precision, cost and
 * which classes are looked at, not what a fact means, so they are scoped rather than written in each query. A
 * statement reads them when it is built (text: its enclosing {@code with} blocks; Java: the scoped
 * {@link dev.crain.bjteprobe.query.dsl.Settings}), and a result says which ones it was computed under.
 *
 * <p>A setting reads its value from what a {@code with} block writes ({@link #read}), throwing
 * {@link IllegalArgumentException} with a message for the type checker when it can't, and writes a value back as
 * text would ({@link #write}) for the Java DSL.
 */
public final class SettingDef<V> {
    /** Reads a setting's value from what a {@code with} block writes. */
    @FunctionalInterface
    public interface Reader<V> {
        /** The value {@code written} sets; throws {@link IllegalArgumentException} saying what is wrong. */
        V read(Statement.SettingValue written);
    }

    private final String name;
    /** The type a {@code with} block writes it as: {@code Bool} for a flag, whose Java value is a {@link Boolean}. */
    private final QType<?> type;
    private final Class<V> valueClass;
    private final V defaultValue;
    private final Reader<V> reader;
    private final Function<V, Statement.SettingValue> writer;
    private final boolean literal;

    private SettingDef(String name, QType<?> type, Class<V> valueClass, V defaultValue, Reader<V> reader,
            Function<V, Statement.SettingValue> writer, boolean literal) {
        this.name = name;
        this.type = type;
        this.valueClass = valueClass;
        this.defaultValue = defaultValue;
        this.reader = reader;
        this.writer = writer;
        this.literal = literal;
    }

    /** A setting written as a literal of {@code type}: an {@code Int}, a {@code String} or a {@code Bool}. */
    public SettingDef(String name, Prim<V> type, V defaultValue) {
        this(name, type, type.javaType(), defaultValue, written -> literal(type, written), value -> literalNode(type, value), true);
    }

    /**
     * A {@code Bool} setting whose Java value is a {@link Boolean}, off ({@code false}) unless a block switches it on
     * ({@code ignoreDeadCode}). Text writes it bare to switch it on, {@code with ignoreDeadCode { ... }}, and
     * {@code false} to switch it off inside a block that has it on; {@code true} is read too. Java writes
     * {@code with(FLAG, true)}, which a document prints bare.
     */
    public static SettingDef<Boolean> flag(String name) {
        return new SettingDef<>(name, Prim.BOOL, Boolean.class, false, written -> switch (written) {
            case Statement.Bare ignored -> true;
            case Expr.Bool bool -> bool.value();
            default -> throw new IllegalArgumentException("Expected Bool");
        }, value -> value ? new Statement.Bare() : new Expr.Bool(false), true);
    }

    /** Whether this setting is a flag ({@link #flag}): on, or off by default. */
    public boolean isFlag() {
        return type == Prim.BOOL && valueClass == Boolean.class;
    }

    /** An {@code Int} setting that must be at least {@code minimum}. */
    public static SettingDef<Long> atLeast(String name, long defaultValue, long minimum) {
        return new SettingDef<>(name, Prim.INT, Long.class, defaultValue, written -> {
            long value = literal(Prim.INT, written);
            if (value < minimum) {
                throw new IllegalArgumentException(name + " is at least " + minimum + ", not " + value);
            }
            return value;
        }, value -> new Expr.Int(value), true);
    }

    /** A setting with a syntax of its own: words, lists. */
    public static <V> SettingDef<V> of(String name, QType<V> type, V defaultValue, Reader<V> reader, Function<V, Statement.SettingValue> writer) {
        return new SettingDef<>(name, type, type.javaType(), defaultValue, reader, writer, false);
    }

    public String name() {
        return name;
    }

    /** The type a {@code with} block writes it as. */
    public QType<?> type() {
        return type;
    }

    /** The class of its Java value. */
    public Class<V> valueClass() {
        return valueClass;
    }

    public V defaultValue() {
        return defaultValue;
    }

    /** Whether this setting is written as a literal of {@link #type()}, so a value of another type is a type mismatch. */
    public boolean isLiteral() {
        return literal;
    }

    public V read(Statement.SettingValue written) {
        return reader.read(written);
    }

    /** {@code value} as a {@code with} block writes it. */
    public Statement.SettingValue write(V value) {
        return writer.apply(value);
    }

    /** {@code value} as text: {@code 10}, {@code All}, {@code [App, "com.acme.*"]}; nothing for a flag that is on. */
    public String render(Object value) {
        return Printer.print(write(valueClass.cast(value)));
    }

    @Override
    public String toString() {
        return name + ": " + type.name();
    }

    private static <V> V literal(Prim<V> type, Statement.SettingValue written) {
        Object value = switch (written) {
            case Expr.Str str when type == Prim.STRING -> str.value();
            case Expr.Int number when type == Prim.INT -> number.value();
            case Expr.Bool bool when type == Prim.BOOL -> Tri.of(bool.value());
            default -> throw new IllegalArgumentException("Expected " + type.name());
        };
        return type.javaType().cast(value);
    }

    private static <V> Statement.SettingValue literalNode(Prim<V> type, V value) {
        return switch (value) {
            case String text -> new Expr.Str(text);
            case Long number -> new Expr.Int(number);
            case Tri tri when tri != Tri.UNKNOWN -> new Expr.Bool(tri.isTrue());
            default -> throw new IllegalArgumentException(type.name() + " setting can't be written as " + value);
        };
    }
}
