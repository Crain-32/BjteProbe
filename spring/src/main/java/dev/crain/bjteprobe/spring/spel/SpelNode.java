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

    record BooleanLiteral(boolean value, String text, Span span) implements SpelNode {
    }

    /** {@code null}; also the empty operand Spring reads before a leading {@code ?:}, {@code ?} or {@code =}, with no text. */
    record NullLiteral(String text, Span span) implements SpelNode {
    }

    /** A property or field of the current object (the evaluation root at the start of a chain). */
    record Property(String name, boolean nullSafe, Span span) implements SpelNode {
    }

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

    record InlineList(List<SpelNode> elements, Span span) implements SpelNode {
        public InlineList {
            elements = List.copyOf(elements);
        }
    }

    record InlineMap(List<Entry> entries, Span span) implements SpelNode {
        public InlineMap {
            entries = List.copyOf(entries);
        }
    }

    record Entry(SpelNode key, SpelNode value) {
    }

    /** {@code [index]}, or {@code ?.[index]} (Framework 6.2 and later). */
    record Indexer(SpelNode index, boolean nullSafe, Span span) implements SpelNode {
    }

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

    enum UnaryOp { NOT, PLUS, MINUS }

    record Unary(UnaryOp op, SpelNode operand, Span span) implements SpelNode {
    }

    /** {@code ++x}, {@code x++}, {@code --x}, {@code x--}. */
    record IncDec(boolean increment, boolean prefix, SpelNode operand, Span span) implements SpelNode {
    }

    enum BinaryOp {
        OR, AND, EQ, NE, LT, LE, GT, GE, INSTANCEOF, MATCHES, BETWEEN, ADD, SUBTRACT, MULTIPLY, DIVIDE, MODULUS, POWER
    }

    record Binary(BinaryOp op, SpelNode left, SpelNode right, Span span) implements SpelNode {
    }

    record Ternary(SpelNode condition, SpelNode ifTrue, SpelNode ifFalse, Span span) implements SpelNode {
    }

    /** {@code value ?: ifEmpty}: {@code value} unless it is null or the empty string. */
    record Elvis(SpelNode value, SpelNode ifEmpty, Span span) implements SpelNode {
    }

    record Assign(SpelNode target, SpelNode value, Span span) implements SpelNode {
    }
}
