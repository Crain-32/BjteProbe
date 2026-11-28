package dev.crain.bjteprobe.perfaudit;

import dev.crain.bjteprobe.code.input.Origin;
import dev.crain.bjteprobe.query.Queries;
import java.io.IOException;
import java.io.OutputStream;
import java.io.PrintStream;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The spring domain's features, one text shape each, timed on a warm scan: security traces and their requests, calls
 * through Spring ({@code targets(c)}, {@code proxied(c)}, {@code m.callers} under the domain), {@code flow}, beans and
 * injection candidates, handlers and their bindings, ignores and chains under assumptions, and dead code. Shapes that
 * name a fixture's classes ({@code fixture.…}) run on the fixtures only; those naming the classes of another source
 * set ({@code fixture.handoff}, {@code fixture.ignores}, {@code fixture.beanparity}, …) match nothing on the main
 * scans, so give that source set's scan too ({@code --projects=fixture:boot-4.2-handoff} and the like).
 * <ul>
 * <li>{@code shapes}: per project, one scan with the harness's relations extracted; each shape's first run, then the
 * median of {@code --reps=N} (default 30) after a warm-up, with its rows and a hash of its rendering, so two trees'
 * answers can be compared;</li>
 * <li>{@code load}: fresh scans, every harness relation read: the median of {@code --scans=N} (default 9) after
 * {@code --discard=N} (default 2);</li>
 * <li>{@code profile}: a shape under JFR, {@code --profile=project:shape[,...]}, warm, or as its scan's first with
 * {@code --profile-first}; {@code --profile-loops=N}.</li>
 * </ul>
 * Options: {@code --sections=shapes,load,profile} (default {@code shapes}); {@code --projects=} (default: the corpus's
 * scans, or the fixture generations); {@code --shapes=} picks shapes by name ({@code --shapes=list} prints them);
 * {@code --dump=DIR} writes each shape's first rendering; {@code --passes=N} runs the sections N times and prints the
 * last, so the JIT has settled.
 * <p>
 * {@code ./gradlew :spring:perfAudit -PperfAudit.main=dev.crain.bjteprobe.perfaudit.FeatureShapes -PperfAudit.args="--sections=shapes"}.
 */
public final class FeatureShapes {
    private FeatureShapes() {
    }

    static final String RULES_R = "(r.grammar == \"httpSecurity\" or r.grammar == \"serverHttpSecurity\") and (r.kind == \"Match\" or r.kind == \"AnyRequest\")";
    static final String RULES_Q = RULES_R.replace("r.", "q.");
    static final String CHAIN_S = "(s.grammar == \"httpSecurity\" or s.grammar == \"serverHttpSecurity\") and s.kind == \"SecurityMatcher\"";
    static final String CHAIN_T = CHAIN_S.replace("s.", "t.");
    static final String CHAIN_ROOTS = "(c.grammar == \"httpSecurity\" or c.grammar == \"serverHttpSecurity\") and c.outcome == \"ROOT\" and c.state == \"HTTP\"";
    static final String MATCHER_STEPS = "(s.grammar == \"httpSecurity\" or s.grammar == \"serverHttpSecurity\")\n"
            + "    and (s.kind == \"SecurityMatcher\" or s.kind == \"Match\" or s.kind == \"Ignore\" or s.kind == \"AnyRequest\")";
    static final String CALLS_AOP = "from method m, m.calls c select m, c.target.name, proxied(c), advice(c)";

