package dev.crain.bjteprobe.code.calls;

import dev.crain.bjteprobe.code.MethodRef;
import dev.crain.bjteprobe.core.Fact;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * Which methods a call site may run, as the knowledge in force says, for the {@link CallGraph}: what a domain's
 * contributor answers, bound to one statement's settings and assumptions, so the graph itself reads no query type.
 * Outside every domain nothing answers ({@link #HIERARCHY}), and the graph's class hierarchy does.
 *
 * <p><b>Every method, or nothing.</b> An answer lists every method the call may run, and may list some it can't; one
 * that can't list them all answers nothing, and the class hierarchy answers. So a dispatch only narrows what a call
 * runs.
 */
@FunctionalInterface
public interface Dispatch {
    /** Nothing answers: the class hierarchy decides every call. */
    Dispatch HIERARCHY = call -> Optional.empty();

    /**
     * Every method {@code call} may run, or empty to leave the call to the class hierarchy. Asked about call
     * instructions ({@code invokevirtual}, {@code invokeinterface}, {@code invokespecial}, {@code invokestatic}); what a
     * {@code new}, a lambda and a method reference reach is the graph's.
     */
    Optional<Targets> targets(CallSite call);

    /**
     * Every method a call may run.
     *
     * @param methods the methods it may run: TRUE where each may run (several, each a branch, with an
     *                {@code AMBIGUOUS} note), UNKNOWN with the reason where each may or may not; its assumptions are
     *                what that rests on. An empty list that is UNKNOWN is a call that may run what it names, or nothing
     */
    record Targets(Fact<List<MethodRef>> methods) {
    }

    /**
     * Several dispatches as one: where several answer for a call, each lists every method it may run, so the call runs
     * what all of them list ({@link #combined}).
     */
    static Dispatch all(List<Dispatch> dispatches) {
        List<Dispatch> copy = List.copyOf(dispatches);
        if (copy.isEmpty()) {
            return HIERARCHY;
        }
        if (copy.size() == 1) {
            return copy.getFirst();
        }
        return call -> {
            List<Targets> answers = new ArrayList<>();
            for (Dispatch dispatch : copy) {
                dispatch.targets(call).ifPresent(answers::add);
            }
            return combined(answers);
        };
    }

    /**
     * Several answers for one call as one: the methods every determined answer lists, each as sure as the least sure
     * answer; empty where none is determined (an answer whose list isn't determined lists nothing for sure).
     */
    static Optional<Targets> combined(List<Targets> answers) {
        List<Targets> determined = answers.stream().filter(answer -> answer.methods().value() != null).toList();
        if (determined.size() <= 1) {
            return determined.stream().findFirst();
        }
        Set<MethodRef> common = new LinkedHashSet<>(determined.getFirst().methods().value());
        Fact<List<MethodRef>> fact = determined.getFirst().methods();
        for (Targets answer : determined.subList(1, determined.size())) {
            common.retainAll(answer.methods().value());
            fact = fact.and(answer.methods());
        }
        return Optional.of(new Targets(fact.withValue(List.copyOf(common))));
    }
}
