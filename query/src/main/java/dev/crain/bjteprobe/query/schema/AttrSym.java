package dev.crain.bjteprobe.query.schema;

import dev.crain.bjteprobe.core.Symbol.MethodSym;
import dev.crain.bjteprobe.core.Symbol.TypeSym;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;

/**
 * A typed attribute of an annotation symbol: {@code @PreAuthorize}'s {@code value}. A query reads it from a row the
 * where clause has narrowed to the symbol: {@code a.value} in text after {@code where a == @PreAuthorize}, and
 * {@code a.get(PreAuthorize.VALUE)} in Java. A schema registers its symbols' attributes
 * ({@link Schema.Builder#attributes}), and a {@link Matcher#narrowing narrowing matcher} reads them from rows.
 *
 * <p>Its spellings are a vocabulary method symbol, since an annotation's attributes are its methods: the scanned jars
 * say which name applies, and an attribute renamed between versions is one symbol with a candidate per name. Queries
 * write {@link #name()}, whatever the spelling. Attribute symbols are constants, compared by identity.
 *
 * @param <V> the attribute's value, as queries see it
 */
public final class AttrSym<V> {
    private final MethodSym spellings;
    private final String name;
    private final QType<V> type;
    private final Function<Object, V> decode;

    private AttrSym(MethodSym spellings, String name, QType<V> type, Function<Object, V> decode) {
        this.spellings = spellings;
        this.name = name;
        this.type = type;
        this.decode = decode;
    }

    /**
     * An attribute of {@code spellings.owner()}, written {@code name} in queries, with values of {@code type}. Rows
     * hold its value in a raw form of class {@code raw} (an annotation value read from a class file, say), which
     * {@code decode} turns into the query value.
     */
    public static <R, V> AttrSym<V> of(MethodSym spellings, String name, QType<V> type, Class<R> raw, Function<R, V> decode) {
        if (type instanceof UnionType) {
            throw new IllegalArgumentException("An attribute has one type, not " + type.name());
        }
        return new AttrSym<>(spellings, name, type, value -> decode.apply(raw.cast(value)));
    }

    /**
     * The same attribute of several annotations, to read on a row that may be any of them ({@link AttrUnion}): javac
     * takes members of one value type only, and the union rejects fewer than two, an annotation named twice, and members
     * whose attributes are named differently ({@link IllegalArgumentException}).
     */
    @SafeVarargs
    public static <V> AttrUnion<V> union(AttrSym<V> first, AttrSym<V>... more) {
        List<AttrSym<V>> members = new ArrayList<>();
        members.add(first);
        for (AttrSym<V> member : more) {
            members.add(member);
        }
        return AttrUnion.of(members);
    }

    /** The annotation symbol this is an attribute of. */
    public TypeSym owner() {
        return spellings.owner();
    }

    /** The attribute's names, by version, as a vocabulary method symbol of {@link #owner()}. */
    public MethodSym spellings() {
        return spellings;
    }

    /** As queries write it: {@code value}. */
    public String name() {
        return name;
    }

    public QType<V> type() {
        return type;
    }

    /** The query value of what a row holds for this attribute; null when it holds nothing. */
    public V decode(Object raw) {
        return raw == null ? null : decode.apply(raw);
    }

    @Override
    public String toString() {
        return "@" + owner().id() + "." + name;
    }
}