    /** The chain helpers security-endpoints.query defines: a chain's roots, its bean, whether it has a matcher. */
    static final String CHAIN_DEFS = """
            def chainRoots() = from trace c
                where (c.grammar == "httpSecurity" or c.grammar == "serverHttpSecurity") and c.outcome == "ROOT" and c.state == "HTTP"
                select c
            def beanMethodIs(b: Bean, m: Method) = exists b.beanMethod x where x == m
            def chainOf(m: Method) = from bean b
                where (b.class == SecurityFilterChain or b.class == SecurityWebFilterChain) and beanMethodIs(b, m)
                    or b.class == WebSecurityConfigurerAdapter and m.owner == b.class and m.name == "configure"
                select b
            def hasSecurityMatcher(root: Location) = exists trace s
                where s.root == root and (s.grammar == "httpSecurity" or s.grammar == "serverHttpSecurity") and s.kind == "SecurityMatcher"
            def chainMeets(c: TraceStep, r: RequestPattern) = exists chainOf(c.method) b, trace s
                where (s.grammar == "httpSecurity" or s.grammar == "serverHttpSecurity") and s.root == c.root
                    and (s.kind == "SecurityMatcher" and overlaps(s.request, r) or s.outcome == "ROOT" and s.index == c.index and not hasSecurityMatcher(c.root))
                    and enabled(b)
            def chainCovers(c: TraceStep, r: RequestPattern) = exists chainOf(c.method) b, trace s
                where (s.grammar == "httpSecurity" or s.grammar == "serverHttpSecurity") and s.root == c.root
                    and (s.kind == "SecurityMatcher" and covers(s.request, r) or s.outcome == "ROOT" and s.index == c.index and not hasSecurityMatcher(c.root))
                    and enabled(b)
            """;
    /** The ignore helpers security-endpoints.query defines: whether a {@code WebSecurity} ignore covers or meets a request. */
    static final String IGNORED_DEFS = """
            def webRoots() = from trace w
                where w.grammar == "httpSecurity" and w.outcome == "ROOT" and w.state == "WEB"
                select w
            def ignoredAll(r: RequestPattern) = exists webRoots() w, trace i
                where i.root == w.root and i.grammar == "httpSecurity" and i.kind == "Ignore" and covers(i.request, r)
            def ignoredSome(r: RequestPattern) = exists webRoots() w, trace i
                where i.root == w.root and i.grammar == "httpSecurity" and i.kind == "Ignore" and overlaps(i.request, r)
            """;
    static final String IGNORED_STATEMENT = "from handler h where h.stack == \"SERVLET\" and ignoredSome(h.request) select h.method, h.request, ignoredAll(h.request)\n";
    static final String NOT_IGNORED_STATEMENT = "from handler h where not ignoredAll(h.request) select h.method\n";
    static final String CHAIN_STATEMENT = "from handler h, chainRoots() c\n"
            + "where (c.grammar == \"httpSecurity\" and h.stack == \"SERVLET\" or c.grammar == \"serverHttpSecurity\" and h.stack == \"REACTIVE\")\n"
            + "    and chainMeets(c, h.request)\nselect h.method, c.method, chainCovers(c, h.request)\n";

    static final String HANDLER = spring("from handler h select h.request");
    static final String TARGETS = spring("from method m, m.calls c select targets(c)");

    private static final String BEANFIELDS_SOURCE = "(from method m, m.parameters p where m.owner.package == \"fixture.beanfields\" and (m.owner.simpleName == \"Shipments\""
            + " or m.owner.simpleName == \"Forwarder\" or m.owner.simpleName == \"Standby\") and m.name != \"use\" select p)";
    private static final String HANDMADE_SOURCE = "(from method m, m.parameters p where m.owner.package == \"fixture.handmade\" and (m.owner.simpleName == \"ParcelDispatch\""
            + " or m.owner.simpleName == \"ParcelRelay\" or m.owner.simpleName == \"ParcelEscort\") select p)";
    private static final String FLOW_FIELDS = "flow String\n  source (from method m, m.parameters p select p)\n"
            + "  sink (from method m, m.parameters p where m.name == \"send\" select p)";
    private static final String LIVE_TARGETS = "from method m, m.calls c where m == fixture.ignores.live.Target#run() select m, targets(c)";
    private static final String DOM_TARGETS = "from method m, m.calls c where m == fixture.ignores.domains.Target#run() select m, targets(c)";
    /** {@code m.callers} reads {@code LiveCode} in every domain, so it runs under {@code jackson} alone too (which registers no relation). */
    private static final String DOM_CALLERS = "from method m, m.callers c where m.owner.package == \"fixture.ignores.domains\" and m.name == \"go\" select m, c.method";

    /** Every shape, by name, in the order a run prints them. */
    static final Map<String, String> SHAPES = new LinkedHashMap<>();

