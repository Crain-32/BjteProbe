package dev.crain.bjteprobe.spring.spel;

import dev.crain.bjteprobe.spring.spel.SpelNode.ArrayConstructor;
import dev.crain.bjteprobe.spring.spel.SpelNode.Assign;
import dev.crain.bjteprobe.spring.spel.SpelNode.BeanRef;
import dev.crain.bjteprobe.spring.spel.SpelNode.Binary;
import dev.crain.bjteprobe.spring.spel.SpelNode.BooleanLiteral;
import dev.crain.bjteprobe.spring.spel.SpelNode.Chain;
import dev.crain.bjteprobe.spring.spel.SpelNode.Constructor;
import dev.crain.bjteprobe.spring.spel.SpelNode.Elvis;
import dev.crain.bjteprobe.spring.spel.SpelNode.FunctionCall;
import dev.crain.bjteprobe.spring.spel.SpelNode.IncDec;
import dev.crain.bjteprobe.spring.spel.SpelNode.Indexer;
import dev.crain.bjteprobe.spring.spel.SpelNode.InlineList;
import dev.crain.bjteprobe.spring.spel.SpelNode.InlineMap;
import dev.crain.bjteprobe.spring.spel.SpelNode.MethodCall;
import dev.crain.bjteprobe.spring.spel.SpelNode.NullLiteral;
import dev.crain.bjteprobe.spring.spel.SpelNode.NumberLiteral;
import dev.crain.bjteprobe.spring.spel.SpelNode.Projection;
import dev.crain.bjteprobe.spring.spel.SpelNode.Property;
import dev.crain.bjteprobe.spring.spel.SpelNode.Selection;
import dev.crain.bjteprobe.spring.spel.SpelNode.StringLiteral;
import dev.crain.bjteprobe.spring.spel.SpelNode.Ternary;
import dev.crain.bjteprobe.spring.spel.SpelNode.TypeRef;
import dev.crain.bjteprobe.spring.spel.SpelNode.Unary;
import dev.crain.bjteprobe.spring.spel.SpelNode.Variable;
import java.util.List;
import java.util.stream.Collectors;

/**
 * Writes a SpEL tree back as text that parses to the same tree: literals as they were written, operators by their
 * symbols ({@code and} and {@code or} as words), and parentheses only where precedence needs them.
 */
public final class SpelPrinter {
    /**
     * Loosest first: assignment, ternary and Elvis; or; and; relational; sum; product; power and postfix; unary;
     * primary. A power's operands are unary, so a postfix {@code ++} among them needs parentheses, as Spring reads
     * {@code a++^2} as an error.
     */
    private static final int EXPRESSION = 0;
    private static final int OR = 1;
    private static final int POSTFIX = 6;
    private static final int UNARY = 7;
    private static final int PRIMARY = 8;

    private SpelPrinter() {
    }

    public static String print(SpelNode node) {
        return print(node, EXPRESSION);
    }

    /** {@code node}, in parentheses if it binds more loosely than {@code context} allows. */
    private static String print(SpelNode node, int context) {
        String text = bare(node);
        return level(node) < context ? "(" + text + ")" : text;
    }

    private static int level(SpelNode node) {
        return switch (node) {
            case Assign ignored -> EXPRESSION;
            case Ternary ignored -> EXPRESSION;
            case Elvis ignored -> EXPRESSION;
            case Binary binary -> power(binary.op());
            case Unary ignored -> UNARY;
            case IncDec incDec -> incDec.prefix() ? UNARY : POSTFIX;
            default -> PRIMARY;
        };
    }

    static int power(SpelNode.BinaryOp op) {
        return switch (op) {
            case OR -> 1;
            case AND -> 2;
            case EQ, NE, LT, LE, GT, GE, INSTANCEOF, MATCHES, BETWEEN -> 3;
            case ADD, SUBTRACT -> 4;
            case MULTIPLY, DIVIDE, MODULUS -> 5;
            case POWER -> 6;
        };
    }

    private static boolean leftAssociative(SpelNode.BinaryOp op) {
        return switch (op) {
            case OR, AND, ADD, SUBTRACT, MULTIPLY, DIVIDE, MODULUS -> true;
            default -> false;
        };
    }

    static String symbol(SpelNode.BinaryOp op) {
        return switch (op) {
            case OR -> "or";
            case AND -> "and";
            case EQ -> "==";
            case NE -> "!=";
            case LT -> "<";
            case LE -> "<=";
            case GT -> ">";
            case GE -> ">=";
            case INSTANCEOF -> "instanceof";
            case MATCHES -> "matches";
            case BETWEEN -> "between";
            case ADD -> "+";
            case SUBTRACT -> "-";
            case MULTIPLY -> "*";
            case DIVIDE -> "/";
            case MODULUS -> "%";
            case POWER -> "^";
        };
    }

