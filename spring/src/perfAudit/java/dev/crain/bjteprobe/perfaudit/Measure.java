package dev.crain.bjteprobe.perfaudit;

import java.lang.management.ManagementFactory;
import java.lang.management.MemoryMXBean;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.function.Supplier;

/** Wall time and allocation of one piece of work on the current thread, and statistics over repeated samples. */
final class Measure {
    private static final com.sun.management.ThreadMXBean THREADS = (com.sun.management.ThreadMXBean) ManagementFactory.getThreadMXBean();
    private static final MemoryMXBean MEMORY = ManagementFactory.getMemoryMXBean();

    private Measure() {
    }

    /** What one run took: nanoseconds, and bytes allocated on this thread. */
    record Sample(long nanos, long bytes) {
        Sample plus(Sample other) {
            return new Sample(nanos + other.nanos, bytes + other.bytes);
        }
    }

    /** A value and what computing it took. */
    record Timed<T>(T value, Sample sample) {
    }

    /**
     * {@code result}, checked not to have stopped at its statement's {@code timeout} (60 s by default): a measurement of a
     * statement that stopped early would compare a partial run with a whole one, so the harness fails instead.
     */
    static dev.crain.bjteprobe.query.eval.Result notTimedOut(dev.crain.bjteprobe.query.eval.Result result) {
        if (result.diagnostics().stream().anyMatch(diagnostic -> diagnostic.code().equals("TIMEOUT"))) {
            throw new IllegalStateException("A measured statement stopped at its timeout; give it a longer one (with timeout ...): "
                    + result.query());
        }
        return result;
    }

    static <T> Timed<T> time(Supplier<T> work) {
        long bytes = THREADS.getCurrentThreadAllocatedBytes();
        long start = System.nanoTime();
        T value = work.get();
        long nanos = System.nanoTime() - start;
        return new Timed<>(value, new Sample(nanos, THREADS.getCurrentThreadAllocatedBytes() - bytes));
    }

    static Sample time(Runnable work) {
        return time(() -> {
            work.run();
            return null;
        }).sample();
    }

    /** Heap in use after a full collection, in bytes: a rough measure of what is retained. */
    static long retainedHeap() {
        for (int i = 0; i < 3; i++) {
            System.gc();
        }
        return MEMORY.getHeapMemoryUsage().getUsed();
    }

    /** Median, spread and allocation of samples. */
    record Stats(int n, double medianMs, double p10Ms, double p90Ms, double minMs, double maxMs, double medianBytes) {
        static Stats of(List<Sample> samples) {
            if (samples.isEmpty()) {
                return new Stats(0, Double.NaN, Double.NaN, Double.NaN, Double.NaN, Double.NaN, Double.NaN);
            }
            double[] ms = samples.stream().mapToDouble(sample -> sample.nanos() / 1e6).sorted().toArray();
            double[] bytes = samples.stream().mapToDouble(Sample::bytes).sorted().toArray();
            return new Stats(ms.length, quantile(ms, 0.5), quantile(ms, 0.1), quantile(ms, 0.9), ms[0], ms[ms.length - 1], quantile(bytes, 0.5));
        }

        static Stats ofMillis(List<Double> millis) {
            List<Sample> samples = new ArrayList<>();
            millis.forEach(ms -> samples.add(new Sample(Math.round(ms * 1e6), 0)));
            return of(samples);
        }

        /** "12.3 ms (11.9–13.0)": median, and p10–p90 when there are enough samples, else min–max. */
        String render() {
            if (n == 0) {
                return "–";
            }
            if (n == 1) {
                return ms(medianMs);
            }
            return ms(medianMs) + " (" + num(n >= 10 ? p10Ms : minMs) + "–" + num(n >= 10 ? p90Ms : maxMs) + ")";
        }

        String alloc() {
            return n == 0 ? "–" : bytes(medianBytes);
        }
    }

    static double quantile(double[] sorted, double q) {
        if (sorted.length == 1) {
            return sorted[0];
        }
        double position = q * (sorted.length - 1);
        int low = (int) Math.floor(position);
        int high = (int) Math.ceil(position);
        return sorted[low] + (sorted[high] - sorted[low]) * (position - low);
    }

    static double median(double... values) {
        double[] sorted = values.clone();
        Arrays.sort(sorted);
        return quantile(sorted, 0.5);
    }

    static String ms(double millis) {
        return num(millis) + " ms";
    }

    /** Three significant figures, at most. */
    static String num(double value) {
        if (Double.isNaN(value)) {
            return "–";
        }
        double abs = Math.abs(value);
        if (abs >= 100) {
            return String.format(Locale.ROOT, "%,.0f", value);
        }
        if (abs >= 10) {
            return String.format(Locale.ROOT, "%.1f", value);
        }
        if (abs >= 1) {
            return String.format(Locale.ROOT, "%.2f", value);
        }
        return String.format(Locale.ROOT, "%.3f", value);
    }

    static String bytes(double bytes) {
        if (Double.isNaN(bytes)) {
            return "–";
        }
        if (bytes >= 1 << 30) {
            return num(bytes / (1 << 30)) + " GiB";
        }
        if (bytes >= 1 << 20) {
            return num(bytes / (1 << 20)) + " MiB";
        }
        if (bytes >= 1 << 10) {
            return num(bytes / (1 << 10)) + " KiB";
        }
        return String.format(Locale.ROOT, "%.0f B", bytes);
    }
}
