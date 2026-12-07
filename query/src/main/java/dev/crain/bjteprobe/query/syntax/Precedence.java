package dev.crain.bjteprobe.query.syntax;

import java.util.Optional;

/**
 * Binary operators by precedence, parsed Pratt-style (precedence climbing) inside a hand-written recursive-descent
 * parser. The language keeps its tokens and nodes; through {@link Grammar} it says which infix operator comes next
 * and how strongly it binds, how to read an operand, and how to build a node.
 *
 * <p>A higher {@link Infix#power() power} binds tighter. {@link Associativity#LEFT} reads {@code a - b - c} as
 * {@code (a - b) - c}; {@link Associativity#RIGHT} reads {@code a ^ b ^ c} as {@code a ^ (b ^ c)};
 * {@link Associativity#NONE} allows one operator of its power in a row, so {@code a < b < c} stops after
 * {@code a < b} and leaves the second {@code <} for the caller to report, as it would any token it didn't expect.
 * The same holds where a lower-power operator intervenes: in {@code a < b and c < d < e} the last {@code <} is left
 * over, not applied to the whole conjunction.
 */
public final class Precedence {
    private Precedence() {
    }

    /** How a run of operators of one power groups: from the left, from the right, or not at all. */
    public enum Associativity { LEFT, RIGHT, NONE }

    /** An infix operator at the parser's position. */
    public record Infix<O>(O operator, int power, Associativity associativity) {
    }

    /** What a language supplies: {@code O} is its operator type, {@code N} its node type. */
    public interface Grammar<O, N> {
        /** The infix operator at the parser's position, without consuming it; empty when none comes next. */
        Optional<Infix<O>> peekInfix();

        /** Consumes the operator {@link #peekInfix} returned, and returns its span. */
        Span consumeInfix();

        /** An operand: whatever binds tighter than every infix operator (prefix operators, primaries, postfixes). */
        N operand();

        /** {@code left operator right}, the operator written at {@code at}. */
        N binary(O operator, Span at, N left, N right);
    }

    /** An expression of operands and every infix operator {@code grammar} offers. */
    public static <O, N> N parse(Grammar<O, N> grammar) {
        return parse(grammar, Integer.MIN_VALUE);
    }

    /** An expression whose infix operators all have a power of at least {@code minPower}. */
    public static <O, N> N parse(Grammar<O, N> grammar, int minPower) {
        N left = grammar.operand();
        // The strongest operator that may follow what has been built: one stronger would have gone into the right
        // operand, so if it is still here a non-associative operator refused it.
        int ceiling = Integer.MAX_VALUE;
        while (true) {
            Optional<Infix<O>> next = grammar.peekInfix();
            if (next.isEmpty() || next.get().power() < minPower || next.get().power() > ceiling) {
                return left;
            }
            Infix<O> infix = next.get();
            Span at = grammar.consumeInfix();
            int power = infix.power();
            N right = parse(grammar, infix.associativity() == Associativity.RIGHT ? power : power + 1);
            left = grammar.binary(infix.operator(), at, left, right);
            ceiling = infix.associativity() == Associativity.LEFT ? power : power - 1;
        }
    }
}
