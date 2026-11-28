package dev.crain.bjteprobe.dataflow;

import java.util.Optional;

/** A call the method makes on some reachable path, with what it returns ({@code void} calls return nothing). */
public record CallFact(Invocation invocation, Optional<Val> result) {
}
