package dev.crain.bjteprobe.classfile;

import static org.assertj.core.api.Assertions.assertThat;

import dev.crain.bjteprobe.code.MethodRef;
import dev.crain.bjteprobe.code.TypeName;
import dev.crain.bjteprobe.code.input.ClassSource;
import dev.crain.bjteprobe.code.input.Input;
import dev.crain.bjteprobe.code.ir.Body;
import dev.crain.bjteprobe.testkit.Fixture;
import dev.crain.bjteprobe.testkit.FixtureSource;
import java.lang.classfile.Attributes;
import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassModel;
import java.lang.classfile.MethodModel;
import java.lang.classfile.attribute.CodeAttribute;
import java.lang.classfile.attribute.StackMapFrameInfo;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.SortedMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.params.ParameterizedTest;

/**
 * Lifts every method on a fixture's whole classpath (its own classes, Spring, Tomcat, Jackson, ...) and checks:
 * no exceptions; the SSA is well formed; the operand stack the lifter tracked at each block entry agrees in height
 * and categories with every StackMapTable frame javac (or whichever compiler) wrote; and lifting twice gives the
 * same text.
 */
class LifterCorpusTest {
    private static final int SHOWN = 15;

    @ParameterizedTest
    @FixtureSource
    void everyMethodOnTheClasspathLifts(Fixture fixture) {
        Set<Path> paths = new LinkedHashSet<>();
        for (Fixture.SourceSet sourceSet : fixture.sourceSets().values()) {
            paths.addAll(sourceSet.classes());
            sourceSet.libraries().forEach(library -> paths.add(library.path()));
        }
        var builder = Inputs.builder();
        paths.forEach(builder::library);
        Input input = builder.build();
        AtomicLong methods = new AtomicLong();
        AtomicLong frames = new AtomicLong();
        AtomicLong subroutines = new AtomicLong();
        List<String> failures = Collections.synchronizedList(new ArrayList<>());
        Map<String, Boolean> seen = new ConcurrentHashMap<>();
        try {
            for (ClassSource source : input.sources()) {
                source.classNames().parallelStream().forEach(className -> {
                    if (seen.putIfAbsent(className, true) != null) {
                        return;
                    }
                    ClassModel model;
                    try {
                        model = ClassFile.of().parse(source.classBytes(className).orElseThrow());
                    } catch (IllegalArgumentException unreadable) {
                        return;
                    }
                    for (MethodModel method : model.methods()) {
                        if (method.code().isEmpty()) {
                            continue;
                        }
                        methods.incrementAndGet();
                        MethodRef ref = MethodRef.of(TypeName.ofInternal(className), method.methodName().stringValue(),
                                method.methodType().stringValue());
                        try {
                            check(ref, method, frames, failures);
                        } catch (Lifter.Unsupported unsupported) {
                            if (unsupported.getMessage().startsWith("jsr/ret")) {
                                subroutines.incrementAndGet();
                            } else {
                                failures.add(ref.render() + ": " + unsupported.getMessage());
                            }
                        } catch (RuntimeException failure) {
                            failures.add(ref.render() + ": " + failure);
                        }
                    }
                });
            }
        } finally {
            input.close();
        }
        System.out.printf("%s: %d methods lifted, %d stack map frames checked, %d with jsr/ret%n", fixture.name(), methods.get(),
                frames.get(), subroutines.get());
        assertThat(failures).as("%d of %d methods failed; first %d", failures.size(), methods.get(), SHOWN)
                .satisfies(list -> assertThat(list.stream().sorted().limit(SHOWN).toList()).isEmpty());
        assertThat(methods.get()).isGreaterThan(10_000);
        assertThat(frames.get()).isGreaterThan(10_000);
    }

    private static void check(MethodRef ref, MethodModel method, AtomicLong frames, List<String> failures) {
        Map.Entry<Body, SortedMap<Integer, List<Boolean>>> lifted = Lifter.liftForTest(ref, method);
        Body body = lifted.getKey();
        List<String> problems = SsaCheck.problems(body);
        if (!problems.isEmpty()) {
            failures.add(ref.render() + ": " + problems.getFirst());
            return;
        }
        CodeAttribute code = (CodeAttribute) method.code().orElseThrow();
        SortedMap<Integer, List<Boolean>> stacks = lifted.getValue();
        for (var table : code.findAttributes(Attributes.stackMapTable())) {
            for (StackMapFrameInfo frame : table.entries()) {
                int bci = code.labelToBci(frame.target());
                List<Boolean> lifter = stacks.get(bci);
                if (lifter == null) {
                    continue; // unreachable code still gets frames
                }
                frames.incrementAndGet();
                List<Boolean> expected = frame.stack().stream().map(type -> type == StackMapFrameInfo.SimpleVerificationTypeInfo.LONG
                        || type == StackMapFrameInfo.SimpleVerificationTypeInfo.DOUBLE).toList();
                if (!expected.equals(lifter)) {
                    failures.add(ref.render() + ": stack at bci " + bci + " is " + lifter + ", StackMapTable says " + expected);
                    return;
                }
            }
        }
        String again = Lifter.liftForTest(ref, method).getKey().render();
        if (!again.equals(body.render())) {
            failures.add(ref.render() + ": lifting twice gave different text");
        }
    }
}
