package dev.crain.bjteprobe.query.eval;

/**
 * For measuring only: told when each fact strategy starts and finishes extracting one scan's facts, so a profiler can
 * time strategies apart from the ones they read. It belongs to the scan's evaluator ({@link Evaluator#probe}), so
 * measuring one scan never times another's; the engine never sets one, and the performance audit's harness does
 * ({@code ./gradlew :spring:perfAudit}). A strategy that reads another relation is still running while that
 * relation's strategies run, so the calls nest. The evaluator owns it, rather than each fact store (one per assumed
 * versions) or a process-wide hook.
 */
public interface ExtractionProbe {
    void started(String strategy);

    void finished(String strategy);
}
