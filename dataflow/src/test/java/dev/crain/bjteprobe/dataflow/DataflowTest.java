package dev.crain.bjteprobe.dataflow;

import static java.lang.constant.ConstantDescs.CD_Object;
import static java.lang.constant.ConstantDescs.CD_String;
import static org.assertj.core.api.Assertions.assertThat;

import dev.crain.bjteprobe.classfile.ClassFileCodeIndex;
import dev.crain.bjteprobe.classfile.Inputs;
import dev.crain.bjteprobe.code.MethodRef;
import dev.crain.bjteprobe.code.TypeName;
import dev.crain.bjteprobe.code.input.Input;
import dev.crain.bjteprobe.code.ir.Body;
import java.io.IOException;
import java.lang.classfile.ClassFile;
import java.lang.classfile.CodeBuilder;
import java.lang.classfile.Label;
import java.lang.classfile.instruction.SwitchCase;
import java.lang.constant.ClassDesc;
import java.lang.constant.MethodTypeDesc;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.Consumer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Hand-assembled methods for the shapes the fixpoint must handle. */
class DataflowTest {
    private static final ClassDesc T = ClassDesc.of("t.T");

    @TempDir
    Path dir;

    private final List<Input> inputs = new ArrayList<>();

    @AfterEach
    void close() {
        inputs.forEach(Input::close);
    }

    private Body lift(String name, String descriptor, Consumer<CodeBuilder> code) throws IOException {
        byte[] bytes = ClassFile.of().build(T, type -> type.withMethodBody(name, MethodTypeDesc.ofDescriptor(descriptor),
                ClassFile.ACC_PUBLIC | ClassFile.ACC_STATIC, code));
        Path classes = Files.createDirectories(dir.resolve(name));
        Files.createDirectories(classes.resolve("t"));
        Files.write(classes.resolve("t/T.class"), bytes);
        Input input = Inputs.builder().application(classes).build();
        inputs.add(input);
        return ClassFileCodeIndex.of(input).body(MethodRef.of(TypeName.of("t.T"), name, descriptor)).orElseThrow();
    }

    private static void sink(CodeBuilder code, String descriptor) {
        code.invokestatic(T, "sink", MethodTypeDesc.ofDescriptor(descriptor));
    }

    private static Val onlyArg(Flow flow, String method) {
        List<CallFact> calls = flow.callsTo(method);
        assertThat(calls).as(flow.render()).hasSize(1);
        return calls.getFirst().invocation().args().getFirst();
    }

    /**
     * Kotlin's default arguments: {@code greet$default(name, mask, marker)} replaces each parameter whose mask bit is
     * set with its default, then calls {@code greet}. Knowing the mask decides the branch.
     */
    private Body defaultMask() throws IOException {
        return lift("greet$default", "(Ljava/lang/String;ILjava/lang/Object;)Ljava/lang/String;", code -> {
            Label call = code.newLabel();
            code.iload(1).iconst_1().iand().ifeq(call).ldc("world").astore(0).labelBinding(call).aload(0)
                    .invokestatic(T, "greet", MethodTypeDesc.of(CD_String, CD_String)).areturn();
        });
    }

    @Test
    void defaultMaskUnknownKeepsBothValues() throws IOException {
        Flow flow = Dataflow.analyze(defaultMask());
        assertThat(onlyArg(flow, "greet").render()).isEqualTo("oneof(\"world\" | p0)");
    }

    @Test
    void defaultMaskKnownPrunesTheOtherBranch() throws IOException {
        Body body = defaultMask();
        Val name = new Val.Param(0, Optional.of("name"));
        Val marker = new Val.Const(null, dev.crain.bjteprobe.code.JvmType.of(TypeName.OBJECT));

        Flow defaulted = Dataflow.analyze(body, List.of(name, Val.Const.of(1), marker), Calls.UNKNOWN);
        assertThat(onlyArg(defaulted, "greet")).isEqualTo(Val.Const.of("world"));

        Flow given = Dataflow.analyze(body, List.of(name, Val.Const.of(0), marker), Calls.UNKNOWN);
        assertThat(onlyArg(given, "greet")).isEqualTo(name);
        assertThat(given.reachable()).hasSizeLessThan(body.blocks().size());
    }

