package dev.crain.bjteprobe.spring.flow;

import static dev.crain.bjteprobe.query.dsl.Dsl.from;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assumptions.assumeThat;

import dev.crain.bjteprobe.classfile.Inputs;
import dev.crain.bjteprobe.code.MethodRef;
import dev.crain.bjteprobe.code.calls.CallSite;
import dev.crain.bjteprobe.codequery.CodeFacts;
import dev.crain.bjteprobe.codequery.CodeTypes;
import dev.crain.bjteprobe.core.Tri;
import dev.crain.bjteprobe.query.Queries;
import dev.crain.bjteprobe.query.dsl.Query;
import dev.crain.bjteprobe.query.dsl.Row1;
import dev.crain.bjteprobe.query.dsl.Row2;
import dev.crain.bjteprobe.query.dsl.Row4;
import dev.crain.bjteprobe.query.dsl.Settings;
import dev.crain.bjteprobe.query.dsl.TypeRef;
import dev.crain.bjteprobe.query.dsl.Var;
import dev.crain.bjteprobe.query.eval.Result;
import dev.crain.bjteprobe.spring.FixtureScan;
import dev.crain.bjteprobe.spring.QueryFile;
import dev.crain.bjteprobe.spring.beans.Bean;
import dev.crain.bjteprobe.spring.beans.BeanFacts;
import dev.crain.bjteprobe.testkit.Fixture;
import dev.crain.bjteprobe.testkit.FixtureSource;
import dev.crain.bjteprobe.testkit.Fixtures;
import dev.crain.bjteprobe.testkit.Golden;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import javax.tools.ToolProvider;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;

/**
 * Calls through Spring: {@code queries/calls.query} on each generation, the version facts behind
 * {@code proxied(c)} and {@code advice(c)} at their boundaries, how a JDK or CGLIB proxy decides what it advises, and the
 * Java DSL's calls of the three functions.
 */
class ProxiesTest {
    private FixtureScan scan;

    @AfterEach
    void close() {
        if (scan != null) {
            scan.close();
        }
    }

    @ParameterizedTest
    @FixtureSource
    void callsQueriesMatchGolden(Fixture fixture) {
        scan = FixtureScan.of(fixture, true);
        Golden.assertMatches("queries/calls/" + fixture.name() + ".txt", QueryFile.run(scan, "calls.query"));
    }

    /**
     * advice(c) on the global method security application ({@code fixture.globalsecurity}, Boot 2.7 and 3.5): only the
     * first of @EnableGlobalMethodSecurity's sources that finds an annotation applies.
     */
    @ParameterizedTest
    @FixtureSource
    void globalSecurityAdviceMatchesGolden(Fixture fixture) {
        assumeThat(fixture.sourceSets()).as("@EnableGlobalMethodSecurity needs spring-security-access from Security 7").containsKey("globalsecurity");
        scan = FixtureScan.of(fixture, "globalsecurity");
        Golden.assertMatches("queries/method-advice/" + fixture.name() + "-globalsecurity.txt", QueryFile.run(scan, "method-advice.query"));
    }

    /** The same file on the main application, which has no Caller: every statement finds nothing there. */
    @ParameterizedTest
    @FixtureSource
    void methodAdviceOnTheMainApplicationMatchesGolden(Fixture fixture) {
        scan = FixtureScan.of(fixture, true);
        Golden.assertMatches("queries/method-advice/" + fixture.name() + ".txt", QueryFile.run(scan, "method-advice.query"));
    }

    /**
     * advice(c) on the method security application ({@code fixture.methodadvice}): @EnableMethodSecurity requires one
     * annotation of a family where it looks, so a call that finds two fails, by each version's rule.
     */
    @ParameterizedTest
    @FixtureSource
    void methodAdviceMatchesGolden(Fixture fixture) {
        scan = FixtureScan.of(fixture, "methodadvice");
        Golden.assertMatches("queries/method-advice/" + fixture.name() + "-methodadvice.txt", QueryFile.run(scan, "method-advice.query"));
    }

    /**
     * targets(c), proxied(c) and advice(c) of OrderService#place's calls, in text and Java alike, give the same answer in
     * every generation: the JDK proxy's handler, the transactional charge, and the self-call to validate, not proxied.
     */
    @ParameterizedTest
    @FixtureSource
    void targetsProxiedAndAdviceOfACallInTextAndJava(Fixture fixture) {
        scan = FixtureScan.of(fixture, true);
        Var<MethodRef> m = CodeFacts.METHOD.as("m");
        Var<CallSite> c = m.get(CodeTypes.CALLS).as("c");
        Query<Row4<MethodRef, List<MethodRef>, Tri, List<Advice>>> query = from(m, c)
                .where(m.subtypeOf(TypeRef.named("fixture.proxies.OrderService").method("place")))
                .select(c.get(CodeTypes.CALL_TARGET), Proxies.TARGETS.call(c), Proxies.PROXIED.call(c), Proxies.ADVICE.call(c));
        String text = "with domain spring { from method m, m.calls c where m == fixture.proxies.OrderService#place(..) "
                + "select c.target, targets(c), proxied(c), advice(c) }";
        assertThat(query.document()).isEqualTo(Queries.parse(text));
        assertThat(query.evaluate(scan.scan()).render()).isEqualTo(Queries.run("t", text, scan.scan()).results().getLast().render());
        assertThat(query.rows(scan.scan())).extracting(row -> row.value().first().name() + " " + row.value().second().stream()
                .map(target -> target.owner().simpleName() + "#" + target.name()).toList() + " " + row.value().third() + " " + row.value().fourth())
                .containsExactly("record [AuditHandler#invoke] TRUE []", "charge [PaymentService#charge] TRUE [@Transactional REQUIRED]",
                        "validate [OrderService#validate] FALSE []");
    }

    /**
     * Under the spring domain m.callers follows targets(c), in text and Java alike, so AuditHandler#invoke
     * is called wherever AuditPort's methods are; outside the domain the same query reads the declared graph, where no
     * instruction names it. A Java query that names only the code built-in's handles is outside the domain unless its
     * settings bring the domain in.
     */
    @ParameterizedTest
    @FixtureSource
    void callersUnderTheDomainFollowTargets(Fixture fixture) {
        scan = FixtureScan.of(fixture, true);
        Var<MethodRef> m = CodeFacts.METHOD.as("m");
        Var<CallSite> c = m.get(CodeTypes.CALLERS).as("c");
        TypeRef handler = TypeRef.named("fixture.proxies.AuditHandler");
        Query<Row1<MethodRef>> inside = Settings.inheritAndOverride().domain("spring").call(() -> from(m, c)
                .where(m.subtypeOf(handler.method("invoke"))).select(c.get(CodeTypes.CALL_METHOD)));
        String text = "with domain spring { from method m, m.callers c where m == fixture.proxies.AuditHandler#invoke(..) select c.method }";
        assertThat(inside.document()).isEqualTo(Queries.parse(text));
        assertThat(inside.evaluate(scan.scan()).render()).isEqualTo(Queries.run("t", text, scan.scan()).results().getLast().render());
        assertThat(inside.rows(scan.scan())).extracting(row -> row.value().first().owner().simpleName() + "#" + row.value().first().name())
                .containsExactly("OrderService#place", "RoutedOrderHandler#create");

        Query<Row1<MethodRef>> outside = from(m, c).where(m.subtypeOf(handler.method("invoke"))).select(c.get(CodeTypes.CALL_METHOD));
        assertThat(outside.document()).isEqualTo(Queries.parse("from method m, m.callers c where m == fixture.proxies.AuditHandler#invoke(..) "
                + "select c.method"));
        assertThat(outside.rows(scan.scan())).isEmpty();

        // With a handle of another spring area (spring.beans), the verbose print lists each area the names come from:
        // spring.dataflow too, whose dispatch shapes m.callers, as the plain print's `with domain spring` brings it in.
        Var<Bean> b = BeanFacts.BEAN.as("b");
        Query<Row1<MethodRef>> beans = from(b, m, c).where(b.get(Bean.NAME).eq("auditPort").and(m.subtypeOf(handler.method("invoke"))))
                .select(c.get(CodeTypes.CALL_METHOD));
        assertThat(beans.toText(true)).startsWith("with domain [spring.beans, spring.dataflow]");
        // The verbose text qualifies bean as beans.bean; past the statement's text, the results are the same.
        String plain = beans.evaluate(scan.scan()).render();
        String verbose = Queries.run("v", beans.toText(true), scan.scan()).results().getLast().render();
        assertThat(verbose.substring(verbose.indexOf("-- "))).isEqualTo(plain.substring(plain.indexOf("-- ")));
        assertThat(beans.rows(scan.scan())).hasSize(2);
    }

