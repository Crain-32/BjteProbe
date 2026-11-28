package dev.crain.bjteprobe.dataflow;

import java.util.List;
import java.util.TreeSet;

/**
 * JVM arithmetic on constants (int and long, the conversions between them, and {@code lcmp}), so masks, flags and
 * computed indices stay constant. Anything else is {@link Val.Opaque} with its inputs' sources.
 */
final class Operators {
    private Operators() {
    }

    static Val apply(String operator, List<Val> inputs) {
        Val folded = fold(operator, inputs);
        if (folded != null) {
            return folded;
        }
        TreeSet<Source> sources = new TreeSet<>();
        inputs.forEach(input -> sources.addAll(input.sources()));
        return new Val.Opaque(operator, sources);
    }

    private static Val fold(String operator, List<Val> inputs) {
        Number[] numbers = new Number[inputs.size()];
        for (int i = 0; i < inputs.size(); i++) {
            if (!(inputs.get(i) instanceof Val.Const constant && constant.value() instanceof Number number)
                    || constant.value() instanceof Float || constant.value() instanceof Double) {
                return null;
            }
            numbers[i] = number;
        }
        if (numbers.length == 1) {
            return unary(operator, numbers[0]);
        }
        if (operator.startsWith("i")) {
            Integer result = intOp(operator.substring(1), numbers[0].intValue(), numbers[1].intValue());
            return result == null ? null : Val.Const.of(result);
        }
        if (operator.equals("lcmp")) {
            return Val.Const.of(Long.compare(numbers[0].longValue(), numbers[1].longValue()));
        }
        if (operator.startsWith("l")) {
            Long result = longOp(operator.substring(1), numbers[0].longValue(), numbers[1].longValue());
            return result == null ? null : new Val.Const(result, dev.crain.bjteprobe.code.JvmType.LONG);
        }
        return null;
    }

    private static Val unary(String operator, Number value) {
        return switch (operator) {
            case "ineg" -> Val.Const.of(-value.intValue());
            case "lneg" -> new Val.Const(-value.longValue(), dev.crain.bjteprobe.code.JvmType.LONG);
            case "i2l" -> new Val.Const((long) value.intValue(), dev.crain.bjteprobe.code.JvmType.LONG);
            case "l2i" -> Val.Const.of((int) value.longValue());
            case "i2b" -> Val.Const.of((int) (byte) value.intValue());
            case "i2c" -> Val.Const.of((int) (char) value.intValue());
            case "i2s" -> Val.Const.of((int) (short) value.intValue());
            default -> null;
        };
    }

    private static Integer intOp(String operator, int a, int b) {
        return switch (operator) {
            case "add" -> a + b;
            case "sub" -> a - b;
            case "mul" -> a * b;
            case "div" -> b == 0 ? null : a / b;
            case "rem" -> b == 0 ? null : a % b;
            case "and" -> a & b;
            case "or" -> a | b;
            case "xor" -> a ^ b;
            case "shl" -> a << b;
            case "shr" -> a >> b;
            case "ushr" -> a >>> b;
            default -> null;
        };
    }

    private static Long longOp(String operator, long a, long b) {
        return switch (operator) {
            case "add" -> a + b;
            case "sub" -> a - b;
            case "mul" -> a * b;
            case "div" -> b == 0 ? null : a / b;
            case "rem" -> b == 0 ? null : a % b;
            case "and" -> a & b;
            case "or" -> a | b;
            case "xor" -> a ^ b;
            case "shl" -> a << b;
            case "shr" -> a >> b;
            case "ushr" -> a >>> b;
            default -> null;
        };
    }
}