    @Test
    void loopIsWidenedButKeepsItsSources() throws IOException {
        // String s = ""; for (int i = 0; i < n; i++) s = s + sep; return s;
        Body body = lift("repeat", "(ILjava/lang/String;)Ljava/lang/String;", code -> {
            Label head = code.newLabel();
            Label end = code.newLabel();
            code.ldc("").astore(2).iconst_0().istore(3).labelBinding(head).iload(3).iload(0).if_icmpge(end)
                    .new_(ClassDesc.of("java.lang.StringBuilder")).dup()
                    .invokespecial(ClassDesc.of("java.lang.StringBuilder"), "<init>", MethodTypeDesc.ofDescriptor("()V"))
                    .aload(2).invokevirtual(ClassDesc.of("java.lang.StringBuilder"), "append",
                            MethodTypeDesc.ofDescriptor("(Ljava/lang/String;)Ljava/lang/StringBuilder;"))
                    .aload(1).invokevirtual(ClassDesc.of("java.lang.StringBuilder"), "append",
                            MethodTypeDesc.ofDescriptor("(Ljava/lang/String;)Ljava/lang/StringBuilder;"))
                    .invokevirtual(ClassDesc.of("java.lang.StringBuilder"), "toString", MethodTypeDesc.ofDescriptor("()Ljava/lang/String;"))
                    .astore(2).iinc(3, 1).goto_(head).labelBinding(end).aload(2).areturn();
        });
        Flow flow = Dataflow.analyze(body);
        // The header phi for s is widened, and the exit reads it: the widened value, still fed by sep.
        assertThat(flow.returned().orElseThrow().render()).as(flow.render()).isEqualTo("opaque(widened){p1}");
        assertThat(flow.diagnostics()).isEmpty();
    }

    @Test
    void tooManyAlternativesBecomeOpaque() throws IOException {
        // switch (k) { case 0: return "s0"; ... case 9: return "s9"; default: return "other"; }
        Body body = lift("pick", "(I)Ljava/lang/String;", code -> {
            Label other = code.newLabel();
            List<SwitchCase> cases = new ArrayList<>();
            List<Label> labels = new ArrayList<>();
            for (int i = 0; i < 10; i++) {
                Label label = code.newLabel();
                labels.add(label);
                cases.add(SwitchCase.of(i, label));
            }
            code.iload(0).tableswitch(0, 9, other, cases);
            for (int i = 0; i < 10; i++) {
                code.labelBinding(labels.get(i)).ldc("s" + i).areturn();
            }
            code.labelBinding(other).ldc("other").areturn();
        });
        Flow flow = Dataflow.analyze(body);
        assertThat(flow.returned().orElseThrow()).isInstanceOf(Val.Opaque.class);

        Flow known = Dataflow.analyze(body, List.of(Val.Const.of(4)), Calls.UNKNOWN);
        assertThat(known.returned().orElseThrow()).isEqualTo(Val.Const.of("s4"));
    }

    @Test
    void varargsArrayKeepsItsElements() throws IOException {
        // sink(new Object[] {"a", p0})
        Body body = lift("varargs", "(Ljava/lang/String;)V", code -> {
            code.iconst_2().anewarray(CD_Object).dup().iconst_0().ldc("a").aastore().dup().iconst_1().aload(0).aastore();
            sink(code, "([Ljava/lang/Object;)V");
            code.return_();
        });
        Flow flow = Dataflow.analyze(body);
        assertThat(onlyArg(flow, "sink").render()).isEqualTo("Object[]{0: \"a\", 1: p0}");
    }

    @Test
    void sourcesSurviveEveryApproximation() {
        Val param = new Val.Param(0, Optional.of("id"));
        Val field = new Val.Field(new Val.This(), new dev.crain.bjteprobe.code.ir.FieldRef(TypeName.of("t.T"), "base",
                dev.crain.bjteprobe.code.JvmType.of(TypeName.of("java.lang.String"))));
        Val merged = null;
        for (int i = 0; i < Dataflow.MAX_OPTIONS; i++) {
            merged = Dataflow.merge(merged, Val.Const.of("c" + i));
        }
        merged = Dataflow.merge(Dataflow.merge(merged, param), field);
        assertThat(merged).isInstanceOf(Val.Opaque.class);
        assertThat(merged.sources()).extracting(Source::render).containsExactly("p0(id)", "this.base");
    }
}
