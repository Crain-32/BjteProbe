package dev.crain.bjteprobe.dataflow;

import dev.crain.bjteprobe.core.Tri;
import java.util.List;
import java.util.Optional;

/**
 * Decides a branch from abstract values: TRUE or FALSE when every possibility agrees, UNKNOWN otherwise. A branch
 * with no right operand compares with 0 (ints) or null (references).
 */
final class Conditions {
    private Conditions() {
    }

    static Tri decide(String condition, Val left, Optional<Val> right) {
        Tri result = null;
        for (Val l : options(left)) {
            for (Val r : right.map(Conditions::options).orElse(List.of())) {
                result = combine(result, compare(condition, l, Optional.of(r)));
            }
            if (right.isEmpty()) {
                result = combine(result, compare(condition, l, Optional.empty()));
            }
            if (result == Tri.UNKNOWN) {
                return Tri.UNKNOWN;
            }
        }
        return result == null ? Tri.UNKNOWN : result;
    }

    private static List<Val> options(Val value) {
        return value instanceof Val.OneOf oneOf ? List.copyOf(oneOf.options()) : List.of(value);
    }

    private static Tri combine(Tri sofar, Tri next) {
        return sofar == null || sofar == next ? next : Tri.UNKNOWN;
    }

    private static Tri compare(String condition, Val left, Optional<Val> right) {
        if (right.isEmpty()) {
            if (left instanceof Val.Const constant && constant.value() instanceof Integer number) {
                return ints(condition, number, 0);
            }
            if (left instanceof Val.Const constant && constant.value() == null) {
                return equality(condition, true);
            }
            if (isNonNull(left)) {
                return equality(condition, false);
            }
            return Tri.UNKNOWN;
        }
        Val other = right.get();
        if (left instanceof Val.Const a && other instanceof Val.Const b) {
            if (a.value() instanceof Integer x && b.value() instanceof Integer y) {
                return ints(condition, x, y);
            }
            if (a.value() == null && b.value() == null) {
                return equality(condition, true);
            }
        }
        if (left instanceof Val.Const a && a.value() == null && isNonNull(other)
                || other instanceof Val.Const b && b.value() == null && isNonNull(left)) {
            return equality(condition, false);
        }
        return Tri.UNKNOWN;
    }

    /** Values that are certainly not null: allocations, literals, lambdas, concatenations. */
    private static boolean isNonNull(Val value) {
        return switch (value) {
            case Val.Obj ignored -> true;
            case Val.ArrayOf ignored -> true;
            case Val.Fn ignored -> true;
            case Val.Concat ignored -> true;
            case Val.ClassLit ignored -> true;
            case Val.This ignored -> true;
            case Val.Const constant -> constant.value() instanceof String;
            default -> false;
        };
    }

    private static Tri equality(String condition, boolean equal) {
        return switch (condition) {
            case "eq" -> Tri.of(equal);
            case "ne" -> Tri.of(!equal);
            default -> Tri.UNKNOWN;
        };
    }

    private static Tri ints(String condition, int a, int b) {
        return Tri.of(switch (condition) {
            case "eq" -> a == b;
            case "ne" -> a != b;
            case "lt" -> a < b;
            case "ge" -> a >= b;
            case "gt" -> a > b;
            case "le" -> a <= b;
            default -> throw new IllegalArgumentException("Unknown condition " + condition);
        });
    }
}
