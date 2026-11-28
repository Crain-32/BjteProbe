package dev.crain.bjteprobe.query.schema;

import java.util.function.BooleanSupplier;

/**
 * Builds ahead of time what a domain's statements would otherwise build on first use, such as the spring domain's
 * call-site index: {@link dev.crain.bjteprobe.query.Queries#prime}. Implementations are found with
 * {@link java.util.ServiceLoader}: list them in {@code META-INF/services/dev.crain.bjteprobe.query.schema.Primer}.
 *
 * <p>A small SPI of its own, beside {@link SchemaProvider}, so a front end primes a scan knowing nothing of a domain's
 * internals. A prime has two parts, indexing ({@link #start()}) and warming ({@link #query()}); where the line between
 * them falls: {@link dev.crain.bjteprobe.query.Prime}.
 */
public interface Primer {
    /**
     * The domain whose statements the prime builds for ({@code spring}): the prime's statement runs with it in scope, and
     * so do the prime's assumptions, which may be the domain's.
     */
    String domain();

    /**
     * A query, as text, whose context the prime runs in: it is checked inside {@code with domain <domain()>} and the
     * prime's own settings and assumptions. The memos a prime fills are keyed by what such a statement's context says (its
     * settings, assumptions and domains), so a statement that reads them later finds them. It is also the prime's
     * <b>warming</b>: after the indexing, it is run once and its result dropped, unless a user statement has started
     * on the scan, which drops the warming for good.
     */
    String query();

    /** A new prime of one scan, which the scan's evaluator runs in steps: the prime's <b>indexing</b>. */
    Job start();

    /** One prime of one scan. */
    interface Job {
        /**
         * Does some of the work, with {@code context} as the context of {@link #query()}: called under the scan's
         * evaluator's lock, so never beside a statement on the same scan. Returns between two units of work once
         * {@code stop} says so, and whether the work is all done.
         */
        boolean step(FunctionContext context, BooleanSupplier stop);

        /** Units of work done so far; read from another thread. */
        int done();

        /** Units of work in all; 0 until the first step knows. */
        int total();
    }
}
