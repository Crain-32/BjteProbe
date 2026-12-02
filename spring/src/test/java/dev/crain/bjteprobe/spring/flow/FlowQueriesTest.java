package dev.crain.bjteprobe.spring.flow;

import static dev.crain.bjteprobe.query.dsl.Dsl.from;
import static org.assertj.core.api.Assertions.assertThat;

import dev.crain.bjteprobe.classfile.Inputs;
import dev.crain.bjteprobe.code.MethodRef;
import dev.crain.bjteprobe.codequery.CodeFacts;
import dev.crain.bjteprobe.codequery.CodeSchema;
import dev.crain.bjteprobe.codequery.CodeTypes;
import dev.crain.bjteprobe.codequery.Parameter;
import dev.crain.bjteprobe.core.Completeness;
import dev.crain.bjteprobe.core.Diagnostic;
import dev.crain.bjteprobe.query.Queries;
import dev.crain.bjteprobe.query.dsl.Query;
import dev.crain.bjteprobe.query.dsl.Row1;
import dev.crain.bjteprobe.query.dsl.Settings;
import dev.crain.bjteprobe.query.dsl.TypeRef;
import dev.crain.bjteprobe.query.dsl.Var;
import dev.crain.bjteprobe.query.eval.Result;
import dev.crain.bjteprobe.spring.FixtureScan;
import dev.crain.bjteprobe.spring.QueryFile;
import dev.crain.bjteprobe.spring.vocabulary.SpringAop;
import dev.crain.bjteprobe.spring.web.Bindings.Binding;
import dev.crain.bjteprobe.spring.web.Bindings;
import dev.crain.bjteprobe.spring.web.Handler;
import dev.crain.bjteprobe.spring.web.Handlers;
import dev.crain.bjteprobe.spring.web.Responses;
import dev.crain.bjteprobe.testkit.Fixture;
import dev.crain.bjteprobe.testkit.FixtureSource;
import dev.crain.bjteprobe.testkit.Fixtures;
import dev.crain.bjteprobe.testkit.Golden;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import javax.tools.ToolProvider;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;

/** {@code queries/flow.query} asked of each fixture generation, and the Java DSL's flows. */
class FlowQueriesTest {
    private static final TypeRef PAY_ENTRY = TypeRef.named("fixture.lineage.PayEntry");
    private static final TypeRef LEDGER_RECORD = TypeRef.named("fixture.lineage.LedgerRecord");
    private static final TypeRef LEDGER_DTO = TypeRef.named("fixture.lineage.LedgerDto");

    private FixtureScan scan;

    @AfterEach
    void close() {
        if (scan != null) {
            scan.close();
        }
    }

    /** The lineage classes are boot-4.2's only: the other generations warn that each is absent. */
    @ParameterizedTest
    @FixtureSource
    void flowQueriesMatchGolden(Fixture fixture) {
        scan = FixtureScan.of(fixture, true);
        Golden.assertMatches("queries/flow/" + fixture.name() + ".txt", QueryFile.run(scan, "flow.query", Set.of("LITERAL_CLASS_ABSENT")));
    }

    /** The reactive application: its own scan, with neither the lineage classes nor fixture.proxies. */
    @ParameterizedTest
    @FixtureSource
    void reactiveFlowQueriesMatchGolden(Fixture fixture) {
        scan = FixtureScan.of(fixture, "reactive");
        Golden.assertMatches("queries/flow/" + fixture.name() + "-reactive.txt",
                QueryFile.run(scan, "flow.query", Set.of("LITERAL_CLASS_ABSENT")));
    }

    /** Flow.of(...) builds the tree the text does, keeps its settings, and binds like a relation. */
    @Test
    void javaBuildsTheFlowTextDoes() {
        scan = FixtureScan.of(Fixtures.named("boot-4.2"), true);
        assertSame(Flow.of(PAY_ENTRY.field("salary")).sink(LEDGER_DTO.constructors()).query(),
                "with domain spring { flow fixture.lineage.PayEntry#salary sink fixture.lineage.LedgerDto#new(..) }");
        assertSame(Flow.of(LEDGER_RECORD.field("salary")).source(LEDGER_RECORD.method("of")).sink(LEDGER_DTO.constructors(), 1).query(),
                "with domain spring { flow fixture.lineage.LedgerRecord#salary source fixture.lineage.LedgerRecord#of(..) sink fixture.lineage.LedgerDto#new(..) "
                        + "param 1 }");
        // Twelve calls deep: summaries have no depth bound, so the chain is read through.
        Query<FlowRow> deep = Flow.of(TypeRef.named("fixture.lineage.Leaf").field("salary")).source(TypeRef.named("fixture.lineage.Chain").method("hop12"))
                .query();
        assertSame(deep, "with domain spring { flow fixture.lineage.Leaf#salary source fixture.lineage.Chain#hop12(..) }");
        assertThat(deep.rows(scan.scan())).extracting(row -> CodeTypes.render(row.value().end())).containsExactly("fixture.lineage.Chain#start(fixture.lineage.PayEntry)");

        Var<MethodRef> m = CodeFacts.METHOD.as("m");
        Query<Row1<MethodRef>> constructors = from(m).where(m.subtypeOf(LEDGER_RECORD.constructors())).select(m);
        Var<FlowRow> f = Flow.of(PAY_ENTRY).sink(constructors, 0).as("f");
        Query<Row1<String>> fields = from(f).where(f.get(FlowRow.KIND).eq("DIRECT")).select(f.get(FlowRow.AT));
        assertSame(fields, "with domain spring { from (flow fixture.lineage.PayEntry sink (from method m where m == fixture.lineage.LedgerRecord#new(..) "
                + "select m) param 0) f where f.kind == \"DIRECT\" select f.at }");
        assertThat(fields.rows(scan.scan())).extracting(row -> row.value().first()).containsExactly("arg0");
    }