    private static String bare(SpelNode node) {
        return switch (node) {
            case NumberLiteral number -> number.text();
            case StringLiteral string -> string.text();
            case BooleanLiteral bool -> bool.text();
            case NullLiteral literal -> literal.text();
            case Property property -> property.name();
            case MethodCall call -> call.name() + arguments(call.args());
            case Variable variable -> "#" + variable.name();
            case FunctionCall call -> "#" + call.name() + arguments(call.args());
            case BeanRef bean -> (bean.factory() ? "&" : "@")
                    + (SpelLexer.isIdentifier(bean.name()) ? bean.name() : "'" + bean.name() + "'");
            case TypeRef type -> "T(" + type.type() + "[]".repeat(type.dimensions()) + ")";
            case Constructor constructor -> "new " + constructor.type() + arguments(constructor.args());
            case ArrayConstructor array -> "new " + array.type()
                    + array.dimensions().stream().map(size -> "[" + size.map(SpelPrinter::print).orElse("") + "]").collect(Collectors.joining())
                    + array.initializer().map(SpelPrinter::print).orElse("");
            case InlineList list -> list.elements().stream().map(SpelPrinter::print).collect(Collectors.joining(", ", "{", "}"));
            case InlineMap map -> map.entries().isEmpty() ? "{:}" : map.entries().stream()
                    .map(entry -> print(entry.key()) + ": " + print(entry.value())).collect(Collectors.joining(", ", "{", "}"));
            case Indexer indexer -> (indexer.nullSafe() ? "?." : "") + "[" + print(indexer.index()) + "]";
            case Selection selection -> (selection.nullSafe() ? "?." : "") + switch (selection.kind()) {
                case ALL -> "?[";
                case FIRST -> "^[";
                case LAST -> "$[";
            } + print(selection.criteria()) + "]";
            case Projection projection -> (projection.nullSafe() ? "?." : "") + "![" + print(projection.expression()) + "]";
            case Chain chain -> print(chain.start(), PRIMARY) + chain.steps().stream().map(SpelPrinter::step).collect(Collectors.joining());
            case Unary unary -> switch (unary.op()) {
                case NOT -> "!";
                case PLUS -> "+";
                case MINUS -> "-";
            } + operand(unary.operand());
            case IncDec incDec -> incDec.prefix()
                    ? (incDec.increment() ? "++" : "--") + operand(incDec.operand())
                    : print(incDec.operand(), UNARY) + (incDec.increment() ? "++" : "--");
            case Binary binary -> {
                int power = power(binary.op());
                boolean left = leftAssociative(binary.op());
                yield print(binary.left(), left ? power : power + 1) + " " + symbol(binary.op()) + " "
                        + print(binary.right(), power + 1);
            }
            case Ternary ternary -> print(ternary.condition(), OR) + " ? " + print(ternary.ifTrue()) + " : " + print(ternary.ifFalse());
            case Elvis elvis -> print(elvis.value(), OR) + " ?: " + print(elvis.ifEmpty());
            case Assign assign -> print(assign.target(), OR) + " = " + print(assign.value(), OR);
        };
    }

    /**
     * The operand of a prefix operator: in parentheses unless it is a primary that can't run into the operator
     * ({@code - -1} must not become {@code --1}, nor {@code ![0]} a projection).
     */
    private static String operand(SpelNode operand) {
        String text = print(operand, UNARY);
        boolean safe = level(operand) == PRIMARY && !startsWithBracket(operand);
        return safe ? text : "(" + bare(operand) + ")";
    }

    private static boolean startsWithBracket(SpelNode node) {
        return switch (node) {
            case Indexer ignored -> true;
            case Selection ignored -> true;
            case Projection ignored -> true;
            case Chain chain -> startsWithBracket(chain.start());
            default -> false;
        };
    }

    /** A navigation step, after the start of a chain. */
    private static String step(SpelNode step) {
        return switch (step) {
            case Property property -> (property.nullSafe() ? "?." : ".") + property.name();
            case MethodCall call -> (call.nullSafe() ? "?." : ".") + call.name() + arguments(call.args());
            case Variable variable -> ".#" + variable.name();
            case FunctionCall call -> ".#" + call.name() + arguments(call.args());
            case Selection selection -> (selection.nullSafe() ? "" : ".") + bare(selection);
            case Projection projection -> (projection.nullSafe() ? "" : ".") + bare(projection);
            default -> bare(step);
        };
    }

    private static String arguments(List<SpelNode> args) {
        return args.stream().map(SpelPrinter::print).collect(Collectors.joining(", ", "(", ")"));
    }
}