    /**
     * Under the domain m.callers is the call graph's steps reversed: where the spring domain's call resolution gave up
     * (Shape#area, called on a parameter, has five implementations, past its bound of four), its dispatch answers
     * nothing and the class hierarchy lists every implementation, so the call is Circle#area's caller, UNKNOWN, and the
     * result complete. With three the domain lists them itself. Outside the domain no instruction names Circle#area.
     */
    @Test
    void callersUnderTheDomainFollowTheHierarchyWhereTheDomainGaveUp(@TempDir Path dir) throws IOException {
        String query = "with domain spring { from method m, m.callers c where m == probe.Circle#area(..) select c.method }";
        String declared = "from method m, m.callers c where m == probe.Circle#area(..) select c.method";
        scan = shapes(dir.resolve("five"), 5);
        Result five = Queries.run("t", query, scan.scan()).results().getLast();
        assertThat(five.completeness()).isEqualTo(dev.crain.bjteprobe.core.Completeness.COMPLETE);
        assertThat(five.diagnostics()).extracting(diagnostic -> diagnostic.code()).doesNotContain("UNRESOLVED_CALLS");
        assertThat(five.render()).contains("probe.Painter#draw(probe.Shape)  [UNKNOWN]");
        Result outside = Queries.run("t", declared, scan.scan()).results().getLast();
        assertThat(outside.completeness()).isEqualTo(dev.crain.bjteprobe.core.Completeness.COMPLETE);
        assertThat(outside.render()).doesNotContain("Painter");
        scan.close();
        scan = shapes(dir.resolve("three"), 3);
        assertThat(rows(query)).containsExactly("probe.Painter#draw(probe.Shape)");
    }

    /**
     * Where the class hierarchy gave up, targets(c) is UNKNOWN with the reason: the named method alone is listed, but
     * not as if it were what runs. Its candidates aren't known, unlike an ambiguous call's. With three implementations
     * the list is complete and TRUE.
     */
    @Test
    void targetsAreUnknownWhereTheHierarchyGaveUp(@TempDir Path dir) throws IOException {
        Var<MethodRef> m = CodeFacts.METHOD.as("m");
        Var<CallSite> c = m.get(CodeTypes.CALLS).as("c");
        Query<Row1<List<MethodRef>>> query = from(m, c).where(m.subtypeOf(TypeRef.named("probe.Painter").method("draw"))).select(Proxies.TARGETS.call(c));
        String text = "with domain spring { from method m, m.calls c where m == probe.Painter#draw(..) select targets(c) }";
        assertThat(query.document()).isEqualTo(Queries.parse(text));
        scan = shapes(dir.resolve("five"), 5);
        var five = query.rows(scan.scan());
        assertThat(five).extracting(row -> row.value().first().stream().map(CodeTypes::render).toList() + " " + row.truth()).containsExactly("[probe.Shape#area()] UNKNOWN");
        assertThat(five.getFirst().evidence()).anySatisfy(evidence -> assertThat(evidence.fact()).isEqualTo("the class hierarchy gave up: Shape has 5 "
                + "application subtypes, and the call resolution lists at most 4 implementations of probe.Shape#area(), so the call may run one "
                + "this list doesn't name"));
        assertThat(five.getFirst().ambiguous()).isFalse();
        assertThat(rows(text)).containsExactly("[probe.Shape#area()] ?");
        scan.close();
        // An advised implementation among the ones not listed: proxied(c) on the named class's method can't say FALSE.
        scan = compiled(Fixtures.named("boot-4.2"), dir.resolve("advised"), advisedShapes(), "");
        assertThat(rows("with domain spring { from method m, m.calls c where m == probe.Painter#draw(..) select targets(c), proxied(c) }"))
                .containsExactly("[probe.Shape#area()] | UNKNOWN ?");
        scan.close();
        scan = shapes(dir.resolve("three"), 3);
        assertThat(query.rows(scan.scan())).extracting(row -> row.value().first().stream().map(CodeTypes::render).toList() + " " + row.truth())
                .containsExactly("[probe.Circle#area(), probe.Square#area(), probe.Triangle#area()] TRUE");
    }

    /**
     * An ambiguous call is read as an if. OrderService#announce calls Channel#send on a field that mailChannel or
     * smsChannel may fill: targets(c) lists both, TRUE ("may run"), with the AMBIGUOUS note, which Java reads with
     * Fact#ambiguous() and text labels [AMBIGUOUS]; under the domain each implementation has announce as a caller, TRUE,
     * with the note. proxied(c) and advice(c) are settled, as both candidates agree, and carry no note. A profile leaves
     * one bean, and no note.
     */
    @ParameterizedTest
    @FixtureSource
    void anAmbiguousCallIsABranch(Fixture fixture) {
        scan = FixtureScan.of(fixture, true);
        Var<MethodRef> m = CodeFacts.METHOD.as("m");
        Var<CallSite> c = m.get(CodeTypes.CALLS).as("c");
        TypeRef service = TypeRef.named("fixture.proxies.OrderService");
        Query<Row1<List<MethodRef>>> targets = from(m, c).where(m.subtypeOf(service.method("announce"))).select(Proxies.TARGETS.call(c));
        var listed = targets.rows(scan.scan());
        assertThat(listed).extracting(row -> row.value().first().stream().map(target -> target.owner().simpleName() + "#" + target.name()).toList()
                + " " + row.truth() + " " + row.ambiguous()).containsExactly("[MailChannel#send, SmsChannel#send] TRUE true");
        assertThat(listed.getFirst().ambiguities()).extracting(evidence -> evidence.fact()).containsExactly("AMBIGUOUS: 2 beans could be injected "
                + "into OrderService.channel (mailChannel, smsChannel); which one serves the call depends on their conditions");

        Query<Row1<Tri>> proxied = from(m, c).where(m.subtypeOf(service.method("announce"))).select(Proxies.PROXIED.call(c));
        assertThat(proxied.rows(scan.scan())).extracting(row -> row.value().first() + " " + row.truth() + " " + row.ambiguous())
                .containsExactly("FALSE TRUE false");

        Var<MethodRef> callee = CodeFacts.METHOD.as("m");
        Var<CallSite> caller = callee.get(CodeTypes.CALLERS).as("c");
        Query<Row2<MethodRef, MethodRef>> callers = Settings.inheritAndOverride().domain("spring").call(() -> from(callee, caller)
                .where(callee.subtypeOf(TypeRef.named("fixture.proxies.Channel").method("send"))).select(callee, caller.get(CodeTypes.CALL_METHOD)));
        String text = "with domain spring { from method m, m.callers c where m == fixture.proxies.Channel#send(..) select m, c.method }";
        assertThat(callers.document()).isEqualTo(Queries.parse(text));
        assertThat(callers.rows(scan.scan())).extracting(row -> row.value().first().owner().simpleName() + "#" + row.value().first().name() + " | "
                + row.value().second().owner().simpleName() + "#" + row.value().second().name() + " " + row.truth() + " " + row.ambiguous())
                .containsExactly("MailChannel#send | OrderService#announce TRUE true", "SmsChannel#send | OrderService#announce TRUE true");
        String rendered = Queries.run("t", text, scan.scan()).results().getLast().render();
        assertThat(rendered).contains("fixture.proxies.MailChannel#send(java.lang.String) | fixture.proxies.OrderService#announce(java.lang.String)  [AMBIGUOUS]\n",
                "fixture.proxies.SmsChannel#send(java.lang.String) | fixture.proxies.OrderService#announce(java.lang.String)  [AMBIGUOUS]\n",
                "    because AMBIGUOUS: 2 beans could be injected into OrderService.channel (mailChannel, smsChannel)").doesNotContain("[UNKNOWN]");

        String mail = "with domain spring { from method m, m.calls c where m == fixture.proxies.OrderService#announce(..) select targets(c) "
                + "assuming profiles(\"mail\") }";
        Result one = Queries.run("t", mail, scan.scan()).results().getLast();
        assertThat(((Result.Table) one).rows()).extracting(row -> row.truth() + " " + row.ambiguous()).containsExactly("TRUE false");
    }

