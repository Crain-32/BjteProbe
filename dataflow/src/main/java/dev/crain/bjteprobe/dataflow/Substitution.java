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

    Substitution(Optional<Val> receiver, List<Val> args, Calls calls) {
        this.receiver = receiver;
        this.args = List.copyOf(args);
        this.calls = calls;
    }

    Val apply(Val value) {
        return Vals.transform(value, node -> switch (node) {
            case Val.Param param -> param.index() < args.size() ? args.get(param.index()) : node;
            case Val.This ignored -> receiver.orElse(node);
            case Val.Field field -> read(field.base(), field.field());
            case Val.Opaque opaque -> new Val.Opaque(opaque.why(), sources(opaque.sources()));
            case Val.Cut cut -> new Val.Cut(cut.reason(), sources(cut.sources()));
            default -> node;
        });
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
