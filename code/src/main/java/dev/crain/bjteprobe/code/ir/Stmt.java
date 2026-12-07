package dev.crain.bjteprobe.code.ir;

import java.util.List;

/** A step inside a block. {@code bci} is the bytecode offset and {@code line} the source line (0 if unknown). */
public sealed interface Stmt {
    int bci();

    int line();

    String render();

    List<Var> operands();

    record Assign(Var target, Expr expr, int bci, int line) implements Stmt {
        @Override
        public String render() {
            return target + " = " + expr.render();
        }

        @Override
        public List<Var> operands() {
            return expr.operands();
        }
    }

    /** An expression whose value is unused, such as a {@code void} call. */
    record Eval(Expr expr, int bci, int line) implements Stmt {
        @Override
        public String render() {
            return expr.render();
        }

        @Override
        public List<Var> operands() {
            return expr.operands();
        }
    }

    record PutField(Var base, FieldRef field, Var value, int bci, int line) implements Stmt {
        @Override
        public String render() {
            return base + "." + field.render() + " = " + value;
        }

        @Override
        public List<Var> operands() {
            return List.of(base, value);
        }
    }

    record PutStatic(FieldRef field, Var value, int bci, int line) implements Stmt {
        @Override
        public String render() {
            return field.render() + " = " + value;
        }

        @Override
        public List<Var> operands() {
            return List.of(value);
        }
    }

    record ArrayPut(Var array, Var index, Var value, int bci, int line) implements Stmt {
        @Override
        public String render() {
            return array + "[" + index + "] = " + value;
        }

        @Override
        public List<Var> operands() {
            return List.of(array, index, value);
        }
    }
}