    /**
     * A source of parameters (the request parameters binding(p) finds) and a sink's return (what writesBody(h) handlers
     * return), in Java. Each builds the tree the text does, and gives its rows.
     */
    @ParameterizedTest
    @FixtureSource
    void javaBuildsParameterSourcesAndReturnSinks(Fixture fixture) {
        scan = FixtureScan.of(fixture, true);
        Var<Handler> h = Handlers.HANDLER.as("h");
        Var<Parameter> p = h.get(Handler.METHOD).get(CodeTypes.PARAMETERS).as("p");
        Query<Row1<Parameter>> requestParams = from(h, p).where(Bindings.BINDING.call(p).eq(Binding.REQUEST_PARAM)).select(p);
        Query<FlowRow> sql = Flow.of(TypeRef.of(SpringAop.STRING)).sourceParameters(requestParams)
                .sink(TypeRef.of(SpringAop.JDBC_TEMPLATE).method("queryForList"), 0).query();
        assertSame(sql, "with domain spring { flow String source (from handler h, h.method.parameters p where binding(p) == \"REQUEST_PARAM\" select p) "
                + "sink JdbcTemplate#queryForList(..) param 0 }");
        assertThat(sql.rows(scan.scan())).extracting(row -> row.value().render()).containsExactly(
                "fixture.proxies.OrderController#search(java.lang.String) -> org.springframework.jdbc.core.JdbcTemplate#queryForList(java.lang.String) "
                        + "param 0 at arg0 DERIVED");

        Var<Handler> w = Handlers.HANDLER.as("h");
        Query<Row1<MethodRef>> bodies = from(w).where(Responses.WRITES_BODY.call(w)).select(w.get(Handler.METHOD));
        Query<FlowRow> totals = Flow.of(TypeRef.named("fixture.proxies.Order").field("total"))
                .source(TypeRef.named("fixture.proxies.OrderRepository").method("findAll")).sinkReturn(bodies).query();
        assertSame(totals, "with domain spring { flow fixture.proxies.Order#total source fixture.proxies.OrderRepository#findAll(..) "
                + "sink (from handler h where writesBody(h) select h.method) return }");
        assertThat(totals.rows(scan.scan())).extracting(row -> row.value().render())
                .containsExactly("fixture.proxies.OrderRepository#findAll() -> fixture.proxies.OrderController#list() at return[].total DIRECT");
    }

    /**
     * A sink of parameters, values reaching them as calls' arguments, in Java as in text; and flow following
     * targets(c): through the JDK proxy bean AuditPort to AuditHandler#invoke's Object[] parameter, and through a call
     * two beans could serve to each of them. That call is read as an if, so each flow may happen: TRUE, with the
     * AMBIGUOUS note (Fact#ambiguous()).
     */
    @ParameterizedTest
    @FixtureSource
    void javaBuildsParameterSinksAndFlowFollowsTargets(Fixture fixture) {
        scan = FixtureScan.of(fixture, true);
        Var<Handler> h = Handlers.HANDLER.as("h");
        Var<Parameter> p = h.get(Handler.METHOD).get(CodeTypes.PARAMETERS).as("p");
        Query<Row1<Parameter>> requestParams = from(h, p).where(Bindings.BINDING.call(p).eq(Binding.REQUEST_PARAM)).select(p);
        Var<MethodRef> m = CodeFacts.METHOD.as("m");
        Var<Parameter> q = m.get(CodeTypes.PARAMETERS).as("p");
        Query<Row1<Parameter>> repository = from(m, q).where(m.get(CodeTypes.METHOD_OWNER).subtypeOf(TypeRef.named("fixture.proxies.OrderRepository").term()))
                .select(q);
        Query<FlowRow> used = Flow.of(TypeRef.of(SpringAop.STRING)).sourceParameters(requestParams).sinkParameters(repository).query();
        assertSame(used, "with domain spring { flow String source (from handler h, h.method.parameters p where binding(p) == \"REQUEST_PARAM\" select p) "
                + "sink (from method m, m.parameters p where m.owner == fixture.proxies.OrderRepository select p) }");
        assertThat(used.rows(scan.scan())).extracting(row -> row.value().render()).containsExactly(
                "fixture.proxies.OrderController#search(java.lang.String) -> fixture.proxies.OrderRepository#search(java.lang.String) param 0 at arg0 DIRECT");

        Query<FlowRow> audited = Flow.of(TypeRef.of(SpringAop.STRING)).sink(TypeRef.named("fixture.proxies.AuditHandler").method("invoke")).query();
        assertThat(audited.rows(scan.scan())).extracting(row -> row.value().render() + " " + row.truth()).containsExactly(
                "fixture.routedcalls.RoutedOrderHandler#create(org.springframework.web.servlet.function.ServerRequest) -> "
                        + "fixture.proxies.AuditHandler#invoke(java.lang.Object, java.lang.reflect.Method, java.lang.Object[]) param 2 at arg2[] DIRECT TRUE");

        Var<MethodRef> a = CodeFacts.METHOD.as("m");
        Var<Parameter> message = a.get(CodeTypes.PARAMETERS).as("p");
        Query<FlowRow> announced = Flow.of(TypeRef.of(SpringAop.STRING))
                .sourceParameters(from(a, message).where(a.subtypeOf(TypeRef.named("fixture.proxies.OrderService").method("announce"))).select(message))
                .sink(TypeRef.named("fixture.proxies.MailChannel").method("send")).query();
        var rows = announced.rows(scan.scan());
        assertThat(rows).extracting(row -> row.value().render() + " " + row.truth() + " " + row.ambiguous()).containsExactly(
                "fixture.proxies.OrderService#announce(java.lang.String) -> fixture.proxies.MailChannel#send(java.lang.String) param 0 at arg0 DIRECT TRUE true");
        assertThat(rows.getFirst().ambiguities()).singleElement().satisfies(evidence -> assertThat(evidence.fact())
                .startsWith("AMBIGUOUS: 2 beans could be injected into OrderService.channel (mailChannel, smsChannel)"));
        Query<FlowRow> sms = Flow.of(TypeRef.of(SpringAop.STRING))
                .sourceParameters(from(a, message).where(a.subtypeOf(TypeRef.named("fixture.proxies.OrderService").method("announce"))).select(message))
                .sink(TypeRef.named("fixture.proxies.SmsChannel").method("send")).query();
        assertThat(sms.rows(scan.scan())).extracting(row -> row.value().render() + " " + row.truth() + " " + row.ambiguous()).containsExactly(
                "fixture.proxies.OrderService#announce(java.lang.String) -> fixture.proxies.SmsChannel#send(java.lang.String) param 0 at arg0 DIRECT TRUE true");
        assertThat(sms.evaluate(scan.scan()).render()).contains("DIRECT  [AMBIGUOUS]\n").doesNotContain("[UNKNOWN]");
    }

