package dev.crain.bjteprobe.dataflow;

import dev.crain.bjteprobe.code.MethodRef;
import dev.crain.bjteprobe.core.Tri;
import java.util.List;
import java.util.Optional;

/**
 * Which methods a call may run, in one calling context. Empty means unknown (too many candidates, or none with code).
 *
 * <p><b>Narrowing only.</b> What a call may run at all is the call graph's ({@code code.calls.CallGraph}: the class
 * hierarchy, narrowed by the dispatch of the domains in scope). A resolver for {@code flow} may drop targets the
 * calling context rules out (the receiver is an object made in view, a field Spring injects one bean into), never add
 * one: every method it lists, every handler, every implementation it says a call that gave up may run, is a step the
 * graph takes from the calling method. So where {@code reaches(a, b)} is FALSE, no flow goes from {@code a} to
 * {@code b} through calls.
 */
@FunctionalInterface
public interface CallResolver {
    List<MethodRef> targets(Invocation invocation);

    /**
     * What a call reaches, for the call graph a {@link FlowSearch} walks: the {@link #targets} (whose summaries answer
     * it), the methods a dispatcher runs in their place ({@code handlers}: a JDK proxy's {@code InvocationHandler#invoke},
     * which receives the call's arguments packed in its {@code Object[]}, so no summary answers the call with them), and
     * why the targets are only possible ones, if a resolver knows several could serve the call and not which
     * ({@code ambiguous}). By default the targets alone.
     */
    default Dispatch dispatch(Invocation invocation) {
        return new Dispatch(targets(invocation), List.of(), Optional.empty());
    }

    /**
     * What a call reaches.
     *
     * @param targets   the methods it may run, whose summaries answer it
     * @param handlers  the methods a dispatcher runs instead, given the call's arguments as an array (its parameter
     *                  {@link #HANDLER_ARGS})
     * @param ambiguous why the targets and handlers are each only possibly run, when several candidates could serve the
     *                  call: an {@code AMBIGUOUS: ...} note; or (never a branch) why the resolver doesn't
     *                  know what the receiver holds, so the targets are the class hierarchy's, each UNKNOWN
     * @param branch    whether the ambiguity is a branch the application may take either way: then a flow
     *                  through one candidate may happen, TRUE with the note; else (which candidate Spring injects
     *                  depends on what isn't read) UNKNOWN with it
     * @param empty     the call runs none of the application's methods (Spring injects nothing into the
     *                  field it is made on), and why; then {@code targets} and {@code handlers} are empty
     * @param gaveUp    the class hierarchy gave up listing what the call may run (more implementations than
     *                  its bound), and the implementations it didn't list, each one the call may run, UNKNOWN
     */
    record Dispatch(List<MethodRef> targets, List<MethodRef> handlers, Optional<String> ambiguous, boolean branch, Optional<Empty> empty,
            Optional<GaveUp> gaveUp) {
        /** {@code InvocationHandler#invoke(Object proxy, Method method, Object[] args)}: the arguments are its parameter 2. */
        public static final int HANDLER_ARGS = 2;

        public Dispatch {
            targets = List.copyOf(targets);
            handlers = List.copyOf(handlers);
        }

        /** A dispatch that lists what the call runs. */
        public Dispatch(List<MethodRef> targets, List<MethodRef> handlers, Optional<String> ambiguous, boolean branch) {
            this(targets, handlers, ambiguous, branch, Optional.empty(), Optional.empty());
        }

        /** A dispatch whose ambiguity, if any, is a branch. */
        public Dispatch(List<MethodRef> targets, List<MethodRef> handlers, Optional<String> ambiguous) {
            this(targets, handlers, ambiguous, true);
        }

        /** A call that runs none of the application's methods, and why ({@link Empty}). */
        public static Dispatch none(Empty empty) {
            return new Dispatch(List.of(), List.of(), Optional.empty(), true, Optional.of(empty), Optional.empty());
        }

        /** This dispatch, saying the class hierarchy gave up ({@link GaveUp}). */
        public Dispatch gaveUp(GaveUp gaveUp) {
            return new Dispatch(targets, handlers, ambiguous, branch, empty, Optional.of(gaveUp));
        }
    }

    /**
     * A call that runs none of the application's methods, because Spring injects nothing into what it is made on
     * ({@code targets(c)} is {@code []}).
     *
     * @param why   {@code targets(c)}'s reason: {@code Spring injects nothing into EmUser.port: ...}
     * @param named how sure a call of the method the instruction names is: UNKNOWN where a bean the scan doesn't read (a
     *              library's) may fill the point, so a library's implementation of it may run; FALSE where nothing does
     */
    record Empty(String why, Tri named) {
    }

    /**
     * The class hierarchy gave up on a call: the method it names has more application implementations than the
     * resolution lists ({@code maxTargets}).
     *
     * @param why      the reason, as {@code targets(c)} gives it
     * @param unlisted every application implementation the call may run, none of them summarised: each is reached
     *                 UNKNOWN, with {@code why}
     */
    record GaveUp(String why, List<MethodRef> unlisted) {
        public GaveUp {
            unlisted = List.copyOf(unlisted);
        }
    }
}
