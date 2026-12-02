package dev.crain.bjteprobe.code.calls;

import dev.crain.bjteprobe.code.TypeName;
import java.util.ArrayList;
import java.util.List;

/**
 * A function object the code makes (a lambda or method reference, the call site of kind {@code LAMBDA} or
 * {@code REFERENCE}): an object of {@code iface}, and of each of {@code markers}, whose functional method runs
 * {@code site}'s target.
 */
public record Made(CallSite site, TypeName iface, List<TypeName> markers) {
    public Made {
        markers = List.copyOf(markers);
    }

    /** Every interface the object is one of. */
    public List<TypeName> interfaces() {
        List<TypeName> all = new ArrayList<>();
        all.add(iface);
        all.addAll(markers);
        return all;
    }
}
