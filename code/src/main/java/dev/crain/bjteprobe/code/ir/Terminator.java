package dev.crain.bjteprobe.code.ir;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.SortedMap;
import java.util.stream.Collectors;

/** How a block ends. Blocks are numbered; successors refer to block ids. */
public sealed interface Terminator {
    int bci();

    int line();

    List<Integer> successors();

    String render();

    List<Var> operands();

    /** An unconditional jump to block {@code target}. */
    record Goto(int target, int bci, int line) implements Terminator {
        @Override
        public List<Integer> successors() {
            return List.of(target);
        }

        @Override
        public String render() {
            return "goto b" + target;
        }

        @Override
        public List<Var> operands() {
            return List.of();
        }
    }

    /**
     * A conditional jump: {@code left condition right}, or {@code left condition 0} / {@code left condition null}
     * when {@code right} is empty. Conditions: eq, ne, lt, ge, gt, le.
     */
    record Branch(String condition, Var left, Optional<Var> right, int ifTrue, int ifFalse, int bci, int line) implements Terminator {
        @Override
        public List<Integer> successors() {
            return List.of(ifTrue, ifFalse);
        }

        @Override
        public String render() {
            return "if " + left + " " + condition + " " + right.map(Var::toString).orElse("0/null") + " then b" + ifTrue + " else b" + ifFalse;
        }

        @Override
        public List<Var> operands() {
            List<Var> all = new ArrayList<>();
            all.add(left);
            right.ifPresent(all::add);
            return all;
        }
    }

    /** A {@code tableswitch} or {@code lookupswitch}: the target block of each case value, and the default's. */
    record Switch(Var key, SortedMap<Integer, Integer> cases, int defaultTarget, int bci, int line) implements Terminator {
        @Override
        public List<Integer> successors() {
            List<Integer> all = new ArrayList<>(cases.values());
            all.add(defaultTarget);
            return all.stream().distinct().toList();
        }

        @Override
        public String render() {
            return "switch " + key + " " + cases.entrySet().stream().map(entry -> entry.getKey() + "->b" + entry.getValue())
                    .collect(Collectors.joining(", ", "{", "}")) + " default b" + defaultTarget;
        }

        @Override
        public List<Var> operands() {
            return List.of(key);
        }
    }

    /** A return, with its value unless the method is {@code void}. */
    record Return(Optional<Var> value, int bci, int line) implements Terminator {
        @Override
        public List<Integer> successors() {
            return List.of();
        }

        @Override
        public String render() {
            return "return" + value.map(var -> " " + var).orElse("");
        }

        @Override
        public List<Var> operands() {
            return value.map(List::of).orElse(List.of());
        }
    }

    /** An {@code athrow} of {@code exception}. */
    record Throw(Var exception, int bci, int line) implements Terminator {
        @Override
        public List<Integer> successors() {
            return List.of();
        }

        @Override
        public String render() {
            return "throw " + exception;
        }

        @Override
        public List<Var> operands() {
            return List.of(exception);
        }
    }
}
