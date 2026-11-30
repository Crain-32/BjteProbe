package dev.crain.bjteprobe.dataflow;

import static org.assertj.core.api.Assertions.assertThat;

import dev.crain.bjteprobe.classfile.ClassFileCodeIndex;
import dev.crain.bjteprobe.classfile.Inputs;
import dev.crain.bjteprobe.code.CodeIndex;
import dev.crain.bjteprobe.code.MethodInfo;
import dev.crain.bjteprobe.code.TypeInfo;
import dev.crain.bjteprobe.code.TypeName;
import dev.crain.bjteprobe.code.input.Input;
import dev.crain.bjteprobe.code.ir.Body;
import dev.crain.bjteprobe.testkit.Fixture;
import dev.crain.bjteprobe.testkit.FixtureSource;
import dev.crain.bjteprobe.testkit.Fixtures;
import dev.crain.bjteprobe.testkit.Golden;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;

/** Calls, writes and return values of every fixture method, as golden text. */
class FlowGoldenTest {
    private final List<Input> inputs = new ArrayList<>();

    @AfterEach
    void close() {
        inputs.forEach(Input::close);
    }

    private CodeIndex index(Fixture.SourceSet sourceSet) {
        var builder = Inputs.builder();
        sourceSet.classes().forEach(builder::application);
        sourceSet.libraries().forEach(library -> builder.library(library.path()));
        Input input = builder.librariesComplete(true).build();
        inputs.add(input);
        return ClassFileCodeIndex.of(input);
    }

    private static Flow flow(CodeIndex index, String owner, String method) {
        TypeInfo type = index.type(TypeName.of(owner)).orElseThrow();
        Body body = index.body(type.methods(method).getFirst().ref()).orElseThrow();
        return Dataflow.analyze(body);
    }

    @ParameterizedTest
    @FixtureSource
    void applicationFlowsMatchGolden(Fixture fixture) {
        for (Fixture.SourceSet sourceSet : fixture.sourceSets().values()) {
            CodeIndex index = index(sourceSet);
            StringBuilder out = new StringBuilder();
            for (TypeInfo type : index.applicationTypes()) {
                for (MethodInfo method : type.methods()) {
                    index.body(method.ref()).map(Dataflow::analyze).ifPresent(flow -> out.append(flow.render()).append('\n'));
                }
            }
            Golden.assertMatches("flow/" + fixture.name() + "-" + sourceSet.name() + ".txt", out.toString());
        }
    }

    /** The same, with calls into application code answered by summaries and library calls by the JDK models. */
    @ParameterizedTest
    @FixtureSource
    void summarisedFlowsMatchGolden(Fixture fixture) {
        for (Fixture.SourceSet sourceSet : fixture.sourceSets().values()) {
            CodeIndex index = index(sourceSet);
            Summaries summaries = Summaries.of(index);
            StringBuilder out = new StringBuilder();
            for (TypeInfo type : index.applicationTypes()) {
                for (MethodInfo method : type.methods()) {
                    summaries.analyze(method.ref()).ifPresent(flow -> out.append(flow.render()).append('\n'));
                }
            }
            summaries.diagnostics().forEach(diagnostic -> out.append("! ").append(diagnostic.render()).append('\n'));
            Golden.assertMatches("summaries/" + fixture.name() + "-" + sourceSet.name() + ".txt", out.toString());
        }
    }

