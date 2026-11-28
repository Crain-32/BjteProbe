package dev.crain.bjteprobe.classfile;

import static java.lang.constant.ConstantDescs.CD_String;
import static java.lang.constant.ConstantDescs.CD_void;
import static org.assertj.core.api.Assertions.assertThat;

import dev.crain.bjteprobe.code.MethodRef;
import dev.crain.bjteprobe.code.TypeName;
import dev.crain.bjteprobe.code.ir.Body;
import dev.crain.bjteprobe.code.ir.Expr;
import dev.crain.bjteprobe.code.ir.Stmt;
import dev.crain.bjteprobe.code.ir.Terminator;
import dev.crain.bjteprobe.code.ir.Var;
import java.lang.classfile.ClassFile;
import java.lang.classfile.CodeBuilder;
import java.lang.classfile.Label;
import java.lang.classfile.MethodModel;
import java.lang.classfile.instruction.DiscontinuedInstruction;
import java.lang.classfile.instruction.SwitchCase;
import java.lang.constant.ClassDesc;
import java.lang.constant.MethodTypeDesc;
import java.util.List;
import java.util.function.Consumer;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

/** Hand-assembled methods, one per bytecode shape the lifter has to get right. */
class LifterTest {
    private static final ClassDesc T = ClassDesc.of("t.T");

    private static MethodModel assemble(int version, ClassFile classFile, String descriptor, Consumer<CodeBuilder> code) {
        byte[] bytes = classFile.build(T, type -> type.withVersion(version, 0).withMethodBody("m", MethodTypeDesc.ofDescriptor(descriptor),
                ClassFile.ACC_PUBLIC | ClassFile.ACC_STATIC, code));
        return ClassFile.of().parse(bytes).methods().stream().filter(method -> method.methodName().equalsString("m")).findFirst().orElseThrow();
    }

    private static Body lift(String descriptor, Consumer<CodeBuilder> code) {
        MethodModel model = assemble(ClassFile.JAVA_17_VERSION, ClassFile.of(), descriptor, code);
        Body body = Lifter.liftForTest(MethodRef.of(TypeName.of("t.T"), "m", descriptor), model).getKey();
        assertThat(SsaCheck.problems(body)).as(body.render()).isEmpty();
        return body;
    }

    private static void sink(CodeBuilder code, String descriptor) {
        code.invokestatic(T, "sink", MethodTypeDesc.ofDescriptor(descriptor));
    }

    /** The variable ids passed to the first {@code sink} call. */
    private static List<Integer> sinkArgs(Body body) {
        return body.blocks().stream().flatMap(block -> block.statements().stream())
                .filter(statement -> statement instanceof Stmt.Eval eval && eval.expr() instanceof Expr.Invoke invoke
                        && invoke.method().name().equals("sink"))
                .map(statement -> ((Expr.Invoke) ((Stmt.Eval) statement).expr()).args().stream().map(Var::id).toList())
                .findFirst().orElseThrow();
    }

