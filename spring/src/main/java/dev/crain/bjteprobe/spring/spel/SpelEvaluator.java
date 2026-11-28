package dev.crain.bjteprobe.spring.spel;

import dev.crain.bjteprobe.query.syntax.Span;
import dev.crain.bjteprobe.spring.spel.SpelNode.ArrayConstructor;
import dev.crain.bjteprobe.spring.spel.SpelNode.Assign;
import dev.crain.bjteprobe.spring.spel.SpelNode.BeanRef;
import dev.crain.bjteprobe.spring.spel.SpelNode.Binary;
import dev.crain.bjteprobe.spring.spel.SpelNode.BinaryOp;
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
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Evaluates the part of SpEL whose value doesn't depend on the running application, with Spring's semantics, and
 * says why for the rest. It sees no placeholders: Spring resolves them before it parses the template.
 *
 * <p>Evaluated:
 * <ul>
 *   <li>literals (int, long, hex, real, float, string, boolean, null), inline lists and maps of evaluated values;</li>
 *   <li>{@code + - * / % ^} on numbers, promoted as {@code OpPlus} and its siblings do (int, long, float, double;
 *       integer division by zero fails), {@code +} as string concatenation when either side is a string, and unary
 *       {@code + -};</li>
 *   <li>{@code == != < <= > >=} (and {@code eq ne lt le gt ge}) as {@code Operator.equalityCheck} and
 *       {@code StandardTypeComparator} decide, and {@code between};</li>
 *   <li>{@code and or not} ({@code && || !}), short-circuit, with Spring's conversion to boolean (a string
 *       {@code true/on/yes/1} or {@code false/off/no/0}, in any case);</li>
 *   <li>the ternary {@code ? :} and Elvis {@code ?:} (null and the empty string fall back);</li>
 *   <li>on a string: {@code equals}, {@code equalsIgnoreCase}, {@code isEmpty}, {@code length}, {@code contains},
 *       {@code startsWith}, {@code endsWith} and {@code trim}, all pure.</li>
 * </ul>
 *
 * <p>UNKNOWN, with the reason: bean references ({@code @x}, {@code &x}), properties and methods of the evaluation
 * root (beans, {@code environment}, {@code systemProperties}), variables and functions ({@code #x}, {@code #root}),
 * other methods, types ({@code T(...)}) and constructors ({@code new}), indexing, selection and projection,
 * {@code instanceof}, {@code matches} (a regular expression is not evaluated here), assignment and
 * {@code ++}/{@code --}.
 *
 * <p>Where an operand is UNKNOWN, {@code and}/{@code or} still decide when the other side does ({@code false and x}
 * is false, and so is {@code x and false}: whatever {@code x} gives, the result is false or Spring fails), and a
 * ternary with an UNKNOWN condition decides when both branches give the same value.
 */
public final class SpelEvaluator {
    private static final Set<String> TRUE_WORDS = Set.of("true", "on", "yes", "1");
    private static final Set<String> FALSE_WORDS = Set.of("false", "off", "no", "0");

    private SpelEvaluator() {
    }

    /** What evaluating a node gives. */
    public sealed interface Outcome permits Known, Unknown, Fails {
    }

    /** A value Spring would compute in every run: a number, string, boolean, list, map, or null. */
    public record Known(Object value) implements Outcome {
    }

    /** A value only the running application has; {@code at} is the part that needs it. */
    public record Unknown(String why, Span at) implements Outcome {
    }

    /** Spring would throw evaluating this. */
    public record Fails(String why, Span at) implements Outcome {
    }

    /** A template's value: its expression's for a single {@code #{...}}, else the concatenation of its parts. */
    public static Outcome evaluate(SpelTemplate.Parsed template) {
        if (template.single().isPresent()) {
            return evaluate(template.single().get());
        }
        StringBuilder out = new StringBuilder();
        for (SpelTemplate.Part part : template.parts()) {
            switch (part) {
                case SpelTemplate.Literal literal -> out.append(literal.text());
                case SpelTemplate.Expression expression -> {
                    Outcome outcome = evaluate(expression.root());
                    if (!(outcome instanceof Known(Object value))) {
                        return outcome;
                    }
                    // CompositeStringExpression appends each part converted to a string, and nothing for null.
                    if (value != null) {
                        out.append(string(value));
                    }
                }
            }
        }
        return new Known(out.toString());
    }

    public static Outcome evaluate(SpelNode node) {
        return switch (node) {
            case NumberLiteral number -> new Known(number.value());
            case StringLiteral string -> new Known(string.value());
            case BooleanLiteral bool -> new Known(bool.value());
            case NullLiteral ignored -> new Known(null);
            case InlineList list -> list(list);
            case InlineMap map -> map(map);
            case Unary unary -> unary(unary);
            case Binary binary -> binary(binary);
            case Ternary ternary -> ternary(ternary);
            case Elvis elvis -> elvis(elvis);
            case Chain chain -> chain(chain);
            case Property property -> new Unknown(property.name() + " is a bean or a property of the evaluation context, which the running"
                    + " application has", property.span());
            case MethodCall call -> new Unknown(call.name() + "(...) is a method of the evaluation context, which the running application has",
                    call.span());
            case Variable variable -> new Unknown("#" + variable.name() + " is a variable the running application sets", variable.span());
            case FunctionCall call -> new Unknown("#" + call.name() + "(...) is a function the running application registers", call.span());
            case BeanRef bean -> new Unknown((bean.factory() ? "&" : "@") + bean.name() + " is a bean, which the running application has",
                    bean.span());
            case TypeRef type -> new Unknown("T(" + type.type() + ") reaches into a class, which isn't evaluated", type.span());
            case Constructor constructor -> new Unknown("new " + constructor.type() + "(...) isn't evaluated", constructor.span());
            case ArrayConstructor array -> new Unknown("new " + array.type() + "[] isn't evaluated", array.span());
            case Indexer indexer -> new Unknown("Indexing isn't evaluated", indexer.span());
            case Selection selection -> new Unknown("Selection isn't evaluated", selection.span());
            case Projection projection -> new Unknown("Projection isn't evaluated", projection.span());
            case Assign assign -> new Unknown("Assignment isn't evaluated", assign.span());
            case IncDec incDec -> new Unknown((incDec.increment() ? "++" : "--") + " isn't evaluated", incDec.span());
        };
    }

    private static Outcome list(InlineList list) {
        List<Object> values = new ArrayList<>();
        for (SpelNode element : list.elements()) {
            Outcome outcome = evaluate(element);
            if (!(outcome instanceof Known(Object value))) {
                return outcome;
            }
            values.add(value);
        }
        return new Known(Collections.unmodifiableList(values));
    }

    /** A key written as a bare name is that name, as InlineMap reads it. */
    private static Outcome map(InlineMap map) {
        Map<Object, Object> values = new LinkedHashMap<>();
        for (SpelNode.Entry entry : map.entries()) {
            Outcome key = entry.key() instanceof Property property && !property.nullSafe() ? new Known(property.name()) : evaluate(entry.key());
            if (!(key instanceof Known(Object k))) {
                return key;
            }
            Outcome value = evaluate(entry.value());
            if (!(value instanceof Known(Object v))) {
                return value;
            }
            values.put(k, v);
        }
        return new Known(Collections.unmodifiableMap(values));
    }

    private static Outcome unary(Unary unary) {
        Outcome operand = evaluate(unary.operand());
        if (!(operand instanceof Known(Object value))) {
            return operand;
        }
        return switch (unary.op()) {
            case NOT -> {
                Outcome bool = bool(value, unary.operand().span());
                yield bool instanceof Known(Object b) ? new Known(!(Boolean) b) : bool;
            }
            case PLUS -> value instanceof Number ? operand : new Fails("Unary + needs a number, not " + describe(value), unary.span());
            case MINUS -> switch (value) {
                case Integer i -> new Known(-i);
                case Long l -> new Known(-l);
                case Float f -> new Known(-f);
                case Double d -> new Known(-d);
                default -> new Fails("Unary - needs a number, not " + describe(value), unary.span());
            };
        };
    }

    private static Outcome binary(Binary binary) {
        BinaryOp op = binary.op();
        if (op == BinaryOp.AND || op == BinaryOp.OR) {
            return logical(binary);
        }
        if (op == BinaryOp.INSTANCEOF) {
            return new Unknown("instanceof isn't evaluated", binary.span());
        }
        if (op == BinaryOp.MATCHES) {
            return new Unknown("matches (a regular expression) isn't evaluated", binary.span());
        }
        Outcome left = evaluate(binary.left());
        if (!(left instanceof Known(Object l))) {
            return left;
        }
        Outcome right = evaluate(binary.right());
        if (!(right instanceof Known(Object r))) {
            return right;
        }
        Span at = binary.span();
        return switch (op) {
            case EQ -> new Known(equal(l, r));
            case NE -> new Known(!equal(l, r));
            case LT, LE, GT, GE -> {
                Integer order = compare(l, r);
                if (order == null) {
                    yield new Fails("Spring can't compare " + describe(l) + " with " + describe(r), at);
                }
                yield new Known(switch (op) {
                    case LT -> order < 0;
                    case LE -> order <= 0;
                    case GT -> order > 0;
                    default -> order >= 0;
                });
            }
            case BETWEEN -> {
                if (!(r instanceof List<?> range) || range.size() != 2) {
                    yield new Fails("between needs a list of two values on its right", binary.right().span());
                }
                Integer low = compare(l, range.get(0));
                Integer high = compare(l, range.get(1));
                yield low == null || high == null
                        ? new Fails("Spring can't compare " + describe(l) + " with the bounds of between", at)
                        : new Known(low >= 0 && high <= 0);
            }
            case ADD -> add(l, r, at);
            case SUBTRACT, MULTIPLY, DIVIDE, MODULUS, POWER -> arithmetic(op, l, r, at);
            default -> throw new IllegalStateException(op.name());
        };
    }

    /** {@code and}/{@code or}: left first, short-circuit; an UNKNOWN side gives way to a deciding one. */
    private static Outcome logical(Binary binary) {
        boolean and = binary.op() == BinaryOp.AND;
        Outcome left = condition(binary.left());
        if (left instanceof Known(Object l) && (Boolean) l != and) {
            return left;
        }
        if (left instanceof Fails) {
            return left;
        }
        Outcome right = condition(binary.right());
        if (left instanceof Known) {
            return right;
        }
        // The left side is UNKNOWN: a right side that decides alone decides, otherwise the left's reason stands (a
        // right side that fails may never run, if the left decides first).
        if (right instanceof Known(Object r) && (Boolean) r != and) {
            return right;
        }
        return left;
    }

    /** An operand read as a boolean, as Spring converts it. */
    private static Outcome condition(SpelNode node) {
        Outcome outcome = evaluate(node);
        return outcome instanceof Known(Object value) ? bool(value, node.span()) : outcome;
    }

    private static Outcome ternary(Ternary ternary) {
        Outcome condition = condition(ternary.condition());
        if (condition instanceof Known(Object c)) {
            return evaluate((Boolean) c ? ternary.ifTrue() : ternary.ifFalse());
        }
        if (condition instanceof Fails) {
            return condition;
        }
        Outcome ifTrue = evaluate(ternary.ifTrue());
        Outcome ifFalse = evaluate(ternary.ifFalse());
        if (ifTrue instanceof Known(Object a) && ifFalse instanceof Known(Object b) && Objects.equals(a, b)) {
            return ifTrue;
        }
        return condition;
    }

    private static Outcome elvis(Elvis elvis) {
        Outcome value = evaluate(elvis.value());
        if (value instanceof Known(Object v) && (v == null || "".equals(v))) {
            return evaluate(elvis.ifEmpty());
        }
        return value;
    }

    /** A chain is evaluated only when it starts with a known string and calls the pure string methods on it. */
    private static Outcome chain(Chain chain) {
        Outcome current = evaluate(chain.start());
        for (SpelNode step : chain.steps()) {
            if (!(current instanceof Known(Object receiver))) {
                return current;
            }
            if (!(step instanceof MethodCall call)) {
                return new Unknown(switch (step) {
                    case Property property -> "." + property.name() + " (a property) isn't evaluated";
                    case Indexer ignored -> "Indexing isn't evaluated";
                    case Selection ignored -> "Selection isn't evaluated";
                    case Projection ignored -> "Projection isn't evaluated";
                    default -> SpelPrinter.print(step) + " isn't evaluated";
                }, step.span());
            }
            if (receiver == null) {
                if (call.nullSafe()) {
                    return new Known(null);
                }
                return new Fails("Spring can't call " + call.name() + "(...) on null", call.span());
            }
            List<Object> args = new ArrayList<>();
            for (SpelNode arg : call.args()) {
                Outcome outcome = evaluate(arg);
                if (!(outcome instanceof Known(Object value))) {
                    return outcome;
                }
                args.add(value);
            }
            current = stringMethod(receiver, call, args);
        }
        return current;
    }

    private static Outcome stringMethod(Object receiver, MethodCall call, List<Object> args) {
        if (receiver instanceof String string) {
            Object result = switch (call.name() + "/" + args.size()) {
                case "equals/1" -> string.equals(args.getFirst());
                case "equalsIgnoreCase/1" -> args.getFirst() == null || args.getFirst() instanceof String
                        ? (Object) string.equalsIgnoreCase((String) args.getFirst()) : null;
                case "isEmpty/0" -> string.isEmpty();
                case "length/0" -> string.length();
                case "trim/0" -> string.trim();
                case "contains/1" -> args.getFirst() instanceof String other ? (Object) string.contains(other) : null;
                case "startsWith/1" -> args.getFirst() instanceof String other ? (Object) string.startsWith(other) : null;
                case "endsWith/1" -> args.getFirst() instanceof String other ? (Object) string.endsWith(other) : null;
                default -> null;
            };
            if (result != null) {
                return new Known(result);
            }
        }
        return new Unknown(call.name() + "(...) on " + describe(receiver) + " isn't evaluated", call.span());
    }

    /** Spring's conversion to Boolean: a Boolean, or a string StringToBooleanConverter accepts. */
    private static Outcome bool(Object value, Span at) {
        if (value instanceof Boolean) {
            return new Known(value);
        }
        if (value instanceof String string) {
            String word = string.strip().toLowerCase(Locale.ROOT);
            if (TRUE_WORDS.contains(word)) {
                return new Known(true);
            }
            if (FALSE_WORDS.contains(word)) {
                return new Known(false);
            }
            return new Fails(word.isEmpty() ? "An empty string is not a boolean" : "'" + string + "' is not a boolean", at);
        }
        if (value == null) {
            return new Fails("null is not a boolean", at);
        }
        return new Unknown("Whether Spring converts " + describe(value) + " to a boolean isn't evaluated", at);
    }

    /** {@code Operator.equalityCheck}: numbers by value across types, strings and booleans by value, else equals. */
    private static boolean equal(Object left, Object right) {
        if (left instanceof Number l && right instanceof Number r) {
            return compareNumbers(l, r) == 0;
        }
        if (left instanceof Boolean && right instanceof Boolean || left instanceof String && right instanceof String) {
            return left.equals(right);
        }
        if (Objects.equals(left, right)) {
            return true;
        }
        Integer order = left == null || right == null ? null : compare(left, right);
        return order != null && order == 0;
    }

    /** {@code StandardTypeComparator.compare}: null first, numbers by value, else comparables of one class; null if Spring fails. */
    private static Integer compare(Object left, Object right) {
        if (left == null) {
            return right == null ? 0 : -1;
        }
        if (right == null) {
            return 1;
        }
        if (left instanceof Number l && right instanceof Number r) {
            return compareNumbers(l, r);
        }
        if (left instanceof String l && right instanceof String r) {
            return l.compareTo(r);
        }
        if (left instanceof Boolean l && right instanceof Boolean r) {
            return l.compareTo(r);
        }
        return null;
    }

    private static int compareNumbers(Number left, Number right) {
        if (left instanceof Double || right instanceof Double) {
            return Double.compare(left.doubleValue(), right.doubleValue());
        }
        if (left instanceof Float || right instanceof Float) {
            return Float.compare(left.floatValue(), right.floatValue());
        }
        if (left instanceof Long || right instanceof Long) {
            return Long.compare(left.longValue(), right.longValue());
        }
        return Integer.compare(left.intValue(), right.intValue());
    }

    /** {@code OpPlus}: numbers promoted; a string on either side concatenates the other converted to a string. */
    private static Outcome add(Object left, Object right, Span at) {
        if (left instanceof Number l && right instanceof Number r) {
            return arithmetic(BinaryOp.ADD, l, r, at);
        }
        if (left instanceof String l) {
            return new Known(l + (right == null ? "null" : string(right)));
        }
        if (right instanceof String r) {
            return new Known((left == null ? "null" : string(left)) + r);
        }
        return new Fails("Spring has no + for " + describe(left) + " and " + describe(right), at);
    }

    private static Outcome arithmetic(BinaryOp op, Object left, Object right, Span at) {
        if (!(left instanceof Number l) || !(right instanceof Number r)) {
            if (op == BinaryOp.SUBTRACT && left instanceof String || op == BinaryOp.MULTIPLY && left instanceof String) {
                return new Unknown("Spring's " + SpelPrinter.symbol(op) + " on a string isn't evaluated", at);
            }
            return new Fails("Spring has no " + SpelPrinter.symbol(op) + " for " + describe(left) + " and " + describe(right), at);
        }
        if (op == BinaryOp.POWER) {
            return power(l, r);
        }
        if (l instanceof Double || r instanceof Double) {
            double a = l.doubleValue();
            double b = r.doubleValue();
            return new Known(switch (op) {
                case ADD -> a + b;
                case SUBTRACT -> a - b;
                case MULTIPLY -> a * b;
                case DIVIDE -> a / b;
                default -> a % b;
            });
        }
        if (l instanceof Float || r instanceof Float) {
            float a = l.floatValue();
            float b = r.floatValue();
            return new Known(switch (op) {
                case ADD -> a + b;
                case SUBTRACT -> a - b;
                case MULTIPLY -> a * b;
                case DIVIDE -> a / b;
                default -> a % b;
            });
        }
        if ((op == BinaryOp.DIVIDE || op == BinaryOp.MODULUS) && r.longValue() == 0) {
            return new Fails("Division by zero", at);
        }
        if (l instanceof Long || r instanceof Long) {
            long a = l.longValue();
            long b = r.longValue();
            return new Known(switch (op) {
                case ADD -> a + b;
                case SUBTRACT -> a - b;
                case MULTIPLY -> a * b;
                case DIVIDE -> a / b;
                default -> a % b;
            });
        }
        int a = l.intValue();
        int b = r.intValue();
        return new Known(switch (op) {
            case ADD -> a + b;
            case SUBTRACT -> a - b;
            case MULTIPLY -> a * b;
            case DIVIDE -> a / b;
            default -> a % b;
        });
    }

    /** {@code OperatorPower}: double or float when either is, else Math.pow narrowed to int, or long when it is too big. */
    private static Outcome power(Number left, Number right) {
        if (left instanceof Double || right instanceof Double) {
            return new Known(Math.pow(left.doubleValue(), right.doubleValue()));
        }
        if (left instanceof Float || right instanceof Float) {
            return new Known(Math.pow(left.floatValue(), right.floatValue()));
        }
        double result = Math.pow(left.doubleValue(), right.doubleValue());
        if (result > Integer.MAX_VALUE || left instanceof Long || right instanceof Long) {
            return new Known((long) result);
        }
        return new Known((int) result);
    }

    /** A value as Spring's conversion service writes it as a string: a list joined with commas. */
    public static String string(Object value) {
        return switch (value) {
            case null -> "";
            case List<?> list -> list.stream().map(SpelEvaluator::string).collect(Collectors.joining(","));
            default -> String.valueOf(value);
        };
    }

    private static String describe(Object value) {
        return switch (value) {
            case null -> "null";
            case String string -> "the string '" + string + "'";
            case List<?> ignored -> "a list";
            case Map<?, ?> ignored -> "a map";
            default -> "the " + value.getClass().getSimpleName().toLowerCase(Locale.ROOT) + " " + value;
        };
    }
}