    /**
     * Flow through a bean's fields. The Courier bean is an @Bean method declared as the interface: flow reaches its
     * object's class, ExpressCourier, and no other implementation (not LocalCourier or SpareCourier, which the class
     * hierarchy alone would give). A field assigned with new reaches that class only, not the bean's. A field whose
     * value isn't known reaches every implementation, UNKNOWN, with the reason.
     */
    @ParameterizedTest
    @FixtureSource
    void flowFollowsHowABeansFieldIsSet(Fixture fixture) {
        scan = FixtureScan.of(fixture, true);
        Var<MethodRef> a = CodeFacts.METHOD.as("m");
        Var<Parameter> message = a.get(CodeTypes.PARAMETERS).as("p");
        TypeRef shipments = TypeRef.named("fixture.beanfields.Shipments");
        Map<String, List<String>> reached = new java.util.LinkedHashMap<>();
        for (String source : List.of("viaInjected", "viaLocal", "viaShared")) {
            for (String sink : List.of("ExpressCourier", "LocalCourier", "SpareCourier")) {
                Query<FlowRow> flow = Flow.of(TypeRef.of(SpringAop.STRING))
                        .sourceParameters(from(a, message).where(a.subtypeOf(shipments.method(source))).select(message))
                        .sink(TypeRef.named("fixture.beanfields." + sink).method("deliver")).query();
                if (source.equals("viaInjected") && sink.equals("ExpressCourier")) {
                    assertSame(flow, "with domain spring { flow String source (from method m, m.parameters p where m == "
                            + "fixture.beanfields.Shipments#viaInjected(..) select p) sink fixture.beanfields.ExpressCourier#deliver(..) }");
                }
                flow.rows(scan.scan()).forEach(row -> reached.computeIfAbsent(source, key -> new ArrayList<>()).add(sink + " " + row.truth()));
            }
        }
        assertThat(reached).containsExactly(Map.entry("viaInjected", List.of("ExpressCourier TRUE")), Map.entry("viaLocal", List.of("LocalCourier TRUE")),
                Map.entry("viaShared", List.of("ExpressCourier UNKNOWN", "LocalCourier UNKNOWN", "SpareCourier UNKNOWN")));
    }

    /**
     * Flow follows targets(c) through the objects of a bean class the application makes itself (fixture.handmade).
     * ParcelDispatch#send reaches TruckCarrier#carry (the bean) and BikeCarrier#carry (the object ParcelDesk#byBike
     * makes); ParcelRelay#pass, made from a value not followed, reaches every implementation, UNKNOWN, not the bean's
     * alone; ParcelEscort#guard the bean's only.
     */
    @ParameterizedTest
    @FixtureSource
    void flowFollowsAnObjectTheApplicationMakesItself(Fixture fixture) {
        scan = FixtureScan.of(fixture, true);
        Var<MethodRef> a = CodeFacts.METHOD.as("m");
        Var<Parameter> parcel = a.get(CodeTypes.PARAMETERS).as("p");
        Map<String, List<String>> reached = new java.util.LinkedHashMap<>();
        for (String source : List.of("ParcelDispatch#send", "ParcelRelay#pass", "ParcelEscort#guard")) {
            String[] method = source.split("#");
            for (String sink : List.of("TruckCarrier", "BikeCarrier", "VanCarrier")) {
                Query<FlowRow> flow = Flow.of(TypeRef.of(SpringAop.STRING))
                        .sourceParameters(from(a, parcel).where(a.subtypeOf(TypeRef.named("fixture.handmade." + method[0]).method(method[1]))).select(parcel))
                        .sink(TypeRef.named("fixture.handmade." + sink).method("carry")).query();
                if (source.equals("ParcelDispatch#send") && sink.equals("BikeCarrier")) {
                    assertSame(flow, "with domain spring { flow String source (from method m, m.parameters p where m == "
                            + "fixture.handmade.ParcelDispatch#send(..) select p) sink fixture.handmade.BikeCarrier#carry(..) }");
                }
                flow.rows(scan.scan()).forEach(row -> reached.computeIfAbsent(source, key -> new ArrayList<>()).add(sink + " " + row.truth()));
            }
        }
        assertThat(reached).containsExactly(Map.entry("ParcelDispatch#send", List.of("TruckCarrier TRUE", "BikeCarrier TRUE")),
                Map.entry("ParcelRelay#pass", List.of("TruckCarrier UNKNOWN", "BikeCarrier UNKNOWN", "VanCarrier UNKNOWN")),
                Map.entry("ParcelEscort#guard", List.of("TruckCarrier TRUE")));
    }

