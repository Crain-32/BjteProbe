package dev.crain.bjteprobe.query.schema;

import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * The constants of a Java enum as a query type: a grammar attribute such as {@code matcherKind}, a
 * {@code MatcherKind}. Text writes a constant as a string, {@code s.matcherKind == "ANT"}, and the checker reads it as
 * the constant, so a string that names none is an error rather than a comparison that never holds. Results print a
 * constant by name, unquoted ({@code ANT}); {@code orderedBy} orders constants as the enum declares them. There is one
 * type per enum, named by its simple name.
 */
public final class EnumType<E extends Enum<E>> implements QType<E> {
    private static final Map<Class<?>, EnumType<?>> BY_CLASS = new ConcurrentHashMap<>();

    private final Class<E> constants;

    private EnumType(Class<E> constants) {
        this.constants = constants;
    }

    @SuppressWarnings("unchecked")
    public static <E extends Enum<E>> EnumType<E> of(Class<E> constants) {
        return (EnumType<E>) BY_CLASS.computeIfAbsent(constants, type -> new EnumType<>(constants));
    }

    /** The constant named {@code name}, if there is one. */
    public Optional<E> constant(String name) {
        return Arrays.stream(constants.getEnumConstants()).filter(constant -> constant.name().equals(name)).findFirst();
    }

    /** The constants' names, in declaration order. */
    public List<String> names() {
        return Arrays.stream(constants.getEnumConstants()).map(Enum::name).toList();
    }

    @Override
    public String name() {
        return constants.getSimpleName();
    }

    @Override
    public Class<E> javaType() {
        return constants;
    }

    @Override
    public String render(E value) {
        return value.name();
    }

    @Override
    public String toString() {
        return name();
    }
}