    /**
     * proxied(c) and advice(c) are single values, so where the beans that could serve a call differ (one is
     * transactional, one isn't) they are UNKNOWN, with the AMBIGUOUS note, while targets(c) lists both, TRUE. Where both
     * candidates are transactional, proxied(c) is settled, TRUE without the note; advice(c) stays UNKNOWN, as its entries
     * name the method each was read on (a.method), which differs.
     */
    @Test
    void proxiedAndAdviceAreUnknownWhereTheCandidatesDiffer(@TempDir Path dir) throws IOException {
        String query = "with domain spring { from method m, m.calls c where m == probe.Caller#run(..) select targets(c), proxied(c), advice(c) }";
        scan = transactionalPorts(dir.resolve("differ"), false);
        Result differ = Queries.run("t", query, scan.scan()).results().getLast();
        assertThat(differ.render()).contains("[probe.PlainPort#go(), probe.TxPort#go()] | UNKNOWN | []  [UNKNOWN]  [AMBIGUOUS]\n");
        Var<MethodRef> m = CodeFacts.METHOD.as("m");
        Var<CallSite> c = m.get(CodeTypes.CALLS).as("c");
        TypeRef caller = TypeRef.named("probe.Caller");
        assertThat(from(m, c).where(m.subtypeOf(caller.method("run"))).select(Proxies.TARGETS.call(c)).rows(scan.scan()))
                .extracting(row -> row.truth() + " " + row.ambiguous()).containsExactly("TRUE true");
        assertThat(from(m, c).where(m.subtypeOf(caller.method("run"))).select(Proxies.PROXIED.call(c)).rows(scan.scan()))
                .extracting(row -> row.value().first() + " " + row.ambiguous()).containsExactly("UNKNOWN true");
        assertThat(from(m, c).where(m.subtypeOf(caller.method("run"))).select(Proxies.ADVICE.call(c)).rows(scan.scan()))
                .extracting(row -> row.truth() + " " + row.ambiguous()).containsExactly("UNKNOWN true");
        scan.close();
        scan = transactionalPorts(dir.resolve("agree"), true);
        // advice(c)'s entries differ in a.method (TxPort#go, PlainPort#go), so the list stays UNKNOWN; proxied(c) agrees.
        assertThat(rows(query)).containsExactly("[probe.PlainPort#go(), probe.TxPort#go()] | TRUE | [@Transactional REQUIRED]  [UNKNOWN]  [AMBIGUOUS]");
        assertThat(from(m, c).where(m.subtypeOf(caller.method("run"))).select(Proxies.PROXIED.call(c)).rows(scan.scan()))
                .extracting(row -> row.value().first() + " " + row.truth() + " " + row.ambiguous()).containsExactly("TRUE TRUE false");
        assertThat(from(m, c).where(m.subtypeOf(caller.method("run"))).select(Proxies.ADVICE.call(c)).rows(scan.scan()))
                .extracting(row -> row.value().first() + " " + row.truth() + " " + row.ambiguous()).containsExactly("[@Transactional REQUIRED] UNKNOWN true");
    }

    /**
     * Candidates are a branch only where each is conditional (the one injected in some configuration), and Spring's
     * choice among them is read: with @Primary on TxPort, it injects TxPort, TRUE, and flow doesn't reach PlainPort#go.
     * Two always-registered beans that nothing decides between: Spring fails to start, unless what isn't read decides,
     * so targets(c) and flow stay UNKNOWN, with the note saying why. A @Qualifier("txPort") selects TxPort alone, TRUE
     * with its @Profile as evidence, as one conditional candidate is. Two conditional beans of one class run one method:
     * TRUE with no note.
     */
    @Test
    void candidatesAreABranchOnlyWhereEachIsConditional(@TempDir Path dir) throws IOException {
        String query = "with domain spring { from method m, m.calls c where m == probe.Caller#run(..) select targets(c) }";
        String flow = "with domain spring { flow String source (from method m, m.parameters p where m == probe.Caller#run(..) select p) "
                + "sink probe.PlainPort#go(..) }";
        scan = ports(dir.resolve("primary"), "@Primary", "", "", false);
        Result primary = Queries.run("t", query, scan.scan()).results().getLast();
        assertThat(primary.render()).contains("[probe.TxPort#go(java.lang.String)]\n",
                "because Spring injects txPort into parameter 0 of probe.Caller#new(probe.Port), the @Primary one among plainPort, txPort")
                .doesNotContain("[AMBIGUOUS]", "[UNKNOWN]");
        assertThat(Queries.run("t", flow, scan.scan()).results().getLast().render()).contains("-- 0 rows, complete");
        scan.close();
        scan = ports(dir.resolve("undecided"), "", "", "", false);
        assertThat(Queries.run("t", query, scan.scan()).results().getLast().render()).contains(
                "[probe.PlainPort#go(java.lang.String), probe.TxPort#go(java.lang.String)]  [UNKNOWN]  [AMBIGUOUS]\n",
                "because AMBIGUOUS: 2 beans could be injected into Caller.port (plainPort, txPort); which one serves the call depends on what "
                        + "isn't read: 2 beans (plainPort, txPort) could be injected into parameter 0 of probe.Caller#new(probe.Port), and no "
                        + "@Primary, @Fallback, bean name, qualifier's name, @Priority, default candidate decides among them, where plainPort, txPort "
                        + "are always registered: Spring fails to start there unless something the scan doesn't read decides");
        assertThat(Queries.run("t", flow, scan.scan()).results().getLast().render()).contains("DIRECT  [UNKNOWN]  [AMBIGUOUS]\n");
        scan.close();
        scan = ports(dir.resolve("qualified"), "@Profile(\"tx\")", "@Profile(\"plain\")", "@Qualifier(\"txPort\") ", false);
        // TRUE, as for any one conditional candidate: where txPort's profile is off, Spring fails to start, and nothing runs.
        assertThat(Queries.run("t", query, scan.scan()).results().getLast().render()).contains("[probe.TxPort#go(java.lang.String)]\n",
                "because parameter 0 of probe.Caller#new(probe.Port) is qualified @Qualifier(\"txPort\"): it matches txPort",
                "because @Profile(\"tx\")").doesNotContain("[AMBIGUOUS]", "[UNKNOWN]");
        scan.close();
        scan = ports(dir.resolve("conditional"), "@Profile(\"tx\")", "@Profile(\"plain\")", "", false);
        assertThat(Queries.run("t", flow, scan.scan()).results().getLast().render()).contains("DIRECT  [AMBIGUOUS]\n").doesNotContain("[UNKNOWN]");
        // Every candidate a sink, and the method the call names: its row is TRUE with no note, and each target's is its own,
        // [AMBIGUOUS] as alone.
        String both = "with domain spring { flow String source (from method m, m.parameters p where m == probe.Caller#run(..) select p) "
                + "sink (from method m where m.name == \"go\" and m.owner.package == \"probe\" select m) }";
        assertThat(Queries.run("t", both, scan.scan()).results().getLast().render()).contains("-- 3 rows, complete",
                "-> probe.Port#go(java.lang.String) param 0 at arg0 DIRECT\n",
                "-> probe.PlainPort#go(java.lang.String) param 0 at arg0 DIRECT  [AMBIGUOUS]\n",
                "-> probe.TxPort#go(java.lang.String) param 0 at arg0 DIRECT  [AMBIGUOUS]\n").doesNotContain("[UNKNOWN]");
        scan.close();
        scan = ports(dir.resolve("sameclass"), "@Profile(\"tx\")", "@Profile(\"plain\")", "", true);
        assertThat(rows(query)).containsExactly("[probe.TxPort#go(java.lang.String)]");
    }

