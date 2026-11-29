package dev.crain.bjteprobe.spring.flow;

import dev.crain.bjteprobe.code.CodeIndex;
import dev.crain.bjteprobe.code.MethodInfo;
import dev.crain.bjteprobe.code.MethodRef;
import dev.crain.bjteprobe.code.TypeInfo;
import dev.crain.bjteprobe.core.Evidence;
import dev.crain.bjteprobe.core.Fact;
import dev.crain.bjteprobe.core.Tri;
import dev.crain.bjteprobe.dataflow.CallResolver;
import dev.crain.bjteprobe.dataflow.ChaResolver;
import dev.crain.bjteprobe.dataflow.Invocation;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;

/**
 * {@code flow}'s call resolution: what {@code targets(c)} answers for the call ({@link Proxies#targets}), read as a
 * {@link CallResolver.Dispatch}. The call graph's dispatch under the domain ({@link SpringDispatch}) is the same answer,
 * or the class hierarchy where that answer doesn't list every method (the hierarchy gave up, or it names a method with
 * no code), which is where this resolution reads the hierarchy too, within its bound; so what it lists is always a
 * step the graph takes ({@code NarrowWithinDispatchTest}), as {@link CallResolver} requires. {@code flow} has no resolution of its own, so it agrees with {@code targets(c)}: a
 * resolution that narrowed bean fields itself and fell back to the class hierarchy where Spring's choice is empty would
 * let a flow go through a field Spring leaves null ({@code EoptUser#go -> EoptReal#go}, TRUE, complete).
 *
 * <p>How the answer is read:
 * <ul>
 *   <li>{@code []}: Spring injects nothing into the receiver ({@link CallResolver.Empty}), with the answer's reason; the
 *       method the call names runs only as a library's bean may (UNKNOWN), or not at all where the answer is sure.</li>
 *   <li>Otherwise its methods: those with code are the targets, whose summaries answer the call; a JDK proxy's
 *       {@code InvocationHandler#invoke} is a handler ({@link CallResolver.Dispatch#handlers}).</li>
 *   <li>An {@code AMBIGUOUS} note is the dispatch's note: a branch where the answer is TRUE ("may run"), else
 *       not. Any other UNKNOWN answer carries its first reason as the note, never a branch.</li>
 *   <li>Where the class hierarchy gave up and the answer is that list (the method the call names alone), the dispatch
 *       has no target and says so ({@link CallResolver.GaveUp}), with every implementation it didn't list.</li>
 * </ul>
 */
final class TargetsResolver implements CallResolver {
    /** How {@code targets(c)}'s reason says the class hierarchy gave up ({@code Proxies}' {@code gaveUp}). */
    private static final String GAVE_UP = "the class hierarchy gave up";
    /** {@code InvocationHandler#invoke(Object, Method, Object[])}: a JDK proxy's handler, which receives a call's arguments as an array. */
    private static final String HANDLER = "invoke(Ljava/lang/Object;Ljava/lang/reflect/Method;[Ljava/lang/Object;)Ljava/lang/Object;";

    private final CodeIndex index;
    private final ChaResolver hierarchy;
    private final Function<Invocation, Fact<List<MethodRef>>> targets;
    /** Not computeIfAbsent: resolving one call may resolve another (a {@code @Bean} method's summary). */
    private final Map<Invocation, Dispatch> known = new HashMap<>();

    /** @param targets {@code targets(c)} for the call an invocation makes */
    TargetsResolver(CodeIndex index, int maxTargets, Function<Invocation, Fact<List<MethodRef>>> targets) {
        this.index = index;
        this.hierarchy = new ChaResolver(index, maxTargets);
        this.targets = targets;
    }

    @Override
    public List<MethodRef> targets(Invocation invocation) {
        return dispatch(invocation).targets();
    }

    @Override
    public synchronized Dispatch dispatch(Invocation invocation) {
        Dispatch dispatch = known.get(invocation);
        if (dispatch == null) {
            dispatch = read(invocation, targets.apply(invocation));
            known.put(invocation, dispatch);
        }
        return dispatch;
    }

    private Dispatch read(Invocation invocation, Fact<List<MethodRef>> answer) {
        List<MethodRef> listed = answer.value();
        if (listed.isEmpty()) {
            String why = answer.evidence().isEmpty() ? "targets(c) is empty: the call runs none of the application's methods"
                    : answer.evidence().getLast().fact();
            return Dispatch.none(new Empty(why, answer.truth() == Tri.TRUE ? Tri.FALSE : Tri.UNKNOWN));
        }
        Dispatch cha = hierarchy.dispatch(invocation);
        Optional<String> gaveUp = answer.evidence().stream().map(Evidence::fact).filter(text -> text.startsWith(GAVE_UP)).findFirst();
        if (gaveUp.isPresent() && cha.gaveUp().isPresent() && listed.equals(List.of(invocation.method()))) {
            // targets(c) says the class hierarchy gave up, and lists the method the call names for it. As with the
            // class hierarchy alone, no target; and each implementation the list didn't name is reached, UNKNOWN, with
            // targets(c)'s reason. Where Spring's choice narrows the call to that method itself (a bean of the named
            // class), targets(c) says no such thing, and the method is the target.
            return cha.gaveUp(new GaveUp(gaveUp.get(), cha.gaveUp().get().unlisted()));
        }
        boolean viaHandler = !invocation.method().key().render().equals(HANDLER);
        List<MethodRef> handlers = listed.stream().filter(method -> viaHandler && method.key().render().equals(HANDLER)).toList();
        List<MethodRef> run = new ArrayList<>(listed.stream().filter(method -> !handlers.contains(method) && hasCode(method)).toList());
        Optional<GaveUp> unlisted = Optional.empty();
        if (listed.contains(invocation.method()) && !handlers.contains(invocation.method()) && !hasCode(invocation.method())) {
            // targets(c) names the method the call names, which has no code the scan reads, for "an object whose class isn't
            // known" (a @Bean method's object whose class its dataflow doesn't say): whatever implements it, as the class
            // hierarchy lists it, each UNKNOWN with targets(c)'s reason (below).
            cha.targets().stream().filter(method -> !run.contains(method)).forEach(run::add);
            // Where the class hierarchy gave up too, each implementation it didn't list, with targets(c)'s reason.
            unlisted = cha.gaveUp().map(mark -> new GaveUp(answer.evidence().isEmpty() ? mark.why() : answer.evidence().getFirst().fact(),
                    mark.unlisted()));
        }
        Optional<String> note;
        boolean branch;
        if (answer.ambiguous()) {
            note = Optional.of(answer.ambiguities().getFirst().fact());
            branch = answer.truth() == Tri.TRUE;
        } else if (answer.truth() != Tri.TRUE) {
            note = Optional.of(answer.evidence().isEmpty() ? "targets(c) is UNKNOWN" : answer.evidence().getFirst().fact());
            branch = false;
        } else {
            note = Optional.empty();
            branch = true;
        }
        Dispatch dispatch = new Dispatch(run, handlers, note, branch);
        return unlisted.isPresent() ? dispatch.gaveUp(unlisted.get()) : dispatch;
    }

    private boolean hasCode(MethodRef method) {
        Optional<TypeInfo> type = index.type(method.owner());
        return type.isPresent() && type.get().methods().stream().filter(info -> info.ref().equals(method)).anyMatch(MethodInfo::hasCode);
    }
}
