package dev.crain.bjteprobe.classfile;

import dev.crain.bjteprobe.code.JvmType;
import dev.crain.bjteprobe.code.MethodKey;
import dev.crain.bjteprobe.code.MethodRef;
import dev.crain.bjteprobe.code.TypeName;
import dev.crain.bjteprobe.code.ir.Block;
import dev.crain.bjteprobe.code.ir.Body;
import dev.crain.bjteprobe.code.ir.Expr;
import dev.crain.bjteprobe.code.ir.FieldRef;
import dev.crain.bjteprobe.code.ir.Phi;
import dev.crain.bjteprobe.code.ir.Rewrite;
import dev.crain.bjteprobe.code.ir.Stmt;
import dev.crain.bjteprobe.code.ir.Terminator;
import dev.crain.bjteprobe.code.ir.Var;
import dev.crain.bjteprobe.core.Diagnostic;
import dev.crain.bjteprobe.core.Location;
import java.lang.classfile.Attributes;
import java.lang.classfile.CodeElement;
import java.lang.classfile.CodeModel;
import java.lang.classfile.Instruction;
import java.lang.classfile.Label;
import java.lang.classfile.MethodModel;
import java.lang.classfile.Opcode;
import java.lang.classfile.TypeKind;
import java.lang.classfile.attribute.LocalVariableInfo;
import java.lang.classfile.attribute.LocalVariableTableAttribute;
import java.lang.classfile.instruction.ArrayLoadInstruction;
import java.lang.classfile.instruction.ArrayStoreInstruction;
import java.lang.classfile.instruction.BranchInstruction;
import java.lang.classfile.instruction.ConstantInstruction;
import java.lang.classfile.instruction.ConvertInstruction;
import java.lang.classfile.instruction.DiscontinuedInstruction;
import java.lang.classfile.instruction.ExceptionCatch;
import java.lang.classfile.instruction.FieldInstruction;
import java.lang.classfile.instruction.IncrementInstruction;
import java.lang.classfile.instruction.InvokeDynamicInstruction;
import java.lang.classfile.instruction.InvokeInstruction;
import java.lang.classfile.instruction.LabelTarget;
import java.lang.classfile.instruction.LineNumber;
import java.lang.classfile.instruction.LoadInstruction;
import java.lang.classfile.instruction.LookupSwitchInstruction;
import java.lang.classfile.instruction.MonitorInstruction;
import java.lang.classfile.instruction.NewMultiArrayInstruction;
import java.lang.classfile.instruction.NewObjectInstruction;
import java.lang.classfile.instruction.NewPrimitiveArrayInstruction;
import java.lang.classfile.instruction.NewReferenceArrayInstruction;
import java.lang.classfile.instruction.OperatorInstruction;
import java.lang.classfile.instruction.ReturnInstruction;
import java.lang.classfile.instruction.StackInstruction;
import java.lang.classfile.instruction.StoreInstruction;
import java.lang.classfile.instruction.SwitchCase;
import java.lang.classfile.instruction.TableSwitchInstruction;
import java.lang.classfile.instruction.ThrowInstruction;
import java.lang.classfile.instruction.TypeCheckInstruction;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDesc;
import java.lang.constant.DirectMethodHandleDesc;
import java.lang.constant.MethodTypeDesc;
import java.lang.reflect.AccessFlag;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.SortedMap;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.function.UnaryOperator;
import java.util.regex.Pattern;

/**
 * Lifts a method's bytecode to SSA, following Braun et al., "Simple and Efficient Construction of Static Single
 * Assignment Form" (2013). Local variable slots and operand stack positions at block boundaries are both treated
 * as variables, so a value that crosses blocks on the stack (a ternary inside a call's arguments) gets a phi too.
 *
 * <p>Exceptions: blocks are split after every call and throw inside a try range. Each such block is a predecessor
 * of the handler, whose phis read the block's values at its end. Implicit exceptions (a null dereference, an array
 * index) don't get their own edge.
 *
 * <p>Normalisations, so code reads the same whichever compiler shape produced it:
 * <ul>
 *   <li>{@code StringConcatFactory} call sites and {@code StringBuilder} chains both become {@link Expr.Concat}, with
 *       constant parts as literal text.</li>
 *   <li>{@code LambdaMetafactory} call sites become {@link Expr.FnRef}.</li>
 *   <li>Calls to the {@code access$NNN} methods that javac generated before Java 11 are replaced by what the accessor
 *       does, when its body is straight-line code.</li>
 * </ul>
 */
final class Lifter {
    private static final String LAMBDA_METAFACTORY = "java.lang.invoke.LambdaMetafactory";
    private static final String STRING_CONCAT_FACTORY = "java.lang.invoke.StringConcatFactory";
    /** Bootstraps the JDK uses for records and pattern switches; they're expected, so they get no diagnostic. */
    private static final Set<String> QUIET_BOOTSTRAPS = Set.of("java.lang.runtime.ObjectMethods", "java.lang.runtime.SwitchBootstraps");
    static final Pattern ACCESSOR = Pattern.compile("access\\$\\d+");

    /** Finds the body of an {@code access$NNN} method, or nothing if {@code method} isn't one. */
    interface Accessors {
        Accessors NONE = method -> Optional.empty();

        Optional<Body> accessor(MethodRef method);
    }

    /** Bytecode the lifter rejects outright, such as jsr/ret. */
    static final class Unsupported extends RuntimeException {
        Unsupported(String message) {
            super(message);
        }
    }

    /** A block before the first instruction that defines the parameters, so a loop back to offset 0 gets phis for them. */
    private static final int PRE_ENTRY = -1;

    private record Insn(Instruction instruction, int bci, int line) {
    }

    /** A value on the operand stack or in a local slot, with its category (long and double take two slots). */
    private record Val(Var var, boolean wide) {
    }

    /** A Braun variable: a local slot, or an operand stack position at a block boundary. */
    private record Key(boolean stack, int index) {
    }

    private static final class PhiBuilder {
        final Var target;
        final int block;
        final Map<Integer, Var> operands = new TreeMap<>();

        PhiBuilder(Var target, int block) {
            this.target = target;
            this.block = block;
        }
    }