    static {
        // Security traces, completeness per partition and per kind.
        SHAPES.put("trace-all", spring("from trace s select s.grammar, s.kind, s.method, s.index"));
        SHAPES.put("trace-http", spring("from trace s where s.grammar == \"httpSecurity\" select s.kind, s.method, s.index"));
        SHAPES.put("trace-exists-none", spring("exists trace s where s.grammar == \"httpSecurity\" and s.kind == \"Nope\""));
        SHAPES.put("trace-exists-per-handler", spring("def nopeIn(g: String) = exists trace s where s.grammar == g and s.kind == \"Nope\"\n"
                + "from handler h where not nopeIn(\"httpSecurity\") select h.method"));
        SHAPES.put("kind-matcher", spring("from trace s where s.grammar == \"httpSecurity\" and s.kind == \"SecurityMatcher\" select s.method, s.index"));
        SHAPES.put("kind-access", spring("from trace s where s.grammar == \"httpSecurity\" and s.kind == \"Access\" select s.method, s.index"));
        SHAPES.put("kind-per-chain", spring("def kindIn(c: TraceStep, k: String) = exists trace s where s.root == c.root and s.kind == k\n"
                + "from trace c where " + CHAIN_ROOTS + " select c.method, kindIn(c, \"SecurityMatcher\"), kindIn(c, \"Access\")"));
        SHAPES.put("trace-handed", spring("from trace s where s.outcome == \"HANDED\" select s.grammar, s.method, s.index, s.root"));
        SHAPES.put("handoff-chains", spring("""
                def anyMatcher(root: Location) = exists trace s where s.root == root and s.grammar == "httpSecurity" and s.kind == "SecurityMatcher"
                def matcherFor(root: Location, pattern: String) = exists trace s
                    where s.root == root and s.grammar == "httpSecurity" and s.kind == "SecurityMatcher" and pattern in s.patterns
                from trace c where c.outcome == "ROOT" and c.grammar == "httpSecurity" and c.state == "HTTP"
                select c.method, anyMatcher(c.root), matcherFor(c.root, "/a/**"), matcherFor(c.root, "/b/**")"""));
        SHAPES.put("escapes-trace", ownerTrace("fixture.handoff.escapes"));
        SHAPES.put("shapes-trace", ownerTrace("fixture.handoff.shapes"));
        SHAPES.put("closed-trace", ownerTrace("fixture.handoff.closed"));
        // Declared grammars' reads: roles, and a handler read through a definition per chain.
        SHAPES.put("role-compare", spring("from trace r where r.grammar == \"httpSecurity\" and r.kind == \"Access\" select r.rule, r.ruleArgs, role(\"ADMIN\") > role(\"USER\")"));
        SHAPES.put("role-compare-root", spring("from trace s where s.grammar == \"authority\" and s.outcome == \"ROOT\" select s.method, role(\"ADMIN\") > role(\"USER\")"));
        SHAPES.put("chain-no-handler", spring("def noHandler(p: String) = exists handler h where h.method.name == p\n"
                + "from trace c where c.grammar == \"httpSecurity\" and c.outcome == \"ROOT\" select c.method, noHandler(\"nope\")"));
        SHAPES.put("handler-chain", spring("from handler h, trace c where c.grammar == \"httpSecurity\" and c.outcome == \"ROOT\" select h.request, c.method"));
        SHAPES.put("chain-roots", spring("from trace c where c.grammar == \"httpSecurity\" and c.outcome == \"ROOT\" select c.method"));
        // Requests: the matcher steps' values, and covers/overlaps between rules, chains and handlers.
        SHAPES.put("request-values", spring("from trace s where " + MATCHER_STEPS + "\nselect s.method, s.index, s.request"));
        SHAPES.put("rule-handler-covers", spring("from trace r, handler h where " + RULES_R + " and covers(r.request, h.request) select r.method, r.index, h.method"));
        SHAPES.put("rule-rule-covers", spring("from trace r, trace q where " + RULES_R + " and " + RULES_Q
                + " and q.root == r.root and covers(r.request, q.request) select r.method, r.index, q.index"));
        SHAPES.put("rule-rule-overlaps", spring("from trace r, trace q where " + RULES_R + " and " + RULES_Q
                + " and q.root == r.root and overlaps(r.request, q.request) select r.method, r.index, q.index"));
        SHAPES.put("chain-chain-covers", spring("from trace s, trace t where " + CHAIN_S + " and " + CHAIN_T
                + " and covers(s.request, t.request) select s.method, t.method, s.request, t.request"));
        SHAPES.put("chain-chain-overlaps", spring("from trace s, trace t where " + CHAIN_S + " and " + CHAIN_T
                + " and overlaps(s.request, t.request) select s.method, t.method"));
        SHAPES.put("handler-handler-overlaps", spring("from handler a, handler b\nwhere a.stack == b.stack and a.source != b.source and overlaps(a.request, b.request)\n"
                + "select a.method, a.request, b.method, b.request, covers(a.request, b.request), moreSpecific(a.request, b.request)\norderedBy a.method, b.method"));
        // Ignores and chains per endpoint, as security-endpoints.query reads them, plain and under assumptions.
        SHAPES.put("ignored", spring(IGNORED_DEFS + IGNORED_STATEMENT));
        SHAPES.put("not-ignored", spring(IGNORED_DEFS + NOT_IGNORED_STATEMENT));
        SHAPES.put("chain-meets", spring(CHAIN_DEFS + CHAIN_STATEMENT));
        for (String profile : List.of("dev", "prod")) {
            SHAPES.put("ignored-" + profile, spring(IGNORED_DEFS + assuming(IGNORED_STATEMENT, profile)));
            SHAPES.put("not-ignored-" + profile, spring(IGNORED_DEFS + assuming(NOT_IGNORED_STATEMENT, profile)));
            SHAPES.put("chain-meets-" + profile, spring(CHAIN_DEFS + assuming(CHAIN_STATEMENT, profile)));
        }
        // Handlers: the relation, bindings, bodies, functional routes.
        SHAPES.put("handler", HANDLER);
        SHAPES.put("binding", spring("from handler h, h.method.parameters p select h.method, p.index, binding(p)"));
        SHAPES.put("writes-body", spring("from handler h select h.method, writesBody(h)"));
        SHAPES.put("response-type", spring("from handler h select h.method, responseType(h)"));
        SHAPES.put("functional", spring("from handler h where h.kind == \"FUNCTIONAL\" select h.method, h.request"));
        // Calls through Spring.
        SHAPES.put("callers", "from method m, m.callers c select m, c");
        SHAPES.put("callers-spring", spring("from method m, m.callers c select m, c"));
        SHAPES.put("calls", "from method m, m.calls c select m, c");
        SHAPES.put("calls-spring", spring("from method m, m.calls c select m, c"));
        SHAPES.put("targets", TARGETS);
        SHAPES.put("proxied", spring("from method m, m.calls c select proxied(c), advice(c)"));
        SHAPES.put("aop-spring", spring(CALLS_AOP));
        SHAPES.put("handler-calls", spring("from handler h, h.method.calls c\nselect h.method, c.target, targets(c), proxied(c), advice(c)"));
        SHAPES.put("proxies-example", spring("from method m, m.calls c\nwhere m == fixture.proxies.OrderService#place(..)\n"
                + "select c.target, targets(c), proxied(c), advice(c)"));
        SHAPES.put("beanfields-targets", spring("from method m, m.calls c\nwhere m.owner.package == \"fixture.beanfields\" and c.target.name == \"deliver\"\n"
                + "select m, targets(c), proxied(c)"));
        SHAPES.put("handmade-targets", spring("from method m, m.calls c\nwhere m.owner.package == \"fixture.handmade\" and c.target.name == \"carry\"\n"
                + "select m, targets(c), proxied(c)"));
        SHAPES.put("handmade-callers", spring("from method m, m.callers c where m.owner.package == \"fixture.handmade\" and m.name == \"carry\" select m, c.method"));
        SHAPES.put("qualified-targets", spring("from method m, m.calls c\nwhere m.owner.package == \"fixture.qualified\" and c.target.owner.package == \"fixture.qualified\""
                + " and c.kind != \"NEW\"\nselect m, targets(c), proxied(c)"));
        SHAPES.put("qualified-callers", spring("from method m, m.callers c where m.owner.package == \"fixture.qualified\" and m.name == \"carry\" select m, c.method"));
        SHAPES.put("reflective-targets", spring("from method m, m.calls c where m.owner.package == \"fixture.reflective\" and c.target.name == \"use\" select m, targets(c), proxied(c)"));
        SHAPES.put("beanrules-targets", spring("from method m, m.calls c\nwhere m.owner.package == \"fixture.beanrules\""
                + " and c.target.owner.package == \"fixture.beanrules\" and c.kind != \"NEW\"\nselect m, targets(c), proxied(c)"));
        SHAPES.put("beanparity-targets", spring("from method m, m.calls c\nwhere m.owner.package == \"fixture.beanparity\" and c.target.owner.package == \"fixture.beanparity\""
                + " and c.kind != \"NEW\"\nselect m, targets(c), proxied(c)"));
        SHAPES.put("dispatch-targets", spring("from method m, m.calls c where m.owner.package == \"fixture.flowdispatch\" and m.name == \"go\""
                + " and m.owner.simpleName != \"EoptReal\" and c.target.name == \"go\" select m, targets(c)"));
        // Beans: injection candidates, and every bean joined with what it injects.
        SHAPES.put("candidates", spring("from injection i select i.bean.name, i.member, i.index, i.type, candidates(i)"));
        SHAPES.put("beanrules-candidates", spring("from injection i where i.bean.class.package == \"fixture.beanrules\""
                + " select i.bean.name, i.member, i.index, i.type, candidates(i)"));
        SHAPES.put("beanparity-candidates", spring("from injection i where i.bean.class.package == \"fixture.beanparity\""
                + " select i.bean.name, i.member, i.index, i.type, candidates(i)"));
        SHAPES.put("bean-join3", spring("from bean b, injection i, bean c where i.bean == b and c.type == i.type select b.name, c.name"));
        SHAPES.put("enabled-assuming", spring("from bean b where enabled(b) select b.name assuming profiles(\"prod\")"));
        // Assumption configurations switched on by with, and a statement's own over them.
        SHAPES.put("assume-config", "assumptions noTx = notAutoconfigured(\"TransactionAutoConfiguration\")\nwith domain spring, assumptions noTx {\n"
                + CALLS_AOP + "\n}");
        SHAPES.put("assume-override", "assumptions noTx = notAutoconfigured(\"TransactionAutoConfiguration\")\nwith domain spring, assumptions noTx {\n"
                + CALLS_AOP + " assuming autoconfigured(\"TransactionAutoConfiguration\", \"DataSourceAutoConfiguration\")\n}");
        // Flow.
        SHAPES.put("param-flow", spring("flow String\n  source (from handler h, h.method.parameters p where binding(p) == \"REQUEST_PARAM\" "
                + "or binding(p) == \"PATH_VARIABLE\" select p)"));
        SHAPES.put("return-flow", spring("flow String\n  sink (from handler h where writesBody(h) select h.method) return"));
        SHAPES.put("flow-fields", spring(FLOW_FIELDS));
        SHAPES.put("flow-ambiguous", spring("flow String\n  source (from method m, m.parameters p where m.name == \"announce\" select p)\n"
                + "  sink (from method m, m.parameters p where m.name == \"send\" select p)"));
        SHAPES.put("flow-ambiguous-impl", spring("flow String\n  source (from method m, m.parameters p where m.name == \"announce\" select p)\n"
                + "  sink (from method m, m.parameters p where m.name == \"send\" and m.owner.simpleName != \"Channel\" select p)"));
        SHAPES.put("channel-send", spring("flow String\n  source (from method m, m.parameters p where m.name == \"announce\" select p)\n"
                + "  sink fixture.proxies.Channel#send(..)"));
        SHAPES.put("beanfields-flow", spring("flow String\n  source " + BEANFIELDS_SOURCE
                + "\n  sink (from method m where m.owner.package == \"fixture.beanfields\" and m.name == \"deliver\" select m)"));
        SHAPES.put("handmade-flow", spring("flow String\n  source " + HANDMADE_SOURCE
                + "\n  sink (from method m where m.owner.package == \"fixture.handmade\" and m.name == \"carry\" select m)"));
        // The interface's carry is a sink too in the flow above, so it stops at the declared target; this one's sinks are
        // the classes', so it reads targets(c) through the hand-made objects.
        SHAPES.put("handmade-flow-impl", spring("flow String\n  source " + HANDMADE_SOURCE
                + "\n  sink (from method m where m.owner.package == \"fixture.handmade\" and m.owner.simpleName != \"Carrier\" and m.name == \"carry\" select m)"));
        SHAPES.put("sinks-mixed", spring("flow String\n  source (from method m, m.parameters p where m.name == \"announce\" or m.name == \"guard\" select p)\n"
                + "  sink (from method m where m.owner.package == \"fixture.proxies\" and m.owner.simpleName == \"SmsChannel\" and m.name == \"send\""
                + " or m.owner.package == \"fixture.handmade\" and m.owner.simpleName == \"TruckCarrier\" and m.name == \"carry\" select m)"));
        SHAPES.put("sinks-sinkset", spring("flow String\n  source (from method m, m.parameters p where m.owner.package == \"fixture.sinkset\" and m.name == \"greet\" select p)\n"
                + "  sink (from method m where m.owner.package == \"fixture.sinkset\" and m.name == \"shine\" select m)"));
        SHAPES.put("sinks-qualified", spring("flow String\n  source (from method m, m.parameters p where m.owner.package == \"fixture.qualified\" and m.name == \"guard\" select p)\n"
                + "  sink (from method m where m.owner.package == \"fixture.qualified\" and m.name == \"carry\" and m.owner.simpleName != \"Hauler\" select m)"));
        SHAPES.put("feed-a", spring("flow String source fixture.feed.FeedA#read(..) sink fixture.feed.Gate#open(..)"));
        SHAPES.put("feed-set", spring("flow String\n  source (from method m where m.owner.package == \"fixture.feed\" and m.name == \"read\""
                + " and m.owner.simpleName != \"Feed\" select m)\n  sink fixture.feed.Gate#open(..)"));
        SHAPES.put("feed-named", spring("flow String source fixture.feed.Feed#read(..) sink fixture.feed.Gate#open(..)"));
        SHAPES.put("feed-alone", spring("flow String source fixture.feed.FeedA#read(..)"));
        SHAPES.put("mapper-update", spring("flow fixture.lineage.EmployeeDto sink fixture.lineage.ProfileMapper#update(..)"));
        SHAPES.put("dispatch-optional", spring(dispatchFlow("EoptionalUser#go(..)", "fixture.flowdispatch.EoptionalReal#go(..)")));
        SHAPES.put("dispatch-provider", spring(dispatchFlow("EprovUser#go(..)", "fixture.flowdispatch.EprovReal#go(..)")));
        SHAPES.put("dispatch-setter", spring(dispatchFlow("EsetterUser#go(..)", "fixture.flowdispatch.EsetterReal#go(..)")));
        SHAPES.put("dispatch-give-up", spring(dispatchFlow("GuPainter#trace(..)", "fixture.flowdispatch.GuShape#draw(..)")));
        SHAPES.put("dispatch-give-up-source", spring("flow String source fixture.flowdispatch.GuCircle#name(..) sink java.io.PrintStream#println(..)"));
        SHAPES.put("dispatch-two", spring("flow String\n  source (from method m where m == fixture.flowdispatch.TwA#get(..) or m == fixture.flowdispatch.TwB#get(..) select m)\n"
                + "  sink fixture.flowdispatch.TwOut#take(..)"));
        // Live code: the same reads with ignoreDeadCode, and the library domains' live code.
        SHAPES.put("live-targets", spring(LIVE_TARGETS));
        SHAPES.put("dead-live-targets", "with domain spring, ignoreDeadCode {\n" + LIVE_TARGETS + "\n}");
        SHAPES.put("dead-ignored", deadCode(SHAPES.get("ignored")));
        SHAPES.put("dead-not-ignored", deadCode(SHAPES.get("not-ignored")));
        SHAPES.put("dead-handmade-targets", deadCode(SHAPES.get("handmade-targets")));
        SHAPES.put("dead-handmade-flow-impl", deadCode(SHAPES.get("handmade-flow-impl")));
        SHAPES.put("dead-flow-fields", deadCode(SHAPES.get("flow-fields")));
        SHAPES.put("domains-targets", spring(DOM_TARGETS));
        SHAPES.put("dead-domains-targets", "with domain spring, ignoreDeadCode {\n" + DOM_TARGETS + "\n}");
        SHAPES.put("domains-callers", spring(DOM_CALLERS));
        SHAPES.put("dead-domains-callers", "with domain spring, ignoreDeadCode {\n" + DOM_CALLERS + "\n}");
        SHAPES.put("jackson-domains-callers", "with domain jackson, ignoreDeadCode {\n" + DOM_CALLERS + "\n}");
    }