    /**
     * A call on a bean's field follows how the field is set (fixture.beanfields, every generation), not the field's
     * type's beans alone. A field assigned with new by its initialiser (viaLocal) or by the no-argument constructor Spring
     * calls (Standby#cover) reaches that class; a field whose value isn't known (viaShared: a static field; viaCurrent:
     * written again by use(..)) is UNKNOWN with the reason. The injected ones (a constructor parameter, @Autowired on the
     * field, the @Autowired constructor of two) reach the bean, ExpressCourier.
     */
    @ParameterizedTest
    @FixtureSource
    void aFieldsCallsFollowHowItIsSet(Fixture fixture) {
        scan = FixtureScan.of(fixture, true);
        assertThat(rows("with domain spring { from method m, m.calls c where m.owner.package == \"fixture.beanfields\" and c.target.name == \"deliver\" "
                + "select m, targets(c), proxied(c) }")).containsExactly(
                "fixture.beanfields.Forwarder#forward(java.lang.String) | [fixture.beanfields.ExpressCourier#deliver(java.lang.String)] | FALSE",
                "fixture.beanfields.Shipments#viaInjected(java.lang.String) | [fixture.beanfields.ExpressCourier#deliver(java.lang.String)] | FALSE",
                "fixture.beanfields.Shipments#viaLocal(java.lang.String) | [fixture.beanfields.LocalCourier#deliver(java.lang.String)] | FALSE",
                "fixture.beanfields.Shipments#viaShared(java.lang.String) | [fixture.beanfields.ExpressCourier#deliver(java.lang.String), "
                        + "fixture.beanfields.LocalCourier#deliver(java.lang.String), fixture.beanfields.SpareCourier#deliver(java.lang.String)] | UNKNOWN ?",
                "fixture.beanfields.Shipments#viaCurrent(java.lang.String) | [fixture.beanfields.ExpressCourier#deliver(java.lang.String), "
                        + "fixture.beanfields.LocalCourier#deliver(java.lang.String), fixture.beanfields.SpareCourier#deliver(java.lang.String)] | UNKNOWN ?",
                "fixture.beanfields.Shipments#viaWired(java.lang.String) | [fixture.beanfields.ExpressCourier#deliver(java.lang.String)] | FALSE",
                "fixture.beanfields.Standby#cover(java.lang.String) | [fixture.beanfields.LocalCourier#deliver(java.lang.String)] | FALSE");

        Var<MethodRef> m = CodeFacts.METHOD.as("m");
        Var<CallSite> c = m.get(CodeTypes.CALLS).as("c");
        TypeRef shipments = TypeRef.named("fixture.beanfields.Shipments");
        Query<Row1<List<MethodRef>>> local = from(m, c).where(m.subtypeOf(shipments.method("viaLocal"))).select(Proxies.TARGETS.call(c));
        assertThat(local.document()).isEqualTo(Queries.parse("with domain spring { from method m, m.calls c where m == "
                + "fixture.beanfields.Shipments#viaLocal(..) select targets(c) }"));
        assertThat(local.rows(scan.scan())).extracting(row -> row.value().first().stream().map(CodeTypes::render).toList() + " " + row.truth())
                .containsExactly("[fixture.beanfields.LocalCourier#deliver(java.lang.String)] TRUE");
        var shared = from(m, c).where(m.subtypeOf(shipments.method("viaShared"))).select(Proxies.TARGETS.call(c)).rows(scan.scan());
        assertThat(shared).extracting(row -> row.truth() + " " + row.ambiguous()).containsExactly("UNKNOWN false");
        assertThat(shared.getFirst().evidence()).extracting(evidence -> evidence.fact()).contains("Shipments.shared is assigned Couriers.fallback in "
                + "fixture.beanfields.Shipments#new(fixture.beanfields.Courier), which the analysis doesn't follow to a class");
        var current = from(m, c).where(m.subtypeOf(shipments.method("viaCurrent"))).select(Proxies.PROXIED.call(c)).rows(scan.scan());
        assertThat(current).extracting(row -> row.value().first() + "").containsExactly("UNKNOWN");
        assertThat(current.getFirst().evidence()).extracting(evidence -> evidence.fact()).contains("Shipments.current is written outside the "
                + "constructor, in fixture.beanfields.Shipments#use(fixture.beanfields.Courier), so what it holds when the call runs isn't known");

        // m.callers under the domain follows targets(c): LocalCourier#deliver is called for sure where a field holds one.
        Var<CallSite> caller = m.get(CodeTypes.CALLERS).as("c");
        Query<Row1<MethodRef>> callers = Settings.inheritAndOverride().domain("spring").call(() -> from(m, caller)
                .where(m.subtypeOf(TypeRef.named("fixture.beanfields.LocalCourier").method("deliver"))).select(caller.get(CodeTypes.CALL_METHOD)));
        assertThat(callers.rows(scan.scan())).extracting(row -> row.value().first().owner().simpleName() + "#" + row.value().first().name() + " "
                + row.truth()).containsExactly("Shipments#viaLocal TRUE", "Shipments#viaShared UNKNOWN", "Shipments#viaCurrent UNKNOWN", "Standby#cover TRUE");
    }

    /**
     * The rest of how a field is set, on a probe. A @Bean method's object gets the field from the method's arguments
     * (Holder: one bean given a new Fast, one the injected Port, a union of two objects the application has); an
     * @Autowired setter replaces the initialiser's value (Setter); a choice in the constructor is a branch of the code
     * (Choice); a constructor that stores twice, and two @Autowired constructors that disagree, are UNKNOWN (Twice, Two).
     * Only Setter resolves to the Port bean alone.
     */
    @Test
    void aFieldSetByABeanMethodASetterOrSeveralConstructors(@TempDir Path dir) throws IOException {
        scan = fieldProbe(dir);
        assertThat(rows("with domain spring { from method m, m.calls c where m.owner.package == \"probe\" and c.target.name == \"go\" "
                + "select m, targets(c) }")).containsExactly(
                "probe.Built#run() | [probe.BeanPort#go(), probe.Fast#go(), probe.Slow#go()] ?",
                "probe.Choice#run() | [probe.BeanPort#go(), probe.Fast#go()]",
                "probe.FinalUser#run() | [probe.FinalPort#go()]",
                "probe.Holder#run() | [probe.BeanPort#go(), probe.Fast#go()]",
                "probe.LaneUser#run() | [probe.FastLane#go()] ?",
                "probe.Optional#run() | [probe.BeanPort#go(), probe.Slow#go()]",
                "probe.Reset#run() | [probe.BeanPort#go(), probe.Fast#go(), probe.Slow#go()] ?",
                "probe.Setter#run() | [probe.BeanPort#go()]",
                "probe.Twice#run() | [probe.BeanPort#go(), probe.Fast#go(), probe.Slow#go()] ?",
                "probe.Two#run() | [probe.BeanPort#go(), probe.Fast#go(), probe.Slow#go()] ?",
                "probe.Wrote#run() | [probe.BeanPort#go(), probe.Fast#go(), probe.Slow#go()] ?");
        // A @Bean method writing the field of the object it makes; a factory's new object, which another implementation
        // (or a proxy) may give instead; an injection setter the application calls too.
        assertThat(Queries.run("t", "with domain spring { from method m, m.calls c where m == probe.Wrote#run(..) or m == probe.Built#run(..) "
                + "or m == probe.Reset#run(..) select targets(c) }", scan.scan()).results().getLast().render()).contains(
                "because Wrote.port is written outside the constructor, in probe.Holders#wrote(probe.Port)",
                "because Built.port is assigned a Slow that probe.PortFactory#make() makes, which probe.Built#new(probe.PortFactory) calls",
                "because Reset.port is written by the injection method probe.Reset#setPort(probe.Port), which the application's code calls too, "
                        + "in probe.ResetCaller#reset(probe.Reset)");
        Result twice = Queries.run("t", "with domain spring { from method m, m.calls c where m == probe.Twice#run(..) or m == probe.Two#run(..) "
                + "select targets(c) }", scan.scan()).results().getLast();
        assertThat(twice.render()).contains("because probe.Twice#new() assigns Twice.port more than once (new Fast(), new Slow())",
                "because Spring calls the @Autowired constructor of Two whose parameters it can satisfy best, which isn't read, and its "
                        + "constructors set Two.port differently");
        // A full @Configuration's call of another @Bean method returns that bean, through the configuration's proxy, not
        // the new object the method's code makes: UNKNOWN, not [FastLane#go()] for sure.
        assertThat(Queries.run("t", "with domain spring { from method m, m.calls c where m == probe.LaneUser#run(..) select targets(c) }", scan.scan())
                .results().getLast().render()).contains("because bean laneUser's @Bean method probe.Lanes#laneUser() calls the @Bean method "
                        + "probe.Lanes#lane(), which a @Configuration class's proxy answers with that bean");
    }

