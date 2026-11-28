package dev.crain.bjteprobe.classfile;

import dev.crain.bjteprobe.code.ir.Block;
import dev.crain.bjteprobe.code.ir.Expr;
import dev.crain.bjteprobe.code.ir.Stmt;
import dev.crain.bjteprobe.code.ir.Var;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Folds the {@code StringBuilder} chains that javac emits for {@code +} before Java 9 ({@code new StringBuilder()
 * .append(a).append(b).toString()}) into the same {@link Expr.Concat} a {@code StringConcatFactory} call site lifts
 * to. Only chains whose intermediate builders are each used once are folded, so a builder the code keeps in a
 * variable and appends to in a loop stays as calls.
 */
final class BuilderChains {
    private static final Set<String> BUILDERS = Set.of("java.lang.StringBuilder", "java.lang.StringBuffer");

    private BuilderChains() {
    }

    static List<Block> fold(List<Block> blocks) {
        Map<Var, Stmt.Assign> definitions = new HashMap<>();
        Map<Var, Integer> uses = new HashMap<>();
        for (Block block : blocks) {
            block.phis().forEach(phi -> phi.inputs().values().forEach(var -> uses.merge(var, 1, Integer::sum)));
            for (Stmt statement : block.statements()) {
                statement.operands().forEach(var -> uses.merge(var, 1, Integer::sum));
                if (statement instanceof Stmt.Assign assign) {
                    definitions.put(assign.target(), assign);
                }
            }
            block.terminator().operands().forEach(var -> uses.merge(var, 1, Integer::sum));
        }
        Set<Var> removed = new HashSet<>();
        Map<Var, Expr> replaced = new HashMap<>();
        for (Block block : blocks) {
            for (Stmt statement : block.statements()) {
                if (statement instanceof Stmt.Assign assign && isBuilderCall(assign.expr(), "toString", "()Ljava/lang/String;")) {
                    Var builder = ((Expr.Invoke) assign.expr()).receiver().orElseThrow();
                    chain(builder, definitions, uses, removed).ifPresent(folded -> {
                        removed.addAll(folded.removed());
                        replaced.put(assign.target(), new Expr.Concat(Lifter.mergeLiterals(folded.parts())));
                    });
                }
            }
        }
        if (replaced.isEmpty()) {
            return blocks;
        }
        List<Block> result = new ArrayList<>();
        for (Block block : blocks) {
            List<Stmt> kept = new ArrayList<>();
            for (Stmt statement : block.statements()) {
                if (statement instanceof Stmt.Assign assign) {
                    if (removed.contains(assign.target())) {
                        continue;
                    }
                    Expr replacement = replaced.get(assign.target());
                    if (replacement != null) {
                        kept.add(new Stmt.Assign(assign.target(), replacement, assign.bci(), assign.line()));
                        continue;
                    }
                }
                kept.add(statement);
            }
            result.add(new Block(block.id(), block.phis(), kept, block.terminator(), block.exceptionSuccessors()));
        }
        return result;
    }

    private record Folded(List<Expr.Concat.Part> parts, List<Var> removed) {
    }

    /** Walks back from the builder {@code toString} was called on to its {@code new}. */
    private static Optional<Folded> chain(Var builder, Map<Var, Stmt.Assign> definitions, Map<Var, Integer> uses, Set<Var> taken) {
        List<Expr.Concat.Part> parts = new ArrayList<>();
        List<Var> removed = new ArrayList<>();
        Var current = builder;
        while (uses.getOrDefault(current, 0) == 1 && !taken.contains(current) && definitions.containsKey(current)) {
            Expr expr = definitions.get(current).expr();
            if (expr instanceof Expr.Invoke append && isBuilderCall(append, "append", null) && append.args().size() == 1) {
                parts.addFirst(part(append.method().descriptor(), append.args().getFirst(), definitions, uses, removed));
                removed.add(current);
                current = append.receiver().orElseThrow();
                continue;
            }
            if (expr instanceof Expr.New created && BUILDERS.contains(created.type().binaryName())) {
                String descriptor = created.constructor().descriptor();
                switch (descriptor) {
                    case "()V", "(I)V" -> {
                    }
                    case "(Ljava/lang/String;)V", "(Ljava/lang/CharSequence;)V" ->
                            parts.addFirst(part(descriptor, created.args().getFirst(), definitions, uses, removed));
                    default -> {
                        return Optional.empty();
                    }
                }
                removed.add(current);
                return Optional.of(new Folded(parts, removed));
            }
            break;
        }
        return Optional.empty();
    }

    /** An appended value; a constant becomes literal text, spelled as {@code append} would spell it. */
    private static Expr.Concat.Part part(String descriptor, Var value, Map<Var, Stmt.Assign> definitions, Map<Var, Integer> uses,
            List<Var> removed) {
        Stmt.Assign definition = definitions.get(value);
        if (definition != null && definition.expr() instanceof Expr.Const constant) {
            String parameter = descriptor.substring(1, descriptor.indexOf(')'));
            String text = switch (parameter) {
                case "C" -> constant.value() instanceof Integer code ? String.valueOf((char) code.intValue()) : null;
                case "Z" -> constant.value() instanceof Integer flag ? String.valueOf(flag != 0) : null;
                case "I", "J", "F", "D", "Ljava/lang/String;", "Ljava/lang/Object;", "Ljava/lang/CharSequence;" -> String.valueOf(constant.value());
                default -> null;
            };
            if (text != null) {
                if (uses.getOrDefault(value, 0) == 1) {
                    removed.add(value);
                }
                return new Expr.Concat.Literal(text);
            }
        }
        return new Expr.Concat.Value(value);
    }

    private static boolean isBuilderCall(Expr expr, String name, String descriptor) {
        return expr instanceof Expr.Invoke invoke && invoke.kind() == Expr.InvokeKind.VIRTUAL && invoke.receiver().isPresent()
                && BUILDERS.contains(invoke.method().owner().binaryName()) && invoke.method().name().equals(name)
                && (descriptor == null || invoke.method().descriptor().equals(descriptor));
    }
}