    /**
     * A sink set holding several of one call's targets gets a row for each, with the labels it has alone; the search
     * doesn't stop at the first target that matches, and keeps the AMBIGUOUS note where every candidate matches. Announce
     * to both channels gives MailChannel#send and SmsChannel#send, each TRUE and AMBIGUOUS; ParcelDispatch#send to every
     * carry but Carrier's gives BikeCarrier#carry and TruckCarrier#carry; ParcelRelay#pass gives every carrier, each
     * UNKNOWN (as each target is alone).
     */
    @ParameterizedTest
    @FixtureSource
    void aSinkSetGetsARowForEachOfACallsTargets(Fixture fixture) {
        scan = FixtureScan.of(fixture, true);
        Var<MethodRef> a = CodeFacts.METHOD.as("m");
        Var<Parameter> message = a.get(CodeTypes.PARAMETERS).as("p");
        Var<MethodRef> s = CodeFacts.METHOD.as("m");
        Var<Parameter> sent = s.get(CodeTypes.PARAMETERS).as("p");
        Query<FlowRow> channels = Flow.of(TypeRef.of(SpringAop.STRING))
                .sourceParameters(from(a, message).where(a.get(CodeTypes.METHOD_NAME).eq("announce")).select(message))
                .sinkParameters(from(s, sent).where(s.get(CodeTypes.METHOD_NAME).eq("send")
                        .and(s.get(CodeTypes.METHOD_OWNER).get(CodeTypes.SIMPLE_NAME).ne("Channel"))).select(sent))
                .query();
        assertSame(channels, "with domain spring { flow String source (from method m, m.parameters p where m.name == \"announce\" select p) "
                + "sink (from method m, m.parameters p where m.name == \"send\" and m.owner.simpleName != \"Channel\" select p) }");
        assertThat(reached(channels)).containsExactly("OrderService#announce -> MailChannel#send TRUE AMBIGUOUS",
                "OrderService#announce -> SmsChannel#send TRUE AMBIGUOUS");
        assertThat(channels.evaluate(scan.scan()).render()).contains("-- 2 rows, complete");

        // fixture.handmade: a union of targets (no note), two and three of them; one target stays one row.
        Map<String, List<String>> carried = new java.util.LinkedHashMap<>();
        for (String source : List.of("ParcelDispatch#send", "ParcelRelay#pass", "ParcelEscort#guard")) {
            String[] method = source.split("#");
            Var<MethodRef> c = CodeFacts.METHOD.as("m");
            Query<FlowRow> flow = Flow.of(TypeRef.of(SpringAop.STRING))
                    .sourceParameters(from(a, message).where(a.subtypeOf(TypeRef.named("fixture.handmade." + method[0]).method(method[1]))).select(message))
                    .sink(from(c).where(c.get(CodeTypes.METHOD_OWNER).get(CodeTypes.PACKAGE).eq("fixture.handmade").and(c.get(CodeTypes.METHOD_NAME).eq("carry"))
                            .and(c.get(CodeTypes.METHOD_OWNER).get(CodeTypes.SIMPLE_NAME).ne("Carrier"))).select(c))
                    .query();
            if (source.equals("ParcelDispatch#send")) {
                assertSame(flow, "with domain spring { flow String source (from method m, m.parameters p where m == fixture.handmade.ParcelDispatch#send(..) "
                        + "select p) sink (from method m where m.owner.package == \"fixture.handmade\" and m.name == \"carry\" and m.owner.simpleName != "
                        + "\"Carrier\" select m) }");
            }
            carried.put(source, reached(flow));
        }
        assertThat(carried).containsExactly(
                Map.entry("ParcelDispatch#send", List.of("ParcelDispatch#send -> BikeCarrier#carry TRUE", "ParcelDispatch#send -> TruckCarrier#carry TRUE")),
                Map.entry("ParcelRelay#pass", List.of("ParcelRelay#pass -> BikeCarrier#carry UNKNOWN", "ParcelRelay#pass -> TruckCarrier#carry UNKNOWN",
                        "ParcelRelay#pass -> VanCarrier#carry UNKNOWN")),
                Map.entry("ParcelEscort#guard", List.of("ParcelEscort#guard -> TruckCarrier#carry TRUE")));

        // A call on a concrete class names one of its own targets (fixture.sinkset): each target the sink holds gets its row.
        Var<MethodRef> l = CodeFacts.METHOD.as("m");
        Query<FlowRow> lamps = Flow.of(TypeRef.of(SpringAop.STRING))
                .sourceParameters(from(a, message).where(a.subtypeOf(TypeRef.named("fixture.sinkset.Porch").method("greet"))).select(message))
                .sink(from(l).where(l.get(CodeTypes.METHOD_OWNER).get(CodeTypes.PACKAGE).eq("fixture.sinkset").and(l.get(CodeTypes.METHOD_NAME).eq("shine")))
                        .select(l))
                .query();
        // Lamp#shine, the named method and one of the call's targets, is labelled as that candidate: it runs only where
        // the lamp bean serves the call, so TRUE with the AMBIGUOUS note.
        assertThat(reached(lamps)).containsExactly("Porch#greet -> BrightLamp#shine TRUE AMBIGUOUS", "Porch#greet -> Lamp#shine TRUE AMBIGUOUS");
    }

    /**
     * A sink holding the method the call names (the interface's, which a reference matches with its overriders) gives
     * the named method's row, sure and with no note, and a row for each target it holds, each as it is alone. A target
     * mixed with a method of another call gives each its row.
     */
    @ParameterizedTest
    @FixtureSource
    void aSinkHoldingTheNamedMethodAlsoGivesEachTargetsRow(Fixture fixture) {
        scan = FixtureScan.of(fixture, true);
        Var<MethodRef> a = CodeFacts.METHOD.as("m");
        Var<Parameter> message = a.get(CodeTypes.PARAMETERS).as("p");
        Query<Row1<Parameter>> announced = from(a, message).where(a.get(CodeTypes.METHOD_NAME).eq("announce")).select(message);
        Query<FlowRow> named = Flow.of(TypeRef.of(SpringAop.STRING)).sourceParameters(announced).sink(TypeRef.named("fixture.proxies.Channel").method("send"))
                .query();
        assertThat(reached(named)).containsExactly("OrderService#announce -> Channel#send TRUE",
                "OrderService#announce -> MailChannel#send TRUE AMBIGUOUS", "OrderService#announce -> SmsChannel#send TRUE AMBIGUOUS");

        Var<MethodRef> c = CodeFacts.METHOD.as("m");
        Var<MethodRef> b = CodeFacts.METHOD.as("m");
        Var<Parameter> either = b.get(CodeTypes.PARAMETERS).as("p");
        Query<FlowRow> mixed = Flow.of(TypeRef.of(SpringAop.STRING))
                .sourceParameters(from(b, either).where(b.get(CodeTypes.METHOD_NAME).eq("announce").or(b.get(CodeTypes.METHOD_NAME).eq("guard"))).select(either))
                .sink(from(c).where(c.subtypeOf(TypeRef.named("fixture.proxies.SmsChannel").method("send"))
                        .or(c.subtypeOf(TypeRef.named("fixture.handmade.TruckCarrier").method("carry")))).select(c))
                .query();
        assertThat(reached(mixed)).containsExactlyInAnyOrder("OrderService#announce -> SmsChannel#send TRUE AMBIGUOUS", "ParcelEscort#guard -> TruckCarrier#carry TRUE");
    }

