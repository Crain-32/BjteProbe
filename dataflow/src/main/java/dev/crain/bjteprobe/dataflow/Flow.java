package dev.crain.bjteprobe.dataflow;

import dev.crain.bjteprobe.code.ir.Body;
import dev.crain.bjteprobe.code.ir.Var;
import dev.crain.bjteprobe.core.Diagnostic;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.SortedMap;
import java.util.SortedSet;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * What one method does, as far as its own code shows: the value of every variable at the fixpoint, what it returns,
 * the calls it makes and the fields it writes, on the paths that can run. {@code reachable} are the blocks that can
 * run given the parameter values the analysis started from (constant branches prune the rest). {@code escapes} are the
 * values it let escape to code that may write into them ({@link Escapes}), in its own terms.
 */
public record Flow(Body body, SortedMap<Var, Val> values, Optional<Val> returned, List<CallFact> calls, List<FieldWrite> writes,
        SortedMap<Site, SortedMap<String, Val>> objects, SortedSet<Integer> reachable, List<Diagnostic> diagnostics,
        List<CallEffect.Escape> escapes) {
    public Flow {
        escapes = List.copyOf(escapes);
        values = Collections.unmodifiableSortedMap(new TreeMap<>(values));
        objects = Collections.unmodifiableSortedMap(new TreeMap<>(objects));
        calls = List.copyOf(calls);
        writes = List.copyOf(writes);
        reachable = Collections.unmodifiableSortedSet(new TreeSet<>(reachable));
        diagnostics = List.copyOf(diagnostics);
    }

    public Flow(Body body, SortedMap<Var, Val> values, Optional<Val> returned, List<CallFact> calls, List<FieldWrite> writes,
            SortedMap<Site, SortedMap<String, Val>> objects, SortedSet<Integer> reachable, List<Diagnostic> diagnostics) {
        this(body, values, returned, calls, writes, objects, reachable, diagnostics, List.of());
    }

    public Optional<Val> value(Var var) {
        return Optional.ofNullable(values.get(var));
    }

    /** What this method stored (directly, or through the calls it made) in {@code field} of an object it allocated. */
    public Optional<Val> fieldOf(Val object, String field) {
        return object instanceof Val.Obj obj ? Optional.ofNullable(objects.getOrDefault(obj.site(), new TreeMap<>()).get(field)) : Optional.empty();
    }

    /** Calls to methods with this name, in the order they appear. */
    public List<CallFact> callsTo(String methodName) {
        return calls.stream().filter(call -> call.invocation().method().name().equals(methodName)).toList();
    }

    /** A deterministic text form for golden files: calls, writes and the return value. */
    public String render() {
        StringBuilder out = new StringBuilder();
        out.append(body.method().render()).append('\n');
        for (CallFact call : calls) {
            out.append("  call ").append(at(call.invocation().site())).append(call.invocation().render()).append('\n');
        }
        for (FieldWrite write : writes) {
            out.append("  write ").append(at(write.site())).append(write.render()).append('\n');
        }
        returned.ifPresent(value -> out.append("  returns ").append(value.render()).append('\n'));
        diagnostics.forEach(diagnostic -> out.append("  ! ").append(diagnostic.render()).append('\n'));
        return out.toString();
    }

    private static String at(Site site) {
        return site.line() > 0 ? "L" + site.line() + " " : "";
    }
}
