package dev.crain.bjteprobe.query.schema;

import dev.crain.bjteprobe.core.Rendering;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Values of one of several types: {@code Int | String}. A narrowed row's attribute has one when the annotations it may
 * be give the attribute different types ({@code a == @X or a == @Y}), and a function parameter may accept one
 * ({@code evaluate} takes a {@code String | Spel}). A union of one type is that type, so most unions never appear.
 *
 * <ul>
 *   <li>A value of a member type, or of a union of members, is accepted where the union is expected.</li>
 *   <li>{@code ==} compares a union with any of its members.</li>
 *   <li>A value prints as the member whose Java class it has.</li>
 * </ul>
 *
 * Unions can't be written in text: they arise from narrowing and from the schema's functions.
 */
public final class UnionType implements QType<Object> {
    private final Set<QType<?>> members;

    private UnionType(Set<QType<?>> members) {
        this.members = members;
    }

    /**
     * The union of {@code types}, nested unions flattened and repeats dropped, in the order given: one type is
     * itself, and any error type makes the whole an error.
     */
    public static QType<?> of(Collection<? extends QType<?>> types) {
        Set<QType<?>> members = new LinkedHashSet<>();
        for (QType<?> type : types) {
            if (type == Prim.ERROR) {
                return Prim.ERROR;
            }
            members.addAll(members(type));
        }
        if (members.isEmpty()) {
            throw new IllegalArgumentException("A union has at least one member");
        }
        return members.size() == 1 ? members.iterator().next() : new UnionType(Collections.unmodifiableSet(members));
    }

    public static QType<?> of(QType<?>... types) {
        return of(List.of(types));
    }

    /** The types a value of {@code type} may have: a union's members, or the type itself. */
    public static Set<QType<?>> members(QType<?> type) {
        return type instanceof UnionType union ? union.members : Set.of(type);
    }

    /** Whether a value of type {@code actual} may stand where {@code expected} is wanted: each type it may have is one wanted. */
    public static boolean accepts(QType<?> expected, QType<?> actual) {
        return expected.equals(actual) || members(expected).containsAll(members(actual));
    }

    public List<QType<?>> memberList() {
        return List.copyOf(members);
    }

    /** The type a value of static type {@code type} has: for a union, the first member whose Java class it has. */
    public static QType<?> memberOf(QType<?> type, Object value) {
        if (type instanceof UnionType union) {
            for (QType<?> member : union.members) {
                if (member.javaType().isInstance(value)) {
                    return member;
                }
            }
        }
        return type;
    }

    @Override
    public String name() {
        return members.stream().map(QType::name).collect(Collectors.joining(" | "));
    }

    @Override
    public Class<Object> javaType() {
        return Object.class;
    }

    /** As the first member whose Java class the value has. */
    @Override
    public String render(Object value) {
        for (QType<?> member : members) {
            if (member.javaType().isInstance(value)) {
                return member.renderObject(value);
            }
        }
        return String.valueOf(value);
    }

    @Override
    public String display(Object value, Rendering rendering) {
        for (QType<?> member : members) {
            if (member.javaType().isInstance(value)) {
                return member.display(value, rendering);
            }
        }
        return String.valueOf(value);
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof UnionType union && union.members.equals(members);
    }

    @Override
    public int hashCode() {
        return members.hashCode();
    }

    @Override
    public String toString() {
        return name();
    }
}
