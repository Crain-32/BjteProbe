package dev.crain.bjteprobe.dataflow;

import dev.crain.bjteprobe.code.CodeIndex;
import dev.crain.bjteprobe.code.MethodInfo;
import dev.crain.bjteprobe.code.MethodRef;
import dev.crain.bjteprobe.code.TypeInfo;
import dev.crain.bjteprobe.code.TypeName;
import dev.crain.bjteprobe.code.ir.Expr;
import java.lang.reflect.AccessFlag;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeSet;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Class hierarchy analysis: a static, special or constructor call runs the method it names (resolved up the
 * hierarchy); a virtual call on an object allocated in view runs that class's method; any other virtual call runs
 * whichever implementation the receiver's declared type and its application subtypes provide, up to a limit.
 */
public final class ChaResolver implements CallResolver {
    private final CodeIndex index;
    private final int maxTargets;
    /** The calls it gave up on, by the method they name. */
    private final Map<MethodRef, CallResolver.GaveUp> gaveUp = new ConcurrentHashMap<>();

    public ChaResolver(CodeIndex index, int maxTargets) {
        this.index = index;
        this.maxTargets = maxTargets;
    }

    @Override
    public List<MethodRef> targets(Invocation invocation) {
        return dispatch(invocation).targets();
    }

    /**
     * The targets; where there are more than {@code maxTargets}, none, with the "gave up" mark listing every one, so a
     * flow through one of them is UNKNOWN, not missing.
     */
    @Override
    public Dispatch dispatch(Invocation invocation) {
        MethodRef method = invocation.method();
        if (invocation.kind() == Expr.InvokeKind.STATIC || invocation.kind() == Expr.InvokeKind.SPECIAL) {
            return listed(withCode(index.hierarchy().resolve(method.owner(), method.key())).stream().toList());
        }
        Optional<Val> receiver = invocation.receiver();
        if (receiver.isPresent() && receiver.get() instanceof Val.Obj allocated) {
            return listed(withCode(index.hierarchy().dispatch(allocated.type(), method.key())).stream().toList());
        }
        TreeSet<MethodRef> targets = new TreeSet<>();
        for (TypeName candidate : candidates(method)) {
            implementation(candidate, method).ifPresent(targets::add);
            if (targets.size() > maxTargets) {
                return listed(List.of()).gaveUp(gaveUp.computeIfAbsent(method, this::gaveUp));
            }
        }
        return listed(List.copyOf(targets));
    }

    /** The class the call names and its application subtypes. */
    private List<TypeName> candidates(MethodRef method) {
        List<TypeName> candidates = new ArrayList<>();
        candidates.add(method.owner());
        candidates.addAll(index.hierarchy().applicationSubtypes(method.owner()));
        return candidates;
    }

    /** What a call of {@code method} runs on a {@code candidate}, if it is a concrete class with that method's code. */
    private Optional<MethodRef> implementation(TypeName candidate, MethodRef method) {
        Optional<TypeInfo> type = index.type(candidate);
        if (type.isEmpty() || type.get().isInterface() || type.get().is(AccessFlag.ABSTRACT)) {
            return Optional.empty();
        }
        return withCode(index.hierarchy().dispatch(candidate, method.key()));
    }

    /** Every implementation a call of {@code method} may run, which the resolution doesn't list: built once per method. */
    private CallResolver.GaveUp gaveUp(MethodRef method) {
        TreeSet<MethodRef> all = new TreeSet<>();
        candidates(method).forEach(candidate -> implementation(candidate, method).ifPresent(all::add));
        return new CallResolver.GaveUp(gaveUp(method, all.size()), List.copyOf(all));
    }

    /** Why a call's targets aren't listed: as {@code targets(c)} says it. */
    private String gaveUp(MethodRef method, int implementations) {
        return "the class hierarchy gave up: " + method.owner().simpleName() + " has " + implementations + " implementations of " + method.name()
                + " with code, and the call resolution lists at most " + maxTargets + ", so the call may run any of them";
    }

    private static Dispatch listed(List<MethodRef> targets) {
        return new Dispatch(targets, List.of(), Optional.empty());
    }

    private static Optional<MethodRef> withCode(Optional<MethodInfo> method) {
        return method.filter(MethodInfo::hasCode).map(MethodInfo::ref);
    }
}
