package dev.crain.bjteprobe.spring.spel;

import dev.crain.bjteprobe.query.syntax.Span;
import java.util.List;
import java.util.Optional;

/**
 * A SpEL syntax tree. Every node keeps its span in the text it was parsed from; parentheses leave no node, and
 * operators written as words ({@code and}, {@code gt}) are the same nodes as their symbols. {@link SpelPrinter}
 * writes a tree back as text that parses to the same tree.
 */
public sealed interface SpelNode {
    Span span();

    /** An {@link Integer}, {@link Long}, {@link Float} or {@link Double}, as written ({@code 0x2A}, {@code 4.2f}). */
    record NumberLiteral(Number value, String text, Span span) implements SpelNode {
    }

    /** {@code text} is the literal as written, quotes included. */
    record StringLiteral(String value, String text, Span span) implements SpelNode {
    }

    /** {@code true} or {@code false}, in any case; {@code text} is as written. */
    record BooleanLiteral(boolean value, String text, Span span) implements SpelNode {
    }

    /** {@code null}; also the empty operand Spring reads before a leading {@code ?:}, {@code ?} or {@code =}, with no text. */
    record NullLiteral(String text, Span span) implements SpelNode {
    }

    /** A property or field of the current object (the evaluation root at the start of a chain). */
    record Property(String name, boolean nullSafe, Span span) implements SpelNode {
    }

    /** A method called on the current object: {@code name(args)}, or {@code ?.name(args)} when null-safe. */
    record MethodCall(String name, List<SpelNode> args, boolean nullSafe, Span span) implements SpelNode {
        public MethodCall {
            args = List.copyOf(args);
        }
    }

    /** {@code #name}, including {@code #root} and {@code #this}. */
    record Variable(String name, Span span) implements SpelNode {
    }

    /** {@code #name(args)}: a registered function. */
    record FunctionCall(String name, List<SpelNode> args, Span span) implements SpelNode {
        public FunctionCall {
            args = List.copyOf(args);
        }
    }

    /** {@code @name}, or {@code &name} for the factory bean itself; quoted names ({@code @'a.b'}) are unquoted. */
    record BeanRef(String name, boolean factory, Span span) implements SpelNode {
    }

    /** {@code T(java.lang.String)}, {@code T(int[])}. */
    record TypeRef(String type, int dimensions, Span span) implements SpelNode {
    }

    /** {@code new a.B(args)}. */
    record Constructor(String type, List<SpelNode> args, Span span) implements SpelNode {
        public Constructor {
            args = List.copyOf(args);
        }
    }

    /** {@code new int[2][]} or {@code new int[]{1, 2}}: a dimension may be left empty. */
    record ArrayConstructor(String type, List<Optional<SpelNode>> dimensions, Optional<SpelNode> initializer, Span span) implements SpelNode {
        public ArrayConstructor {
            dimensions = List.copyOf(dimensions);
        }
    }

    /** {@code {a, b}}; {@code {}} is an empty list. */
    record InlineList(List<SpelNode> elements, Span span) implements SpelNode {
        public InlineList {
            elements = List.copyOf(elements);
        }
    }

    /** {@code {k: v, ...}}; {@code {:}} is an empty map. */
    record InlineMap(List<Entry> entries, Span span) implements SpelNode {
        public InlineMap {
            entries = List.copyOf(entries);
        }
    }

    /** One {@code key: value} pair of an {@link InlineMap}. */
    record Entry(SpelNode key, SpelNode value) {
    }

    /** {@code [index]}, or {@code ?.[index]} (Framework 6.2 and later). */
    record Indexer(SpelNode index, boolean nullSafe, Span span) implements SpelNode {
    }

    /** Which matching elements a {@link Selection} keeps. */
    enum Select { ALL, FIRST, LAST }

    /** {@code .?[criteria]} (all), {@code .^[criteria]} (first) or {@code .$[criteria]} (last). */
    record Selection(Select kind, SpelNode criteria, boolean nullSafe, Span span) implements SpelNode {
    }

    /** {@code .![expression]}. */
    record Projection(SpelNode expression, boolean nullSafe, Span span) implements SpelNode {
    }

    /** A start and the steps that navigate from it: {@code a.b[0].c()}. */
    record Chain(SpelNode start, List<SpelNode> steps, Span span) implements SpelNode {
        public Chain {
            steps = List.copyOf(steps);
        }
    }

    /** {@code !} (or {@code not}), {@code +} and {@code -} before an operand. */
    enum UnaryOp { NOT, PLUS, MINUS }

    /** {@code op operand}. */
    record Unary(UnaryOp op, SpelNode operand, Span span) implements SpelNode {
    }

    /** {@code ++x}, {@code x++}, {@code --x}, {@code x--}. */
    record IncDec(boolean increment, boolean prefix, SpelNode operand, Span span) implements SpelNode {
    }

    /** The binary operators; one written as a word ({@code gt}, {@code and}) is the same as its symbol. */
    enum BinaryOp {
        OR, AND, EQ, NE, LT, LE, GT, GE, INSTANCEOF, MATCHES, BETWEEN, ADD, SUBTRACT, MULTIPLY, DIVIDE, MODULUS, POWER
    }

    /** {@code left op right}. */
    record Binary(BinaryOp op, SpelNode left, SpelNode right, Span span) implements SpelNode {
    }

    /** {@code condition ? ifTrue : ifFalse}. */
    record Ternary(SpelNode condition, SpelNode ifTrue, SpelNode ifFalse, Span span) implements SpelNode {
    }

    /** {@code value ?: ifEmpty}: {@code value} unless it is null or the empty string. */
    record Elvis(SpelNode value, SpelNode ifEmpty, Span span) implements SpelNode {
    }

    /** {@code target = value}. */
    record Assign(SpelNode target, SpelNode value, Span span) implements SpelNode {
    }
}
