package dev.crain.bjteprobe.dataflow;

import dev.crain.bjteprobe.code.MethodRef;
import java.util.Comparator;

/** A place in the code: the method, the bytecode offset and the source line (0 if unknown). */
public record Site(MethodRef method, int bci, int line) implements Comparable<Site> {
    private static final Comparator<Site> ORDER = Comparator.comparing(Site::method).thenComparingInt(Site::bci);

    @Override
    public int compareTo(Site other) {
        return ORDER.compare(this, other);
    }

    public String render() {
        return method.owner().simpleName() + "#" + method.name() + "@" + (line > 0 ? "L" + line : "bci" + bci);
    }
}
