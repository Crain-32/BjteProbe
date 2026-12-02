package dev.crain.bjteprobe.dataflow;

import dev.crain.bjteprobe.code.ir.FieldRef;
import java.util.List;
import java.util.Optional;
import java.util.SortedSet;
import java.util.TreeSet;

/**
 * Rewrites a callee's values in its caller's terms: {@code this} becomes the receiver, each parameter the argument
 * passed, and a field read of what that gives is resolved again (through the constructor of an object the caller
 * built). Sources are rewritten the same way, so an opaque value's provenance names the caller's inputs.
 */
final class Substitution {
    private final Optional<Val> receiver;
    private final List<Val> args;
    private final Calls calls;
    /**
     * Where a callee's value comes back across, with which calls' results are recorded crossing it ({@link Val.Call#through}):
     * those a flow keeps visible, its sources. Empty where nothing is returned across a call (a value lifted to a caller).
     */
    private final Optional<Site> across;
    private final java.util.function.Predicate<dev.crain.bjteprobe.code.MethodRef> tracked;

    Substitution(Optional<Val> receiver, List<Val> args, Calls calls) {
        this(receiver, args, calls, Optional.empty(), method -> false);
    }

    Substitution(Optional<Val> receiver, List<Val> args, Calls calls, Optional<Site> across,
            java.util.function.Predicate<dev.crain.bjteprobe.code.MethodRef> tracked) {
        this.receiver = receiver;
        this.args = List.copyOf(args);
        this.calls = calls;
        this.across = across;
        this.tracked = tracked;
    }

    Val apply(Val value) {
        return Vals.transform(value, node -> switch (node) {
            case Val.Param param -> param.index() < args.size() ? args.get(param.index()) : node;
            case Val.This ignored -> receiver.orElse(node);
            case Val.Field field -> read(field.base(), field.field());
            case Val.Opaque opaque -> new Val.Opaque(opaque.why(), sources(opaque.sources()));
            case Val.Cut cut -> new Val.Cut(cut.reason(), sources(cut.sources()));
            case Val.Call call when across.isPresent() && tracked.test(call.method()) && !call.through().contains(across.get()) ->
                    new Val.Call(call.method(), call.receiver(), call.args(), call.site(), crossed(call.through()));
            default -> node;
        });
    }

    /** The calls a result was returned across, with this one: each once, so a recursion cycle doesn't grow it. */
    private List<Site> crossed(List<Site> through) {
        List<Site> all = new java.util.ArrayList<>(through);
        all.add(across.get());
        return all;
    }

    /** A field of a value the caller knows more about: its constructor's argument, or a container's contents. */
    private Val read(Val base, FieldRef field) {
        return switch (base) {
            case Val.Obj obj -> calls.field(obj, field).orElse(new Val.Field(base, field));
            case Val.Container container when field.equals(Containers.ELEMENTS) -> Containers.elements(container);
            case Val.Container container when field.equals(Containers.KEYS) -> Containers.keys(container);
            case Val.OneOf oneOf -> {
                Val all = null;
                for (Val option : oneOf.options()) {
                    all = Dataflow.merge(all, read(option, field));
                }
                yield all;
            }
            default -> new Val.Field(base, field);
        };
    }

    private SortedSet<Source> sources(SortedSet<Source> sources) {
        TreeSet<Source> rewritten = new TreeSet<>();
        for (Source source : sources) {
            switch (source) {
                case Source.Param param when param.index() < args.size() -> rewritten.addAll(args.get(param.index()).sources());
                case Source.This ignored when receiver.isPresent() -> rewritten.addAll(receiver.get().sources());
                case Source.Path path when root(path.root()).isPresent() -> {
                    Val chain = root(path.root()).get();
                    for (FieldRef field : path.fields()) {
                        chain = new Val.Field(chain, field);
                    }
                    Optional<Source> rebased = Val.path(chain);
                    if (rebased.isPresent()) {
                        rewritten.add(path.cut() && rebased.get() instanceof Source.Path rebasedPath
                                ? new Source.Path(rebasedPath.root(), rebasedPath.fields(), true)
                                : rebased.get());
                    } else {
                        rewritten.addAll(chain.sources());
                    }
                }
                case Source.Result result when across.isPresent() && tracked.test(result.method()) && !result.through().contains(across.get()) ->
                        rewritten.add(new Source.Result(result.method(), result.site(), crossed(result.through())));
                // A field of such a result (findById(id).secret, made opaque round a recursion cycle) crosses it too.
                case Source.Path path when path.root() instanceof Source.Result result && across.isPresent() && tracked.test(result.method())
                        && !result.through().contains(across.get()) ->
                        rewritten.add(new Source.Path(new Source.Result(result.method(), result.site(), crossed(result.through())), path.fields(),
                                path.cut()));
                default -> rewritten.add(source);
            }
        }
        return rewritten;
    }

    private Optional<Val> root(Source source) {
        return switch (source) {
            case Source.Param param when param.index() < args.size() -> Optional.of(args.get(param.index()));
            case Source.This ignored -> receiver;
            default -> Optional.empty();
        };
    }
}