    /**
     * An object of a bean class the application makes itself is a further path (fixture.handmade). ParcelDispatch's
     * Carrier is injected (TruckCarrier, the only Carrier bean), and ParcelDesk#byBike also makes a ParcelDispatch with a
     * new BikeCarrier: both objects exist, so the call may run on either, the union, TRUE, not the bean alone.
     * ParcelRelay is also made from RelayMaker#relayFor's parameter: the hierarchy's list, UNKNOWN, with the reason.
     * ParcelEscort is also made from what Spring injects into ParcelDesk: the bean only.
     */
    @ParameterizedTest
    @FixtureSource
    void anObjectTheApplicationMakesItselfIsAFurtherPath(Fixture fixture) {
        scan = FixtureScan.of(fixture, true);
        assertThat(rows("with domain spring { from method m, m.calls c where m.owner.package == \"fixture.handmade\" and c.target.name == \"carry\" "
                + "select m, targets(c), proxied(c) }")).containsExactly(
                "fixture.handmade.ParcelDispatch#send(java.lang.String) | [fixture.handmade.BikeCarrier#carry(java.lang.String), "
                        + "fixture.handmade.TruckCarrier#carry(java.lang.String)] | FALSE",
                "fixture.handmade.ParcelEscort#guard(java.lang.String) | [fixture.handmade.TruckCarrier#carry(java.lang.String)] | FALSE",
                "fixture.handmade.ParcelRelay#pass(java.lang.String) | [fixture.handmade.BikeCarrier#carry(java.lang.String), "
                        + "fixture.handmade.TruckCarrier#carry(java.lang.String), fixture.handmade.VanCarrier#carry(java.lang.String)] | UNKNOWN ?");

        Var<MethodRef> m = CodeFacts.METHOD.as("m");
        Var<CallSite> c = m.get(CodeTypes.CALLS).as("c");
        Query<Row1<List<MethodRef>>> dispatch = from(m, c).where(m.subtypeOf(TypeRef.named("fixture.handmade.ParcelDispatch").method("send")))
                .select(Proxies.TARGETS.call(c));
        assertThat(dispatch.document()).isEqualTo(Queries.parse("with domain spring { from method m, m.calls c where m == "
                + "fixture.handmade.ParcelDispatch#send(..) select targets(c) }"));
        var sent = dispatch.rows(scan.scan());
        assertThat(sent).extracting(row -> row.value().first().stream().map(CodeTypes::render).toList() + " " + row.truth() + " " + row.ambiguous())
                .containsExactly("[fixture.handmade.BikeCarrier#carry(java.lang.String), fixture.handmade.TruckCarrier#carry(java.lang.String)] TRUE false");
        assertThat(sent.getFirst().evidence()).extracting(evidence -> evidence.fact()).contains("ParcelDispatch.carrier is assigned a new BikeCarrier "
                + "in fixture.handmade.ParcelDesk#byBike(), which makes a ParcelDispatch itself, with new: an object made with new, not a bean, so never "
                + "proxied");
        var relay = from(m, c).where(m.subtypeOf(TypeRef.named("fixture.handmade.ParcelRelay").method("pass"))).select(Proxies.TARGETS.call(c))
                .rows(scan.scan());
        assertThat(relay).extracting(row -> row.truth() + " " + row.ambiguous()).containsExactly("UNKNOWN false");
        assertThat(relay.getFirst().evidence()).extracting(evidence -> evidence.fact()).contains("ParcelRelay.carrier is assigned parameter 0 of "
                + "fixture.handmade.RelayMaker#relayFor(fixture.handmade.Carrier), which makes a ParcelRelay itself, with new, and what its callers "
                + "pass isn't followed");

        // m.callers under the domain follows targets(c): BikeCarrier#carry is called by ParcelDispatch#send for sure.
        Var<CallSite> caller = m.get(CodeTypes.CALLERS).as("c");
        Query<Row1<MethodRef>> callers = Settings.inheritAndOverride().domain("spring").call(() -> from(m, caller)
                .where(m.subtypeOf(TypeRef.named("fixture.handmade.BikeCarrier").method("carry"))).select(caller.get(CodeTypes.CALL_METHOD)));
        assertThat(callers.rows(scan.scan())).extracting(row -> row.value().first().owner().simpleName() + "#" + row.value().first().name() + " "
                + row.truth()).containsExactly("ParcelDispatch#send TRUE", "ParcelRelay#pass UNKNOWN");
    }

    /**
     * The rest of which hand-made objects count, and what their arguments give, on a probe.
     * {@code Port}'s one bean is {@code BeanPort}; {@code Fast} and {@code Slow} are only made with new.
     */
    @Test
    void handMadeObjectsOnAProbe(@TempDir Path dir) throws IOException {
        scan = handMadeProbe(dir);
        assertThat(rows("with domain spring { from method m, m.calls c where m.owner.package == \"probe\" and c.target.name == \"go\" "
                + "select m, targets(c) }")).containsExactly(
                // a subclass made by hand, whose constructor gives super(..) a new Slow
                "probe.Base#run() | [probe.BeanPort#go(), probe.Slow#go()]",
                // made by hand in another bean's constructor, which the application also calls: UNKNOWN
                "probe.Called#run() | [probe.BeanPort#go(), probe.Fast#go(), probe.Slow#go()] ?",
                // a @Profile("dev") bean, also made by hand with a new Fast
                "probe.DevOnly#run() | [probe.BeanPort#go(), probe.Fast#go()]",
                // made by hand from a bean's own injected field (this.port): the beans
                "probe.Fielded#run() | [probe.BeanPort#go()]",
                // a @Profile("dev") bean's constructor makes one with a new Fast
                "probe.Gated#run() | [probe.BeanPort#go(), probe.Fast#go()]",
                // a lite configuration's @Bean method the application also calls with a new Slow: UNKNOWN
                "probe.Lited#run() | [probe.BeanPort#go(), probe.Fast#go(), probe.Slow#go()] ?",
                // made with new Loop(this.port) by its own method: the union's least solution, the beans
                "probe.Loop#run() | [probe.BeanPort#go()]",
                // made by hand in a bean's constructor from a @Qualifier("beanPort") parameter: the qualifier is read
                "probe.Qual#run() | [probe.BeanPort#go()]",
                // made by a constructor reference, Ref::new: UNKNOWN
                "probe.Ref#run() | [probe.BeanPort#go(), probe.Fast#go(), probe.Slow#go()] ?",
                // its own @Bean method's new object counts once, as the bean
                "probe.Same#run() | [probe.Fast#go()]",
                // returned by an @Bean method declared as another type, into which Spring injects: UNKNOWN
                "probe.Svc#run() | [probe.BeanPort#go(), probe.Fast#go(), probe.Slow#go()] ?");
        String why = Queries.run("t", "with domain spring { from method m, m.calls c where m.owner.package == \"probe\" and c.target.name == \"go\" "
                + "select targets(c) }", scan.scan()).results().getLast().render();
        assertThat(why).contains(
                "because Called.port is assigned parameter 0 of probe.CalledMaker#new(probe.Port), which makes a Called itself, with new, which "
                        + "Spring injects but the application's code calls too, in probe.CalledUser#make()",
                "because probe.RefMaker#maker() makes a Ref itself, with the constructor reference Ref::new, whose arguments aren't read",
                "because bean api's @Bean method probe.Apis#api() returns a new Svc as a Api, into which Spring may inject what isn't read",
                "because Base.port is assigned a new Slow in probe.Special#new(): an object made with new, not a bean, so never proxied",
                "because Lited.port is assigned parameter 0 of probe.LiteConfig#lited(probe.Port), which makes a Lited itself, with new, which "
                        + "Spring injects but the application's code calls too, in probe.LitedUser#make(probe.LiteConfig)");
        // Under profiles("prod") GatedMaker, a @Profile("dev") bean, doesn't exist, so its constructor's Gated isn't made.
        assertThat(rows("with domain spring { from method m, m.calls c where m == probe.Gated#run(..) select targets(c) "
                + "assuming profiles(\"prod\") }")).containsExactly("[probe.BeanPort#go()]");
        // Under profiles("prod") the DevOnly bean doesn't exist, but the object made by hand does: Fast only.
        assertThat(rows("with domain spring { from method m, m.calls c where m == probe.DevOnly#run(..) select targets(c) "
                + "assuming profiles(\"prod\") }")).containsExactly("[probe.Fast#go()]");
        assertThat(rows("with domain spring { from method m, m.calls c where m == probe.DevOnly#run(..) select targets(c) "
                + "assuming profiles(\"dev\") }")).containsExactly("[probe.BeanPort#go(), probe.Fast#go()]");
    }

