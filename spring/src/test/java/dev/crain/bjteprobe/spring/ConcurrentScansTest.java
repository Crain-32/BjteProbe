package dev.crain.bjteprobe.spring;

import static org.assertj.core.api.Assertions.assertThat;

import dev.crain.bjteprobe.query.Prime;
import dev.crain.bjteprobe.query.Queries;
import dev.crain.bjteprobe.query.syntax.SourceText;
import dev.crain.bjteprobe.testkit.Fixtures;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;
import org.junit.jupiter.api.Test;

/**
 * The evaluators of different scans are safe to run at once. Five scans (the three fixture generations, 4.2's
 * classes alone and 4.2's WebFlux-only application) are each primed on a pool of five threads while a thread per scan
 * runs golden query files on it, every thread released at the same moment; the answers must be the ones each scan gives
 * with everything run one after another.
 */
class ConcurrentScansTest {
    /** The golden query files run on each scan: flow and calls (the call-site index, beans, dataflow), the rest broad. */
    private static final List<String> FILES = List.of("calls.query", "flow.query", "beans.query", "handlers.query", "security-rules.query",
            "environment.query", "code.query", "grammar.query");

    private record Spec(String name, Supplier<FixtureScan> scan) {
    }

    private static List<Spec> specs() {
        return List.of(
                new Spec("boot-2.7", () -> FixtureScan.of(Fixtures.named("boot-2.7"), true)),
                new Spec("boot-3.5", () -> FixtureScan.of(Fixtures.named("boot-3.5"), true)),
                new Spec("boot-4.2", () -> FixtureScan.of(Fixtures.named("boot-4.2"), true)),
                new Spec("boot-4.2-classes-only", () -> FixtureScan.of(Fixtures.named("boot-4.2"), false)),
                new Spec("boot-4.2-reactive", () -> FixtureScan.of(Fixtures.named("boot-4.2"), "reactive")));
    }

    /** Each file's rendered answer (or its error) on {@code scan}, in order. */
    private static List<String> answers(FixtureScan scan) {
        List<String> answers = new ArrayList<>();
        for (String file : FILES) {
            String text = QueryFile.text(file);
            try {
                answers.add(Queries.run(file, text, scan.scan(), QueryFile.LIBRARY).render(new SourceText(file, text)));
            } catch (Queries.QueryException e) {
                answers.add("error: " + e.getMessage());
            }
        }
        return answers;
    }

    @Test
    void fiveScansPrimedAndQueriedAtOnceAnswerAsOneAtATime() throws Exception {
        List<Spec> specs = specs();
        assertThat(specs).hasSizeGreaterThanOrEqualTo(4);
        Map<String, List<String>> sequential = new LinkedHashMap<>();
        for (Spec spec : specs) {
            try (FixtureScan scan = spec.scan().get()) {
                sequential.put(spec.name(), answers(scan));
                Queries.release(scan.scan());
            }
        }

        List<FixtureScan> scans = new ArrayList<>();
        ExecutorService primes = Executors.newFixedThreadPool(5);
        ExecutorService statements = Executors.newFixedThreadPool(specs.size());
        try {
            for (Spec spec : specs) {
                scans.add(spec.scan().get());
            }
            CountDownLatch go = new CountDownLatch(1);
            List<Prime> primed = new ArrayList<>();
            List<Future<?>> primeRuns = new ArrayList<>();
            for (FixtureScan scan : scans) {
                Prime prime = Queries.prime(scan.scan());
                primed.add(prime);
                primeRuns.add(primes.submit(() -> {
                    go.await();
                    prime.run();
                    return null;
                }));
            }
            List<Future<List<String>>> runs = new ArrayList<>();
            for (FixtureScan scan : scans) {
                runs.add(statements.submit(() -> {
                    go.await();
                    return answers(scan);
                }));
            }
            go.countDown();
            for (int i = 0; i < specs.size(); i++) {
                List<String> concurrent = runs.get(i).get(10, TimeUnit.MINUTES);
                List<String> expected = sequential.get(specs.get(i).name());
                for (int f = 0; f < FILES.size(); f++) {
                    assertThat(concurrent.get(f)).as(specs.get(i).name() + ": " + FILES.get(f)).isEqualTo(expected.get(f));
                }
            }
            for (int i = 0; i < primed.size(); i++) {
                primeRuns.get(i).get(10, TimeUnit.MINUTES);
                assertThat(primed.get(i).failure()).isEmpty();
                assertThat(primed.get(i).state()).isEqualTo(Prime.State.DONE);
                assertThat(primed.get(i).indexed()).isTrue();
            }
        } finally {
            primes.shutdownNow();
            statements.shutdownNow();
            for (FixtureScan scan : scans) {
                Queries.release(scan.scan());
                scan.close();
            }
        }
    }
}