    private final MethodRef method;
    private final boolean isStatic;
    private final Accessors accessors;
    private final List<Insn> insns = new ArrayList<>();
    private final Map<Label, Integer> labelIndex = new HashMap<>();
    private final List<ExceptionCatch> handlers;
    private final List<LocalVariableInfo> localNames;

    // Control flow, by original block number (blocks numbered in bytecode order).
    private final List<Integer> blockStart = new ArrayList<>();
    private final int[] blockOfInsn;
    private final Map<Integer, List<Integer>> successors = new HashMap<>();
    private final Map<Integer, List<Integer>> exceptionSuccessors = new HashMap<>();
    private final Map<Integer, List<Integer>> predecessors = new HashMap<>();
    private final Map<Integer, Optional<TypeName>> handlerTypes = new HashMap<>();

    // SSA construction.
    private int nextVar;
    private final Map<Integer, Map<Key, Val>> currentDef = new HashMap<>();
    private final Set<Integer> filled = new HashSet<>();
    private final Set<Integer> sealed = new HashSet<>();
    private final Map<Integer, Map<Key, PhiBuilder>> incompletePhis = new HashMap<>();
    private final Map<Var, PhiBuilder> phis = new LinkedHashMap<>();
    private final Map<Var, Var> aliases = new HashMap<>();
    private final Map<Var, TypeName> uninitialized = new HashMap<>();
    private final Map<Integer, List<Stmt>> statements = new HashMap<>();
    private final Map<Integer, Terminator> terminators = new HashMap<>();
    private final Map<Integer, List<Boolean>> entryStack = new HashMap<>();
    private final Map<Var, String> names = new HashMap<>();
    private final List<Diagnostic> diagnostics = new ArrayList<>();
    private final List<Var> params = new ArrayList<>();
    private Var undefined;

    private Lifter(MethodRef method, MethodModel model, CodeModel code, Accessors accessors) {
        this.method = method;
        this.isStatic = model.flags().has(AccessFlag.STATIC);
        this.accessors = accessors;
        this.handlers = code.exceptionHandlers();
        this.localNames = code.findAttributes(Attributes.localVariableTable()).stream()
                .map(LocalVariableTableAttribute::localVariables).flatMap(List::stream).toList();
        int bci = 0;
        int line = 0;
        List<Label> pending = new ArrayList<>();
        for (CodeElement element : code.elementList()) {
            switch (element) {
                case LabelTarget target -> pending.add(target.label());
                case LineNumber number -> line = number.line();
                case Instruction instruction -> {
                    for (Label label : pending) {
                        labelIndex.put(label, insns.size());
                    }
                    pending.clear();
                    insns.add(new Insn(instruction, bci, line));
                    bci += instruction.sizeInBytes();
                }
                default -> {
                }
            }
        }
        for (Label label : pending) {
            labelIndex.put(label, insns.size());
        }
        this.blockOfInsn = new int[insns.size()];
    }

    /** Lifts {@code model}'s code; empty for abstract and native methods. */
    static Optional<Body> lift(MethodRef method, MethodModel model, Accessors accessors) {
        return model.code().map(code -> new Lifter(method, model, code, accessors).liftOrDiagnose());
    }

    private Body liftOrDiagnose() {
        try {
            return run();
        } catch (Unsupported unsupported) {
            return new Body(method, List.of(), List.of(), new TreeMap<>(), List.of(Diagnostic.warning("UNSUPPORTED_BYTECODE",
                    unsupported.getMessage(), Location.member(method.owner().binaryName(), method.key().render()))));
        }
    }

    /** For tests: lifts, and gives each reachable block's entry stack (true for long/double) by bytecode offset. */
    static Map.Entry<Body, SortedMap<Integer, List<Boolean>>> liftForTest(MethodRef method, MethodModel model) {
        Lifter lifter = new Lifter(method, model, model.code().orElseThrow(), Accessors.NONE);
        Body body = lifter.run();
        SortedMap<Integer, List<Boolean>> stacks = new TreeMap<>();
        lifter.entryStack.forEach((block, stack) -> {
            if (lifter.filled.contains(block)) {
                stacks.put(lifter.insns.get(lifter.blockStart.get(block)).bci(), stack);
            }
        });
        return Map.entry(body, stacks);
    }

    // ---- Control flow ----

    private Body run() {
        buildBlocks();
        List<Integer> order = reversePostorder();
        Set<Integer> reachable = new HashSet<>(order);
        for (int block : order) {
            for (int successor : allSuccessors(block)) {
                predecessors.computeIfAbsent(successor, key -> new ArrayList<>()).add(block);
            }
        }
        predecessors.values().forEach(list -> list.removeIf(block -> !reachable.contains(block)));
        predecessors.computeIfAbsent(0, key -> new ArrayList<>()).addFirst(PRE_ENTRY);
        filled.add(PRE_ENTRY);
        sealed.add(PRE_ENTRY);
        statements.put(PRE_ENTRY, List.of());
        terminators.put(PRE_ENTRY, new Terminator.Goto(0, 0, 0));
        entryStack.put(0, List.of());
        startParameters();
        for (int block : order) {
            if (!sealed.contains(block) && allFilled(block)) {
                seal(block);
            }
            fill(block);
            filled.add(block);
            for (int successor : allSuccessors(block)) {
                if (!sealed.contains(successor) && allFilled(successor)) {
                    seal(successor);
                }
            }
        }
        for (int block : order) {
            if (!sealed.contains(block)) {
                seal(block);
            }
        }
        return finish(order);
    }

    private List<Integer> allSuccessors(int block) {
        List<Integer> all = new ArrayList<>(successors.getOrDefault(block, List.of()));
        all.addAll(exceptionSuccessors.getOrDefault(block, List.of()));
        return all;
    }

    private boolean allFilled(int block) {
        return filled.containsAll(predecessors.getOrDefault(block, List.of()));
    }

    private int index(Label label) {
        Integer index = labelIndex.get(label);
        if (index == null) {
            throw new Unsupported("label without a position");
        }
        return index;
    }