    /**
     * A source matches a call when it is one of the call's targets, with the labels it has alone, as well as when it is
     * the named method. {@code fixture.feed}: {@code String s = feed.read(); gate.open(s);}, where {@code feed.read()}
     * names {@code Feed#read} and may run {@code FeedA#read} or {@code FeedB#read}, each a bean under its own profile.
     */
    @ParameterizedTest
    @FixtureSource
    void aSourceSetOfACallsTargetsFindsTheFlow(Fixture fixture) {
        scan = FixtureScan.of(fixture, true);
        TypeRef gate = TypeRef.named("fixture.feed.Gate");
        Query<FlowRow> a = Flow.of(TypeRef.of(SpringAop.STRING)).source(TypeRef.named("fixture.feed.FeedA").method("read")).sink(gate.method("open"))
                .query();
        assertThat(reached(a)).containsExactly("FeedA#read -> Gate#open TRUE AMBIGUOUS");
        assertSame(a, "with domain spring { flow String source fixture.feed.FeedA#read(..) sink fixture.feed.Gate#open(..) }");
        assertThat(reached(Flow.of(TypeRef.of(SpringAop.STRING)).source(TypeRef.named("fixture.feed.FeedB").method("read"))
                .sink(gate.method("open")).query())).containsExactly("FeedB#read -> Gate#open TRUE AMBIGUOUS");

        Var<MethodRef> m = CodeFacts.METHOD.as("m");
        Query<FlowRow> both = Flow.of(TypeRef.of(SpringAop.STRING))
                .source(from(m).where(m.get(CodeTypes.METHOD_OWNER).get(CodeTypes.PACKAGE).eq("fixture.feed").and(m.get(CodeTypes.METHOD_NAME).eq("read"))
                        .and(m.get(CodeTypes.METHOD_OWNER).get(CodeTypes.SIMPLE_NAME).ne("Feed"))).select(m))
                .sink(gate.method("open")).query();
        assertThat(reached(both)).containsExactly("FeedA#read -> Gate#open TRUE AMBIGUOUS", "FeedB#read -> Gate#open TRUE AMBIGUOUS");
        // Each row's note is the call's, where the source was matched: feed.read() in Reader#pass.
        assertThat(both.rows(scan.scan())).allSatisfy(row -> assertThat(row.ambiguities()).singleElement().satisfies(evidence -> {
            assertThat(evidence.fact()).startsWith("AMBIGUOUS: 2 beans could be injected into Reader.feed");
            assertThat(evidence.at().render()).contains("Reader#pass");
        }));

        // The named method as the source: its row, and each target's (as for a sink holding the named method).
        assertThat(reached(Flow.of(TypeRef.of(SpringAop.STRING)).source(TypeRef.named("fixture.feed.Feed").method("read")).sink(gate.method("open"))
                .query())).containsExactly("Feed#read -> Gate#open TRUE", "FeedA#read -> Gate#open TRUE AMBIGUOUS", "FeedB#read -> Gate#open TRUE AMBIGUOUS");
    }

    /**
     * A source among a call's targets changes only what that call gives. FxB#f stays summarised for
     * its other callers, so {@code fxB.f(a)} (FxB#f returns a constant) gives no row, and {@code gxB.g(src())} (GxB#g
     * returns its argument) stays DIRECT; a branch that surely gives the source ({@code c ? srcA.get() : src.get()})
     * keeps its sure row, and a source set's other target beside it ({@code srcA.get() + src.get()}) gets its own.
     */
    @Test
    void aSourceAmongACallsTargetsChangesOnlyThatCall(@TempDir Path dir) throws IOException {
        String imports = "package probe;\nimport org.springframework.context.annotation.Profile;\nimport org.springframework.stereotype.Service;\n";
        Map<String, String> sources = new java.util.TreeMap<>();
        sources.put("probe/ProbeApplication.java", "package probe;\n@org.springframework.boot.autoconfigure.SpringBootApplication public class ProbeApplication { }");
        sources.put("probe/Sink.java", imports + "@Service public class Sink { public void take(String v) { System.out.println(v); } }");
        sources.put("probe/Fx.java", "package probe; public interface Fx { String f(String x); }");
        sources.put("probe/FxA.java", imports + "@Service @Profile(\"a\") public class FxA implements Fx { public String f(String x) { return x + \"!\"; } }");
        sources.put("probe/FxB.java", imports + "@Service @Profile(\"b\") public class FxB implements Fx { public String f(String x) { return \"b\"; } }");
        sources.put("probe/Src.java", "package probe; public interface Src { String get(); }");
        sources.put("probe/SrcA.java", imports + "@Service @Profile(\"a\") public class SrcA implements Src { public String get() { return \"a\"; } }");
        sources.put("probe/SrcB.java", imports + "@Service @Profile(\"b\") public class SrcB implements Src { public String get() { return \"b\"; } }");
        sources.put("probe/Use.java", imports + """
                @Service public class Use {
                    private final Fx fx; private final FxA fxA; private final FxB fxB; private final Src src; private final SrcA srcA; private final Sink sink;
                    public Use(Fx fx, FxA fxA, FxB fxB, Src src, SrcA srcA, Sink sink) {
                        this.fx = fx; this.fxA = fxA; this.fxB = fxB; this.src = src; this.srcA = srcA; this.sink = sink;
                    }
                    public void g1() { sink.take(fx.f("k")); }
                    public void g2() { String a = fxA.f("k"); sink.take(fxB.f(a)); }
                    public String src() { return "s"; }
                    public void g3() { sink.take(fxB.f(src())); }
                    public void m1(boolean c) { String v = c ? srcA.get() : src.get(); sink.take(v); }
                    public void m3() { sink.take(srcA.get() + src.get()); }
                }
                """);
        scan = ProxiesTest.compiled(Fixtures.named("boot-4.2"), dir, sources, "");
        assertThat(rendered("flow String source probe.FxA#f(..) sink probe.Sink#take(..)")).containsExactly(
                "FxA#f -> Sink#take via Use#g1 DIRECT TRUE AMBIGUOUS");
        assertThat(rendered("flow String source (from method m where m == probe.FxA#f(..) or m == probe.Use#src(..) select m) sink probe.Sink#take(..)"))
                .doesNotContain("Use#src -> Sink#take via Use#g3 DERIVED TRUE");
        assertThat(rendered("flow String source probe.SrcA#get(..) sink probe.Sink#take(..)")).contains("SrcA#get -> Sink#take via Use#m1 DIRECT TRUE");
        assertThat(rendered("flow String source (from method m where m == probe.SrcA#get(..) or m == probe.SrcB#get(..) select m) sink probe.Sink#take(..)"))
                .contains("SrcA#get -> Sink#take via Use#m3 DERIVED TRUE", "SrcB#get -> Sink#take via Use#m3 DERIVED TRUE AMBIGUOUS");
    }

