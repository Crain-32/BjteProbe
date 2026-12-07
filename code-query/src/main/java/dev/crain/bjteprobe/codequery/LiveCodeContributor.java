package dev.crain.bjteprobe.codequery;

/**
 * A domain's extension of {@code ignoreDeadCode}'s entry points, found with a {@link java.util.ServiceLoader}. The
 * engine's own entry points are only {@code main(String[])}, static initializers and the classes the application
 * lists in {@code META-INF/services} ({@link LiveCode}); everything a
 * framework starts (Spring's beans, the classes Spring makes by name) a domain contributes here.
 *
 * <p><b>Java only.</b> An implementation is a Java class, listed in
 * {@code META-INF/services/dev.crain.bjteprobe.codequery.LiveCodeContributor} and found with
 * {@link java.util.ServiceLoader}, as a {@link dev.crain.bjteprobe.query.schema.SchemaProvider} is. Nothing in the
 * text DSL defines one; a query sees only its effect, the code {@code ignoreDeadCode} keeps.
 *
 * <p><b>When it runs.</b> Only for a statement under {@code ignoreDeadCode}, and only where its {@link #domain()} is in
 * scope: a {@code with domain} brings in that domain, one of its areas, or the namespace above it
 * ({@code with domain spring.web} runs a contributor of {@code spring}; {@code with domain spring} one of
 * {@code spring.beans}), or a domain in scope includes it ({@code with domain spring} runs {@code jackson}'s). With the
 * setting off, none runs.
 *
 * <p><b>How it runs.</b> {@link #contribute} is called once the walk from the engine's entry points stops, and again
 * after every further stop, each time with the code reached since its last call ({@link LiveCode.Round}), until no
 * contributor adds anything: a class a reached method names may make more code reached, which may name more classes.
 * An implementation keeps no state between calls (one instance serves every scan); what it has seen is the round's.
 *
 * <p><b>Which domains.</b> Each library is a domain of its own with its own contributor (spring, jackson, servlet,
 * validation, jpa, springData; each a Gradle module with its own {@code META-INF/services} entry), and a domain brings
 * in those it declares at registration ({@code schema.domain("spring").includes("jackson", ..)};
 * {@link LiveCode#active}). A contributor reads a library's names by vocabulary symbol ({@link LiveCode.Round#names}).
 *
 * <p>The interface sits in code-query, beside {@link CodeUses}, which the walk reads. A contributor is given the
 * round's newly reached methods and classes, the code index and the scan's facts, and returns methods, classes made, or
 * "nothing is dead"; it is re-run as reach grows.
 */
public interface LiveCodeContributor {
    /**
     * The domain whose scope switches this on, by its path ({@code spring}, {@code spring.beans}); one the domain's
     * {@link dev.crain.bjteprobe.query.schema.SchemaProvider} registers names under.
     */
    String domain();

    /** Adds entry points, classes made, or "nothing is dead", from what the walk has reached since the last call. */
    void contribute(LiveCode.Round round);
}
