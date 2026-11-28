package dev.crain.bjteprobe.classfile;

import dev.crain.bjteprobe.code.ir.Block;
import dev.crain.bjteprobe.code.ir.Body;
import dev.crain.bjteprobe.code.ir.Phi;
import dev.crain.bjteprobe.code.ir.Stmt;
import dev.crain.bjteprobe.code.ir.Var;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/** Structural checks every lifted body must pass. Returns problems rather than throwing, so a corpus run can list them all. */
final class SsaCheck {
    private SsaCheck() {
    }

    static List<String> problems(Body body) {
        List<String> problems = new ArrayList<>();
        Set<Var> defined = new HashSet<>();
        body.params().forEach(param -> define(defined, param, problems));
        Map<Integer, Set<Integer>> predecessors = new HashMap<>();
        for (int i = 0; i < body.blocks().size(); i++) {
            Block block = body.blocks().get(i);
            if (block.id() != i) {
                problems.add("block " + i + " has id " + block.id());
            }
            predecessors.computeIfAbsent(block.id(), id -> new TreeSet<>());
            List<Integer> successors = new ArrayList<>(block.terminator().successors());
            successors.addAll(block.exceptionSuccessors());
            for (int successor : successors) {
                if (successor < 0 || successor >= body.blocks().size()) {
                    problems.add("b" + block.id() + " jumps to missing b" + successor);
                } else {
                    predecessors.computeIfAbsent(successor, id -> new TreeSet<>()).add(block.id());
                }
            }
            block.phis().forEach(phi -> define(defined, phi.target(), problems));
            for (Stmt statement : block.statements()) {
                if (statement instanceof Stmt.Assign assign) {
                    define(defined, assign.target(), problems);
                }
            }
        }
        for (Block block : body.blocks()) {
            for (Phi phi : block.phis()) {
                if (!phi.inputs().keySet().equals(predecessors.get(block.id()))) {
                    problems.add(phi.render() + " in b" + block.id() + " doesn't match predecessors " + predecessors.get(block.id()));
                }
                phi.inputs().values().forEach(var -> use(defined, var, "phi in b" + block.id(), problems));
            }
            for (Stmt statement : block.statements()) {
                statement.operands().forEach(var -> use(defined, var, statement.render(), problems));
            }
            block.terminator().operands().forEach(var -> use(defined, var, block.terminator().render(), problems));
        }
        if (!body.blocks().isEmpty() && !predecessors.get(0).isEmpty()) {
            problems.add("entry block has predecessors " + predecessors.get(0));
        }
        return problems;
    }

    private static void define(Set<Var> defined, Var var, List<String> problems) {
        if (!defined.add(var)) {
            problems.add(var + " defined twice");
        }
    }

    private static void use(Set<Var> defined, Var var, String where, List<String> problems) {
        if (!defined.contains(var)) {
            problems.add(var + " used but never defined, in " + where);
        }
    }
}
