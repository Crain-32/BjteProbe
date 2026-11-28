package dev.crain.bjteprobe.spring.grammar;

import dev.crain.bjteprobe.code.CodeIndex;
import dev.crain.bjteprobe.code.JvmType;
import dev.crain.bjteprobe.code.MethodRef;
import dev.crain.bjteprobe.code.TypeInfo;
import dev.crain.bjteprobe.code.TypeName;
import dev.crain.bjteprobe.code.input.Origin;
import dev.crain.bjteprobe.core.Tri;
import dev.crain.bjteprobe.dataflow.Val;
import dev.crain.bjteprobe.dataflow.grammar.Effect;
import dev.crain.bjteprobe.dataflow.grammar.Trace;
import dev.crain.bjteprobe.spring.grammar.MatcherWriters.ChainlessCallback;
import dev.crain.bjteprobe.spring.grammar.MatcherWriters.MatcherWriter;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * What a security chain's trace may be missing where it read past calls the grammar doesn't recognise: an unread call
 * makes partial only the step kinds it could have produced. A call the grammar didn't read may have configured anything
 * a library method can, so the chain is partial; but its {@code SecurityMatcher} steps are complete unless one of the
 * calls read past could set the chain's request matcher:
 * <ul>
 *   <li>it is an application method (the class it is compiled against is the application's), or the class has an
 *       application subclass, whose overrides may run: application code may do anything with the values it is given;
 *       or its class isn't one the fact was checked against (another library's, a class the scan lacks);</li>
 *   <li>it is one of the library methods that set the matcher, by the version's {@code matcherWriter} rows
 *       ({@link MatcherWriters}), called on the class of the row or a supertype or subtype of it;</li>
 *   <li>one of its arguments may hand the chain to code that sets it ({@link #hands}).</li>
 * </ul>
 * Each of these makes the chain partial in every kind of step; so do a value dropped or cut, and an argument the code
 * doesn't fix. Only the two security grammars have the fact; another grammar's chains are partial in every kind.
 * Partiality is kept per (chain, kind), with the kinds a chain has all of, rather than as the kinds a chain may miss
 * (all of its grammar's kinds but {@code SecurityMatcher}): with the latter, {@code exists trace s where
 * s.grammar == "httpSecurity" and s.kind == "Nope"} would be FALSE, since no chain can miss a kind no step has. A value
 * handed to code the tracer doesn't follow ({@code HANDED}) makes the chain partial in every kind, as a dropped one
 * does.
 *
 * <p>Separately, a call the grammar doesn't recognise but keeps the receiver's state for ({@code KEPT}), or leaves
 * opaque, is read as configuring nothing the trace shows. Where it is one of the methods that set the matcher, the
 * chain's matchers aren't known, so the chain is partial in every kind ({@link #unreadWriter}), with a
 * {@code TRACE_UNREAD_MATCHER} warning; otherwise a chain whose matcher such a call extends would read as complete
 * without it. The grammar itself reads {@code anyRequest()} in the {@code MATCHERS} state as a matcher of every
 * request, so {@code securityMatchers(m -> m.requestMatchers("/a/**").anyRequest())} is {@code /a/**} and every
 * request, complete. Every other kept or opaque {@code matcherWriter} call makes the chain partial in every kind, with
 * {@code TRACE_UNREAD_MATCHER}: one called on a value the grammar holds in another state (an opaque value, a searched
 * function's parameter).
 */
final class ReadPast {
    private static final TypeName STRING = TypeName.of("java.lang.String");
    private final String grammar;
    private final CodeIndex index;
    private final List<MatcherWriter> writers;
    private final List<ChainlessCallback> callbacks;
    private java.util.Set<String> sources;

    ReadPast(String grammar, CodeIndex index, List<MatcherWriter> writers, List<ChainlessCallback> callbacks) {
        this.grammar = grammar;
        this.index = index;
        this.writers = writers.stream().filter(writer -> writer.grammar().equals(grammar)).toList();
        this.callbacks = List.copyOf(callbacks);
    }

    /** Whether the grammar's chains have the fact: a security grammar, at a version with {@code matcherWriter} rows. */
    boolean applies() {
        return !writers.isEmpty();
    }

    /**
     * Why the chain whose lost steps are {@code lost} may be missing a {@code SecurityMatcher} step, or empty where every
     * step it lost was a read-past of calls none of which can set its request matcher.
     */
    <S extends Enum<S>, E extends Effect> Optional<String> unscoped(List<Trace.Step<S, E>> lost) {
        if (!applies()) {
            return Optional.of(grammar + " has no matcherWriter fact at this version");
        }
        for (Trace.Step<S, E> step : lost) {
            if (step.outcome() == Trace.Outcome.HANDED) {
                return Optional.of(step.method() + " is given the chain's value, and the tracer doesn't follow it there");
            }
            if (step.lost()) {
                return Optional.of(step.method() + " is " + step.outcome().name().toLowerCase(java.util.Locale.ROOT));
            }
            if (!step.unfixed().isEmpty()) {
                return Optional.of(step.method() + " is given a value the code doesn't fix");
            }
            List<Trace.Step<S, E>> unread = new ArrayList<>(step.skipped());
            if (step.outcome() == Trace.Outcome.RETURNED) {
                unread.add(step); // not recognised either: it is one of the calls read past
            }
            for (Trace.Step<S, E> call : unread) {
                Optional<String> why = reaches(call);
                if (why.isPresent()) {
                    return why;
                }
            }
        }
        return Optional.empty();
    }

    /**
     * A step the grammar didn't recognise, and didn't count as a read-past ({@code KEPT}, an {@code OPAQUE} call nothing
     * resolved), that is one of the methods that set the matcher: the chain's matchers aren't known.
     */
    <S extends Enum<S>, E extends Effect> boolean unreadWriter(Trace.Step<S, E> step) {
        boolean unrecognised = step.outcome() == Trace.Outcome.KEPT || step.outcome() == Trace.Outcome.OPAQUE
                || step.outcome() == Trace.Outcome.RETURNED;
        return applies() && unrecognised && step.called().isPresent() && writes(step.called().get());
    }

    /** Why the unread {@code call} may set the chain's request matcher; empty where it can't. */
    private <S extends Enum<S>, E extends Effect> Optional<String> reaches(Trace.Step<S, E> call) {
        if (call.called().isEmpty()) {
            return Optional.of(call.method() + " isn't known");
        }
        MethodRef called = call.called().get();
        TypeName owner = called.owner();
        if (index.origin(owner) == Origin.APPLICATION) {
            return Optional.of(call.method() + " is an application method (" + owner.binaryName() + ")");
        }
        if (!checked(owner)) {
            return Optional.of(call.method() + " is " + owner.binaryName() + "'s, whose code the matcherWriter fact wasn't checked against");
        }
        if (writes(called)) {
            return Optional.of(call.method() + " may set the chain's request matcher (matcherWriter)");
        }
        // The receiver may be an application subclass, whose overrides (of this method, or of a hook it calls) run.
        java.util.SortedSet<TypeName> subtypes = index.hierarchy().applicationSubtypes(owner);
        if (!subtypes.isEmpty()) {
            return Optional.of(call.method() + " may run the application's " + subtypes.first().binaryName());
        }
        List<JvmType> parameters = JvmType.parameters(called.descriptor());
        for (int i = 0; i < call.args().size(); i++) {
            if (call.followed().contains(i)) {
                continue; // a function the trace followed: its calls are the chain's steps, judged on their own
            }
            Optional<JvmType> parameter = i < parameters.size() ? Optional.of(parameters.get(i)) : Optional.empty();
            if (hands(call.args().get(i), parameter)) {
                return Optional.of(call.method() + "'s argument " + call.args().get(i).render() + " may be given the chain");
            }
        }
        return Optional.empty();
    }

    /** Whether a call of {@code called} may be one of the {@code matcherWriter} rows' methods. */
    private boolean writes(MethodRef called) {
        for (MatcherWriter writer : writers) {
            if (writer.names(called.name()) && related(writer.type(), called.owner())) {
                return true;
            }
        }
        return false;
    }

    /** Whether a value compiled as {@code owner} may be a {@code type}: the same, or either a subtype of the other (or unknown). */
    private boolean related(TypeName type, TypeName owner) {
        return type.equals(owner) || index.hierarchy().isSubtype(type, owner) != Tri.FALSE || index.hierarchy().isSubtype(owner, type) != Tri.FALSE;
    }

    /**
     * Whether {@code argument}, given where the method declares {@code parameter}, may hand the chain to code that sets
     * its request matcher. An argument can't where it is made of constants (literals, class literals, a static field
     * holding a primitive, a string or an enum constant, a static field of a checked class of a checked type
     * ({@link #checked}), arrays and concatenations of them, a checked static method's result on such arguments, a new
     * object of a checked class of them); or where it is a static value, a new object or a lambda that captures nothing
     * the chain has, given to a callback the library calls with none of the chain's values ({@code chainlessCallback}:
     * {@code withObjectPostProcessor(NoPostProcessing.NONE)}). Anything else may: a value of the chain or one the trace
     * can't place (a parameter, {@code this}, a field, a call's result), a lambda given a configurer that the trace
     * didn't follow, an application object of any other type. A function the trace followed
     * ({@link Trace.Step#followed}: {@code requiresChannel(c -> ..)}) isn't asked: its body was searched, so its calls
     * are the chain's steps, a matcher it sets is read, and an unread one is {@link #unreadWriter}. A lambda given a
     * configurer may hand the chain on only where the trace didn't follow it.
     */
    private boolean hands(Val argument, Optional<JvmType> parameter) {
        if (constant(argument)) {
            return false;
        }
        boolean callback = parameter.map(this::chainless).orElse(false);
        return switch (argument) {
            case Val.Static ignored -> !callback;
            case Val.Obj made -> !callback || !made.args().stream().allMatch(this::constant);
            case Val.Fn fn -> !callback || !fn.captured().stream().allMatch(this::constant);
            default -> true;
        };
    }

    /** Whether {@code value} is made of constants and library code alone ({@link #hands}). */
    private boolean constant(Val value) {
        return switch (value) {
            case Val.Const ignored -> true;
            case Val.ClassLit ignored -> true;
            case Val.Concat concat -> concat.parts().stream()
                    .allMatch(part -> !(part instanceof Val.Concat.Value inner) || constant(inner.value()));
            case Val.ArrayOf array -> array.elements().values().stream().allMatch(this::constant) && array.anyIndex().map(this::constant).orElse(true);
            case Val.OneOf options -> options.options().stream().allMatch(this::constant);
            case Val.Static field -> !(field.field().type() instanceof JvmType.Reference reference) || reference.name().equals(STRING)
                    || enumeration(reference.name()) || checked(field.field().owner()) && checked(reference.name());
            case Val.Obj made -> checked(made.type()) && made.args().stream().allMatch(this::constant);
            case Val.Call call -> call.receiver().isEmpty() && checked(call.method().owner()) && call.args().stream().allMatch(this::constant);
            default -> false;
        };
    }

    /**
     * Whether {@code type}'s code is code the fact was checked against: the JDK's, or a class of the library jar the
     * writers are in ({@code spring-security-config}, the jar HttpSecurity and ServerHttpSecurity come from). Another
     * library may call a writer (an authorization server's defaults set the matcher), and a class the scan doesn't have
     * may do anything.
     */
    private boolean checked(TypeName type) {
        Origin origin = index.origin(type);
        if (origin == Origin.JDK) {
            return true;
        }
        if (origin != Origin.LIBRARY) {
            return false;
        }
        Optional<TypeInfo> info = index.type(type);
        return info.isPresent() && sources().contains(info.get().source());
    }

    /** The jars the {@code matcherWriter} rows' classes come from. */
    private java.util.Set<String> sources() {
        if (sources == null) {
            sources = new java.util.HashSet<>();
            for (MatcherWriter writer : writers) {
                index.type(writer.type()).filter(type -> type.origin() == Origin.LIBRARY).ifPresent(type -> sources.add(type.source()));
            }
        }
        return sources;
    }

    /** An enum type: its constants are made when the class is initialised, so none holds a chain's value. */
    private boolean enumeration(TypeName type) {
        return index.type(type).map(info -> info.kind() == TypeInfo.Kind.ENUM).orElse(false);
    }

    /** Whether the parameter's type is a {@code chainlessCallback}'s, or a subtype of one. */
    private boolean chainless(JvmType parameter) {
        if (!(parameter instanceof JvmType.Reference reference)) {
            return false;
        }
        for (ChainlessCallback callback : callbacks) {
            if (reference.name().equals(callback.type()) || index.hierarchy().isSubtype(reference.name(), callback.type()) == Tri.TRUE) {
                return true;
            }
        }
        return false;
    }
}
