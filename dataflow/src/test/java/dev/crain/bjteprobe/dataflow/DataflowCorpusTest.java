package dev.crain.bjteprobe.dataflow;

import static org.assertj.core.api.Assertions.assertThat;

import dev.crain.bjteprobe.classfile.ClassFileCodeIndex;
import dev.crain.bjteprobe.classfile.Inputs;
import dev.crain.bjteprobe.code.CodeIndex;
import dev.crain.bjteprobe.code.MethodInfo;
import dev.crain.bjteprobe.code.TypeInfo;
import dev.crain.bjteprobe.code.TypeName;
import dev.crain.bjteprobe.code.input.ClassSource;
import dev.crain.bjteprobe.code.input.Input;
import dev.crain.bjteprobe.code.ir.Body;
import dev.crain.bjteprobe.testkit.Fixture;
import dev.crain.bjteprobe.testkit.FixtureSource;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.params.ParameterizedTest;

/** Analyses every method on a fixture's classpath: each must reach a fixpoint without an exception. */
class DataflowCorpusTest {
    @ParameterizedTest
    @FixtureSource
    void everyMethodReachesAFixpoint(Fixture fixture) {
        Set<Path> paths = new LinkedHashSet<>();
        for (Fixture.SourceSet sourceSet : fixture.sourceSets().values()) {
            paths.addAll(sourceSet.classes());
            sourceSet.libraries().forEach(library -> paths.add(library.path()));
        }
        var builder = Inputs.builder();
        paths.forEach(builder::library);
        AtomicLong methods = new AtomicLong();
        AtomicLong opaque = new AtomicLong();
        List<String> failures = Collections.synchronizedList(new ArrayList<>());
        try (Closing input = new Closing(builder.build())) {
            CodeIndex index = ClassFileCodeIndex.of(input.input());
            List<String> classNames = new ArrayList<>();
            for (ClassSource source : input.input().sources()) {
                classNames.addAll(source.classNames());
            }
            classNames.parallelStream().distinct().forEach(className -> {
                Optional<TypeInfo> type = index.type(TypeName.ofInternal(className));
                for (MethodInfo method : type.map(TypeInfo::methods).orElse(List.of())) {
                    Optional<Body> body = index.body(method.ref());
                    if (body.isEmpty() || body.get().blocks().isEmpty()) {
                        continue;
                    }
                    methods.incrementAndGet();
                    try {
                        Flow flow = Dataflow.analyze(body.get());
                        flow.diagnostics().stream().filter(diagnostic -> diagnostic.code().equals("NO_FIXPOINT"))
                                .forEach(diagnostic -> failures.add(method.ref().render() + ": " + diagnostic.message()));
                        if (flow.returned().filter(Val.Opaque.class::isInstance).isPresent()) {
                            opaque.incrementAndGet();
                        }
                    } catch (RuntimeException failure) {
                        failures.add(method.ref().render() + ": " + failure);
                    }
                }
            });
        }
        System.out.printf("%s: %d methods analysed, %d return an opaque value%n", fixture.name(), methods.get(), opaque.get());
        assertThat(failures.stream().sorted().limit(15).toList()).as("%d of %d failed", failures.size(), methods.get()).isEmpty();
        assertThat(methods.get()).isGreaterThan(10_000);
    }

    private record Closing(Input input) implements AutoCloseable {
        @Override
        public void close() {
            input.close();
        }
    }
}
