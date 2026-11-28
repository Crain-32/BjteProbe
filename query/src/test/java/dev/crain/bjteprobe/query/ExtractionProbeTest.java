package dev.crain.bjteprobe.query;

import static org.assertj.core.api.Assertions.assertThat;

import dev.crain.bjteprobe.core.Scan;
import dev.crain.bjteprobe.query.eval.Evaluator;
import dev.crain.bjteprobe.query.eval.ExtractionProbe;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/** A probe belongs to one scan's evaluator: it hears that scan's strategies, and no other's. */
class ExtractionProbeTest {
    private static final class Recording implements ExtractionProbe {
        final List<String> heard = new ArrayList<>();

        @Override
        public void started(String strategy) {
            heard.add("+" + strategy);
        }

        @Override
        public void finished(String strategy) {
            heard.add("-" + strategy);
        }
    }

    @Test
    void aProbeHearsOnlyItsOwnScan() {
        Scan measured = TestSchema.scan();
        Scan other = TestSchema.scan();
        Recording probe = new Recording();
        Evaluator.of(measured).probe(probe);
        Queries.rows(other, TestSchema.ITEM);
        assertThat(probe.heard).isEmpty();
        Queries.rows(measured, TestSchema.ITEM);
        assertThat(probe.heard).containsExactly("+item.data", "-item.data");
        Evaluator.of(measured).probe(null);
        Queries.rows(measured, TestSchema.KLASS);
        assertThat(probe.heard).hasSize(2);
    }
}
