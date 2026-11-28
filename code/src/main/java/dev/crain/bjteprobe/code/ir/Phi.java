package dev.crain.bjteprobe.code.ir;

import java.util.Collections;
import java.util.SortedMap;
import java.util.TreeMap;
import java.util.stream.Collectors;

/** A value that depends on which predecessor block control came from: block id → value. */
public record Phi(Var target, SortedMap<Integer, Var> inputs) {
    public Phi {
        inputs = Collections.unmodifiableSortedMap(new TreeMap<>(inputs));
    }

    public String render() {
        return target + " = phi" + inputs.entrySet().stream().map(entry -> "b" + entry.getKey() + ": " + entry.getValue())
                .collect(Collectors.joining(", ", "(", ")"));
    }
}