    static Stream<Arguments> stackForms() {
        return Stream.of(
                Arguments.of("dup", "(I)V", (Consumer<CodeBuilder>) code -> code.iload(0).dup(), "(II)V", List.of(0, 0)),
                Arguments.of("dup_x1", "(II)V", (Consumer<CodeBuilder>) code -> code.iload(0).iload(1).dup_x1(), "(III)V", List.of(1, 0, 1)),
                Arguments.of("dup_x2 form 1", "(III)V", (Consumer<CodeBuilder>) code -> code.iload(0).iload(1).iload(2).dup_x2(),
                        "(IIII)V", List.of(2, 0, 1, 2)),
                Arguments.of("dup_x2 form 2", "(JI)V", (Consumer<CodeBuilder>) code -> code.lload(0).iload(2).dup_x2(), "(IJI)V",
                        List.of(1, 0, 1)),
                Arguments.of("dup2 form 1", "(II)V", (Consumer<CodeBuilder>) code -> code.iload(0).iload(1).dup2(), "(IIII)V",
                        List.of(0, 1, 0, 1)),
                Arguments.of("dup2 form 2", "(J)V", (Consumer<CodeBuilder>) code -> code.lload(0).dup2(), "(JJ)V", List.of(0, 0)),
                Arguments.of("dup2_x1 form 1", "(III)V", (Consumer<CodeBuilder>) code -> code.iload(0).iload(1).iload(2).dup2_x1(),
                        "(IIIII)V", List.of(1, 2, 0, 1, 2)),
                Arguments.of("dup2_x1 form 2", "(IJ)V", (Consumer<CodeBuilder>) code -> code.iload(0).lload(1).dup2_x1(), "(JIJ)V",
                        List.of(1, 0, 1)),
                Arguments.of("dup2_x2 form 1", "(IIII)V",
                        (Consumer<CodeBuilder>) code -> code.iload(0).iload(1).iload(2).iload(3).dup2_x2(), "(IIIIII)V",
                        List.of(2, 3, 0, 1, 2, 3)),
                Arguments.of("dup2_x2 form 2", "(IIJ)V", (Consumer<CodeBuilder>) code -> code.iload(0).iload(1).lload(2).dup2_x2(),
                        "(JIIJ)V", List.of(2, 0, 1, 2)),
                Arguments.of("dup2_x2 form 3", "(JII)V", (Consumer<CodeBuilder>) code -> code.lload(0).iload(2).iload(3).dup2_x2(),
                        "(IIJII)V", List.of(1, 2, 0, 1, 2)),
                Arguments.of("dup2_x2 form 4", "(JJ)V", (Consumer<CodeBuilder>) code -> code.lload(0).lload(2).dup2_x2(), "(JJJ)V",
                        List.of(1, 0, 1)),
                Arguments.of("pop2 form 1", "(III)V", (Consumer<CodeBuilder>) code -> code.iload(0).iload(1).iload(2).pop2(), "(I)V",
                        List.of(0)),
                Arguments.of("pop2 form 2", "(IJ)V", (Consumer<CodeBuilder>) code -> code.iload(0).lload(1).pop2(), "(I)V", List.of(0)),
                Arguments.of("swap", "(II)V", (Consumer<CodeBuilder>) code -> code.iload(0).iload(1).swap(), "(II)V", List.of(1, 0)));
    }

    /** Each JVMS §6.5 form, checked by which parameters reach {@code sink} in which order. */
    @ParameterizedTest(name = "{0}")
    @MethodSource("stackForms")
    void stackForms(String name, String descriptor, Consumer<CodeBuilder> shuffle, String sinkDescriptor, List<Integer> expected) {
        Body body = lift(descriptor, code -> {
            shuffle.accept(code);
            sink(code, sinkDescriptor);
            code.return_();
        });
        assertThat(sinkArgs(body)).isEqualTo(expected);
    }

    @Test
    void valueCrossingBlocksOnTheStackGetsAPhi() {
        // sink(a, b != 0 ? 1 : 2): a stays on the stack across the branch.
        Body body = lift("(II)V", code -> {
            Label otherwise = code.newLabel();
            Label join = code.newLabel();
            code.iload(0).iload(1).ifeq(otherwise).iconst_1().goto_(join).labelBinding(otherwise).iconst_2().labelBinding(join);
            sink(code, "(II)V");
            code.return_();
        });
        List<Integer> args = sinkArgs(body);
        assertThat(args.getFirst()).as("a reaches the join unchanged, so its phi is removed").isZero();
        assertThat(body.phi(new Var(args.get(1)))).as(body.render()).isPresent();
        assertThat(body.phi(new Var(args.get(1))).orElseThrow().inputs()).hasSize(2);
    }

    @Test
    void constructorCallReplacesTheUninitialisedValueEvenAcrossABranch() {
        // return new String(flag != 0 ? "a" : "b"): the new and the <init> are in different blocks.
        Body body = lift("(I)Ljava/lang/String;", code -> {
            Label otherwise = code.newLabel();
            Label join = code.newLabel();
            code.new_(CD_String).dup().iload(0).ifeq(otherwise).ldc("a").goto_(join).labelBinding(otherwise).ldc("b").labelBinding(join)
                    .invokespecial(CD_String, "<init>", MethodTypeDesc.of(CD_void, CD_String)).areturn();
        });
        Terminator.Return ret = (Terminator.Return) body.blocks().getLast().terminator();
        Expr created = body.definition(ret.value().orElseThrow()).orElseThrow();
        assertThat(created).isInstanceOf(Expr.New.class);
        assertThat(created.render()).startsWith("new java.lang.String");
        assertThat(body.phi(created.operands().getFirst())).isPresent();
    }

