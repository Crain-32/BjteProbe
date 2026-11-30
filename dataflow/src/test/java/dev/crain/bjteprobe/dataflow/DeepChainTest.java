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

    /** What {@code work} returns, run on a new thread with a stack of {@code bytes}. */
    private static <T> T onStack(long bytes, java.util.concurrent.Callable<T> work) throws Exception {
        java.util.concurrent.atomic.AtomicReference<Object> outcome = new java.util.concurrent.atomic.AtomicReference<>();
        Thread thread = new Thread(null, () -> {
            try {
                outcome.set(work.call());
            } catch (Throwable failed) {
                outcome.set(failed);
            }
        }, "small stack", bytes);
        thread.start();
        thread.join();
        if (outcome.get() instanceof Throwable failed) {
            throw new AssertionError(failed);
        }
        @SuppressWarnings("unchecked")
        T value = (T) outcome.get();
        return value;
    }

    /**
     * On a thread whose stack can't hold {@link Summaries#MAX_NESTING} summaries, the stack running out is the
     * guard's trigger: the search starts again under a bound the thread holds, which it keeps, and the answer is the
     * one a thread with a large stack gets.
     */
    @Test
    void onASmallStackAChainIsReadThroughAndTheBoundIsLowered() throws Exception {
        CodeIndex index = chain("small", 20_000, false);
        Optional<Summary> large = onStack(dev.crain.bjteprobe.core.EngineThreads.STACK_BYTES, () -> Summaries.of(index).summary(at(0)));
        int[] held = new int[2];
        Summaries summaries = Summaries.of(index);
        Optional<Summary> small = onStack(160 << 10, () -> {
            Optional<Summary> first = summaries.summary(at(0));
            held[0] = Summaries.held();
            // A second search on the thread fires the guard at the bound it found, before the stack runs out.
            Summaries.of(index).summary(at(10_000));
            held[1] = Summaries.held();
            return first;
        });

        assertThat(held[0]).isBetween(1, Summaries.MAX_NESTING - 1);
        assertThat(held[1]).isEqualTo(held[0]);
        assertThat(small.orElseThrow().returned()).isEqualTo(large.orElseThrow().returned());
        assertThat(small.orElseThrow().gaps()).isEqualTo(large.orElseThrow().gaps()).isEmpty();
        assertThat(summaries.diagnostics()).isEmpty();
    }

    /**
     * A cycle longer than a small stack holds, but within the bound, is cut on that thread, with a diagnostic saying
     * why; what was cut isn't kept, so the same summaries read on a thread with a large stack read it whole.
     */
    @Test
    void aCycleCutForASmallStackIsntKept() throws Exception {
        CodeIndex index = chain("smallcycle", 200, true);
        Summaries summaries = Summaries.of(index);
        Optional<Summary> small = onStack(160 << 10, () -> summaries.summary(at(0)));
        assertThat(small).isPresent();
        assertThat(summaries.diagnostics()).anySatisfy(diagnostic -> {
            assertThat(diagnostic.code()).isEqualTo("SUMMARY_DEPTH");
            assertThat(diagnostic.message()).contains("(all this thread's stack holds)");
        });

        Optional<Summary> again = onStack(dev.crain.bjteprobe.core.EngineThreads.STACK_BYTES, () -> summaries.summary(at(0)));
        Summaries fresh = Summaries.of(index);
        Optional<Summary> whole = onStack(dev.crain.bjteprobe.core.EngineThreads.STACK_BYTES, () -> fresh.summary(at(0)));
        assertThat(fresh.diagnostics()).extracting(Diagnostic::code).doesNotContain("SUMMARY_DEPTH");
        assertThat(again.orElseThrow().returned()).isEqualTo(whole.orElseThrow().returned());
        assertThat(again.orElseThrow().gaps()).isEqualTo(whole.orElseThrow().gaps());
    }
}
