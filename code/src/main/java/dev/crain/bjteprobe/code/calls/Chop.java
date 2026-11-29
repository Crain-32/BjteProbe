package dev.crain.bjteprobe.code.calls;

import dev.crain.bjteprobe.code.MethodRef;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

/**
 * The methods between a flow's ends, on the call graph ({@link Edges}): where a value that came out of a source can
 * be, and where a value that reaches a sink can come from. A value out of a source's return is in a caller of it, then
 * goes up to that caller's callers by returns and down to whatever they call; so the source side is everything
 * reached from the source's callers and theirs (<b>forward</b>). A value reaching a sink's call is in the caller making
 * it, and came from there or from its callers (<b>backward</b>). With both, the chop is their intersection; with more
 * ends ({@code through}), the intersection of each consecutive pair's chop with the next.
 *
 * <p>Sound as far as the graph is: a method whose steps are open (code the graph can't read) may call anything, so it
 * counts as calling a sink, and a source side that reaches one is everything.
 */
public final class Chop {
    private Chop() {
    }

    /**
     * The source side: the callers of a source (or the methods a parameter source enters), every caller above them, and
     * everything those reach. Every method where one the closure reaches is open, since an open method may run any.
     */
    public static Set<MethodRef> forward(Edges edges, Collection<MethodRef> starts) {
        Set<MethodRef> side = edges.forward(edges.backward(starts));
        return side.stream().anyMatch(edges.open()::contains) ? new TreeSet<>(edges.methods()) : side;
    }

    /**
     * The sink side: the methods calling a sink (and a returning sink's own methods), and every caller above them; an
     * open method may call a sink, so it counts as one that does.
     */
    public static Set<MethodRef> backward(Edges edges, Collection<MethodRef> starts) {
        List<MethodRef> all = new ArrayList<>(starts);
        all.addAll(edges.open());
        return edges.backward(all);
    }

    /** The methods on both sides. */
    public static Set<MethodRef> between(Set<MethodRef> one, Set<MethodRef> other) {
        Set<MethodRef> chop = new TreeSet<>(one);
        chop.retainAll(other);
        return chop;
    }
}