    @Test
    void loopVariableGetsAPhiAtTheHeader() {
        // int i = 0; while (i < n) i++; return i;
        Body body = lift("(I)I", code -> {
            Label head = code.newLabel();
            Label end = code.newLabel();
            code.iconst_0().istore(1).labelBinding(head).iload(1).iload(0).if_icmpge(end).iinc(1, 1).goto_(head).labelBinding(end).iload(1)
                    .ireturn();
        });
        assertThat(body.render()).contains("= phi(b0: ", "iadd");
        Terminator.Return ret = (Terminator.Return) body.blocks().getLast().terminator();
        assertThat(body.phi(ret.value().orElseThrow())).as(body.render()).isPresent();
    }

    @Test
    void parameterReassignedInALoopAtOffsetZeroGetsAPhi() {
        // while (true) { n = n + 1; sink(n); } — the loop header is the first instruction.
        Body body = lift("(I)V", code -> {
            Label head = code.newLabel();
            code.labelBinding(head).iinc(0, 1).iload(0);
            sink(code, "(I)V");
            code.goto_(head);
        });
        assertThat(body.blocks().getFirst().statements()).isEmpty();
        assertThat(body.blocks().get(1).phis()).as(body.render()).hasSize(1);
    }

    @Test
    void handlerReceivesTheCaughtExceptionAndEveryCallInTheTryCanReachIt() {
        // try { sink(); sink(); return 0; } catch (RuntimeException e) { return 1; }
        Body body = lift("()I", code -> {
            Label start = code.newLabel();
            Label end = code.newLabel();
            Label handler = code.newLabel();
            code.labelBinding(start);
            sink(code, "()V");
            sink(code, "()V");
            code.iconst_0().ireturn().labelBinding(end).labelBinding(handler).astore(0).iconst_1().ireturn();
            code.exceptionCatch(start, end, handler, ClassDesc.of("java.lang.RuntimeException"));
        });
        assertThat(body.render()).contains("caught java.lang.RuntimeException");
        long blocksReachingHandler = body.blocks().stream().filter(block -> !block.exceptionSuccessors().isEmpty()).count();
        assertThat(blocksReachingHandler).as(body.render()).isGreaterThanOrEqualTo(2);
    }

    @Test
    void switchKeepsItsCases() {
        Body body = lift("(I)I", code -> {
            Label one = code.newLabel();
            Label five = code.newLabel();
            Label other = code.newLabel();
            code.iload(0).lookupswitch(other, List.of(SwitchCase.of(1, one), SwitchCase.of(5, five)))
                    .labelBinding(one).bipush(10).ireturn()
                    .labelBinding(five).bipush(50).ireturn()
                    .labelBinding(other).iconst_0().ireturn();
        });
        Terminator.Switch sw = (Terminator.Switch) body.blocks().getFirst().terminator();
        assertThat(sw.cases()).containsOnlyKeys(1, 5);
        assertThat(body.blocks()).hasSize(4);
    }

    @Test
    void longStoreKeepsItsCategoryThroughALocal() {
        // long x = a; sink(x, x) with dup2 on the reloaded value: one wide value, not two narrow ones.
        Body body = lift("(J)V", code -> {
            code.lload(0).lstore(2).lload(2).dup2();
            sink(code, "(JJ)V");
            code.return_();
        });
        assertThat(sinkArgs(body)).isEqualTo(List.of(0, 0));
    }

    @Test
    void subroutinesAreReportedNotLifted() {
        MethodModel model = assemble(49, ClassFile.of(ClassFile.StackMapsOption.DROP_STACK_MAPS), "()V", code -> {
            Label subroutine = code.newLabel();
            code.with(DiscontinuedInstruction.JsrInstruction.of(subroutine));
            code.return_();
            code.labelBinding(subroutine).astore(0).with(DiscontinuedInstruction.RetInstruction.of(0));
        });
        Body body = Lifter.lift(MethodRef.of(TypeName.of("t.T"), "m", "()V"), model, Lifter.Accessors.NONE).orElseThrow();
        assertThat(body.blocks()).isEmpty();
        assertThat(body.diagnostics()).singleElement().satisfies(diagnostic -> assertThat(diagnostic.code()).isEqualTo("UNSUPPORTED_BYTECODE"));
    }
}
