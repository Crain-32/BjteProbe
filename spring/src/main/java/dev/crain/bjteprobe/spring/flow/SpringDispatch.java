package dev.crain.bjteprobe.spring.flow;

import dev.crain.bjteprobe.code.calls.CallSite;
import dev.crain.bjteprobe.code.calls.Dispatch;
import dev.crain.bjteprobe.codequery.DispatchContributor;
import dev.crain.bjteprobe.query.schema.FunctionContext;
import java.util.Optional;

/**
 * The spring domain's dispatch for the code built-in's {@code reaches(a, b)}: under {@code with domain spring}, a call
 * runs what {@code targets(c)} says ({@link Proxies#TARGETS}): the bean candidates Spring may inject into the field it
 * is made on (several, each TRUE with an {@code AMBIGUOUS} note), a JDK proxy's {@code InvocationHandler}, the class
 * hierarchy's list UNKNOWN where how a field is set isn't known, and no method, UNKNOWN, where Spring injects nothing.
 * Where {@code targets(c)}'s class hierarchy gave up (more implementations than the call resolution lists), it answers
 * nothing, and the engine's class hierarchy answers. Kept as {@code targets(c)} is: per scan, version context,
 * {@code callDepth}, assumptions and the live code in scope.
 */
public final class SpringDispatch implements DispatchContributor {
    @Override
    public String domain() {
        return "spring.dataflow";
    }

    @Override
    public Object key(FunctionContext context) {
        return Proxies.dispatchKey(context);
    }

    @Override
    public Optional<Dispatch.Targets> targets(CallSite call, FunctionContext context) {
        return Proxies.dispatch(call, context);
    }
}
