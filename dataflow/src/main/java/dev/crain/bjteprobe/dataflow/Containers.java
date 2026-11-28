package dev.crain.bjteprobe.dataflow;

import dev.crain.bjteprobe.code.JvmType;
import dev.crain.bjteprobe.code.TypeName;
import dev.crain.bjteprobe.code.ir.FieldRef;
import java.util.Optional;

/**
 * The contents of collections, maps and publishers, as pseudo-fields: {@code []} holds the elements (a map's values)
 * and {@code [key]} a map's keys. A mutable collection built in a method is an {@link Val.Obj} whose pseudo-fields
 * its {@code add}/{@code put} calls write; an immutable or derived one is a {@link Val.Container}.
 */
public final class Containers {
    public static final FieldRef ELEMENTS = new FieldRef(TypeName.of("java.lang.Iterable"), "[]", JvmType.of(TypeName.OBJECT));
    public static final FieldRef KEYS = new FieldRef(TypeName.of("java.util.Map"), "[key]", JvmType.of(TypeName.OBJECT));

    private Containers() {
    }

    /** The elements of {@code value}: a container's, or the pseudo-field read, resolved later against the heap. */
    public static Val elements(Val value) {
        if (value instanceof Val.Container container) {
            return container.element().orElse(new Val.Opaque("empty", new java.util.TreeSet<>()));
        }
        if (value instanceof Val.ArrayOf array) {
            Val all = array.anyIndex().orElse(null);
            for (Val element : array.elements().values()) {
                all = Dataflow.merge(all, element);
            }
            return all != null ? all : new Val.Opaque("empty", new java.util.TreeSet<>());
        }
        return new Val.Field(value, ELEMENTS);
    }

    public static Val keys(Val value) {
        if (value instanceof Val.Container container && container.key().isPresent()) {
            return container.key().get();
        }
        return new Val.Field(value, KEYS);
    }

    public static Val.Container of(String kind, Val element) {
        return new Val.Container(TypeName.of(kind), Optional.empty(), Optional.of(element));
    }
}
