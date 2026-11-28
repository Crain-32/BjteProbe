package dev.crain.bjteprobe.query.schema;

import dev.crain.bjteprobe.core.Assumption;
import dev.crain.bjteprobe.core.Scan;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * A function's answer for one entity, memoised for the scan ({@link FactAccess#memo}) under the statement's assumptions,
 * so a later statement doesn't compute it again ({@code binding(p)}, {@code writesBody(h)} and {@code responseType(h)},
 * say).
 *
 * <p>What the answer read is part of it. The first computation records, in order, every relation's rows it read (by
 * the identity of the list: a relation's rows under some settings are one list for the scan) and every setting's value.
 * A later call is answered by a recorded computation only when each of its reads, made again in this context, gives the
 * same; making them again also reports them to the statement (the settings it read, which its result shows), as the
 * computation would have. The reads are replayed in order and stop at the first that differs, and a computation's next
 * read depends only on what it read before, so the replay reads nothing the computation wouldn't have. Otherwise it is
 * computed, and recorded beside the others.
 *
 * <p>What a computation reads inside a memo of the scan's ({@link FactAccess#memo}: a supplier it runs on a miss) isn't
 * recorded: a later call, made without this memo, would find that memo filled and not read it again. What it reads to
 * find the memo's key is recorded, as it would be read again.
 */
public final class ReadMemo {
    private ReadMemo() {
    }

    private record Key(Object key, List<Assumption> assumptions) {
    }

    private sealed interface Read {
        /** Reads it again in {@code context}: whether it gives what it gave. */
        boolean same(FunctionContext context);
    }

    /**
     * A relation's rows, read raw ({@code by} null) or narrowed to the partitions with {@code value} of {@code by}
     * ({@link FactAccess#rows(RelationDef, Attr, Object)}), which reading again says again, as the computation did, so
     * the test build's guard ({@link ReadCheck}) sees a replay read what the computation read.
     */
    private record RowsRead(RelationDef<?> relation, List<?> rows, Attr<?, ?> by, Object value) implements Read {
        @Override
        public boolean same(FunctionContext context) {
            if (by == null) {
                return context.rows(relation) == rows;
            }
            context.reads(relation, by, value);
            return ReadCheck.narrowed(relation, () -> context.rows(relation)) == rows;
        }
    }

    /** A read of some partitions by other means than their rows ({@link FactAccess#reads}): said again on a replay. */
    private record PartitionRead(RelationDef<?> relation, Attr<?, ?> by, Object value) implements Read {
        @Override
        public boolean same(FunctionContext context) {
            context.reads(relation, by, value);
            return true;
        }
    }

    private record SettingRead(SettingDef<?> setting, Object value) implements Read {
        @Override
        public boolean same(FunctionContext context) {
            return Objects.equals(context.setting(setting), value);
        }
    }

    private record Computed(List<Read> reads, Object value) {
    }

    /** {@code compute}'s answer for {@code key} (a function's name and its arguments), recorded with its reads. */
    @SuppressWarnings("unchecked")
    public static <R> R of(FunctionContext context, Object key, Function<FunctionContext, R> compute) {
        List<Computed> known = context.memo(new Key(key, List.copyOf(context.assumptions())), CopyOnWriteArrayList::new);
        for (Computed computed : known) {
            if (computed.reads().stream().allMatch(read -> read.same(context))) {
                return (R) computed.value();
            }
        }
        Recording recording = new Recording(context);
        R value = compute.apply(recording);
        known.add(new Computed(List.copyOf(recording.reads), value));
        return value;
    }

    /** The context, recording the reads made through it. */
    private static final class Recording implements FunctionContext {
        private final FunctionContext context;
        private final List<Read> reads = new ArrayList<>();
        /** How many memo suppliers are running: reads inside them aren't recorded. */
        private int inMemo;

        Recording(FunctionContext context) {
            this.context = context;
        }

        @Override
        public Scan scan() {
            return context.scan();
        }

        @Override
        public List<Assumption> assumptions() {
            return context.assumptions();
        }

        @Override
        public <T> List<dev.crain.bjteprobe.core.Fact<T>> rows(RelationDef<T> relation) {
            List<dev.crain.bjteprobe.core.Fact<T>> rows = context.rows(relation);
            synchronized (reads) {
                if (inMemo == 0) {
                    reads.add(new RowsRead(relation, rows, null, null));
                }
            }
            return rows;
        }

        @Override
        public <T> List<dev.crain.bjteprobe.core.Fact<T>> rows(RelationDef<T> relation, Attr<T, ?> by, Object value) {
            context.reads(relation, by, value);
            List<dev.crain.bjteprobe.core.Fact<T>> rows = ReadCheck.narrowed(relation, () -> context.rows(relation));
            synchronized (reads) {
                if (inMemo == 0) {
                    reads.add(new RowsRead(relation, rows, by, value));
                }
            }
            return rows.stream().filter(row -> Objects.equals(by.get(row.value(), this), value)).toList();
        }

        @Override
        public void reads(RelationDef<?> relation, Attr<?, ?> by, Object value) {
            context.reads(relation, by, value);
            synchronized (reads) {
                if (inMemo == 0) {
                    reads.add(new PartitionRead(relation, by, value));
                }
            }
        }

        @Override
        public <T> T memo(Object key, Supplier<T> compute) {
            return context.memo(key, () -> {
                synchronized (reads) {
                    inMemo++;
                }
                try {
                    return compute.get();
                } finally {
                    synchronized (reads) {
                        inMemo--;
                    }
                }
            });
        }

        @Override
        public <V> V setting(SettingDef<V> setting) {
            V value = context.setting(setting);
            synchronized (reads) {
                if (inMemo == 0) {
                    reads.add(new SettingRead(setting, value));
                }
            }
            return value;
        }
    }
}
