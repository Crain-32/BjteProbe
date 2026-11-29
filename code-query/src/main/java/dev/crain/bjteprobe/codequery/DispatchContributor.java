package dev.crain.bjteprobe.codequery;

import dev.crain.bjteprobe.code.MethodRef;
import dev.crain.bjteprobe.core.Fact;
import dev.crain.bjteprobe.query.schema.Domains;
import dev.crain.bjteprobe.query.schema.FunctionContext;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.ServiceLoader;

/**
 * A domain's answer to which methods a call site may run, for the code built-in's {@code reaches(a, b)}, found with a
 * {@link ServiceLoader}. Outside every domain the engine's own answer is the class hierarchy's; a domain that knows
 * better (the spring domain knows which bean is injected into a field) contributes its answer here, and the walk, which
 * lives once in the engine ({@link CodeFunctions#REACHES}), follows it wherever that domain is in scope.
 *
 * <p><b>Java only.</b> An implementation is a Java class, listed in
 * {@code META-INF/services/dev.crain.bjteprobe.codequery.DispatchContributor}, as a {@link LiveCodeContributor} is. A
 * query sees only its effect, the calls {@code reaches} follows.
 *
 * <p><b>Every method, or nothing.</b> An answer lists every method the call may run, and may list some it can't; a
 * contributor that can't list them all (its own resolution gave up) answers nothing, and the class hierarchy answers.
 * A domain only narrows what a call runs: under it, {@code reaches} is never less sure than outside it.
 *
 * <p><b>When it runs.</b> For a statement that has its {@link #domain()} in scope, as a {@link LiveCodeContributor}'s
 * domain decides whether it runs ({@link LiveCode#active}): {@code with domain spring} brings in a dispatch of
 * {@code spring.dataflow}. It is asked about the calls a method's code makes ({@code invokevirtual},
 * {@code invokeinterface}, {@code invokespecial}, {@code invokestatic}); what a {@code new}, a lambda and a method
 * reference reach is the engine's.
 *
 * <p><b>Two domains.</b> Where several contributors in scope answer for one call, each answer lists every method the
 * call may run, so the call runs what all of them list: their intersection, each method as sure as the least sure
 * answer says. Adding a domain only makes an answer more precise.
 *
 * <p>An implementation keeps no state of its own between calls (one instance serves every scan); what it computes
 * per scan it keeps in the context's memos.
 */
public interface DispatchContributor {
    /** The domain whose scope switches this on, by its path ({@code spring.dataflow}). */
    String domain();

    /**
     * What this dispatch's answers depend on besides the scan, for the walk's memo: the settings it reads (read through
     * {@code context}, so a statement's result names them) and the statement's assumptions where it reads them. Two
     * statements whose keys are equal get the same answers.
     */
    Object key(FunctionContext context);

    /**
     * Every method {@code call} may run, or empty to leave the call to the class hierarchy (where this contributor
     * can't list them all). Library methods in the list are ends: the walk doesn't read their code.
     */
    Optional<Targets> targets(CallSite call, FunctionContext context);

    /**
     * Every method a call may run, as a contributor says it.
     *
     * @param methods the methods it may run, as {@code targets(c)} gives them: TRUE where each may run (several, each
     *                a branch, with an {@code AMBIGUOUS} note), UNKNOWN with the reason where each may or may not; its
     *                assumptions are what that rests on. An empty list that is UNKNOWN is a call that may run what it
     *                names, or nothing
     */
    record Targets(Fact<List<MethodRef>> methods) {
    }

    /** Every {@link DispatchContributor} on the class path, found once with {@link ServiceLoader}. */
    static List<DispatchContributor> installed() {
        return Installed.ALL;
    }

    /**
     * The installed contributors a statement with {@code inScope} runs, as {@link LiveCode#active} chooses live-code
     * contributors.
     */
    static List<DispatchContributor> active(Domains inScope) {
        return LiveCode.active(installed(), DispatchContributor::domain, inScope);
    }

    /**
     * The contributors found on the class path, ordered by domain and class, as {@link LiveCode#installed()} orders its
     * own.
     */
    final class Installed {
        private static final List<DispatchContributor> ALL = load();

        private Installed() {
        }

        private static List<DispatchContributor> load() {
            List<DispatchContributor> loaded = new ArrayList<>();
            ServiceLoader.load(DispatchContributor.class, DispatchContributor.class.getClassLoader())
                    .forEach(loaded::add);
            loaded.sort((a, b) -> (a.domain() + a.getClass().getName()).compareTo(b.domain() + b.getClass().getName()));
            return List.copyOf(loaded);
        }
    }
}