    /**
     * Flow's dispatch is targets(c)'s answer. Where Spring injects nothing into the field a call is made on, no row
     * reaches an implementation through it (the field is null); the method the call names is a row only UNKNOWN, with
     * targets(c)'s reason; a value the call computes is UNKNOWN. For every shape, a row reaches XReal#go exactly where
     * targets(c) lists it, so how targets(c) reads an Optional, a list, a provider and an optional setter holds for flow
     * too.
     */
    @ParameterizedTest
    @FixtureSource
    void flowDispatchesThroughTargetsOfTheCall(Fixture fixture) {
        scan = FixtureScan.of(fixture, true);
        List<String> empty = new ArrayList<>(List.of("Eopt", "Equal", "Ereqq", "Egen", "Ewild", "Enocand", "Eres", "Esetq"));
        List<String> all = new ArrayList<>(List.of("Eopt", "Equal", "Ereqq", "Ereq", "Egen", "Ewild", "Enocand", "Eres", "Esetter", "Esetq",
                "Eoptional", "Elist", "Eprov"));
        if (!fixture.name().equals("boot-2.7")) {
            empty.add("Edefc");
            all.add("Edefc");
        }
        Var<MethodRef> m = CodeFacts.METHOD.as("m");
        Var<Parameter> p = m.get(CodeTypes.PARAMETERS).as("p");
        for (String shape : all) {
            TypeRef user = TypeRef.named("fixture.flowdispatch." + shape + "User");
            Query<FlowRow> flow = Flow.of(TypeRef.of(SpringAop.STRING)).sourceParameters(from(m, p).where(m.subtypeOf(user.method("go"))).select(p))
                    .sink(TypeRef.named("fixture.flowdispatch." + shape + "Real").method("go")).query();
            assertSame(flow, "with domain spring { flow String source (from method m, m.parameters p where m == fixture.flowdispatch." + shape
                    + "User#go(..) select p) sink fixture.flowdispatch." + shape + "Real#go(..) }");
            Result.Table targets = (Result.Table) Queries.run("t", "with domain spring { from method m, m.calls c where m == fixture.flowdispatch." + shape
                    + "User#go(..) and c.target.name == \"go\" select targets(c) }", scan.scan()).results().getLast();
            assertThat(targets.rows()).as(shape).hasSize(1);
            boolean listed = targets.rows().getFirst().value().getFirst().toString().contains(shape + "Real");
            if (empty.contains(shape)) {
                assertThat(listed).as(shape + ": targets(c) is empty").isFalse();
                assertThat(targets.rows().getFirst().truth()).as(shape).isEqualTo(dev.crain.bjteprobe.core.Tri.UNKNOWN);
            }
            // The rows reach XReal#go exactly where targets(c) lists it, as surely.
            List<String> rows = reached(flow);
            if (listed) {
                assertThat(rows).as(shape).containsExactly(shape + "User#go -> " + shape + "Real#go " + targets.rows().getFirst().truth());
            } else {
                assertThat(rows).as(shape).isEmpty();
                assertThat(flow.evaluate(scan.scan()).completeness()).as(shape).isEqualTo(Completeness.COMPLETE);
            }
        }

        // The method the call names: UNKNOWN, with targets(c)'s reason (a library's bean may fill the point).
        Query<FlowRow> named = Flow.of(TypeRef.of(SpringAop.STRING))
                .sourceParameters(from(m, p).where(m.subtypeOf(TypeRef.named("fixture.flowdispatch.EoptUser").method("go"))).select(p))
                .sink(TypeRef.named("fixture.flowdispatch.EoptPort").method("go")).query();
        assertThat(reached(named)).containsExactly("EoptUser#go -> EoptPort#go UNKNOWN");
        assertThat(named.evaluate(scan.scan()).render()).contains("because Spring injects nothing into EoptUser.p");
        // A value the call computes: UNKNOWN, DERIVED (no implementation's summary applies, as none is injected).
        assertThat(rendered("flow String source (from method m, m.parameters p where m == fixture.flowdispatch.EoptUser#echo(..) select p) "
                + "sink java.io.PrintStream#println(..)")).containsExactly("EoptUser#echo -> PrintStream#println via EoptUser#echo DERIVED UNKNOWN");
    }

