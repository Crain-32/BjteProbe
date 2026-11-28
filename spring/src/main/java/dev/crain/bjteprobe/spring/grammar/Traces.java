package dev.crain.bjteprobe.spring.grammar;

import dev.crain.bjteprobe.code.CodeIndex;
import dev.crain.bjteprobe.code.MethodInfo;
import dev.crain.bjteprobe.code.MethodRef;
import dev.crain.bjteprobe.code.TypeInfo;
import dev.crain.bjteprobe.core.Symbol;
import dev.crain.bjteprobe.dataflow.grammar.Effect;
import dev.crain.bjteprobe.dataflow.grammar.Grammar;
import dev.crain.bjteprobe.dataflow.grammar.Trace;
import dev.crain.bjteprobe.dataflow.grammar.Tracer;
import dev.crain.bjteprobe.query.schema.FactAccess;
import dev.crain.bjteprobe.spring.flow.SpringFlow;
import java.lang.reflect.AccessFlag;
import java.util.ArrayList;
import java.util.List;

/**
 * Trace functions: typed traces of a scan's application methods under a grammar, for area code written in Java (the
 * security model turns security traces into rule facts). The {@code trace} relation shows the same traces as rows
 * ({@link GrammarFacts#TRACE}).
 *
 * <p>Every application method with code is traced, in index order, but bridges, and the non-empty traces are kept,
 * except a method's that another kept trace was followed into ({@link Trace#outermost}): a helper given the builder
 * ({@code configure(http)}), or one that only passes it on to another, is part of each caller's chain, not a chain of
 * its own. They are computed once per scan and
 * version context and grammar, each grammar with its own summaries, so a grammar's traces don't depend on what was
 * analysed before them.
 */
public final class Traces {
    /** A memo key per grammar instance (a grammar with other policies is another key). */
    private record Key(Grammar<?, ?> grammar) {
    }

    private Traces() {
    }

    /** The HttpSecurity traces: adapter {@code configure} methods, {@code SecurityFilterChain} beans and their helpers. */
    public static List<Trace<SecurityState, SecurityEffect>> security(FactAccess facts) {
        return all(facts, HttpSecurityGrammar.GRAMMAR);
    }

    /** The ServerHttpSecurity traces (Spring Security for WebFlux): {@code SecurityWebFilterChain} beans and their helpers. */
    public static List<Trace<ReactiveSecurityState, ReactiveSecurityEffect>> reactiveSecurity(FactAccess facts) {
        return all(facts, ServerHttpSecurityGrammar.GRAMMAR);
    }

    /** The outbound HTTP client traces. */
    public static List<Trace<ClientState, ClientEffect>> clients(FactAccess facts) {
        return all(facts, HttpClientGrammar.GRAMMAR);
    }

    /** The authority traces: JWT converters' setters and role hierarchies ({@link AuthorityGrammar}). */
    public static List<Trace<AuthorityState, AuthorityEffect>> authority(FactAccess facts) {
        return all(facts, AuthorityGrammar.GRAMMAR);
    }

    /**
     * Every application method's non-empty trace under {@code grammar}. A read of the {@code trace} relation's chains of
     * that grammar: a relation, function or attribute that reads them declares it ({@link GrammarFacts#grammars}), so a
     * statement that uses it shows their problems.
     */
    public static <S extends Enum<S>, E extends Effect> List<Trace<S, E>> all(FactAccess facts, Grammar<S, E> grammar) {
        facts.reads(GrammarFacts.TRACE, TraceStep.GRAMMAR, grammar.name());
        return facts.memo(new Key(grammar), () -> compute(facts, grammar));
    }

    /** One method's trace under {@code grammar}; empty when the grammar sees nothing there. */
    public static <S extends Enum<S>, E extends Effect> Trace<S, E> of(FactAccess facts, Grammar<S, E> grammar, MethodRef method) {
        return all(facts, grammar).stream().filter(trace -> trace.method().equals(method)).findFirst().orElse(new Trace<>(method, List.of()));
    }

    private static <S extends Enum<S>, E extends Effect> List<Trace<S, E>> compute(FactAccess facts, Grammar<S, E> grammar) {
        CodeIndex index = facts.scan().require(CodeIndex.class);
        Tracer<S, E> tracer = new Tracer<>(grammar, facts.scan().vocabulary(), index, SpringFlow.summaries(facts));
        List<Trace<S, E>> traces = new ArrayList<>();
        // A grammar that traces only methods whose signature names its types: their descriptors' spellings ("Lpkg/T;").
        List<String> signatures = new ArrayList<>();
        boolean gated = grammar instanceof TraceGrammar<S, E> declared && !declared.tracing().isEmpty();
        if (gated) {
            for (Symbol.TypeSym type : ((TraceGrammar<S, E>) grammar).tracing()) {
                for (String name : facts.scan().vocabulary().resolve(type).names()) {
                    signatures.add("L" + name.replace('.', '/') + ";");
                }
            }
            if (signatures.isEmpty()) {
                return List.of();
            }
        }
        for (TypeInfo type : index.applicationTypes()) {
            for (MethodInfo method : type.methods()) {
                if (gated && signatures.stream().noneMatch(method.ref().descriptor()::contains)) {
                    continue;
                }
                // A bridge javac writes (AuditDsl's configure(SecurityBuilder) for its configure(HttpSecurity)) only casts
                // and delegates: the method it bridges is traced, and owns the chain. Kotlin's $default methods aren't
                // excluded; that is unchecked, as no fixture is Kotlin.
                if (method.hasCode() && !method.is(AccessFlag.BRIDGE)) {
                    Trace<S, E> trace = tracer.trace(method.ref());
                    if (!trace.isEmpty()) {
                        traces.add(trace);
                    }
                }
            }
        }
        // A helper given the builder is part of its callers' chains, not a chain of its own.
        return Trace.outermost(traces);
    }
}
