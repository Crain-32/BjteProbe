package dev.crain.bjteprobe.spring.grammar;

/** Where a value is in building a router function, on either stack. What each state does with a call it doesn't recognise is in {@link RouterGrammar}. */
public enum RouterState {
    /** {@code RouterFunctions.Builder}: from {@code route()}, or a {@code nest}/{@code path} lambda's parameter. */
    BUILDER,
    /** A {@code RouterFunction}: from {@code route(predicate, handler)}, {@code nest(..)}, a builder's {@code build()}. */
    ROUTER
}