    private void buildBlocks() {
        if (insns.isEmpty()) {
            throw new Unsupported("empty code");
        }
        TreeSet<Integer> leaders = new TreeSet<>();
        leaders.add(0);
        boolean[] inTry = new boolean[insns.size()];
        for (ExceptionCatch handler : handlers) {
            int start = index(handler.tryStart());
            int end = index(handler.tryEnd());
            leaders.add(start);
            leaders.add(end);
            leaders.add(index(handler.handler()));
            for (int i = start; i < end; i++) {
                inTry[i] = true;
            }
        }
        for (int i = 0; i < insns.size(); i++) {
            boolean tryCovers = inTry[i];
            switch (insns.get(i).instruction()) {
                case BranchInstruction branch -> {
                    leaders.add(index(branch.target()));
                    leaders.add(i + 1);
                }
                case LookupSwitchInstruction lookup -> {
                    leaders.add(index(lookup.defaultTarget()));
                    lookup.cases().forEach(item -> leaders.add(index(item.target())));
                    leaders.add(i + 1);
                }
                case TableSwitchInstruction table -> {
                    leaders.add(index(table.defaultTarget()));
                    table.cases().forEach(item -> leaders.add(index(item.target())));
                    leaders.add(i + 1);
                }
                case ReturnInstruction ignored -> leaders.add(i + 1);
                case ThrowInstruction ignored -> leaders.add(i + 1);
                case DiscontinuedInstruction ignored -> throw new Unsupported("jsr/ret subroutines (class files before Java 6) are not lifted");
                case InvokeInstruction ignored when tryCovers -> leaders.add(i + 1);
                case InvokeDynamicInstruction ignored when tryCovers -> leaders.add(i + 1);
                default -> {
                }
            }
        }
        leaders.removeIf(index -> index >= insns.size());
        blockStart.addAll(leaders);
        for (int b = 0; b < blockStart.size(); b++) {
            for (int i = blockStart.get(b); i < blockEnd(b); i++) {
                blockOfInsn[i] = b;
            }
        }
        for (int b = 0; b < blockStart.size(); b++) {
            Instruction last = insns.get(blockEnd(b) - 1).instruction();
            List<Integer> next = new ArrayList<>();
            boolean fallsThrough = switch (last) {
                case BranchInstruction branch -> {
                    next.add(blockOf(branch.target()));
                    yield branch.opcode() != Opcode.GOTO && branch.opcode() != Opcode.GOTO_W;
                }
                case LookupSwitchInstruction lookup -> {
                    lookup.cases().forEach(item -> next.add(blockOf(item.target())));
                    next.add(blockOf(lookup.defaultTarget()));
                    yield false;
                }
                case TableSwitchInstruction table -> {
                    table.cases().forEach(item -> next.add(blockOf(item.target())));
                    next.add(blockOf(table.defaultTarget()));
                    yield false;
                }
                case ReturnInstruction ignored -> false;
                case ThrowInstruction ignored -> false;
                default -> true;
            };
            if (fallsThrough) {
                if (b + 1 >= blockStart.size()) {
                    throw new Unsupported("code falls off its end");
                }
                next.add(b + 1);
            }
            successors.put(b, next.stream().distinct().toList());
        }
        for (ExceptionCatch handler : handlers) {
            int start = index(handler.tryStart());
            int end = index(handler.tryEnd());
            int target = blockOf(handler.handler());
            Optional<TypeName> type = handler.catchType().map(entry -> TypeName.ofInternal(entry.asInternalName()));
            handlerTypes.merge(target, type, (existing, added) -> existing.isEmpty() || added.isEmpty() ? Optional.empty() : existing);
            for (int b = 0; b < blockStart.size(); b++) {
                int first = blockStart.get(b);
                if (first >= start && first < end) {
                    List<Integer> list = exceptionSuccessors.computeIfAbsent(b, key -> new ArrayList<>());
                    if (!list.contains(target)) {
                        list.add(target);
                    }
                }
            }
        }
    }

    private int blockEnd(int block) {
        return block + 1 < blockStart.size() ? blockStart.get(block + 1) : insns.size();
    }

    private int blockOf(Label label) {
        return blockOfInsn[index(label)];
    }

    private List<Integer> reversePostorder() {
        List<Integer> postorder = new ArrayList<>();
        Set<Integer> visited = new HashSet<>();
        Deque<int[]> stack = new ArrayDeque<>();
        stack.push(new int[] {0, 0});
        visited.add(0);
        while (!stack.isEmpty()) {
            int[] frame = stack.peek();
            List<Integer> next = allSuccessors(frame[0]);
            if (frame[1] < next.size()) {
                int successor = next.get(frame[1]++);
                if (visited.add(successor)) {
                    stack.push(new int[] {successor, 0});
                }
            } else {
                postorder.add(frame[0]);
                stack.pop();
            }
        }
        Collections.reverse(postorder);
        return postorder;
    }

    // ---- SSA construction (Braun et al.) ----

    private Var newVar() {
        return new Var(nextVar++);
    }

    private void write(Key key, int block, Val value) {
        currentDef.computeIfAbsent(block, ignored -> new HashMap<>()).put(key, value);
    }

    private Val read(Key key, int block) {
        Val known = currentDef.getOrDefault(block, Map.of()).get(key);
        return known != null ? known : readRecursive(key, block);
    }

    private Val readRecursive(Key key, int block) {
        List<Integer> preds = predecessors.getOrDefault(block, List.of());
        Val value;
        if (!sealed.contains(block)) {
            PhiBuilder phi = newPhi(block);
            incompletePhis.computeIfAbsent(block, ignored -> new LinkedHashMap<>()).put(key, phi);
            value = new Val(phi.target, false);
        } else if (preds.isEmpty()) {
            value = new Val(undefined(), false);
        } else if (preds.size() == 1) {
            value = read(key, preds.getFirst());
        } else {
            PhiBuilder phi = newPhi(block);
            write(key, block, new Val(phi.target, false));
            value = addOperands(key, phi);
        }
        write(key, block, value);
        return value;
    }

    private PhiBuilder newPhi(int block) {
        PhiBuilder phi = new PhiBuilder(newVar(), block);
        phis.put(phi.target, phi);
        return phi;
    }

