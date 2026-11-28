package dev.crain.bjteprobe.perfaudit;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import jdk.jfr.Recording;
import jdk.jfr.consumer.RecordedEvent;
import jdk.jfr.consumer.RecordedFrame;
import jdk.jfr.consumer.RecordingFile;

/**
 * A JFR recording of one piece of work, summarised: the methods most often on top of the stack (self time), the
 * engine's methods most often anywhere on it (total time), and where the engine allocates. The recording is kept
 * next to the report, for JDK Mission Control.
 */
final class Profiler {
    private Profiler() {
    }

    static String profile(String label, Runnable work) {
        Path file = Projects.out().resolve("profile-" + label.replaceAll("[^A-Za-z0-9.-]", "_") + ".jfr");
        try (Recording recording = new Recording()) {
            recording.enable("jdk.ExecutionSample").withPeriod(Duration.ofMillis(2));
            recording.enable("jdk.ObjectAllocationSample").with("throttle", "2000/s");
            recording.start();
            Measure.Sample sample = Measure.time(work);
            recording.stop();
            Files.createDirectories(file.getParent());
            recording.dump(file);
            return summarise(label, file, sample);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static String method(RecordedFrame frame) {
        String type = frame.getMethod().getType().getName();
        return type.substring(type.lastIndexOf('.') + 1) + "." + frame.getMethod().getName();
    }

    private static boolean engine(RecordedFrame frame) {
        String type = frame.getMethod().getType().getName();
        return type.startsWith("dev.crain.bjteprobe.") && !type.startsWith("dev.crain.bjteprobe.perfaudit.");
    }

    private static String summarise(String label, Path file, Measure.Sample measured) throws IOException {
        Map<String, Integer> self = new HashMap<>();
        Map<String, Integer> total = new HashMap<>();
        Map<String, Integer> nearest = new HashMap<>();
        Map<String, Long> allocatedAt = new HashMap<>();
        Map<String, Long> allocatedClass = new HashMap<>();
        int samples = 0;
        long allocated = 0;
        // A thread's first allocation sample weighs what it allocated since its last sample, before this recording.
        Set<Long> sampledThreads = new HashSet<>();
        for (RecordedEvent event : RecordingFile.readAllEvents(file)) {
            if (event.getStackTrace() == null) {
                continue;
            }
            List<RecordedFrame> frames = event.getStackTrace().getFrames();
            if (frames.isEmpty()) {
                continue;
            }
            switch (event.getEventType().getName()) {
                case "jdk.ExecutionSample" -> {
                    samples++;
                    self.merge(method(frames.getFirst()), 1, Integer::sum);
                    frames.stream().filter(Profiler::engine).findFirst().ifPresent(frame -> nearest.merge(method(frame) + ":" + frame.getLineNumber(), 1, Integer::sum));
                    Set<String> seen = new HashSet<>();
                    for (RecordedFrame frame : frames) {
                        if (engine(frame) && seen.add(method(frame))) {
                            total.merge(method(frame), 1, Integer::sum);
                        }
                    }
                }
                case "jdk.ObjectAllocationSample" -> {
                    if (event.getThread() == null || sampledThreads.add(event.getThread().getJavaThreadId())) {
                        continue;
                    }
                    long weight = event.getLong("weight");
                    allocated += weight;
                    allocatedClass.merge(event.getClass("objectClass").getName(), weight, Long::sum);
                    frames.stream().filter(Profiler::engine).findFirst()
                            .ifPresent(frame -> allocatedAt.merge(method(frame) + ":" + frame.getLineNumber(), weight, Long::sum));
                }
                default -> {
                }
            }
        }
        StringBuilder out = new StringBuilder();
        out.append("#### Profile: ").append(label).append("\n\n");
        out.append(String.format(java.util.Locale.ROOT, "%s, %s allocated on the thread; %d execution samples (2 ms period). Recording: `%s`%n%n",
                Measure.ms(measured.nanos() / 1e6), Measure.bytes(measured.bytes()), samples, file.getFileName()));
        out.append("| self % | method (top of stack) |  | total % | engine method (anywhere on stack) |\n|---:|---|---|---:|---|\n");
        List<Map.Entry<String, Integer>> selfTop = top(self, 15);
        List<Map.Entry<String, Integer>> totalTop = top(total, 15);
        for (int i = 0; i < Math.max(selfTop.size(), totalTop.size()); i++) {
            out.append("| ").append(i < selfTop.size() ? pct(selfTop.get(i).getValue(), samples) : "").append(" | ")
                    .append(i < selfTop.size() ? "`" + selfTop.get(i).getKey() + "`" : "").append(" |  | ")
                    .append(i < totalTop.size() ? pct(totalTop.get(i).getValue(), samples) : "").append(" | ")
                    .append(i < totalTop.size() ? "`" + totalTop.get(i).getKey() + "`" : "").append(" |\n");
        }
        out.append("\n| self % (nearest engine frame, with JDK code it called) | engine line |\n|---:|---|\n");
        int sampled = samples;
        top(nearest, 12).forEach(entry -> out.append("| ").append(pct(entry.getValue(), sampled)).append(" | `").append(entry.getKey()).append("` |\n"));
        out.append("\n| alloc % | engine allocation site (nearest engine frame) |  | alloc % | class allocated |\n|---:|---|---|---:|---|\n");
        List<Map.Entry<String, Long>> sites = topLong(allocatedAt, 10);
        List<Map.Entry<String, Long>> classes = topLong(allocatedClass, 10);
        for (int i = 0; i < Math.max(sites.size(), classes.size()); i++) {
            out.append("| ").append(i < sites.size() ? pct(sites.get(i).getValue(), allocated) : "").append(" | ")
                    .append(i < sites.size() ? "`" + sites.get(i).getKey() + "`" : "").append(" |  | ")
                    .append(i < classes.size() ? pct(classes.get(i).getValue(), allocated) : "").append(" | ")
                    .append(i < classes.size() ? "`" + classes.get(i).getKey() + "`" : "").append(" |\n");
        }
        return out.append('\n').toString();
    }

    private static String pct(double part, double whole) {
        return whole == 0 ? "–" : String.format(java.util.Locale.ROOT, "%.1f", 100 * part / whole);
    }

    private static List<Map.Entry<String, Integer>> top(Map<String, Integer> counts, int n) {
        return counts.entrySet().stream().sorted(Map.Entry.<String, Integer>comparingByValue().reversed()).limit(n).toList();
    }

    private static List<Map.Entry<String, Long>> topLong(Map<String, Long> counts, int n) {
        return counts.entrySet().stream().sorted(Map.Entry.<String, Long>comparingByValue().reversed()).limit(n).toList();
    }
}