    private static FixtureScan handMadeProbe(Path dir) throws IOException {
        String imports = """
                import org.springframework.context.annotation.Bean;
                import org.springframework.context.annotation.Configuration;
                import org.springframework.context.annotation.Profile;
                import org.springframework.stereotype.Component;
                """;
        Map<String, String> sources = new java.util.TreeMap<>();
        sources.put("probe/Port.java", "package probe; public interface Port { void go(); }");
        sources.put("probe/BeanPort.java", "package probe;\n" + imports + "@Component public class BeanPort implements Port { public void go() { } }");
        sources.put("probe/Fast.java", "package probe; public class Fast implements Port { public void go() { } }");
        sources.put("probe/Slow.java", "package probe; public class Slow implements Port { public void go() { } }");
        for (String name : List.of("Base", "Called", "DevOnly", "Fielded", "Gated", "Qual", "Ref", "Svc")) {
            sources.put("probe/" + name + ".java", "package probe;\n" + imports + (name.equals("DevOnly") ? "@Profile(\"dev\") " : "") + "@Component\n"
                    + "public class " + name + (name.equals("Svc") ? " implements Api" : "") + " {\n"
                    + "    private final Port port;\n"
                    + "    public " + name + "(Port port) { this.port = port; }\n"
                    + "    public void run() { port.go(); }\n"
                    + "}\n");
        }
        sources.put("probe/Special.java", "package probe; public class Special extends Base { public Special() { super(new Slow()); } }");
        sources.put("probe/BaseMaker.java", "package probe; public class BaseMaker { public Base make() { return new Special(); } }");
        sources.put("probe/CalledMaker.java", "package probe;\n" + imports + """
                @Component
                public class CalledMaker {
                    private final Called called;
                    public CalledMaker(Port port) { this.called = new Called(port); }
                }
                """);
        sources.put("probe/CalledUser.java", "package probe; public class CalledUser { public CalledMaker make() { return new CalledMaker(new Slow()); } }");
        sources.put("probe/DevMaker.java", "package probe; public class DevMaker { public DevOnly make() { return new DevOnly(new Fast()); } }");
        sources.put("probe/FieldUser.java", "package probe;\n" + imports + """
                @Component
                public class FieldUser {
                    private final Port port;
                    public FieldUser(Port port) { this.port = port; }
                    public Fielded make() { return new Fielded(this.port); }
                }
                """);
        sources.put("probe/Loop.java", "package probe;\n" + imports + """
                @Component
                public class Loop {
                    private final Port port;
                    public Loop(Port port) { this.port = port; }
                    public Loop again() { return new Loop(this.port); }
                    public void run() { port.go(); }
                }
                """);
        sources.put("probe/GatedMaker.java", "package probe;\n" + imports + """
                @Profile("dev") @Component
                public class GatedMaker {
                    private final Gated gated;
                    public GatedMaker(Port port) { this.gated = new Gated(new Fast()); }
                }
                """);
        sources.put("probe/QualMaker.java", "package probe;\n" + imports + """
                @Component
                public class QualMaker {
                    private final Qual qual;
                    public QualMaker(@org.springframework.beans.factory.annotation.Qualifier("beanPort") Port port) { this.qual = new Qual(port); }
                }
                """);
        sources.put("probe/Lited.java", """
                package probe;
                public class Lited {
                    private final Port port;
                    public Lited(Port port) { this.port = port; }
                    public void run() { port.go(); }
                }
                """);
        sources.put("probe/LiteConfig.java", "package probe;\n" + imports + """
                @Configuration(proxyBeanMethods = false)
                public class LiteConfig {
                    @Bean public Lited lited(Port port) { return new Lited(port); }
                }
                """);
        sources.put("probe/LitedUser.java", "package probe; public class LitedUser { public Lited make(LiteConfig c) { return c.lited(new Slow()); } }");
        sources.put("probe/RefMaker.java", "package probe; public class RefMaker { public java.util.function.Function<Port, Ref> maker() { return Ref::new; } }");
        sources.put("probe/Same.java", """
                package probe;
                public class Same {
                    private final Port port;
                    public Same(Port port) { this.port = port; }
                    public void run() { port.go(); }
                }
                """);
        sources.put("probe/Api.java", "package probe; public interface Api { void run(); }");
        sources.put("probe/Apis.java", "package probe;\n" + imports + """
                @Configuration
                public class Apis {
                    @Bean public Same same() { return new Same(new Fast()); }
                    @Bean public Api api() { return new Svc(new Fast()); }
                }
                """);
        sources.put("probe/ProbeApplication.java", """
                package probe;
                import org.springframework.boot.autoconfigure.SpringBootApplication;
                @SpringBootApplication
                public class ProbeApplication { }
                """);
        return compiled(Fixtures.named("boot-4.2"), dir, sources, "");
    }

    /**
     * Two beans implementing Port, Caller calling {@code port.go(message)} on its injected Port. {@code tx} and
     * {@code plain} annotate TxPort and PlainPort; {@code qualifier} the constructor's parameter; {@code sameClass}
     * makes both beans TxPorts, from two {@code @Bean} methods under those annotations.
     */
    private static FixtureScan ports(Path dir, String tx, String plain, String qualifier, boolean sameClass) throws IOException {
        Map<String, String> sources = new java.util.TreeMap<>();
        String imports = """
                import org.springframework.beans.factory.annotation.Qualifier;
                import org.springframework.context.annotation.Bean;
                import org.springframework.context.annotation.Configuration;
                import org.springframework.context.annotation.Primary;
                import org.springframework.context.annotation.Profile;
                import org.springframework.stereotype.Component;
                import org.springframework.stereotype.Service;
                """;
        sources.put("probe/Port.java", "package probe; public interface Port { void go(String message); }");
        sources.put("probe/TxPort.java", "package probe;\n" + imports + (sameClass ? "" : "@Service " + tx + "\n")
                + "public class TxPort implements Port { public void go(String message) { System.out.println(message); } }");
        sources.put("probe/PlainPort.java", "package probe;\n" + imports + (sameClass ? "" : "@Service " + plain + "\n")
                + "public class PlainPort implements Port { public void go(String message) { System.out.println(message); } }");
        if (sameClass) {
            sources.put("probe/Ports.java", "package probe;\n" + imports + "@Configuration public class Ports {\n"
                    + "  @Bean " + tx + " public TxPort first() { return new TxPort(); }\n"
                    + "  @Bean " + plain + " public TxPort second() { return new TxPort(); }\n}");
        }
        sources.put("probe/Caller.java", "package probe;\n" + imports + """
                @Component
                public class Caller {
                    private final Port port;
                    public Caller(%sPort port) { this.port = port; }
                    public void run(String message) { port.go(message); }
                }
                """.formatted(qualifier));
        sources.put("probe/ProbeApplication.java", """
                package probe;
                import org.springframework.boot.autoconfigure.SpringBootApplication;
                @SpringBootApplication
                public class ProbeApplication { }
                """);
        return compiled(Fixtures.named("boot-4.2"), dir, sources, "");
    }

    /** Two beans, each under a profile, implement Port; Caller calls go() on its Port field. TxPort's go() is transactional; PlainPort's too if {@code both}. */
    private static FixtureScan transactionalPorts(Path dir, boolean both) throws IOException {
        Map<String, String> sources = Map.of(
                "probe/Port.java", "package probe; public interface Port { void go(); }",
                "probe/TxPort.java", """
                        package probe;
                        import org.springframework.context.annotation.Profile;
                        import org.springframework.stereotype.Service;
                        import org.springframework.transaction.annotation.Transactional;
                        @Service @Profile("tx")
                        public class TxPort implements Port { @Transactional public void go() { } }
                        """,
                "probe/PlainPort.java", """
                        package probe;
                        import org.springframework.context.annotation.Profile;
                        import org.springframework.stereotype.Service;
                        import org.springframework.transaction.annotation.Transactional;
                        @Service @Profile("plain")
                        public class PlainPort implements Port { %s public void go() { } }
                        """.formatted(both ? "@Transactional" : ""),
                "probe/Caller.java", """
                        package probe;
                        import org.springframework.stereotype.Component;
                        @Component
                        public class Caller {
                            private final Port port;
                            public Caller(Port port) { this.port = port; }
                            public void run() { port.go(); }
                        }
                        """,
                "probe/TxConfig.java", """
                        package probe;
                        import org.springframework.context.annotation.Configuration;
                        import org.springframework.transaction.annotation.EnableTransactionManagement;
                        @Configuration
                        @EnableTransactionManagement
                        public class TxConfig { }
                        """,
                "probe/ProbeApplication.java", """
                        package probe;
                        import org.springframework.boot.autoconfigure.SpringBootApplication;
                        @SpringBootApplication
                        public class ProbeApplication { }
                        """);
        return compiled(Fixtures.named("boot-4.2"), dir, sources, "");
    }

