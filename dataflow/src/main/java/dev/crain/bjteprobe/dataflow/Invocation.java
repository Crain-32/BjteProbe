package dev.crain.bjteprobe.dataflow;

import dev.crain.bjteprobe.code.MethodRef;
import dev.crain.bjteprobe.code.ir.Expr;
import java.util.List;
import java.util.Optional;
import java.util.stream.Collectors;

/** A call as the analysis sees it: the method the call site names, and the abstract receiver and arguments. */
public record Invocation(Site site, Expr.InvokeKind kind, MethodRef method, Optional<Val> receiver, List<Val> args) {
    public Invocation {
        args = List.copyOf(args);
    }

    public String render() {
        return receiver.map(value -> value.render() + ".").orElse("") + method.owner().simpleName() + "#" + method.name()
                + args.stream().map(Val::render).collect(Collectors.joining(", ", "(", ")"));
    }
}