    private Val addOperands(Key key, PhiBuilder phi) {
        boolean wide = false;
        for (int pred : predecessors.getOrDefault(phi.block, List.of())) {
            Val operand = read(key, pred);
            phi.operands.put(pred, operand.var());
            wide |= operand.wide();
        }
        return new Val(tryRemoveTrivial(phi), wide);
    }

    /** A phi whose operands are all one value (or the phi itself) is that value. */
    private Var tryRemoveTrivial(PhiBuilder phi) {
        Var same = null;
        for (Var operand : phi.operands.values()) {
            Var resolved = resolve(operand);
            if (resolved.equals(same) || resolved.equals(phi.target)) {
                continue;
            }
            if (same != null) {
                return phi.target;
            }
            same = resolved;
        }
        Var replacement = same == null ? undefined() : same;
        aliases.put(phi.target, replacement);
        return replacement;
    }

    private void seal(int block) {
        Map<Key, PhiBuilder> incomplete = incompletePhis.remove(block);
        sealed.add(block);
        if (incomplete != null) {
            incomplete.forEach(this::addOperands);
        }
    }

    private Var undefined() {
        if (undefined == null) {
            undefined = newVar();
        }
        return undefined;
    }

    private Var resolve(Var var) {
        Var current = var;
        Var next;
        while ((next = aliases.get(current)) != null) {
            current = next;
        }
        return current;
    }

    private void startParameters() {
        int entry = PRE_ENTRY;
        int slot = 0;
        if (!isStatic) {
            Var self = newVar();
            params.add(self);
            names.put(self, "this");
            write(new Key(false, 0), entry, new Val(self, false));
            slot = 1;
        }
        for (JvmType type : JvmType.parameters(method.descriptor())) {
            boolean wide = type.isCategory2();
            Var param = newVar();
            params.add(param);
            localName(slot, 0).ifPresent(name -> names.put(param, name));
            write(new Key(false, slot), entry, new Val(param, wide));
            slot += wide ? 2 : 1;
        }
    }

    private Optional<String> localName(int slot, int bci) {
        for (LocalVariableInfo local : localNames) {
            if (local.slot() == slot && bci >= local.startPc() && bci <= local.startPc() + local.length()) {
                return Optional.of(local.name().stringValue());
            }
        }
        return Optional.empty();
    }

    // ---- Interpretation ----

    private final class Frame {
        final int block;
        final List<Val> stack = new ArrayList<>();
        final List<Stmt> out = new ArrayList<>();
        int index;
        int bci;
        int line;

        Frame(int block) {
            this.block = block;
        }

        void push(Val value) {
            stack.add(value);
        }

        void push(Var var, boolean wide) {
            stack.add(new Val(var, wide));
        }

        Val pop() {
            if (stack.isEmpty()) {
                throw new Unsupported("operand stack underflow at bci " + bci);
            }
            return stack.removeLast();
        }

        Var popVar() {
            return resolve(pop().var());
        }

        Var assign(Expr expr) {
            Var target = newVar();
            out.add(new Stmt.Assign(target, expr, bci, line));
            return target;
        }

        void pushAssign(Expr expr, boolean wide) {
            push(assign(expr), wide);
        }
    }

    private void fill(int block) {
        Frame frame = new Frame(block);
        int first = blockStart.get(block);
        frame.bci = insns.get(first).bci();
        frame.line = insns.get(first).line();
        List<Boolean> entry = entryStack.get(block);
        if (entry == null && handlerTypes.containsKey(block)) {
            entryStack.put(block, List.of(false));
            frame.pushAssign(new Expr.Caught(handlerTypes.get(block)), false);
        } else {
            if (entry == null) {
                throw new Unsupported("block at bci " + frame.bci + " has no known entry stack");
            }
            for (int i = 0; i < entry.size(); i++) {
                frame.push(read(new Key(true, i), block).var(), entry.get(i));
            }
        }
        Terminator terminator = null;
        for (int i = first; i < blockEnd(block); i++) {
            Insn insn = insns.get(i);
            frame.index = i;
            frame.bci = insn.bci();
            frame.line = insn.line();
            terminator = step(frame, insn.instruction());
        }
        if (terminator == null) {
            terminator = new Terminator.Goto(block + 1, frame.bci, frame.line);
        }
        for (int i = 0; i < frame.stack.size(); i++) {
            write(new Key(true, i), block, frame.stack.get(i));
        }
        List<Boolean> exit = frame.stack.stream().map(Val::wide).toList();
        for (int successor : successors.getOrDefault(block, List.of())) {
            List<Boolean> known = entryStack.putIfAbsent(successor, exit);
            if (known != null && !known.equals(exit)) {
                throw new Unsupported("inconsistent stack at bci " + insns.get(blockStart.get(successor)).bci());
            }
        }
        statements.put(block, frame.out);
        terminators.put(block, terminator);
    }