    /** A Shape class with code for area(), five subclasses, the last a @Transactional service; Painter calls area() on a parameter. */
    private static Map<String, String> advisedShapes() {
        Map<String, String> sources = new java.util.TreeMap<>();
        sources.put("probe/Shape.java", "package probe; public class Shape { public double area() { return 0; } }");
        for (String name : List.of("Circle", "Square", "Triangle", "Hexagon")) {
            sources.put("probe/" + name + ".java", "package probe; public class " + name + " extends Shape { public double area() { return 1; } }");
        }
        sources.put("probe/Star.java", """
                package probe;
                import org.springframework.stereotype.Service;
                import org.springframework.transaction.annotation.Transactional;
                @Service public class Star extends Shape { @Transactional public double area() { return 2; } }
                """);
        sources.put("probe/TxConfig.java", """
                package probe;
                import org.springframework.context.annotation.Configuration;
                import org.springframework.transaction.annotation.EnableTransactionManagement;
                @Configuration @EnableTransactionManagement public class TxConfig { }
                """);
        sources.put("probe/Painter.java", "package probe; public class Painter { public static double draw(Shape shape) { return shape.area(); } }");
        return sources;
    }

    private static FixtureScan shapes(Path dir, int count) throws IOException {
        Map<String, String> sources = new java.util.TreeMap<>();
        sources.put("probe/Shape.java", "package probe; public interface Shape { double area(); }");
        List<String> names = List.of("Circle", "Square", "Triangle", "Hexagon", "Star").subList(0, count);
        for (String name : names) {
            sources.put("probe/" + name + ".java", "package probe; public class " + name + " implements Shape { public double area() { return 1; } }");
        }
        sources.put("probe/Painter.java", "package probe; public class Painter { public static double draw(Shape shape) { return shape.area(); } }");
        return compiled(Fixtures.named("boot-4.2"), dir, sources, "");
    }

    /**
     * The version facts, read at their boundaries by assuming a version: Framework 5.3 reads public @Transactional and
     * cache methods only, 6.0 any; @Async's own proxy follows the global class proxying from 7.0.2; method security's
     * interceptor orders gain {@code offset} at 6.3.
     */
    @Test
    void theVersionFactsChangeAtTheirBoundaries() {
        scan = FixtureScan.of(Fixtures.named("boot-4.2"), true);
        String transactions = "from adviceDefault d where d.family == \"TRANSACTION\" and d.annotation.simpleName == \"Transactional\" "
                + "and d.annotation.package == \"org.springframework.transaction.annotation\" select d.publicOnly";
        assertThat(one(transactions, "spring-framework", "5.3.31")).isEqualTo("TRUE");
        assertThat(one(transactions, "spring-framework", "6.0.0")).isEqualTo("FALSE");
        String async = "from adviceDefault d where d.family == \"ASYNC\" select d.first, d.classProxying";
        assertThat(one(async, "spring-framework", "7.0.1")).isEqualTo("TRUE | FALSE");
        assertThat(one(async, "spring-framework", "7.0.2")).isEqualTo("TRUE | TRUE");
        String preAuthorize = "from methodSecurityAdvice d where d.family == \"PRE_AUTHORIZE\" select d.order, d.orderAttribute";
        assertThat(one(preAuthorize, "spring-security", "6.2.8")).isEqualTo("200 | \"\"");
        assertThat(one(preAuthorize, "spring-security", "6.3.0")).isEqualTo("200 | \"offset\"");
        String boot = "from proxyingDefault d select d.classProxying";
        assertThat(one(boot, "spring-boot", "2.7.18")).isEqualTo("TRUE");
    }

    /**
     * The same call under another version: the 4.2 fixture's @Async-only AsyncMailer, whose final mail() is advised
     * through a JDK proxy of Mailer up to Framework 7.0.1 and not through 7.0.2's CGLIB proxy; PaymentService's
     * package-private settle() is transactional from 6.0.
     */
    @Test
    void aCallsAnswerFollowsTheVersion() {
        scan = FixtureScan.of(Fixtures.named("boot-4.2"), true);
        String settle = "from method m, m.calls c where m == fixture.proxies.OrderService#settle(..) and c.target.name != \"getId\" "
                + "select c.target.name, proxied(c), advice(c)";
        assertThat(rows(settle, "7.0.1")).containsExactly("\"settle\" | TRUE | [@Transactional REQUIRED]", "\"mail\" | TRUE | [@Async]");
        assertThat(rows(settle, "7.0.2")).containsExactly("\"settle\" | TRUE | [@Transactional REQUIRED]", "\"mail\" | FALSE | []");
        assertThat(rows(settle, "5.3.31")).containsExactly("\"settle\" | TRUE | []", "\"mail\" | TRUE | [@Async]");
    }

    /**
     * How the proxy's kind decides what it advises, on a probe compiled against a generation's libraries: by default
     * Boot proxies classes, so both of Svc's methods are advised; with {@code spring.aop.proxy-target-class=false} Spring
     * makes a JDK proxy of Api, which advises a() only, since no interface declares b(); and
     * {@code @EnableTransactionManagement(proxyTargetClass = true)} asks for classes again.
     */
    @ParameterizedTest
    @FixtureSource
    void theProxyKindDecidesWhatIsAdvised(Fixture fixture, @TempDir Path dir) throws IOException {
        String query = "with domain spring { from method m, m.calls c where m == probe.Caller#run(..) select c.target.name, proxied(c), advice(c) }";
        scan = probe(fixture, dir.resolve("default"), "", false);
        assertThat(rows(query)).containsExactly("\"a\" | TRUE | [@Transactional REQUIRED]", "\"b\" | TRUE | [@Transactional REQUIRED]");
        scan.close();
        scan = probe(fixture, dir.resolve("jdk"), "spring.aop.proxy-target-class=false\n", false);
        assertThat(rows(query)).containsExactly("\"a\" | TRUE | [@Transactional REQUIRED]", "\"b\" | FALSE | []");
        scan.close();
        scan = probe(fixture, dir.resolve("forced"), "spring.aop.proxy-target-class=false\n", true);
        assertThat(rows(query)).containsExactly("\"a\" | TRUE | [@Transactional REQUIRED]", "\"b\" | TRUE | [@Transactional REQUIRED]");
    }

    /** One result row of {@code query} under a version of {@code component}, without its evidence. */
    private String one(String query, String component, String version) {
        List<String> rows = rows("with domain spring { " + query + " assuming version(\"" + component + "\", \"" + version + "\") }");
        assertThat(rows).hasSize(1);
        return rows.getFirst();
    }

    private List<String> rows(String query, String frameworkVersion) {
        return rows("with domain spring { " + query + " assuming version(\"spring-framework\", \"" + frameworkVersion + "\") }");
    }

    private List<String> rows(String text) {
        Result result = Queries.run("t", text, scan.scan()).results().getLast();
        return result.render().lines().filter(line -> !line.startsWith(" ") && !line.startsWith("--") && !line.isBlank()
                && !line.startsWith("from ") && !line.startsWith("where ") && !line.startsWith("select ") && !line.startsWith("assuming ")
                && !line.startsWith("diagnostic")).map(line -> line.replaceFirst("  assuming .*$", "").replaceFirst("  \\[UNKNOWN]$", " ?")).toList();
    }

