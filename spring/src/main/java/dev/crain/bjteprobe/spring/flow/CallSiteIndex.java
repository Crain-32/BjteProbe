package dev.crain.bjteprobe.spring.flow;

import dev.crain.bjteprobe.code.CodeIndex;
import dev.crain.bjteprobe.codequery.CallGraphs;
import dev.crain.bjteprobe.dataflow.FlowSearch;
import dev.crain.bjteprobe.query.schema.FunctionContext;
import dev.crain.bjteprobe.query.schema.Primer;
import java.util.function.BooleanSupplier;

/**
 * The spring domain's {@link Primer}: builds, ahead of a statement, what the first {@code targets(c)},
 * {@code proxied(c)}, {@code advice(c)} or sink-only {@code flow} builds (the per-scan model of beans and advice, and the
 * call-site index of the search with no source, at the statement's {@code callDepth}), then {@code m.callers}' index
 * under the domain. Each is memoised under the key such a statement's context gives, since the prime runs in that
 * statement's context ({@link #query()}).
 *
 * <p>Units of work: one per application method the index reads, then one for {@code m.callers}. The index's methods
 * are read one at a time, in the order a statement reads them, so the prime can stop between two (a statement waiting,
 * or a cancel) and a statement that needs the index carries on from there. The prime is a domain's {@link Primer}
 * behind {@code Queries.prime}, rather than a spring API the cli calls.
 *
 * <p>All of this is the prime's <b>indexing</b>, which yields to statements and runs to the end; {@link #query()} is
 * its <b>warming</b>, dropped once a user statement starts on the scan. {@code m.callers}' index counts as indexing: it
 * is a scan-wide structure (the call-site index's targets, reversed) that a statement reading any one method's callers
 * builds whole (the engine's call graph reversed, {@link CallGraphs#primeCallers}), not one statement's own result. It does not count as warming (which is dropped with the query), so a
 * statement reading {@code m.callers} after a dropped warming still finds it built.
 */
public final class CallSiteIndex implements Primer {
    @Override
    public String domain() {
        return "spring";
    }

    @Override
    public String query() {
        return "from method m, m.calls c select targets(c)";
    }

    @Override
    public Job start() {
        return new Prime();
    }

    private static final class Prime implements Job {
        private volatile FlowSearch search;
        private volatile boolean callers;
        private volatile boolean nothing;

        @Override
        public boolean step(FunctionContext context, BooleanSupplier stop) {
            if (nothing) {
                return true;
            }
            if (search == null) {
                if (context.scan().facet(CodeIndex.class).isEmpty()) {
                    // No code, no index: a statement says so with a diagnostic, and builds nothing.
                    nothing = true;
                    return true;
                }
                search = Proxies.prepare(context);
                if (stop.getAsBoolean()) {
                    return false;
                }
            }
            if (!search.index(stop)) {
                return false;
            }
            if (!callers) {
                if (stop.getAsBoolean()) {
                    return false;
                }
                CallGraphs.primeCallers(context);
                callers = true;
            }
            return true;
        }

        @Override
        public int done() {
            FlowSearch known = search;
            return nothing ? 0 : known == null ? 0 : known.indexedMethods() + (callers ? 1 : 0);
        }

        @Override
        public int total() {
            FlowSearch known = search;
            return nothing ? 0 : known == null ? 0 : known.methodCount() + 1;
        }
    }
}