    static String spring(String body) {
        return "with domain spring {\n" + body.stripTrailing() + "\n}";
    }

    static String deadCode(String shape) {
        return "with ignoreDeadCode {\n" + shape + "\n}";
    }

    static String assuming(String statement, String profile) {
        return statement.stripTrailing() + " assuming profiles(\"" + profile + "\")\n";
    }

    private static String ownerTrace(String pkg) {
        return spring("from trace s where s.method.owner.package == \"" + pkg + "\" select s.grammar, s.kind, s.outcome, s.method, s.index");
    }

    private static String dispatchFlow(String user, String sink) {
        return "flow String source (from method m, m.parameters p where m == fixture.flowdispatch." + user + " select p) sink " + sink;
    }

    /** Whether a shape runs on a project: one that names a fixture's classes runs on the fixtures only. */
    static boolean applies(String text, Projects.Project project) {
        return project.spring() && (project.kind().equals("fixture") || !text.contains("fixture."))
                || !project.spring() && !text.contains("with domain") && !text.contains("fixture.");
    }

    public static void main(String[] args) {
        Map<String, String> options = Options.parse(args);
        if (options.getOrDefault("shapes", "").equals("list")) {
            SHAPES.forEach((name, text) -> System.out.println(name + "\n    " + text.replace("\n", "\n    ")));
            return;
        }
        List<String> sections = Options.list(options, "sections", "shapes");
        List<String> projects = Options.list(options, "projects", String.join(",", Projects.real()));
        int passes = Integer.parseInt(options.getOrDefault("passes", "1"));
        PrintStream out = System.out;
        for (int pass = 1; pass <= passes; pass++) {
            if (pass < passes) {
                System.setOut(new PrintStream(OutputStream.nullOutputStream()));
            }
            try {
                if (sections.contains("shapes")) {
                    shapes(projects, options);
                }
                if (sections.contains("load")) {
                    load(projects, options);
                }
                if (sections.contains("profile") && pass == passes) {
                    profile(options);
                }
            } finally {
                System.setOut(out);
            }
        }
    }

