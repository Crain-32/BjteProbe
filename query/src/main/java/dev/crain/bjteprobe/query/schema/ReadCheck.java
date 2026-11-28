package dev.crain.bjteprobe.query.schema;

import java.util.ArrayDeque;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Supplier;

/**
 * The guard on {@link Reads} declarations: with the system property {@code bjteprobe.checkReads} set
 * (every test task sets it), a relation, function, attribute, navigation, matcher or flow that reads partitions of a
 * partitioned relation it doesn't declare fails with an {@link AssertionError}, naming the reader and the read. A
 * missing declaration would hide the problems that explain an UNKNOWN, so it must not pass silently.
 * <p>
 * How: each reader runs in a frame ({@link #recording}), opened by the store around a strategy and a memoised value
 * ({@link FactAccess#memo}), and by the evaluator around a function call, an attribute or navigation that looks
 * something up, a matcher and {@code flow}. A read ({@link FactAccess#reads}, a raw {@link FactAccess#rows} of a
 * partitioned relation that shares attributes) is recorded in the innermost frame. A closed frame's reads are kept with
 * what it computed (a relation's rows, a memoised value) and replayed into the frame that reads it again, so a reader is
 * checked for what it reads through another's rows or memo, whichever read them first. Outside the property nothing is
 * recorded, and nothing costs.
 */
public final class ReadCheck {
    /** Whether reads are recorded and checked: the test build's {@code bjteprobe.checkReads}. */
    public static final boolean ON = Boolean.getBoolean("bjteprobe.checkReads");

    /** The value of a raw read of a relation's rows: every partition. */
    public static final Object EVERY = new Object() {
        @Override
        public String toString() {
            return "every value";
        }
    };

    /** A read of the partitions of {@code relation} whose rows have {@code value} of {@code by}. */
    public record Read(RelationDef<?> relation, Attr<?, ?> by, Object value) {
        public String render() {
            return relation.name() + "." + by.name() + " == " + (value == EVERY ? "(every value)" : "\"" + value + "\"");
        }
    }

    private static final ThreadLocal<ArrayDeque<Set<Read>>> FRAMES = ThreadLocal.withInitial(ArrayDeque::new);
    /** A narrowed read ({@link FactAccess#rows(RelationDef, Attr, Object)}) under way: its raw read isn't one of every value. */
    private static final ThreadLocal<RelationDef<?>> NARROWED = new ThreadLocal<>();

    private ReadCheck() {
    }

    /** Records a read of the partitions of {@code relation} with {@code value} of {@code by}. */
    public static void read(RelationDef<?> relation, Attr<?, ?> by, Object value) {
        if (ON) {
            Set<Read> frame = FRAMES.get().peek();
            if (frame != null) {
                frame.add(new Read(relation, by, value));
            }
        }
    }

    /** Records a raw read of {@code relation}'s rows: every partition, for a relation whose partitions share attributes. */
    public static void raw(RelationDef<?> relation) {
        if (!ON || relation.partition().isEmpty() || relation.shared().isEmpty()) {
            return;
        }
        if (NARROWED.get() == relation) {
            NARROWED.remove();
            return;
        }
        relation.shared().forEach(attribute -> read(relation, attribute, EVERY));
    }

    /** Runs {@code body}, a raw read of {@code relation} its caller narrows to some partitions it has recorded. */
    static <T> T narrowed(RelationDef<?> relation, Supplier<T> body) {
        if (!ON) {
            return body.get();
        }
        NARROWED.set(relation);
        try {
            return body.get();
        } finally {
            NARROWED.remove();
        }
    }

    /**
     * Runs {@code body} in a frame of its own; {@code kept} is given what it read, also on failure, and the reads go to the
     * enclosing frame too. Off, it only runs {@code body}.
     */
    public static <T> T recording(Supplier<T> body, java.util.function.Consumer<Set<Read>> kept) {
        if (!ON) {
            return body.get();
        }
        ArrayDeque<Set<Read>> frames = FRAMES.get();
        Set<Read> frame = new LinkedHashSet<>();
        frames.push(frame);
        boolean cancelled = false;
        try {
            return body.get();
        } catch (dev.crain.bjteprobe.core.Cancellation.Cancelled stopped) {
            // Nothing is kept of a cancelled compute, so neither are its reads: the compute that is kept records its own.
            cancelled = true;
            throw stopped;
        } finally {
            frames.pop();
            if (!cancelled) {
                kept.accept(Set.copyOf(frame));
                replay(frame);
            }
        }
    }

    /** Adds {@code reads}, kept from a frame that computed what is read again, to the innermost frame. */
    public static void replay(Collection<Read> reads) {
        if (ON && !reads.isEmpty()) {
            Set<Read> frame = FRAMES.get().peek();
            if (frame != null) {
                frame.addAll(reads);
            }
        }
    }

    /**
     * Fails where {@code reads} has a read {@code declared} doesn't cover, but of {@code own} (a strategy reading the
     * relations it produces). {@code receiver} is the value an attribute or navigation was read of (null: none).
     */
    public static void check(String reader, Collection<Read> reads, List<Reads> declared, Collection<RelationDef<?>> own, Object receiver) {
        for (Read read : reads) {
            if (own.contains(read.relation())) {
                continue;
            }
            boolean covered = declared.stream().anyMatch(each -> each.covers(read.relation(), read.by(), read.value(), receiver));
            if (!covered) {
                throw new AssertionError(reader + " reads " + read.render() + " without declaring it: declare it where it is registered"
                        + " (Schema.Area#reads), so a statement that uses it shows those partitions' problems" + (declared.isEmpty() ? ""
                        : "; it declares " + declared.stream().map(Reads::render).toList()));
            }
        }
    }
}