    /**
     * Where the class hierarchy gives up (five GuShape implementations, past maxTargets 4), each implementation is
     * reached UNKNOWN, with the reason, as a source and as a sink, rather than no rows; a value entering one by its
     * parameters is followed up through that call, UNKNOWN.
     */
    @ParameterizedTest
    @FixtureSource
    void aCallTheClassHierarchyGaveUpOnReachesEachImplementationUnknown(Fixture fixture) {
        scan = FixtureScan.of(fixture, true);
        Query<FlowRow> source = Flow.of(TypeRef.of(SpringAop.STRING)).source(TypeRef.named("fixture.flowdispatch.GuCircle").method("name"))
                .sink(TypeRef.named("java.io.PrintStream").method("println")).query();
        assertSame(source, "with domain spring { flow String source fixture.flowdispatch.GuCircle#name(..) sink java.io.PrintStream#println(..) }");
        assertThat(reached(source)).containsExactly("GuCircle#name -> PrintStream#println UNKNOWN");
        assertThat(source.evaluate(scan.scan()).render()).contains("because the class hierarchy gave up");

        Var<MethodRef> m = CodeFacts.METHOD.as("m");
        Var<Parameter> p = m.get(CodeTypes.PARAMETERS).as("p");
        Query<FlowRow> sink = Flow.of(TypeRef.of(SpringAop.STRING))
                .sourceParameters(from(m, p).where(m.subtypeOf(TypeRef.named("fixture.flowdispatch.GuPainter").method("trace"))).select(p))
                .sink(TypeRef.named("fixture.flowdispatch.GuStar").method("draw")).query();
        assertThat(reached(sink)).containsExactly("GuPainter#trace -> GuStar#draw UNKNOWN");

        // Inside an implementation: the value is followed up through the call that gave up, UNKNOWN.
        assertThat(rendered("flow String source (from method m, m.parameters p where m == fixture.flowdispatch.GuPainter#trace(..) select p) "
                + "sink java.io.PrintStream#println(..)")).hasSize(5).containsOnly("GuPainter#trace -> PrintStream#println via GuPainter#trace DIRECT UNKNOWN");
    }

    /**
     * Three shapes of targets(c) in flow. Naming a method with no code (a @Bean whose object's class isn't known) reaches
     * whatever implements it, UNKNOWN, not nothing. Spring's choice of the named class is no give-up, while the same call
     * on a parameter is (five implementations, four subtypes, so targets(c) says it too). A sure named source beside an
     * empty point's stays TRUE.
     */
    @ParameterizedTest
    @FixtureSource
    void aCodelessTargetAParameterCallAndAnEmptyPointFollowTargetsOfTheCall(Fixture fixture) {
        scan = FixtureScan.of(fixture, true);
        assertThat(rendered("flow String source (from method m, m.parameters p where m == fixture.flowdispatch.NcUser#go(..) select p) "
                + "sink fixture.flowdispatch.NcImpl#go(..)")).containsExactly("NcUser#go -> NcImpl#go via NcUser#go DIRECT UNKNOWN");
        assertThat(rendered("flow String source (from method m, m.parameters p where m == fixture.flowdispatch.NbUser#go(..) select p) "
                + "sink java.io.PrintStream#println(..)")).containsExactly("NbUser#go -> PrintStream#println via NbUser#go DERIVED TRUE");
        assertThat(rendered("flow String source (from method m, m.parameters p where m == fixture.flowdispatch.NbUser#any(..) select p) "
                + "sink java.io.PrintStream#println(..)")).hasSize(5).allMatch(row -> row.endsWith("DERIVED UNKNOWN"));
        Result.Table targets = (Result.Table) Queries.run("t", "with domain spring { from method m, m.calls c where m.owner.package == "
                + "\"fixture.flowdispatch\" and m.owner.simpleName == \"NbUser\" and c.target.name == \"draw\" select m, targets(c) }", scan.scan())
                .results().getLast();
        assertThat(targets.render()).contains("NbUser#go(java.lang.String) | [fixture.flowdispatch.NbBase#draw(java.lang.String)]\n")
                .contains("because the class hierarchy gave up: NbBase has 5 implementations");
        assertThat(rendered("flow String source fixture.flowdispatch.EfPort#get(..) sink java.io.PrintStream#println(..)"))
                .contains("EfPort#get -> PrintStream#println via EfUser#emptyFirst DERIVED TRUE");
    }

    /** Two named sources in one value give both rows, not only the first. */
    @ParameterizedTest
    @FixtureSource
    void twoNamedSourcesInOneValueGiveBothRows(Fixture fixture) {
        scan = FixtureScan.of(fixture, true);
        Var<MethodRef> m = CodeFacts.METHOD.as("m");
        Query<FlowRow> both = Flow.of(TypeRef.of(SpringAop.STRING))
                .source(from(m).where(m.subtypeOf(TypeRef.named("fixture.flowdispatch.TwA").method("get"))
                        .or(m.subtypeOf(TypeRef.named("fixture.flowdispatch.TwB").method("get")))).select(m))
                .sink(TypeRef.named("fixture.flowdispatch.TwOut").method("take")).query();
        assertSame(both, "with domain spring { flow String source (from method m where m == fixture.flowdispatch.TwA#get(..) or m == "
                + "fixture.flowdispatch.TwB#get(..) select m) sink fixture.flowdispatch.TwOut#take(..) }");
        assertThat(rendered("flow String source (from method m where m == fixture.flowdispatch.TwA#get(..) or m == fixture.flowdispatch.TwB#get(..) "
                + "select m) sink fixture.flowdispatch.TwOut#take(..)")).containsExactlyInAnyOrder(
                "TwA#get -> TwOut#take via TwMixer#mix DERIVED TRUE", "TwB#get -> TwOut#take via TwMixer#mix DERIVED TRUE",
                "TwA#get -> TwOut#take via TwMixer#either DIRECT TRUE", "TwB#get -> TwOut#take via TwMixer#either DIRECT TRUE");
    }

    /** Each row as {@code Start#m -> End#m via Via#m kind truth [AMBIGUOUS]}, by simple names. */
    private List<String> rendered(String flow) {
        Result.Table result = (Result.Table) Queries.run("t", "with domain spring { " + flow + " }", scan.scan()).results().getLast();
        return result.rows().stream().map(row -> {
            FlowRow value = (FlowRow) row.value().getFirst();
            return simple(value.start()) + " -> " + simple(value.end()) + " via " + simple(value.via()) + " " + value.kind() + " " + row.truth()
                    + (row.ambiguous() ? " AMBIGUOUS" : "");
        }).toList();
    }

