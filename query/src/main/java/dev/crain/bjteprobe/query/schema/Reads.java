package dev.crain.bjteprobe.query.schema;

import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.Objects;
import java.util.Set;

/**
 * What a relation, function or attribute reads of a partitioned relation besides through a statement's own reads of it:
 * the partitions whose rows have one of {@code values} of the attribute {@code by} they share
 * ({@link RelationDef#sharing}). It is declared at registration ({@link Schema.Area#reads}), and a statement that uses the
 * relation, function or attribute shows the problems about those partitions, as if it read them itself: {@code role(..)}
 * reads the {@code authority} chains ({@code trace}'s partitions whose {@code grammar} is {@code "authority"}), so a
 * statement comparing roles shows the {@code authority} chains' problems, whatever grammars its own {@code trace} reads
 * name.
 * <p>
 * {@code receivers} says the reader reads only the partitions its receiver's own values pick: an attribute of the
 * relation's own rows ({@code s.request} reads the other steps of {@code s}'s grammar). It adds no problem, since the
 * read that bound the receiver already shows its partition's; it is declared so the guard ({@link ReadCheck}) knows the
 * read is meant.
 */
public record Reads(RelationDef<?> relation, Attr<?, ?> by, Set<Object> values, boolean receivers) {
    public Reads {
        Objects.requireNonNull(relation);
        Objects.requireNonNull(by);
        if (relation.partition().isEmpty() || !relation.shared().contains(by)) {
            throw new IllegalArgumentException(relation + " doesn't share " + by + " among its partitions");
        }
        values = Set.copyOf(values);
        if (receivers != values.isEmpty()) {
            throw new IllegalArgumentException("A read names its values, or reads its receivers' own");
        }
    }

    /** The partitions of {@code relation} whose rows have one of {@code values} of {@code by}. */
    public static Reads of(RelationDef<?> relation, Attr<?, ?> by, Collection<?> values) {
        if (values.isEmpty()) {
            throw new IllegalArgumentException("A read names at least one value");
        }
        return new Reads(relation, by, new LinkedHashSet<>(values), false);
    }

    /** The partitions of {@code relation} whose rows have the receiver's value of {@code by}: its own. */
    public static Reads receivers(RelationDef<?> relation, Attr<?, ?> by) {
        return new Reads(relation, by, Set.of(), true);
    }

    /** Whether this declaration covers a read of {@code value} by a reader of {@code receiver} (null: none). */
    boolean covers(RelationDef<?> read, Attr<?, ?> attribute, Object value, Object receiver) {
        if (read != relation || attribute != by) {
            return false;
        }
        if (receivers) {
            return receiver != null && relation.type().javaType().isInstance(receiver) && Objects.equals(by.getFrom(receiver, null), value);
        }
        return values.contains(value);
    }

    public String render() {
        return relation.name() + "." + by.name() + (receivers ? " of its receiver" : " in " + values);
    }
}
