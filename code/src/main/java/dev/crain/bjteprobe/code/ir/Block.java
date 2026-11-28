package dev.crain.bjteprobe.code.ir;

import java.util.List;

/**
 * A basic block. {@code exceptionSuccessors} are the handlers that catch what its calls and throws may raise; the
 * handlers' phis read the block's values at its end.
 */
public record Block(int id, List<Phi> phis, List<Stmt> statements, Terminator terminator, List<Integer> exceptionSuccessors) {
    public Block {
        phis = List.copyOf(phis);
        statements = List.copyOf(statements);
        exceptionSuccessors = List.copyOf(exceptionSuccessors);
    }
}
