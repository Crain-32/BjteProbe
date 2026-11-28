package dev.crain.bjteprobe.spring;

import static org.assertj.core.api.Assertions.assertThat;

import dev.crain.bjteprobe.query.Prime;
import dev.crain.bjteprobe.query.Queries;
import dev.crain.bjteprobe.query.syntax.SourceText;
import dev.crain.bjteprobe.query.text.Library;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.TimeUnit;

/** Query files under {@code src/test/resources/queries}, run against a fixture scan and rendered for a golden. */
public final class QueryFile {
    /**
     * The query files as a library: a file's {@code import def chainOf from "security-rules.query"} reads another file
     * under {@code src/test/resources/queries}.
     */
    public static final Library LIBRARY = QueryFile::read;

    private QueryFile() {
    }

    public static String text(String name) {
        return read(name).orElseThrow(() -> new IllegalArgumentException("No query file " + name));
    }

    private static Optional<String> read(String name) {
        try (InputStream in = QueryFile.class.getResourceAsStream("/queries/" + name)) {
            return in == null ? Optional.empty() : Optional.of(new String(in.readAllBytes(), StandardCharsets.UTF_8));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** Every statement's result, rendered; a query file must check without warnings. */
    public static String run(FixtureScan scan, String name) {
        return run(scan, name, Set.of());
    }

    /**
     * The same, allowing warnings with the {@code expected} codes (a class one generation of the fixtures doesn't
     * have, say): each is listed, first line only, before the results. Files {@code import def} names are read from
     * {@link #LIBRARY}.
     */
    public static String run(FixtureScan scan, String name, Set<String> expected) {
        String text = text(name);
        Prime prime = prime(scan);
        Queries.Ran ran = Boolean.getBoolean("bjteprobe.cancelGoldens") ? cancelledFirst(name, text, scan.scan()) : Queries.run(name, text, scan.scan(), LIBRARY);
        finished(prime);
        assertThat(ran.warnings()).as("warnings in " + name).allMatch(problem -> expected.contains(problem.code()));
        // Composed by Queries.Ran.render, as the CLI's text output is: the same bytes for the goldens and bprobe.
        return ran.render(new SourceText(name, text));
    }

    /** How many statements {@link #cancelledFirst} cancelled, and how many attempts ran to the end before their budget. */
    public static final java.util.concurrent.atomic.AtomicLong CANCELLED = new java.util.concurrent.atomic.AtomicLong();
    public static final java.util.concurrent.atomic.AtomicLong FINISHED = new java.util.concurrent.atomic.AtomicLong();

    /**
     * The goldens again with each statement cancelled first ({@code ./gradlew :spring:cancelledGoldenTest}, which
     * {@code check} runs, with {@code bjteprobe.cancelGoldens} and the test build's cancellation injection): each
     * statement runs up to three times with a cancel injected at a check site drawn log-uniformly from the first 200,000
     * (a seeded draw per file, scan and statement), each attempt starting where the cancelled ones left the evaluator, then
     * once uncancelled. The uncancelled runs must give the golden: a cancelled statement leaves the evaluator as a fresh
     * one would answer.
     */
    private static Queries.Ran cancelledFirst(String name, String text, dev.crain.bjteprobe.core.Scan scan) {
        dev.crain.bjteprobe.query.text.Parsed parsed = Queries.parse(name, text);
        dev.crain.bjteprobe.query.eval.Checker.Checked checked = parsed.hasErrors() ? null
                : Queries.check(parsed, dev.crain.bjteprobe.query.schema.Schema.installed(), Optional.of(scan), LIBRARY);
        if (checked == null || checked.hasErrors()) {
            // Throws as the golden run would.
            return Queries.run(name, text, scan, LIBRARY);
        }
        dev.crain.bjteprobe.query.eval.Evaluator evaluator = dev.crain.bjteprobe.query.eval.Evaluator.of(scan);
        java.util.List<dev.crain.bjteprobe.query.eval.Result> results = new java.util.ArrayList<>();
        int index = 0;
        for (dev.crain.bjteprobe.query.eval.Plan.Statement statement : checked.statements()) {
            java.util.Random random = new java.util.Random((name + "|" + scan.name() + "|" + index++).hashCode());
            for (int attempt = 0; attempt < 3; attempt++) {
                long budget = 1 + (long) Math.exp(random.nextDouble() * Math.log(200_000));
                dev.crain.bjteprobe.core.Cancellation.injectAfter(budget);
                try {
                    evaluator.run(statement);
                    FINISHED.incrementAndGet();
                    break;
                } catch (dev.crain.bjteprobe.core.Cancellation.Cancelled cancelled) {
                    CANCELLED.incrementAndGet();
                } finally {
                    dev.crain.bjteprobe.core.Cancellation.injectAfter(0);
                }
                assertThat(Thread.currentThread().isInterrupted()).as("a cancel leaves no interrupt behind").isFalse();
            }
            results.add(evaluator.run(statement));
        }
        return new Queries.Ran(results, checked.problems());
    }

    /**
     * The goldens again with the scan primed ({@code ./gradlew :spring:primedGoldenTest} and
     * {@code primedBesideGoldenTest}, which {@code check} runs): {@code bjteprobe.primeGoldens=first} primes it before the
     * file runs, {@code beside} while it runs, on a thread of its own. Either way the output must be the golden.
     */
    private static Prime prime(FixtureScan scan) {
        String mode = System.getProperty("bjteprobe.primeGoldens", "");
        if (mode.isEmpty()) {
            return null;
        }
        if (Boolean.getBoolean("bjteprobe.updateGolden")) {
            throw new IllegalStateException("Goldens are written by the unprimed tests only");
        }
        Prime prime = Queries.prime(scan.scan());
        switch (mode) {
            case "first" -> {
                prime.run();
                assertThat(prime.state()).as("the prime, before the file runs").isEqualTo(Prime.State.DONE);
            }
            case "beside" -> prime.start();
            default -> throw new IllegalArgumentException("bjteprobe.primeGoldens is first or beside, not " + mode);
        }
        return prime;
    }

    private static void finished(Prime prime) {
        if (prime == null) {
            return;
        }
        try {
            assertThat(prime.await(5, TimeUnit.MINUTES)).as("the prime finishes").isTrue();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
        assertThat(prime.failure()).isEmpty();
        assertThat(prime.state()).isEqualTo(Prime.State.DONE);
    }
}
