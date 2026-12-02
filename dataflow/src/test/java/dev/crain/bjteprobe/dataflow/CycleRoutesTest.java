package dev.crain.bjteprobe.dataflow;

import static org.assertj.core.api.Assertions.assertThat;

import dev.crain.bjteprobe.classfile.ClassFileCodeIndex;
import dev.crain.bjteprobe.classfile.Inputs;
import dev.crain.bjteprobe.code.CodeIndex;
import dev.crain.bjteprobe.code.MethodRef;
import dev.crain.bjteprobe.code.TypeName;
import dev.crain.bjteprobe.code.input.Input;
import dev.crain.bjteprobe.code.ir.FieldRef;
import dev.crain.bjteprobe.core.Diagnostic;
import dev.crain.bjteprobe.core.Tri;
import java.io.IOException;
import java.lang.classfile.ClassFile;
import java.lang.classfile.Label;
import java.lang.constant.ClassDesc;
import java.lang.constant.MethodTypeDesc;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Predicate;
import java.util.stream.IntStream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * A tracked call's result returned round a recursion cycle ({@code m0} calls {@code src()} when its parameter is 0,
 * else {@code m1}, which calls {@code m2}, ..., which calls {@code m0}) records each call it was returned across, as a
 * flow's route needs: the cycle settles, and {@code m0}'s summary keeps both the result returned directly and the one
 * returned round the cycle once. A method of the cycle whose summary hasn't returned yet in a round adds nothing to its
 * callers, as one with no summary yet doesn't: read as an unanswered call, its result went round the cycle a round at a
 * time and a cycle of three never settled.
 */
class CycleRoutesTest {
    private static final ClassDesc C = ClassDesc.of("c.C");
    private static final MethodTypeDesc INT_TO_INT = MethodTypeDesc.ofDescriptor("(I)I");
    private static final MethodTypeDesc TO_INT = MethodTypeDesc.ofDescriptor("()I");

    @org.junit.jupiter.api.io.TempDir
    Path dir;

    private final List<Input> inputs = new ArrayList<>();

    @AfterEach
    void close() {
        inputs.forEach(Input::close);
    }

    private CodeIndex cycle(int length) throws IOException {
        Path classes = Files.createDirectories(dir.resolve("c" + length).resolve("c"));
        byte[] bytes = ClassFile.of().build(C, type -> {
            type.withMethodBody("src", TO_INT, ClassFile.ACC_PUBLIC | ClassFile.ACC_STATIC, code -> code.iconst_1().ireturn());
            for (int i = 0; i < length; i++) {
                int at = i;
                type.withMethodBody("m" + i, INT_TO_INT, ClassFile.ACC_PUBLIC | ClassFile.ACC_STATIC, code -> {
                    if (at == 0) {
                        Label round = code.newLabel();
                        code.iload(0).ifne(round).invokestatic(C, "src", TO_INT).ireturn().labelBinding(round);
                    }
                    code.iload(0).invokestatic(C, "m" + (at + 1) % length, INT_TO_INT).ireturn();
                });
            }
        });
        Files.write(classes.resolve("C.class"), bytes);
        Input input = Inputs.builder().application(classes.getParent()).build();
        inputs.add(input);
        return ClassFileCodeIndex.of(input);
    }

    private static MethodRef m(int index) {
        return MethodRef.of(TypeName.of("c.C"), "m" + index, "(I)I");
    }

    /** A flow out of {@code src()} into what {@code end} returns, for its gaps: no value here is or holds its subject. */
    private static FlowSearch.Result outOf(MethodRef end, Summaries summaries, int length) {
        FlowSearch.Subject subject = new FlowSearch.Subject() {
            @Override
            public Tri field(FieldRef field) {
                return Tri.FALSE;
            }

            @Override
            public List<FieldRef> heldBy(TypeName type) {
                return List.of();
            }
        };
        List<MethodRef> methods = IntStream.range(0, length).mapToObj(CycleRoutesTest::m).toList();
        return new FlowSearch(summaries, methods).toReturn(subject, method -> Tri.of(method.equals(end)),
                Optional.of(method -> Tri.of(method.name().equals("src"))), Optional.empty(), FlowSearch.FLOW_DEPTH);
    }

    @ParameterizedTest
    @ValueSource(ints = {1, 2, 3, 5})
    void aResultReturnedRoundACycleCrossesEachOfItsCallsOnce(int length) throws IOException {
        CodeIndex index = cycle(length);
        Predicate<MethodRef> src = method -> method.name().equals("src");
        Summaries summaries = new Summaries(index, new ChaResolver(index, 4), JdkModels.all(),
                Summaries.Options.DEFAULTS.keepingCallsOf(src).tracking(src));

        Val returned = summaries.summary(m(0)).orElseThrow().returned().orElseThrow();

        assertThat(summaries.diagnostics()).extracting(Diagnostic::code).doesNotContain("SUMMARY_CYCLE");
        Set<List<String>> routes = new TreeSet<>(java.util.Comparator.comparing(Object::toString));
        for (Source source : returned.sources()) {
            if (source instanceof Source.Result result && result.method().name().equals("src")) {
                routes.add(result.through().stream().map(site -> site.method().name()).toList());
            }
        }
        // Directly, and round the cycle once: m(length - 1)'s call of m0, ..., m0's call of m1.
        List<String> round = new ArrayList<>();
        for (int i = length - 1; i >= 0; i--) {
            round.add("m" + i);
        }
        assertThat(routes).containsExactlyInAnyOrder(List.of(), round);
        assertThat(returned.sources()).noneMatch(source -> source instanceof Source.Result result && !result.method().name().equals("src"));
        assertThat(outOf(m(0), summaries, length).gaps()).isEmpty();
    }

    /** Past the rounds a cycle is solved in, what its calls return isn't read, and a flow out of it says so. */
    @ParameterizedTest
    @ValueSource(ints = {7, 8, 20})
    void aFlowOutOfACycleThatDoesntSettleIsPartial(int length) throws IOException {
        Predicate<MethodRef> src = method -> method.name().equals("src");
        CodeIndex index = cycle(length);
        Summaries summaries = new Summaries(index, new ChaResolver(index, 4), JdkModels.all(),
                Summaries.Options.DEFAULTS.keepingCallsOf(src).tracking(src));

        FlowSearch.Result result = outOf(m(1), summaries, length);

        assertThat(summaries.diagnostics()).extracting(Diagnostic::code).contains("SUMMARY_CYCLE");
        assertThat(result.complete()).isFalse();
        assertThat(result.gaps()).extracting(Diagnostic::code).contains("SUMMARY_CYCLE");
    }
}