    private static List<String> chosen(Map<String, String> options) {
        List<String> only = Options.list(options, "shapes", String.join(",", SHAPES.keySet()));
        for (String name : only) {
            if (!SHAPES.containsKey(name)) {
                throw new IllegalArgumentException("No shape " + name + " (--shapes=list prints them)");
            }
        }
        return only;
    }

    private static void shapes(List<String> projects, Map<String, String> options) {
        int reps = Integer.parseInt(options.getOrDefault("reps", "30"));
        int warmup = Math.max(3, reps / 5);
        List<String> only = chosen(options);
        System.out.println("## Feature shapes: one scan per project, relations extracted; first run, then the median of " + reps
                + " after " + warmup + " warm-up runs (text: parse, check, evaluate, render)");
        System.out.println();
        System.out.println("| project | shape | rows | hash | first | warm | warm min | warm max | warm evaluate | warm parse | warm check | warm render |");
        System.out.println("|---|---|---:|---|---:|---:|---:|---:|---:|---:|---:|---:|");
        for (String name : projects) {
            Projects.Project project = Projects.named(name);
            try (Scans.Built built = Scans.build(project)) {
                Scans.relations(project).forEach(relation -> Queries.rows(built.scan(), relation));
                for (String shape : only) {
                    String text = SHAPES.get(shape);
                    if (!applies(text, project)) {
                        continue;
                    }
                    QueryRun.Ran first;
                    try {
                        first = QueryRun.text(text, built.scan());
                    } catch (RuntimeException failed) {
                        System.out.println("| " + name + " | " + shape + " | failed: " + failed.getMessage().lines().findFirst().orElse("").replace("|", "\\|")
                                + " |||||||||");
                        continue;
                    }
                    String hash = Integer.toHexString(String.join("\n", first.rendered()).hashCode());
                    if (options.containsKey("dump")) {
                        try {
                            Path to = Path.of(options.get("dump"), name.replace(':', '-') + "-" + shape + ".txt");
                            Files.createDirectories(to.getParent());
                            Files.writeString(to, String.join("\n", first.rendered()) + "\n");
                        } catch (IOException e) {
                            throw new UncheckedIOException(e);
                        }
                    }
                    double[] totals = new double[reps];
                    double[] evaluates = new double[reps];
                    double[] parses = new double[reps];
                    double[] checks = new double[reps];
                    double[] renders = new double[reps];
                    for (int i = 0; i < reps + warmup; i++) {
                        QueryRun.Ran ran = QueryRun.text(text, built.scan());
                        if (i >= warmup) {
                            totals[i - warmup] = ran.total().nanos() / 1e6;
                            evaluates[i - warmup] = ran.phases().get("evaluate").nanos() / 1e6;
                            parses[i - warmup] = ran.phases().get("parse").nanos() / 1e6;
                            checks[i - warmup] = ran.phases().get("check").nanos() / 1e6;
                            renders[i - warmup] = ran.phases().get("render").nanos() / 1e6;
                        }
                    }
                    double[] sorted = totals.clone();
                    Arrays.sort(sorted);
                    System.out.println("| " + name + " | " + shape + " | " + first.rows() + " | " + hash + " | " + Measure.ms(first.total().nanos() / 1e6)
                            + " | " + Measure.ms(Measure.median(totals)) + " | " + Measure.ms(sorted[0]) + " | " + Measure.ms(sorted[sorted.length - 1])
                            + " | " + Measure.ms(Measure.median(evaluates)) + " | " + Measure.ms(Measure.median(parses)) + " | "
                            + Measure.ms(Measure.median(checks)) + " | " + Measure.ms(Measure.median(renders)) + " |");
                }
            }
        }
        System.out.println();
    }

