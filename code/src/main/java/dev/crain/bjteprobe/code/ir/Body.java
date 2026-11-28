package dev.crain.bjteprobe.code.ir;

import dev.crain.bjteprobe.code.MethodRef;
import dev.crain.bjteprobe.core.Diagnostic;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.SortedMap;
import java.util.TreeMap;

/**
 * A method's code in SSA form: parameters ({@code this} first for instance methods), then blocks in reverse
 * postorder with the entry first. Unreachable code is left out. {@code names} are local variable names where the
 * class file has them.
 */
public record Body(MethodRef method, List<Var> params, List<Block> blocks, SortedMap<Var, String> names, List<Diagnostic> diagnostics) {
    public Body {
        params = List.copyOf(params);
        blocks = List.copyOf(blocks);
        names = Collections.unmodifiableSortedMap(new TreeMap<>(names));
        diagnostics = List.copyOf(diagnostics);
    }

    public Block block(int id) {
        return blocks.stream().filter(block -> block.id() == id).findFirst().orElseThrow();
    }

    /** The expression that defines {@code var}, if an assignment does (not a parameter or phi). */
    public Optional<Expr> definition(Var var) {
        return Optional.ofNullable(definitions().get(var));
    }

    /** The phi that defines {@code var}, if one does. */
    public Optional<Phi> phi(Var var) {
        for (Block block : blocks) {
            for (Phi phi : block.phis()) {
                if (phi.target().equals(var)) {
                    return Optional.of(phi);
                }
            }
        }
        return Optional.empty();
    }

    private Map<Var, Expr> definitions() {
        Map<Var, Expr> definitions = new HashMap<>();
        for (Block block : blocks) {
            for (Stmt statement : block.statements()) {
                if (statement instanceof Stmt.Assign assign) {
                    definitions.put(assign.target(), assign.expr());
                }
            }
        }
        return definitions;
    }

    /** A deterministic text form for golden files and debugging. */
    public String render() {
        StringBuilder out = new StringBuilder();
        out.append(method.render()).append('\n');
        out.append("  params");
        for (Var param : params) {
            out.append(' ').append(param).append(Optional.ofNullable(names.get(param)).map(name -> "(" + name + ")").orElse(""));
        }
        out.append('\n');
        for (Block block : blocks) {
            out.append("  b").append(block.id()).append(':');
            if (!block.exceptionSuccessors().isEmpty()) {
                out.append(" catches to ").append(block.exceptionSuccessors().stream().map(id -> "b" + id).toList());
            }
            out.append('\n');
            block.phis().forEach(phi -> out.append("    ").append(phi.render()).append('\n'));
            for (Stmt statement : block.statements()) {
                out.append("    ").append(statement.render());
                if (statement instanceof Stmt.Assign assign && names.containsKey(assign.target())) {
                    out.append("    // ").append(names.get(assign.target()));
                }
                out.append('\n');
            }
            out.append("    ").append(block.terminator().render()).append('\n');
        }
        diagnostics.forEach(diagnostic -> out.append("  ! ").append(diagnostic.render()).append('\n'));
        return out.toString();
    }
}
