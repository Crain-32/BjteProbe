package dev.crain.bjteprobe.query.schema;

import dev.crain.bjteprobe.core.Rendering;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;

/**
 * Lists of values of one type: {@code List<String>}, what a {@code String[]} annotation element holds. A query selects
 * from one as JSON paths and SpEL do: {@code x[0]} is the first element and {@code x[0:2]} a list of the first two (the
 * end is exclusive); {@code x*}, the spread, is a row per element. Values are immutable Java lists. There is one list
 * type per element type, and text can't write one. A list's elements may be lists themselves ({@code legs[0]} is a list).
 */
public final class ListType<E> implements QType<List<E>> {
    private static final Map<QType<?>, ListType<?>> BY_ELEMENT = new ConcurrentHashMap<>();

    private final QType<E> element;

    private ListType(QType<E> element) {
        this.element = element;
    }

    /**
     * The list type of {@code element}, which is a {@link Prim}, an {@link EntityType}, an {@link EnumType}, or a list of
     * one of those ({@code List<List<CallSite>>}: a flow row's legs, each a list of calls).
     */
    @SuppressWarnings("unchecked")
    public static <E> ListType<E> of(QType<E> element) {
        if (!(element instanceof Prim<E> || element instanceof EntityType<E> || element instanceof EnumType<?> || element instanceof ListType<?>)) {
            throw new IllegalArgumentException("A list's elements have one plain type, not " + element.name());
        }
        return (ListType<E>) BY_ELEMENT.computeIfAbsent(element, ListType::new);
    }

    public QType<E> element() {
        return element;
    }

    @Override
    public String name() {
        return "List<" + element.name() + ">";
    }

    @Override
    @SuppressWarnings("unchecked")
    public Class<List<E>> javaType() {
        return (Class<List<E>>) (Class<?>) List.class;
    }

    /** As JSON writes an array: {@code ["a", "b"]}. */
    @Override
    public String render(List<E> value) {
        return value.stream().map(each -> each == null ? "UNKNOWN" : element.renderObject(each)).collect(Collectors.joining(", ", "[", "]"));
    }

    @Override
    public String display(Object value, Rendering rendering) {
        return javaType().cast(value).stream().map(each -> each == null ? "UNKNOWN" : element.display(each, rendering))
                .collect(Collectors.joining(", ", "[", "]"));
    }

    @Override
    public String toString() {
        return name();
    }
}
