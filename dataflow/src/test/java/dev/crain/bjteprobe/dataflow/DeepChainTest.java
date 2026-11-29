package dev.crain.bjteprobe.dataflow;

import static org.assertj.core.api.Assertions.assertThat;

import dev.crain.bjteprobe.classfile.ClassFileCodeIndex;
import dev.crain.bjteprobe.classfile.Inputs;
import dev.crain.bjteprobe.code.CodeIndex;
import dev.crain.bjteprobe.code.MethodRef;
import dev.crain.bjteprobe.code.TypeName;
import dev.crain.bjteprobe.code.input.Input;
import dev.crain.bjteprobe.core.Diagnostic;
import java.io.IOException;
import java.lang.classfile.ClassFile;
import java.lang.constant.ClassDesc;
import java.lang.constant.MethodTypeDesc;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Summaries nest as deep as the code's calls, with no depth bound, while the Java stack holds at most
 * {@link Summaries#MAX_NESTING} of them: a chain far deeper than one frame per call would allow is read through, and
 * the answer doesn't depend on where the chain was entered first. A recursion cycle longer than the bound is cut, with
 * a diagnostic, rather than overflowing the stack.
 */
class DeepChainTest {
    private static final int PER_CLASS = 1000;
    private static final MethodTypeDesc INT_TO_INT = MethodTypeDesc.ofDescriptor("(I)I");

    @TempDir
    Path dir;

    private final List<Input> inputs = new ArrayList<>();

    @AfterEach
    void close() {
        inputs.forEach(Input::close);
    }

    /**
     * {@code length} static methods {@code c.C<k>#m<i>}, each passing its parameter to the next; the last returns it,
     * or, when {@code cyclic}, calls the first again (a recursion cycle of them all).
     */
    private CodeIndex chain(String name, int length, boolean cyclic) throws IOException {
        Path classes = Files.createDirectories(dir.resolve(name).resolve("c"));
        int count = (length + PER_CLASS - 1) / PER_CLASS;
        for (int c = 0; c < count; c++) {
            int klass = c;
            byte[] bytes = ClassFile.of().build(ClassDesc.of("c.C" + c), type -> {
                for (int m = 0; m < PER_CLASS && klass * PER_CLASS + m < length; m++) {
                    int index = klass * PER_CLASS + m;
                    boolean last = index == length - 1;
                    int next = last ? 0 : index + 1;
                    type.withMethodBody("m" + m, INT_TO_INT, ClassFile.ACC_PUBLIC | ClassFile.ACC_STATIC, code -> {
                        code.iload(0);
                        if (!last || cyclic) {
                            code.invokestatic(ClassDesc.of("c.C" + next / PER_CLASS), "m" + next % PER_CLASS, INT_TO_INT);
                        }
                        code.ireturn();
                    });
                }
            });
            Files.write(classes.resolve("C" + c + ".class"), bytes);
        }
        Input input = Inputs.builder().application(classes.getParent()).build();
        inputs.add(input);
        return ClassFileCodeIndex.of(input);
    }

    private static MethodRef at(int index) {
        return MethodRef.of(TypeName.of("c.C" + index / PER_CLASS), "m" + index % PER_CLASS, "(I)I");
    }

    @Test
    void aChainDeeperThanTheStackIsReadThrough() throws IOException {
        Summaries summaries = Summaries.of(chain("deep", 20_000, false));

        Optional<Summary> first = summaries.summary(at(0));

        assertThat(first).isPresent();
        assertThat(first.get().returned().orElseThrow().render()).isEqualTo("p0");
        assertThat(first.get().gaps()).isEmpty();
        assertThat(summaries.diagnostics()).isEmpty();
    }

    /** Asked from its middle first, or from its start: the same summaries. */
    @Test
    void theAnswerDoesntDependOnWhereTheChainWasEnteredFirst() throws IOException {
        CodeIndex index = chain("order", 3_000, false);
        Summaries fresh = Summaries.of(index);
        Summaries middleFirst = Summaries.of(index);

        middleFirst.summary(at(1_500));

        assertThat(middleFirst.summary(at(0)).orElseThrow().returned()).isEqualTo(fresh.summary(at(0)).orElseThrow().returned());
        assertThat(middleFirst.summary(at(0)).orElseThrow().gaps()).isEqualTo(fresh.summary(at(0)).orElseThrow().gaps());
    }

    /** A cycle longer than the bound can't be solved within it: its calls past the bound are cut, with a diagnostic. */
    @Test
    void aRecursionCycleLongerThanTheBoundIsCut() throws IOException {
        Summaries summaries = Summaries.of(chain("cycle", 1_000, true));

        Optional<Summary> first = summaries.summary(at(0));

        assertThat(first).isPresent();
        assertThat(summaries.diagnostics()).extracting(Diagnostic::code).contains("SUMMARY_DEPTH");
    }
}