    /**
     * {@code --profile=project:shape[,...]}: JFR over {@code --profile-loops=N} runs of the shape; {@code --profile-first}
     * makes each run the shape's first, on a fresh scan with the harness's relations extracted (extraction outside the
     * recording).
     */
    private static void profile(Map<String, String> options) {
        int loops = Integer.parseInt(options.getOrDefault("profile-loops", "300"));
        boolean first = options.containsKey("profile-first");
        for (String one : options.getOrDefault("profile", Projects.real().getLast() + ":targets").split(",")) {
            int cut = one.lastIndexOf(':');
            String name = one.substring(0, cut);
            String shape = one.substring(cut + 1);
            Projects.Project project = Projects.named(name);
            String text = SHAPES.get(shape);
            if (text == null) {
                throw new IllegalArgumentException("No shape " + shape);
            }
            if (first) {
                List<Scans.Built> scans = new ArrayList<>();
                for (int i = 0; i < loops; i++) {
                    Scans.Built built = Scans.build(project);
                    Scans.relations(project).forEach(relation -> Queries.rows(built.scan(), relation));
                    scans.add(built);
                }
                System.out.println(Profiler.profile(name.replace(':', '-') + "-" + shape + "-first", () -> scans.forEach(built -> QueryRun.text(text, built.scan()))));
                scans.forEach(Scans.Built::close);
            } else {
                try (Scans.Built built = Scans.build(project)) {
                    Scans.relations(project).forEach(relation -> Queries.rows(built.scan(), relation));
                    for (int i = 0; i < Math.max(50, loops / 5); i++) {
                        QueryRun.text(text, built.scan());
                    }
                    System.out.println(Profiler.profile(name.replace(':', '-') + "-" + shape, () -> {
                        for (int i = 0; i < loops; i++) {
                            QueryRun.text(text, built.scan());
                        }
                    }));
                }
            }
        }
    }