    /**
     * Probe classes compiled against {@code fixture}'s main libraries: Svc implements Api and has two
     * {@code @Transactional} methods, a() on Api and b() its own; Caller calls both through a Svc field.
     */
    private static FixtureScan probe(Fixture fixture, Path dir, String properties, boolean proxyTargetClass) throws IOException {
        Map<String, String> sources = Map.of(
                "probe/Api.java", "package probe; public interface Api { void a(); }",
                "probe/Svc.java", """
                        package probe;
                        import org.springframework.stereotype.Service;
                        import org.springframework.transaction.annotation.Transactional;
                        @Service
                        public class Svc implements Api {
                            @Transactional public void a() { }
                            @Transactional public void b() { }
                        }
                        """,
                "probe/Caller.java", """
                        package probe;
                        import org.springframework.stereotype.Component;
                        @Component
                        public class Caller {
                            private final Svc svc;
                            public Caller(Svc svc) { this.svc = svc; }
                            public void run() { svc.a(); svc.b(); }
                        }
                        """,
                "probe/TxConfig.java", """
                        package probe;
                        import org.springframework.context.annotation.Configuration;
                        import org.springframework.transaction.annotation.EnableTransactionManagement;
                        @Configuration
                        @EnableTransactionManagement(proxyTargetClass = %s)
                        public class TxConfig { }
                        """.formatted(proxyTargetClass),
                "probe/ProbeApplication.java", """
                        package probe;
                        import org.springframework.boot.autoconfigure.SpringBootApplication;
                        @SpringBootApplication
                        public class ProbeApplication { }
                        """);
        return compiled(fixture, dir, sources, properties);
    }

    /**
     * Port's one bean is BeanPort; Fast and Slow are only made with new. Holder is made by two {@code @Bean} methods;
     * Setter, Choice, Twice and Two are components that set their Port field each another way. Wrote (written by its
     * {@code @Bean} method), Built (from a factory), Reset (with ResetCaller calling its injection setter), Optional (an
     * optional field with an initialiser) and FinalUser (a final class from a static factory) are further shapes.
     * LaneUser is made by a full configuration's {@code @Bean} method that passes it another {@code @Bean} method's result.
     */
    private static FixtureScan fieldProbe(Path dir) throws IOException {
        String imports = """
                import org.springframework.beans.factory.annotation.Autowired;
                import org.springframework.context.annotation.Bean;
                import org.springframework.context.annotation.Configuration;
                import org.springframework.stereotype.Component;
                """;
        Map<String, String> sources = new java.util.TreeMap<>();
        sources.put("probe/Port.java", "package probe; public interface Port { void go(); }");
        sources.put("probe/BeanPort.java", "package probe;\n" + imports + "@Component public class BeanPort implements Port { public void go() { } }");
        sources.put("probe/Fast.java", "package probe; public class Fast implements Port { public void go() { } }");
        sources.put("probe/Slow.java", "package probe; public class Slow implements Port { public void go() { } }");
        sources.put("probe/Holder.java", """
                package probe;
                public class Holder {
                    private final Port port;
                    public Holder(Port port) { this.port = port; }
                    public void run() { port.go(); }
                }
                """);
        sources.put("probe/Holders.java", "package probe;\n" + imports + """
                @Configuration
                public class Holders {
                    @Bean public Holder fastHolder() { return new Holder(new Fast()); }
                    @Bean public Holder injectedHolder(Port port) { return new Holder(port); }
                    @Bean public Wrote wrote(Port port) { Wrote wrote = new Wrote(); wrote.port = new Fast(); return wrote; }
                }
                """);
        sources.put("probe/Setter.java", "package probe;\n" + imports + """
                @Component
                public class Setter {
                    private Port port = new Slow();
                    @Autowired public void setPort(Port port) { this.port = port; }
                    public void run() { port.go(); }
                }
                """);
        sources.put("probe/Choice.java", "package probe;\n" + imports + """
                @Component
                public class Choice {
                    private final Port port;
                    public Choice(Port port) { this.port = port != null ? port : new Fast(); }
                    public void run() { port.go(); }
                }
                """);
        sources.put("probe/Twice.java", "package probe;\n" + imports + """
                @Component
                public class Twice {
                    private Port port = new Fast();
                    public Twice() { this.port = new Slow(); }
                    public void run() { port.go(); }
                }
                """);
        sources.put("probe/Two.java", "package probe;\n" + imports + """
                @Component
                public class Two {
                    private final Port port;
                    @Autowired(required = false) public Two(Port port) { this.port = port; }
                    @Autowired(required = false) public Two() { this.port = new Fast(); }
                    public void run() { port.go(); }
                }
                """);
        // Further shapes: a field written by a @Bean method, a factory's object, a setter the application calls too, an
        // optional field with an initialiser, a final class.
        sources.put("probe/Wrote.java", """
                package probe;
                public class Wrote {
                    Port port = new Slow();
                    public void run() { port.go(); }
                }
                """);
        sources.put("probe/PortFactory.java", "package probe;\n" + imports + "@Component public class PortFactory { public Port make() { return new Slow(); } }");
        sources.put("probe/Built.java", "package probe;\n" + imports + """
                @Component
                public class Built {
                    private final Port port;
                    public Built(PortFactory factory) { this.port = factory.make(); }
                    public void run() { port.go(); }
                }
                """);
        sources.put("probe/Reset.java", "package probe;\n" + imports + """
                @Component
                public class Reset {
                    private Port port;
                    @Autowired public void setPort(Port port) { this.port = port; }
                    public void run() { port.go(); }
                }
                """);
        sources.put("probe/ResetCaller.java", "package probe; public class ResetCaller { public void reset(Reset r) { r.setPort(new Fast()); } }");
        sources.put("probe/Optional.java", "package probe;\n" + imports + """
                @Component
                public class Optional {
                    @Autowired(required = false) private Port port = new Slow();
                    public void run() { port.go(); }
                }
                """);
        sources.put("probe/FinalPort.java", "package probe; public final class FinalPort { public void go() { } public static FinalPort make() { return new FinalPort(); } }");
        sources.put("probe/FinalUser.java", "package probe;\n" + imports + """
                @Component
                public class FinalUser {
                    private final FinalPort port = FinalPort.make();
                    public void run() { port.go(); }
                }
                """);
        sources.put("probe/Lane.java", "package probe; public interface Lane { void go(); }");
        sources.put("probe/FastLane.java", "package probe; public class FastLane implements Lane { public void go() { } }");
        sources.put("probe/LaneUser.java", """
                package probe;
                public class LaneUser {
                    private final Lane lane;
                    public LaneUser(Lane lane) { this.lane = lane; }
                    public void run() { lane.go(); }
                }
                """);
        sources.put("probe/Lanes.java", "package probe;\n" + imports + """
                @Configuration
                public class Lanes {
                    @Bean public Lane lane() { return new FastLane(); }
                    @Bean public LaneUser laneUser() { return new LaneUser(lane()); }
                }
                """);
        sources.put("probe/ProbeApplication.java", """
                package probe;
                import org.springframework.boot.autoconfigure.SpringBootApplication;
                @SpringBootApplication
                public class ProbeApplication { }
                """);
        return compiled(Fixtures.named("boot-4.2"), dir, sources, "");
    }

    /** {@code sources} compiled against a generation's libraries and scanned as an application. */
    static FixtureScan compiled(Fixture fixture, Path dir, Map<String, String> sources, String properties) throws IOException {
        Fixture.SourceSet main = fixture.main();
        Path classes = Files.createDirectories(dir.resolve("classes"));
        Path resources = Files.createDirectories(dir.resolve("resources"));
        Files.writeString(resources.resolve("application.properties"), properties);
        String classpath = main.libraries().stream().map(library -> library.path().toString()).collect(Collectors.joining(File.pathSeparator));
        List<String> args = new ArrayList<>(List.of("-d", classes.toString(), "-g", "-parameters", "-proc:none", "-nowarn", "--release", "17",
                "-classpath", classpath));
        for (Map.Entry<String, String> source : sources.entrySet()) {
            Path file = dir.resolve("src").resolve(source.getKey());
            Files.createDirectories(file.getParent());
            Files.writeString(file, source.getValue());
            args.add(file.toString());
        }
        ByteArrayOutputStream errors = new ByteArrayOutputStream();
        int status = ToolProvider.getSystemJavaCompiler().run(null, null, errors, args.toArray(String[]::new));
        assertThat(status).as(errors.toString(StandardCharsets.UTF_8)).isZero();
        Inputs.Builder input = Inputs.builder().application(classes).application(resources);
        main.libraries().forEach(library -> input.library(library.path()));
        return FixtureScan.of("probe-proxies-" + fixture.name(), input.librariesComplete(true).build());
    }
}