    /**
     * Summaries are computed one recursion cycle at a time, so neither a method's flow nor its summary depends on which
     * methods were asked about before it, recursive cycles included (the reach source set's {@code Recursion}). Fresh,
     * forward and reverse must agree, over every source set but the deep one.
     */
    @ParameterizedTest
    @FixtureSource
    void summariesDontDependOnTheOrderMethodsAreAsked(Fixture fixture) {
        for (Fixture.SourceSet sourceSet : fixture.sourceSets().values()) {
            if (sourceSet.name().equals("deep")) {
                // A fresh search per method is quadratic over its chain of 1000: DeepChainTest reads long chains in
                // either order.
                continue;
            }
            CodeIndex index = index(sourceSet);
            List<MethodInfo> methods = index.applicationTypes().stream().flatMap(type -> type.methods().stream()).toList();
            java.util.function.Supplier<Summaries> summaries = () -> new Summaries(index, new ChaResolver(index, Summaries.Options.DEFAULTS.maxTargets()),
                    JdkModels.all(), Summaries.Options.DEFAULTS);
            java.util.function.BiFunction<Summaries, MethodInfo, String> read = (with, method) -> with.analyze(method.ref()).map(Flow::render)
                    .orElse("") + " | " + with.summary(method.ref()).map(summary -> summary.returned() + " " + summary.writes() + " "
                            + summary.gaps().stream().map(Gap::render).toList()).orElse("");
            java.util.Map<MethodInfo, String> fresh = new java.util.LinkedHashMap<>();
            methods.forEach(method -> fresh.put(method, read.apply(summaries.get(), method)));
            Summaries one = summaries.get();
            java.util.Map<MethodInfo, String> forward = new java.util.LinkedHashMap<>();
            methods.forEach(method -> forward.put(method, read.apply(one, method)));
            Summaries other = summaries.get();
            java.util.Map<MethodInfo, String> reverse = new java.util.LinkedHashMap<>();
            methods.reversed().forEach(method -> reverse.put(method, read.apply(other, method)));
            assertThat(forward).as(fixture.name() + "-" + sourceSet.name() + " forward").containsExactlyInAnyOrderEntriesOf(fresh);
            assertThat(reverse).as(fixture.name() + "-" + sourceSet.name() + " reverse").containsExactlyInAnyOrderEntriesOf(fresh);
        }
    }

    /**
     * A summary says how complete it is: the calls it didn't follow that were given its caller's values. A
     * constructor's call of its superclass's isn't one.
     */
    @Test
    void summariesSayWhatTheyDidntFollow() {
        CodeIndex index = index(Fixtures.named("boot-4.2").main());
        Summaries summaries = Summaries.of(index);
        Summary record = summaries.summary(method(index, "fixture.lineage.LedgerRecord", "of")).orElseThrow();
        assertThat(record.gaps()).isEmpty();
        assertThat(record.complete()).isTrue();
        Summary client = summaries.summary(method(index, "fixture.client.Clients", "user")).orElseThrow();
        assertThat(client.complete()).isFalse();
        assertThat(client.gaps()).extracting(gap -> gap.kind() + " " + gap.invocation().method().name()).containsExactly("UNANSWERED getForObject");
    }

    private static dev.crain.bjteprobe.code.MethodRef method(CodeIndex index, String owner, String name) {
        return index.type(TypeName.of(owner)).orElseThrow().methods(name).getFirst().ref();
    }

    /** The host is chosen by a branch; both alternatives reach the URL. */
    @ParameterizedTest
    @FixtureSource
    void branchesFeedTheUrl(Fixture fixture) {
        Flow flow = flow(index(fixture.main()), "fixture.client.Clients", "account");
        Val url = flow.callsTo("getForObject").getFirst().invocation().args().getFirst();
        assertThat(url.render()).isEqualTo("concat(oneof(\"http://accounts.internal\" | \"https://accounts.example.com\"), \"/accounts/\", p0(id))");
        assertThat(url.sources()).extracting(Source::render).containsExactly("p0(id)");
    }

    /** StringBuilder (release 8) and StringConcatFactory (release 21) give the same value. */
    @Test
    void concatenationShapesGiveTheSameValue() {
        Flow old = flow(index(Fixtures.named("boot-2.7").sourceSet("old")), "fixture.old.UrlBuilder", "userUrl");
        Flow modern = flow(index(Fixtures.named("boot-4.2").main()), "fixture.concat.UrlBuilder", "userUrl");
        assertThat(old.returned().orElseThrow().render()).isEqualTo("concat(this.base, \"/users/\", p0(id))");
        assertThat(modern.returned().orElseThrow().render()).isEqualTo(old.returned().orElseThrow().render());
        assertThat(modern.returned().orElseThrow().sources()).extracting(Source::render).containsExactly("p0(id)", "this.base");
    }
}