    /** Each row as {@code Start#m -> End#m truth [AMBIGUOUS]}, by simple names. */
    private List<String> reached(Query<FlowRow> flow) {
        return flow.rows(scan.scan()).stream().map(row -> simple(row.value().start()) + " -> " + simple(row.value().end()) + " " + row.truth()
                + (row.ambiguous() ? " AMBIGUOUS" : "")).toList();
    }

    private static String simple(MethodRef method) {
        return method.owner().simpleName() + "#" + method.name();
    }

    /**
     * Completeness tells "no flow" from "maybe hidden". Summaries have no depth bound, so a chain twelve calls deep (which
     * {@code callDepth 8} used to cut, partial) is read through: its row, complete; and no flow is complete too.
     */
    @Test
    void aDeepChainIsReadThroughAndNoFlowIsComplete() {
        scan = FixtureScan.of(Fixtures.named("boot-4.2"), true);
        var deep = Queries.run("t", "with domain spring { flow fixture.lineage.Leaf#salary source fixture.lineage.Chain#hop12(..) }", scan.scan())
                .results().getFirst();
        assertThat(deep.completeness()).isEqualTo(Completeness.COMPLETE);
        assertThat(deep.diagnostics()).isEmpty();
        assertThat(deep.render()).contains("fixture.lineage.Chain#hop12(fixture.lineage.PayEntry) -> fixture.lineage.Chain#start(fixture.lineage.PayEntry)");
        var none = Queries.run("t", "with domain spring { flow fixture.web.Greeting#message source fixture.web.GreetingController#greet(..) }",
                scan.scan()).results().getFirst();
        assertThat(none.completeness()).isEqualTo(Completeness.COMPLETE);
    }

    /**
     * {@code flowDepth} bounds how deeply flow reads objects of one allocation site nested in each other (a tree a
     * constructor builds, a new value at each level): 16 by default; lowered, the walk stops sooner, raised, it reads
     * deeper. Past it, FLOW_CUT names the setting and the result is partial. The result says it was computed under it.
     * Text and Java set it as they set any setting.
     */
    @Test
    void flowDepthMovesTheCut(@TempDir Path dir) throws IOException {
        scan = probe(dir, Map.of(
                "probe/Form.java", "package probe; public class Form { public String query; }",
                "probe/Db.java", "package probe; public class Db { public void query(Object value) { } }",
                "probe/Node.java", """
                        package probe;
                        public class Node {
                            public String label;
                            public Node child;
                            public Node(String label, int depth) {
                                this.label = label;
                                if (depth > 0) {
                                    this.child = new Node(label + "/", depth - 1);
                                }
                            }
                        }
                        """,
                "probe/Service.java", """
                        package probe;
                        public class Service {
                            public void byTree(Db db, Form form) {
                                db.query(new Node(form.query, 3));
                            }
                        }
                        """));
        String flow = "flow probe.Form#query sink probe.Db#query(..)";
        for (int depth : new int[] {16, 4, 32}) {
            String text = depth == 16 ? "with domain spring { " + flow + " }" : "with domain spring, flowDepth " + depth + " { " + flow + " }";
            Result.Table result = (Result.Table) Queries.run("t", text, scan.scan()).results().getLast();
            assertThat(result.rows()).as(text).hasSize(1 + depth);
            assertThat(result.completeness()).isEqualTo(Completeness.PARTIAL);
            assertThat(result.diagnostics()).extracting(Diagnostic::code).containsExactly("FLOW_CUT");
            assertThat(result.diagnostics()).extracting(Diagnostic::message).singleElement().asString()
                    .contains("Node#<init>").endsWith("nest more than flowDepth " + depth + " deep); the subject may be in it");
            assertThat(result.render()).contains("-- " + (1 + depth) + " rows, partial, under flowDepth " + depth + ": flow");
        }

        TypeRef form = TypeRef.named("probe.Form");
        TypeRef db = TypeRef.named("probe.Db");
        Query<FlowRow> raised = Settings.inheritAndOverride().with(CodeSchema.FLOW_DEPTH, 32L).call(() -> Flow.of(form.field("query")).sink(db.method("query")).query());
        assertSame(raised, "with domain spring, flowDepth 32 { " + flow + " }");
        assertThat(raised.rows(scan.scan())).hasSize(33);
        Query<FlowRow> lowered = Settings.inheritAndOverride().with(CodeSchema.FLOW_DEPTH, 4L)
                .call(() -> Flow.of(form.field("query")).sink(db.method("query")).query());
        assertSame(lowered, "with domain spring, flowDepth 4 { " + flow + " }");
        assertThat(lowered.rows(scan.scan())).hasSize(5);
    }

    /** A scan of {@code sources}, the application, compiled when the test runs; boot-4.2's libraries are its classpath. */
    private static FixtureScan probe(Path dir, Map<String, String> sources) throws IOException {
        Fixture.SourceSet main = Fixtures.named("boot-4.2").main();
        Path classes = Files.createDirectories(dir.resolve("classes"));
        List<String> args = new ArrayList<>(List.of("-d", classes.toString(), "-g", "-parameters", "-proc:none", "-nowarn"));
        for (Map.Entry<String, String> source : sources.entrySet()) {
            Path file = dir.resolve("src").resolve(source.getKey());
            Files.createDirectories(file.getParent());
            Files.writeString(file, source.getValue());
            args.add(file.toString());
        }
        ByteArrayOutputStream errors = new ByteArrayOutputStream();
        int status = ToolProvider.getSystemJavaCompiler().run(null, null, errors, args.toArray(String[]::new));
        assertThat(status).as(errors.toString(StandardCharsets.UTF_8)).isZero();
        Inputs.Builder input = Inputs.builder().application(classes);
        main.libraries().forEach(library -> input.library(library.path()));
        return FixtureScan.of("probe-flow", input.librariesComplete(true).build());
    }

    private void assertSame(Query<?> query, String text) {
        assertThat(query.document()).isEqualTo(Queries.parse(text));
        assertThat(Queries.parse(query.toText())).isEqualTo(query.document());
        assertThat(query.evaluate(scan.scan()).render()).isEqualTo(Queries.run("t", text, scan.scan()).results().getLast().render());
    }
}
