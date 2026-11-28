package dev.crain.bjteprobe.dataflow;

import static org.assertj.core.api.Assertions.assertThat;

import dev.crain.bjteprobe.classfile.ClassFileCodeIndex;
import dev.crain.bjteprobe.classfile.Inputs;
import dev.crain.bjteprobe.code.CodeIndex;
import dev.crain.bjteprobe.code.TypeName;
import dev.crain.bjteprobe.code.input.Input;
import dev.crain.bjteprobe.core.Diagnostic;
import dev.crain.bjteprobe.testkit.Fixture;
import dev.crain.bjteprobe.testkit.Fixtures;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * Method summaries on the boot-4.2 fixture's fixture.lineage package: writes into a caller's object, reads through a
 * caller-built parameter and nested factories, and the summary depth bound.
 */
class SummariesTest {
    private Input input;
    private CodeIndex index;
    private Summaries summaries;

    @BeforeEach
    void open() {
        Fixture.SourceSet main = Fixtures.named("boot-4.2").main();
        var builder = Inputs.builder();
        main.classes().forEach(builder::application);
        main.libraries().forEach(library -> builder.library(library.path()));
        input = builder.librariesComplete(true).build();
        index = ClassFileCodeIndex.of(input);
        summaries = Summaries.of(index);
    }

    @AfterEach
    void close() {
        input.close();
    }

    private Flow flow(String owner, String method) {
        var type = index.type(TypeName.of(owner)).orElseThrow();
        return summaries.analyze(type.methods(method).getFirst().ref()).orElseThrow();
    }

    /** What a callee writes into an object its caller built reaches the caller, through a helper or an interface. */
    @Test
    void writesIntoACallersObjectAreKept() {
        for (String method : new String[] {"filled", "mapped"}) {
            Flow flow = flow("fixture.lineage.Profiles", method);
            Val view = flow.returned().orElseThrow();
            assertThat(view.render()).as(method).isEqualTo("new ProfileView()");
            assertThat(flow.fieldOf(view, "name").map(Val::render)).as(method).hasValue("p0(dto).name");
            assertThat(flow.fieldOf(view, "salary").map(Val::render)).as(method).hasValue("p0(dto).salary");
        }
    }

    /** Reading accessors of a parameter the caller built traces through to the caller's values. */
    @Test
    void readsFromACallerBuiltParameterTraceThrough() {
        Flow flow = flow("fixture.lineage.Salaries", "raise");
        assertThat(flow.returned().orElseThrow().render()).isEqualTo("new SalaryMessage(p0(employee).name, p0(employee).salary)");
    }

    /** Nested factories, directly, through a local, and as method references in a stream. */
    @Test
    void nestedFactoriesTraceToTheInnermostSource() {
        assertThat(flow("fixture.lineage.Ledger", "entry").returned().orElseThrow().render())
                .isEqualTo("new LedgerDto(p0(entry).name, p0(entry).salary)");
        assertThat(flow("fixture.lineage.Ledger", "viaLocal").returned().orElseThrow().render())
                .isEqualTo("new LedgerDto(p0(entry).name, p0(entry).salary)");
        Val entries = flow("fixture.lineage.Ledger", "entries").returned().orElseThrow();
        assertThat(entries.render()).isEqualTo("List{new LedgerDto(p0(entries).[].name, p0(entries).[].salary)}");
        assertThat(entries.sources()).extracting(Source::render).contains("p0(entries).[].salary");
    }

    /** Past the summary depth the value is cut, but keeps its sources and says where it stopped. */
    @Test
    void depthCutKeepsSourcesAndSaysWhere() {
        Flow flow = flow("fixture.lineage.Chain", "start");
        Val leaf = flow.returned().orElseThrow();
        assertThat(leaf).isInstanceOf(Val.Cut.class);
        Val.Cut cut = (Val.Cut) leaf;
        assertThat(cut.reason()).isEqualTo("summary depth 8 at Chain#hop9");
        assertThat(cut.sources()).extracting(Source::render).contains("p0(entry)");
        assertThat(summaries.diagnostics()).extracting(Diagnostic::code).containsOnly("SUMMARY_DEPTH");
    }

    /** Without summaries, the same calls stay unknown: the baseline the cases above improve on. */
    @Test
    void withoutSummariesCallsStayUnknown() {
        var type = index.type(TypeName.of("fixture.lineage.Salaries")).orElseThrow();
        Flow flow = Dataflow.analyze(index.body(type.methods("raise").getFirst().ref()).orElseThrow());
        assertThat(flow.returned().orElseThrow()).isInstanceOf(Val.Call.class);
    }
}