    /** Interprets one instruction; returns a terminator if it ends the block. */
    private Terminator step(Frame frame, Instruction instruction) {
        switch (instruction) {
            case LoadInstruction load -> frame.push(read(new Key(false, load.slot()), frame.block).var(), load.typeKind().slotSize() == 2);
            case StoreInstruction store -> {
                Var value = frame.popVar();
                store(frame, store.slot(), new Val(value, store.typeKind().slotSize() == 2), instruction.sizeInBytes());
            }
            case IncrementInstruction increment -> {
                Var current = resolve(read(new Key(false, increment.slot()), frame.block).var());
                Var amount = frame.assign(new Expr.Const(increment.constant(), JvmType.INT));
                Var sum = frame.assign(new Expr.Op("iadd", List.of(current, amount)));
                store(frame, increment.slot(), new Val(sum, false), instruction.sizeInBytes());
            }
            case ConstantInstruction constant -> frame.pushAssign(constant(constant), constant.typeKind().slotSize() == 2);
            case FieldInstruction field -> field(frame, field);
            case InvokeInstruction invoke -> invoke(frame, invoke);
            case InvokeDynamicInstruction dynamic -> invokeDynamic(frame, dynamic);
            case NewObjectInstruction allocation -> {
                Var placeholder = newVar();
                uninitialized.put(placeholder, TypeName.ofInternal(allocation.className().asInternalName()));
                frame.push(placeholder, false);
            }
            case NewPrimitiveArrayInstruction array -> {
                Var length = frame.popVar();
                frame.pushAssign(new Expr.NewArray(primitive(array.typeKind()), List.of(length)), false);
            }
            case NewReferenceArrayInstruction array -> {
                Var length = frame.popVar();
                frame.pushAssign(new Expr.NewArray(classType(array.componentType().asInternalName()), List.of(length)), false);
            }
            case NewMultiArrayInstruction array -> {
                List<Var> lengths = new ArrayList<>();
                for (int i = 0; i < array.dimensions(); i++) {
                    lengths.addFirst(frame.popVar());
                }
                JvmType component = JvmType.parse(array.arrayType().asInternalName());
                for (int i = 0; i < array.dimensions(); i++) {
                    component = ((JvmType.Array) component).component();
                }
                frame.pushAssign(new Expr.NewArray(component, lengths), false);
            }
            case ArrayLoadInstruction load -> {
                Var index = frame.popVar();
                Var array = frame.popVar();
                frame.pushAssign(new Expr.ArrayGet(array, index), load.typeKind().slotSize() == 2);
            }
            case ArrayStoreInstruction ignored -> {
                Var value = frame.popVar();
                Var index = frame.popVar();
                Var array = frame.popVar();
                frame.out.add(new Stmt.ArrayPut(array, index, value, frame.bci, frame.line));
            }
            case TypeCheckInstruction check -> {
                Var value = frame.popVar();
                JvmType type = classType(check.type().asInternalName());
                frame.pushAssign(check.opcode() == Opcode.CHECKCAST ? new Expr.Cast(type, value) : new Expr.InstanceOf(type, value), false);
            }
            case OperatorInstruction operator -> operator(frame, operator);
            case ConvertInstruction convert -> {
                Var value = frame.popVar();
                frame.pushAssign(new Expr.Op(opcodeName(instruction), List.of(value)), convert.toType().slotSize() == 2);
            }
            case StackInstruction stack -> stack(frame, stack.opcode());
            case BranchInstruction branch -> {
                return branch(frame, branch);
            }
            case LookupSwitchInstruction lookup -> {
                return switchOf(frame, lookup.cases(), lookup.defaultTarget());
            }
            case TableSwitchInstruction table -> {
                return switchOf(frame, table.cases(), table.defaultTarget());
            }
            case ReturnInstruction ret -> {
                Optional<Var> value = ret.typeKind() == TypeKind.VOID ? Optional.empty() : Optional.of(frame.popVar());
                return new Terminator.Return(value, frame.bci, frame.line);
            }
            case ThrowInstruction ignored -> {
                return new Terminator.Throw(frame.popVar(), frame.bci, frame.line);
            }
            case MonitorInstruction ignored -> frame.pop();
            default -> {
                // nop
            }
        }
        return null;
    }

    /** A category-2 value takes slots n and n+1, so storing it, or into n+1 of an older one, kills the neighbour. */
    private void store(Frame frame, int slot, Val value, int size) {
        write(new Key(false, slot), frame.block, value);
        if (value.wide()) {
            write(new Key(false, slot + 1), frame.block, new Val(undefined(), false));
        }
        if (slot > 0) {
            Val before = currentDef.getOrDefault(frame.block, Map.of()).get(new Key(false, slot - 1));
            if (before != null && before.wide()) {
                write(new Key(false, slot - 1), frame.block, new Val(undefined(), false));
            }
        }
        Var target = value.var();
        if (!names.containsKey(target)) {
            localName(slot, frame.bci + size).ifPresent(name -> names.put(target, name));
        }
    }

    private static Expr constant(ConstantInstruction instruction) {
        if (instruction.opcode() == Opcode.ACONST_NULL) {
            return new Expr.Const(null, JvmType.of(TypeName.OBJECT));
        }
        ConstantDesc value = instruction.constantValue();
        return switch (value) {
            case Integer number -> new Expr.Const(number, JvmType.INT);
            case Long number -> new Expr.Const(number, JvmType.LONG);
            case Float number -> new Expr.Const(number, new JvmType.Primitive('F'));
            case Double number -> new Expr.Const(number, JvmType.DOUBLE);
            case String text -> new Expr.Const(text, JvmType.of(TypeName.of("java.lang.String")));
            case ClassDesc type -> new Expr.ClassConst(JvmType.parse(type.descriptorString()));
            default -> new Expr.OtherConst(value.toString());
        };
    }

    private void field(Frame frame, FieldInstruction field) {
        JvmType type = JvmType.parse(field.type().stringValue());
        FieldRef ref = new FieldRef(TypeName.ofInternal(field.owner().asInternalName()), field.name().stringValue(), type);
        boolean wide = type.isCategory2();
        switch (field.opcode()) {
            case GETFIELD -> {
                Var base = frame.popVar();
                frame.pushAssign(new Expr.GetField(base, ref), wide);
            }
            case GETSTATIC -> frame.pushAssign(new Expr.GetStatic(ref), wide);
            case PUTFIELD -> {
                Var value = frame.popVar();
                Var base = frame.popVar();
                frame.out.add(new Stmt.PutField(base, ref, value, frame.bci, frame.line));
            }
            case PUTSTATIC -> frame.out.add(new Stmt.PutStatic(ref, frame.popVar(), frame.bci, frame.line));
            default -> throw new Unsupported("field opcode " + field.opcode());
        }
    }

