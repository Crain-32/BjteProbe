package dev.crain.bjteprobe.perfaudit;

import dev.crain.bjteprobe.classfile.ClassFileCodeIndex;
import dev.crain.bjteprobe.classfile.ClassFileTypeReferences;
import dev.crain.bjteprobe.code.CodeIndex;
import dev.crain.bjteprobe.code.input.Input;
import dev.crain.bjteprobe.code.vocabulary.ClasspathVocabulary;
import dev.crain.bjteprobe.codequery.CodeFacts;
import dev.crain.bjteprobe.core.Platform;
import dev.crain.bjteprobe.core.Scan;
import dev.crain.bjteprobe.core.Vocabulary;
import dev.crain.bjteprobe.query.eval.Evaluator;
import dev.crain.bjteprobe.query.eval.ExtractionProbe;
import dev.crain.bjteprobe.query.schema.RelationDef;
import dev.crain.bjteprobe.spring.annotations.AnnotationFacts;
import dev.crain.bjteprobe.spring.autoconfig.AutoConfigFacts;
import dev.crain.bjteprobe.spring.beans.BeanFacts;
import dev.crain.bjteprobe.spring.environment.ConfigFacts;
import dev.crain.bjteprobe.spring.grammar.GrammarFacts;
import dev.crain.bjteprobe.spring.platform.PlatformFacts;
import dev.crain.bjteprobe.spring.platform.SpringPlatform;
import dev.crain.bjteprobe.spring.spel.SpelFacts;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Building a scan as the engine's tests and a CLI would, phase by phase, and extracting its facts with timings. */
final class Scans {
    private Scans() {
    }

    /** The code built-in's relations: every project has them. */
    static final List<RelationDef<?>> CODE = List.of(CodeFacts.TYPE, CodeFacts.METHOD, CodeFacts.FIELD);

    /** The spring domain's relations, roughly in the order they depend on each other. */
    static final List<RelationDef<?>> SPRING = List.of(PlatformFacts.COMPONENT, AnnotationFacts.ANNOTATION_SEMANTICS, AnnotationFacts.ANNOTATION,
            ConfigFacts.ACTIVATION_KEY, ConfigFacts.PLACEHOLDER_SYNTAX, ConfigFacts.CONFIG_DOCUMENT, ConfigFacts.PROPERTY, SpelFacts.SPEL_SYNTAX,
            AutoConfigFacts.REGISTRATION, BeanFacts.BEAN, BeanFacts.INJECTION, BeanFacts.CONDITION, BeanFacts.COMPONENT_SCAN,
            BeanFacts.LIBRARY_IMPORT, BeanFacts.DEFAULT_ORDER, GrammarFacts.TRACE);

    /** A scan and the time each phase of building it took. */
    record Built(Input input, CodeIndex index, Scan scan, Map<String, Measure.Sample> phases) implements AutoCloseable {
        @Override
        public void close() {
            input.close();
        }
    }

    /**
     * The phases: {@code input} opens the class directories and jars and lists their classes; {@code platform}
     * detects the Spring generation from the type references; {@code index} builds the class index (eagerly: the
     * owner of every class name; classes are parsed lazily, on first use, which extraction pays for);
     * {@code scan} is the vocabulary and the scan itself.
     */
    static Built build(Projects.Project project) {
        Map<String, Measure.Sample> phases = new LinkedHashMap<>();
        Measure.Timed<Input> input = Measure.time(project::input);
        phases.put("input", input.sample());
        Measure.Timed<Platform> platform = Measure.time(() -> SpringPlatform.detect(input.value(), ClassFileTypeReferences.of(input.value())));
        phases.put("platform", platform.sample());
        Measure.Timed<CodeIndex> index = Measure.time(() -> ClassFileCodeIndex.of(input.value()));
        phases.put("index", index.sample());
        Measure.Timed<Scan> scan = Measure.time(() -> {
            Vocabulary vocabulary = new ClasspathVocabulary(platform.value(), index.value());
            return Scan.of(project.name(), platform.value(), vocabulary, Map.of(CodeIndex.class, index.value()));
        });
        phases.put("scan", scan.sample());
        return new Built(input.value(), index.value(), scan.value(), phases);
    }

    static List<RelationDef<?>> relations(Projects.Project project) {
        List<RelationDef<?>> all = new ArrayList<>(CODE);
        if (project.spring()) {
            all.addAll(SPRING);
        }
        return all;
    }

    /** Per strategy: how often it ran, its time including the strategies it read, and its own time. */
    record StrategyTime(String strategy, int runs, long inclusiveNanos, long exclusiveNanos, long exclusiveBytes) {
    }

    /** What extracting every relation of a fresh scan took, in total and per strategy, and each relation's row count. */
    record Extraction(Measure.Sample total, Map<String, StrategyTime> strategies, Map<String, Integer> rows) {
    }

    /** Reads every relation of {@code scan} (default settings, no assumptions), timing each strategy with the probe. */
    static Extraction extractAll(Scan scan, List<RelationDef<?>> relations) {
        Timer timer = new Timer();
        Map<String, Integer> rows = new LinkedHashMap<>();
        Evaluator evaluator = Evaluator.of(scan);
        evaluator.probe(timer);
        try {
            Measure.Sample total = Measure.time(() -> relations.forEach(relation -> rows.put(relation.name(),
                    evaluator.rows(relation).facts().size())));
            return new Extraction(total, timer.times, rows);
        } finally {
            evaluator.probe(null);
        }
    }

    /** Times nested strategy runs: each one's own time is its time less that of the strategies it started. */
    static final class Timer implements ExtractionProbe {
        private static final com.sun.management.ThreadMXBean THREADS =
                (com.sun.management.ThreadMXBean) java.lang.management.ManagementFactory.getThreadMXBean();

        private static final class Frame {
            final String strategy;
            final long start;
            final long bytes;
            long children;
            long childBytes;

            Frame(String strategy) {
                this.strategy = strategy;
                this.start = System.nanoTime();
                this.bytes = THREADS.getCurrentThreadAllocatedBytes();
            }
        }

        private final Deque<Frame> stack = new ArrayDeque<>();
        final Map<String, StrategyTime> times = new LinkedHashMap<>();

        @Override
        public void started(String strategy) {
            stack.push(new Frame(strategy));
        }

        @Override
        public void finished(String strategy) {
            Frame frame = stack.pop();
            long inclusive = System.nanoTime() - frame.start;
            long bytes = THREADS.getCurrentThreadAllocatedBytes() - frame.bytes;
            if (!stack.isEmpty()) {
                stack.peek().children += inclusive;
                stack.peek().childBytes += bytes;
            }
            times.merge(strategy, new StrategyTime(strategy, 1, inclusive, inclusive - frame.children, bytes - frame.childBytes),
                    (a, b) -> new StrategyTime(strategy, a.runs() + b.runs(), a.inclusiveNanos() + b.inclusiveNanos(),
                            a.exclusiveNanos() + b.exclusiveNanos(), a.exclusiveBytes() + b.exclusiveBytes()));
        }
    }
}