    private static void load(List<String> projects, Map<String, String> options) {
        int scans = Integer.parseInt(options.getOrDefault("scans", "9"));
        int discard = Integer.parseInt(options.getOrDefault("discard", "2"));
        System.out.println("## Loading, warm: per project, the median of " + scans + " fresh scans after " + discard
                + " discarded; build (input, platform, index, scan) and every harness relation read");
        System.out.println();
        System.out.println("| project | classes | build | extract | total | total min | total max | trace rows | handler rows |");
        System.out.println("|---|---:|---:|---:|---:|---:|---:|---:|---:|");
        for (String name : projects) {
            Projects.Project project = Projects.named(name);
            double[] builds = new double[scans];
            double[] extracts = new double[scans];
            double[] totals = new double[scans];
            Map<String, Integer> rows = Map.of();
            int classes = 0;
            for (int i = 0; i < scans + discard; i++) {
                long start = System.nanoTime();
                try (Scans.Built built = Scans.build(project)) {
                    long builtAt = System.nanoTime();
                    Scans.Extraction extraction = Scans.extractAll(built.scan(), Scans.relations(project));
                    long end = System.nanoTime();
                    if (i >= discard) {
                        builds[i - discard] = (builtAt - start) / 1e6;
                        extracts[i - discard] = (end - builtAt) / 1e6;
                        totals[i - discard] = (end - start) / 1e6;
                    }
                    rows = extraction.rows();
                    classes = built.input().sources(Origin.APPLICATION).size();
                }
            }
            double[] sorted = totals.clone();
            Arrays.sort(sorted);
            String handlers;
            if (project.spring()) {
                try (Scans.Built built = Scans.build(project)) {
                    handlers = String.valueOf(QueryRun.text(HANDLER, built.scan()).rows());
                }
            } else {
                handlers = "–";
            }
            System.out.println("| " + name + " | " + classes + " | " + Measure.ms(Measure.median(builds)) + " | " + Measure.ms(Measure.median(extracts)) + " | "
                    + Measure.ms(Measure.median(totals)) + " | " + Measure.ms(sorted[0]) + " | " + Measure.ms(sorted[sorted.length - 1]) + " | "
                    + rows.getOrDefault("trace", -1) + " | " + handlers + " |");
        }
        System.out.println();
    }
}