    private void invoke(Frame frame, InvokeInstruction invoke) {
        String descriptor = invoke.type().stringValue();
        int count = JvmType.parameters(descriptor).size();
        List<Var> args = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            args.addFirst(frame.popVar());
        }
        String ownerName = invoke.owner().asInternalName();
        TypeName owner = ownerName.startsWith("[") ? TypeName.OBJECT : TypeName.ofInternal(ownerName);
        MethodRef target = MethodRef.of(owner, invoke.name().stringValue(), descriptor);
        JvmType returnType = JvmType.returnType(descriptor);
        Expr.InvokeKind kind = switch (invoke.opcode()) {
            case INVOKEVIRTUAL -> Expr.InvokeKind.VIRTUAL;
            case INVOKEINTERFACE -> Expr.InvokeKind.INTERFACE;
            case INVOKESPECIAL -> Expr.InvokeKind.SPECIAL;
            default -> Expr.InvokeKind.STATIC;
        };
        if (kind == Expr.InvokeKind.STATIC) {
            if (ACCESSOR.matcher(target.name()).matches() && inlineAccessor(frame, target, args, returnType)) {
                return;
            }
            emitCall(frame, new Expr.Invoke(kind, target, Optional.empty(), args), returnType);
            return;
        }
        Var receiver = frame.popVar();
        if (kind == Expr.InvokeKind.SPECIAL && target.name().equals("<init>") && uninitialized.containsKey(receiver)) {
            TypeName type = uninitialized.remove(receiver);
            Var created = frame.assign(new Expr.New(type, new MethodKey("<init>", descriptor), args));
            aliases.put(receiver, created);
            return;
        }
        emitCall(frame, new Expr.Invoke(kind, target, Optional.of(receiver), args), returnType);
    }

    private void emitCall(Frame frame, Expr call, JvmType returnType) {
        if (returnType.equals(JvmType.VOID)) {
            frame.out.add(new Stmt.Eval(call, frame.bci, frame.line));
        } else {
            frame.pushAssign(call, returnType.isCategory2());
        }
    }

    /** Copies a straight-line accessor's statements in place of the call, with its parameters bound to the arguments. */
    private boolean inlineAccessor(Frame frame, MethodRef target, List<Var> args, JvmType returnType) {
        Optional<Body> found = accessors.accessor(target);
        if (found.isEmpty() || found.get().blocks().size() != 1 || found.get().params().size() != args.size()) {
            return false;
        }
        Block only = found.get().blocks().getFirst();
        if (!only.phis().isEmpty() || !(only.terminator() instanceof Terminator.Return ret)
                || ret.value().isPresent() == returnType.equals(JvmType.VOID)) {
            return false;
        }
        Map<Var, Var> mapping = new HashMap<>();
        for (int i = 0; i < args.size(); i++) {
            mapping.put(found.get().params().get(i), args.get(i));
        }
        for (Stmt statement : only.statements()) {
            if (statement instanceof Stmt.Assign assign) {
                mapping.put(assign.target(), newVar());
            }
        }
        for (Stmt statement : only.statements()) {
            if (!mapping.keySet().containsAll(statement.operands())) {
                return false;
            }
        }
        if (ret.value().isPresent() && !mapping.containsKey(ret.value().get())) {
            return false;
        }
        for (Stmt statement : only.statements()) {
            Stmt copied = Rewrite.stmt(statement, mapping::get);
            frame.out.add(switch (copied) {
                case Stmt.Assign assign -> new Stmt.Assign(assign.target(), assign.expr(), frame.bci, frame.line);
                case Stmt.Eval eval -> new Stmt.Eval(eval.expr(), frame.bci, frame.line);
                case Stmt.PutField put -> new Stmt.PutField(put.base(), put.field(), put.value(), frame.bci, frame.line);
                case Stmt.PutStatic put -> new Stmt.PutStatic(put.field(), put.value(), frame.bci, frame.line);
                case Stmt.ArrayPut put -> new Stmt.ArrayPut(put.array(), put.index(), put.value(), frame.bci, frame.line);
            });
        }
        ret.value().ifPresent(value -> frame.push(mapping.get(value), returnType.isCategory2()));
        return true;
    }

    /**
     * The marker interfaces {@code LambdaMetafactory.altMetafactory} adds ({@code FLAG_MARKERS}, 2): after the three
     * method arguments come the flags, then the count of markers and the markers (an intersection cast's
     * {@code (Runnable & Hook) () -> {}}).
     */
    private static List<TypeName> markers(DirectMethodHandleDesc bootstrap, List<java.lang.constant.ConstantDesc> args) {
        if (!bootstrap.methodName().equals("altMetafactory") || args.size() < 4 || !(args.get(3) instanceof Integer flags) || (flags & 2) == 0
                || args.size() < 5 || !(args.get(4) instanceof Integer count)) {
            return List.of();
        }
        List<TypeName> markers = new ArrayList<>();
        for (int i = 0; i < count && 5 + i < args.size(); i++) {
            if (args.get(5 + i) instanceof java.lang.constant.ClassDesc marker && !marker.isPrimitive() && !marker.isArray()) {
                markers.add(TypeName.of(binaryName(marker)));
            }
        }
        return List.copyOf(markers);
    }

    private void invokeDynamic(Frame frame, InvokeDynamicInstruction dynamic) {
        MethodTypeDesc type = dynamic.typeSymbol();
        List<Var> args = new ArrayList<>();
        for (int i = 0; i < type.parameterCount(); i++) {
            args.addFirst(frame.popVar());
        }
        DirectMethodHandleDesc bootstrap = dynamic.bootstrapMethod();
        String bootstrapOwner = binaryName(bootstrap.owner());
        JvmType result = JvmType.parse(type.returnType().descriptorString());
        Expr expr;
        if (bootstrapOwner.equals(LAMBDA_METAFACTORY) && dynamic.bootstrapArgs().size() >= 2
                && dynamic.bootstrapArgs().get(1) instanceof DirectMethodHandleDesc impl) {
            TypeName iface = TypeName.of(binaryName(type.returnType()));
            MethodRef implementation = MethodRef.of(TypeName.of(binaryName(impl.owner())), impl.methodName(), impl.lookupDescriptor());
            expr = new Expr.FnRef(iface, dynamic.name().stringValue(), implementation, refKind(impl.kind()), args, markers(bootstrap, dynamic.bootstrapArgs()));
        } else if (bootstrapOwner.equals(STRING_CONCAT_FACTORY)) {
            expr = concat(bootstrap.methodName(), dynamic.bootstrapArgs(), args);
        } else {
            expr = new Expr.Opaque("indy " + bootstrapOwner + "." + bootstrap.methodName(), args);
            if (!QUIET_BOOTSTRAPS.contains(bootstrapOwner)) {
                diagnostics.add(Diagnostic.info("OPAQUE_INVOKEDYNAMIC", "invokedynamic with bootstrap " + bootstrapOwner + "."
                        + bootstrap.methodName() + " is not modelled",
                        Location.code(method.owner().binaryName(), method.key().render(), frame.line, frame.bci)));
            }
        }
        emitCall(frame, expr, result);
    }

    /** {@code makeConcatWithConstants}' recipe: \1 is the next argument, \2 the next constant, the rest literal text. */
    private static Expr concat(String bootstrapName, List<ConstantDesc> bootstrapArgs, List<Var> args) {
        List<Expr.Concat.Part> parts = new ArrayList<>();
        if (!bootstrapName.equals("makeConcatWithConstants") || bootstrapArgs.isEmpty() || !(bootstrapArgs.getFirst() instanceof String recipe)) {
            args.forEach(arg -> parts.add(new Expr.Concat.Value(arg)));
            return new Expr.Concat(parts);
        }
        int nextArg = 0;
        int nextConstant = 1;
        for (char c : recipe.toCharArray()) {
            switch (c) {
                case '\u0001' -> parts.add(new Expr.Concat.Value(args.get(nextArg++)));
                case '\u0002' -> parts.add(new Expr.Concat.Literal(String.valueOf(bootstrapArgs.get(nextConstant++))));
                default -> parts.add(new Expr.Concat.Literal(String.valueOf(c)));
            }
        }
        return new Expr.Concat(mergeLiterals(parts));
    }

    /** Joins adjacent literal parts and drops empty ones. */
    static List<Expr.Concat.Part> mergeLiterals(List<Expr.Concat.Part> parts) {
        List<Expr.Concat.Part> merged = new ArrayList<>();
        for (Expr.Concat.Part part : parts) {
            if (part instanceof Expr.Concat.Literal literal) {
                if (literal.text().isEmpty()) {
                    continue;
                }
                if (!merged.isEmpty() && merged.getLast() instanceof Expr.Concat.Literal previous) {
                    merged.set(merged.size() - 1, new Expr.Concat.Literal(previous.text() + literal.text()));
                    continue;
                }
            }
            merged.add(part);
        }
        return merged;
    }

    private static Expr.RefKind refKind(DirectMethodHandleDesc.Kind kind) {
        return switch (kind) {
            case STATIC, INTERFACE_STATIC -> Expr.RefKind.STATIC;
            case VIRTUAL -> Expr.RefKind.VIRTUAL;
            case INTERFACE_VIRTUAL -> Expr.RefKind.INTERFACE;
            case SPECIAL, INTERFACE_SPECIAL -> Expr.RefKind.SPECIAL;
            case CONSTRUCTOR -> Expr.RefKind.CONSTRUCTOR;
            default -> Expr.RefKind.OTHER;
        };
    }

    private void operator(Frame frame, OperatorInstruction operator) {
        Opcode opcode = operator.opcode();
        boolean unary = switch (opcode) {
            case ARRAYLENGTH, INEG, LNEG, FNEG, DNEG -> true;
            default -> false;
        };
        boolean producesInt = switch (opcode) {
            case ARRAYLENGTH, LCMP, FCMPL, FCMPG, DCMPL, DCMPG -> true;
            default -> false;
        };
        List<Var> inputs = new ArrayList<>();
        inputs.addFirst(frame.popVar());
        if (!unary) {
            inputs.addFirst(frame.popVar());
        }
        frame.pushAssign(new Expr.Op(opcodeName(operator), inputs), !producesInt && operator.typeKind().slotSize() == 2);
    }

    /** The JVM's stack shuffles, by category as JVMS §6.5 defines each form. */
    private static void stack(Frame frame, Opcode opcode) {
        switch (opcode) {
            case POP -> frame.pop();
            case POP2 -> {
                if (!frame.pop().wide()) {
                    frame.pop();
                }
            }
            case DUP -> {
                Val v1 = frame.pop();
                pushAll(frame, v1, v1);
            }
            case DUP_X1 -> {
                Val v1 = frame.pop();
                Val v2 = frame.pop();
                pushAll(frame, v1, v2, v1);
            }
            case DUP_X2 -> {
                Val v1 = frame.pop();
                Val v2 = frame.pop();
                if (v2.wide()) {
                    pushAll(frame, v1, v2, v1);
                } else {
                    Val v3 = frame.pop();
                    pushAll(frame, v1, v3, v2, v1);
                }
            }
            case DUP2 -> {
                Val v1 = frame.pop();
                if (v1.wide()) {
                    pushAll(frame, v1, v1);
                } else {
                    Val v2 = frame.pop();
                    pushAll(frame, v2, v1, v2, v1);
                }
            }
            case DUP2_X1 -> {
                Val v1 = frame.pop();
                Val v2 = frame.pop();
                if (v1.wide()) {
                    pushAll(frame, v1, v2, v1);
                } else {
                    Val v3 = frame.pop();
                    pushAll(frame, v2, v1, v3, v2, v1);
                }
            }
            case DUP2_X2 -> {
                Val v1 = frame.pop();
                Val v2 = frame.pop();
                if (v1.wide() && v2.wide()) {
                    pushAll(frame, v1, v2, v1);
                } else if (v1.wide()) {
                    Val v3 = frame.pop();
                    pushAll(frame, v1, v3, v2, v1);
                } else {
                    Val v3 = frame.pop();
                    if (v3.wide()) {
                        pushAll(frame, v2, v1, v3, v2, v1);
                    } else {
                        Val v4 = frame.pop();
                        pushAll(frame, v2, v1, v4, v3, v2, v1);
                    }
                }
            }
            case SWAP -> {
                Val v1 = frame.pop();
                Val v2 = frame.pop();
                pushAll(frame, v1, v2);
            }
            default -> throw new Unsupported("stack opcode " + opcode);
        }
    }

    private static void pushAll(Frame frame, Val... values) {
        for (Val value : values) {
            frame.push(value);
        }
    }

    private Terminator branch(Frame frame, BranchInstruction branch) {
        int target = blockOf(branch.target());
        Opcode opcode = branch.opcode();
        if (opcode == Opcode.GOTO || opcode == Opcode.GOTO_W) {
            return new Terminator.Goto(target, frame.bci, frame.line);
        }
        int next = blockOfInsn[frame.index + 1];
        return switch (opcode) {
            case IFEQ, IFNE, IFLT, IFGE, IFGT, IFLE, IFNULL, IFNONNULL -> {
                Var value = frame.popVar();
                yield new Terminator.Branch(condition(opcode), value, Optional.empty(), target, next, frame.bci, frame.line);
            }
            default -> {
                Var right = frame.popVar();
                Var left = frame.popVar();
                yield new Terminator.Branch(condition(opcode), left, Optional.of(right), target, next, frame.bci, frame.line);
            }
        };
    }

    private static String condition(Opcode opcode) {
        return switch (opcode) {
            case IFEQ, IF_ICMPEQ, IF_ACMPEQ, IFNULL -> "eq";
            case IFNE, IF_ICMPNE, IF_ACMPNE, IFNONNULL -> "ne";
            case IFLT, IF_ICMPLT -> "lt";
            case IFGE, IF_ICMPGE -> "ge";
            case IFGT, IF_ICMPGT -> "gt";
            case IFLE, IF_ICMPLE -> "le";
            default -> throw new Unsupported("branch opcode " + opcode);
        };
    }

    private Terminator switchOf(Frame frame, List<SwitchCase> cases, Label defaultTarget) {
        Var key = frame.popVar();
        TreeMap<Integer, Integer> targets = new TreeMap<>();
        cases.forEach(item -> targets.put(item.caseValue(), blockOf(item.target())));
        return new Terminator.Switch(key, targets, blockOf(defaultTarget), frame.bci, frame.line);
    }

    private static String opcodeName(Instruction instruction) {
        return instruction.opcode().name().toLowerCase(Locale.ROOT);
    }

    private static JvmType primitive(TypeKind kind) {
        return JvmType.parse(kind.upperBound().descriptorString());
    }

    private static JvmType classType(String internalName) {
        return internalName.startsWith("[") ? JvmType.parse(internalName) : JvmType.of(TypeName.ofInternal(internalName));
    }

    private static String binaryName(ClassDesc type) {
        String descriptor = type.descriptorString();
        return descriptor.startsWith("L") ? descriptor.substring(1, descriptor.length() - 1).replace('/', '.') : "java.lang.Object";
    }

    // ---- Output ----

    private Body finish(List<Integer> reachable) {
        removeTrivialPhis();
        List<Integer> order = new ArrayList<>(reachable);
        if (predecessors.get(0).size() > 1) {
            order.addFirst(PRE_ENTRY);
        }
        Map<Integer, Integer> blockIds = new HashMap<>();
        for (int i = 0; i < order.size(); i++) {
            blockIds.put(order.get(i), i);
        }
        List<Block> blocks = new ArrayList<>();
        for (int original : order) {
            List<Phi> blockPhis = new ArrayList<>();
            for (PhiBuilder phi : phis.values()) {
                if (phi.block == original && !aliases.containsKey(phi.target)) {
                    blockPhis.add(Rewrite.phi(new Phi(phi.target, new TreeMap<>(phi.operands)), this::resolve, blockIds::get));
                }
            }
            List<Stmt> body = statements.get(original).stream().map(statement -> Rewrite.stmt(statement, this::resolve)).toList();
            Terminator terminator = Rewrite.terminator(terminators.get(original), this::resolve, blockIds::get);
            List<Integer> catches = exceptionSuccessors.getOrDefault(original, List.of()).stream().map(blockIds::get).toList();
            blocks.add(new Block(blockIds.get(original), blockPhis, body, terminator, catches));
        }
        return renumber(BuilderChains.fold(blocks));
    }

    /** Braun's trivial phi removal, repeated until nothing changes (removing one can make another trivial). */
    private void removeTrivialPhis() {
        boolean changed = true;
        while (changed) {
            changed = false;
            for (PhiBuilder phi : phis.values()) {
                if (!aliases.containsKey(phi.target) && !tryRemoveTrivial(phi).equals(phi.target)) {
                    changed = true;
                }
            }
        }
    }

    /**
     * Numbers variables in definition order (parameters, then each block's phis and assignments), so the output
     * doesn't depend on the order the lifter created them in. An undefined value that is still read gets an explicit
     * definition at the top of the entry block.
     */
    private Body renumber(List<Block> blocks) {
        Set<Var> used = new HashSet<>();
        for (Block block : blocks) {
            block.phis().forEach(phi -> used.addAll(phi.inputs().values()));
            block.statements().forEach(statement -> used.addAll(statement.operands()));
            used.addAll(block.terminator().operands());
        }
        List<Block> withUndefined = new ArrayList<>(blocks);
        if (undefined != null && used.contains(undefined)) {
            Block entry = blocks.getFirst();
            List<Stmt> first = new ArrayList<>();
            first.add(new Stmt.Assign(undefined, new Expr.Opaque("undefined", List.of()), 0, 0));
            first.addAll(entry.statements());
            withUndefined.set(0, new Block(entry.id(), entry.phis(), first, entry.terminator(), entry.exceptionSuccessors()));
        }
        Map<Var, Var> numbers = new HashMap<>();
        params.forEach(param -> numbers.put(param, new Var(numbers.size())));
        for (Block block : withUndefined) {
            block.phis().forEach(phi -> numbers.putIfAbsent(phi.target(), new Var(numbers.size())));
            for (Stmt statement : block.statements()) {
                if (statement instanceof Stmt.Assign assign) {
                    numbers.putIfAbsent(assign.target(), new Var(numbers.size()));
                }
            }
        }
        UnaryOperator<Var> mapping = var -> numbers.computeIfAbsent(var, ignored -> new Var(numbers.size()));
        List<Block> renumbered = new ArrayList<>();
        for (Block block : withUndefined) {
            renumbered.add(new Block(block.id(),
                    block.phis().stream().map(phi -> Rewrite.phi(phi, mapping, id -> id)).toList(),
                    block.statements().stream().map(statement -> Rewrite.stmt(statement, mapping)).toList(),
                    Rewrite.terminator(block.terminator(), mapping, id -> id),
                    block.exceptionSuccessors()));
        }
        SortedMap<Var, String> named = new TreeMap<>();
        new TreeMap<>(names).forEach((var, name) -> {
            Var number = numbers.get(resolve(var));
            if (number != null) {
                named.putIfAbsent(number, name);
            }
        });
        return new Body(method, params.stream().map(numbers::get).toList(), renumbered, named, diagnostics);
    }
}
