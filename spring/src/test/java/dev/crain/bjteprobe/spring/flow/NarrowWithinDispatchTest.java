package dev.crain.bjteprobe.spring.flow;

import static org.assertj.core.api.Assertions.assertThat;

import dev.crain.bjteprobe.code.CodeIndex;
import dev.crain.bjteprobe.code.MethodRef;
import dev.crain.bjteprobe.code.calls.CallGraph;
import dev.crain.bjteprobe.code.calls.Reachability;
import dev.crain.bjteprobe.codequery.CallGraphs;
import dev.crain.bjteprobe.dataflow.FlowSearch;
import dev.crain.bjteprobe.query.Queries;
import dev.crain.bjteprobe.query.schema.FunctionContext;
import dev.crain.bjteprobe.spring.FixtureScan;
import dev.crain.bjteprobe.testkit.Fixture;
import dev.crain.bjteprobe.testkit.FixtureSource;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;
import org.junit.jupiter.params.ParameterizedTest;

/**
 * One dispatch, narrowed per context: every call {@code flow} follows (a call's targets, a dispatcher's handlers, the
 * implementations a call the class hierarchy gave up on may run, a function a model applies, a constructor) is a step
 * the call graph takes from the same method under the spring domain's {@link SpringDispatch}. So where
 * {@code reaches(a, b)} is FALSE, no flow goes from {@code a} to {@code b} through calls. Over every fixture and source
 * set the spring domain reads.
 */
class NarrowWithinDispatchTest {
    private static final List<String> SOURCE_SETS = List.of("main", "reactive", "reach", "beanparity", "ignores");

    @ParameterizedTest
    @FixtureSource
    void everyCallFlowFollowsIsAStepOfTheCallGraph(Fixture fixture) {
        List<String> missing = new ArrayList<>();
        int checked = 0;
        for (String sourceSet : SOURCE_SETS) {
            try (FixtureScan scan = sourceSet.equals("main") ? FixtureScan.of(fixture, true) : FixtureScan.of(fixture, sourceSet)) {
                FunctionContext context = Queries.context(scan.scan());
                CodeIndex index = scan.scan().require(CodeIndex.class);
                CallGraph graph = new CallGraph(index, CallGraphs.code(context), call -> new SpringDispatch().targets(call, context));
                FlowSearch search = Flows.search(context);
                for (MethodRef method : applicationMethods(index)) {
                    Set<MethodRef> steps = graph.steps(method).steps().stream().map(Reachability.Step::to)
                            .collect(Collectors.toCollection(TreeSet::new));
                    for (FlowSearch.CallSite site : search.calls(method)) {
                        Set<MethodRef> followed = new TreeSet<>(site.reached());
                        site.gaveUp().ifPresent(gaveUp -> followed.addAll(gaveUp.unlisted()));
                        for (MethodRef target : followed) {
                            checked++;
                            if (!steps.contains(target)) {
                                missing.add(sourceSet + ": " + site.invocation().site().render() + " -> " + target.render());
                            }
                        }
                    }
                }
            }
        }
        assertThat(checked).isPositive();
        assertThat(missing).isEmpty();
    }

    private static List<MethodRef> applicationMethods(CodeIndex index) {
        List<MethodRef> all = new ArrayList<>();
        index.applicationTypes().forEach(type -> type.methods().stream().filter(method -> method.hasCode()).forEach(method -> all.add(method.ref())));
        return all;
    }
}
