package dev.crain.bjteprobe.code.ir;

import java.util.List;
import java.util.TreeMap;
import java.util.function.IntUnaryOperator;
import java.util.function.UnaryOperator;

/** Rebuilds IR with every variable (and, for terminators, every block id) passed through a mapping. */
public final class Rewrite {
    private Rewrite() {
    }

    public static Expr expr(Expr expr, UnaryOperator<Var> vars) {
        return switch (expr) {
            case Expr.Const constant -> constant;
            case Expr.ClassConst constant -> constant;
            case Expr.OtherConst constant -> constant;
            case Expr.GetStatic get -> get;
            case Expr.Caught caught -> caught;
            case Expr.Invoke invoke -> new Expr.Invoke(invoke.kind(), invoke.method(), invoke.receiver().map(vars), all(invoke.args(), vars));
            case Expr.New allocation -> new Expr.New(allocation.type(), allocation.constructor(), all(allocation.args(), vars));
            case Expr.NewArray array -> new Expr.NewArray(array.component(), all(array.lengths(), vars));
            case Expr.GetField get -> new Expr.GetField(vars.apply(get.base()), get.field());
            case Expr.ArrayGet get -> new Expr.ArrayGet(vars.apply(get.array()), vars.apply(get.index()));
            case Expr.Op op -> new Expr.Op(op.operator(), all(op.inputs(), vars));
            case Expr.Cast cast -> new Expr.Cast(cast.type(), vars.apply(cast.value()));
            case Expr.InstanceOf check -> new Expr.InstanceOf(check.type(), vars.apply(check.value()));
            case Expr.FnRef fn -> new Expr.FnRef(fn.iface(), fn.method(), fn.impl(), fn.kind(), all(fn.captured(), vars), fn.markers());
            case Expr.Concat concat -> new Expr.Concat(concat.parts().stream().map(part -> switch (part) {
                case Expr.Concat.Literal literal -> (Expr.Concat.Part) literal;
                case Expr.Concat.Value value -> new Expr.Concat.Value(vars.apply(value.value()));
            }).toList());
            case Expr.Opaque opaque -> new Expr.Opaque(opaque.reason(), all(opaque.inputs(), vars));
        };
    }

    public static Stmt stmt(Stmt statement, UnaryOperator<Var> vars) {
        return switch (statement) {
            case Stmt.Assign assign -> new Stmt.Assign(vars.apply(assign.target()), expr(assign.expr(), vars), assign.bci(), assign.line());
            case Stmt.Eval eval -> new Stmt.Eval(expr(eval.expr(), vars), eval.bci(), eval.line());
            case Stmt.PutField put -> new Stmt.PutField(vars.apply(put.base()), put.field(), vars.apply(put.value()), put.bci(), put.line());
            case Stmt.PutStatic put -> new Stmt.PutStatic(put.field(), vars.apply(put.value()), put.bci(), put.line());
            case Stmt.ArrayPut put -> new Stmt.ArrayPut(vars.apply(put.array()), vars.apply(put.index()), vars.apply(put.value()), put.bci(),
                    put.line());
        };
    }

    public static Terminator terminator(Terminator terminator, UnaryOperator<Var> vars, IntUnaryOperator blocks) {
        return switch (terminator) {
            case Terminator.Goto go -> new Terminator.Goto(blocks.applyAsInt(go.target()), go.bci(), go.line());
            case Terminator.Branch branch -> new Terminator.Branch(branch.condition(), vars.apply(branch.left()), branch.right().map(vars),
                    blocks.applyAsInt(branch.ifTrue()), blocks.applyAsInt(branch.ifFalse()), branch.bci(), branch.line());
            case Terminator.Switch sw -> {
                TreeMap<Integer, Integer> cases = new TreeMap<>();
                sw.cases().forEach((value, target) -> cases.put(value, blocks.applyAsInt(target)));
                yield new Terminator.Switch(vars.apply(sw.key()), cases, blocks.applyAsInt(sw.defaultTarget()), sw.bci(), sw.line());
            }
            case Terminator.Return ret -> new Terminator.Return(ret.value().map(vars), ret.bci(), ret.line());
            case Terminator.Throw thr -> new Terminator.Throw(vars.apply(thr.exception()), thr.bci(), thr.line());
        };
    }

    public static Phi phi(Phi phi, UnaryOperator<Var> vars, IntUnaryOperator blocks) {
        TreeMap<Integer, Var> inputs = new TreeMap<>();
        phi.inputs().forEach((block, var) -> inputs.put(blocks.applyAsInt(block), vars.apply(var)));
        return new Phi(vars.apply(phi.target()), inputs);
    }

    private static List<Var> all(List<Var> vars, UnaryOperator<Var> mapping) {
        return vars.stream().map(mapping).toList();
    }
}
