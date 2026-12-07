package dev.crain.bjteprobe.spring.grammar;

import static org.assertj.core.api.Assertions.assertThat;

import dev.crain.bjteprobe.classfile.Inputs;
import dev.crain.bjteprobe.code.MethodRef;
import dev.crain.bjteprobe.code.TypeName;
import dev.crain.bjteprobe.core.Completeness;
import dev.crain.bjteprobe.core.Diagnostic;
import dev.crain.bjteprobe.core.Resolved;
import dev.crain.bjteprobe.core.Symbol;
import dev.crain.bjteprobe.dataflow.Val;
import dev.crain.bjteprobe.dataflow.grammar.Effect;
import dev.crain.bjteprobe.dataflow.grammar.Grammar;
import dev.crain.bjteprobe.dataflow.grammar.Trace;
import dev.crain.bjteprobe.dataflow.grammar.Trace.Outcome;
import dev.crain.bjteprobe.dataflow.grammar.Tracer;
import dev.crain.bjteprobe.dataflow.grammar.Unrecognised;
import dev.crain.bjteprobe.query.Queries;
import dev.crain.bjteprobe.query.schema.FunctionContext;
import dev.crain.bjteprobe.query.schema.Rows;
import dev.crain.bjteprobe.spring.FixtureScan;
import dev.crain.bjteprobe.spring.QueryFile;
import dev.crain.bjteprobe.spring.flow.SpringFlow;
import dev.crain.bjteprobe.spring.grammar.SecurityEffect.Access;
import dev.crain.bjteprobe.spring.grammar.SecurityEffect.AddFilter;
import dev.crain.bjteprobe.spring.grammar.SecurityEffect.AnyRequest;
import dev.crain.bjteprobe.spring.grammar.SecurityEffect.Api;
import dev.crain.bjteprobe.spring.grammar.SecurityEffect.Authentication;
import dev.crain.bjteprobe.spring.grammar.SecurityEffect.Authorize;
import dev.crain.bjteprobe.spring.grammar.SecurityEffect.BearerToken;
import dev.crain.bjteprobe.spring.grammar.SecurityEffect.Configure;
import dev.crain.bjteprobe.spring.grammar.SecurityEffect.CustomDsl;
import dev.crain.bjteprobe.spring.grammar.SecurityEffect.Disable;
import dev.crain.bjteprobe.spring.grammar.SecurityEffect.Ignore;
import dev.crain.bjteprobe.spring.grammar.SecurityEffect.Match;
import dev.crain.bjteprobe.spring.grammar.SecurityEffect.Not;
import dev.crain.bjteprobe.spring.grammar.SecurityEffect.SecurityMatcher;
import dev.crain.bjteprobe.spring.grammar.SecurityEffect.ServletPath;
import dev.crain.bjteprobe.spring.grammar.SecurityEffect.Setting;
import dev.crain.bjteprobe.spring.grammar.WebSecurityEffect.MatcherKind;
import dev.crain.bjteprobe.spring.vocabulary.SpringSecurity;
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
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.stream.Collectors;
import javax.tools.ToolProvider;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;

class GrammarTest {
    private static MethodRef method(FixtureScan scan, String owner, String name) {
        return scan.index().type(TypeName.of(owner)).orElseThrow().methods(name).getFirst().ref();
    }

    private static <S extends Enum<S>, E extends Effect> List<String> rendered(Trace<S, E> trace) {
        return trace.effects().stream().map(Effect::render).toList();
    }

    private static <S extends Enum<S>, E extends Effect> void render(StringBuilder out, Grammar<S, E> grammar, List<Trace<S, E>> traces) {
        out.append("# ").append(grammar.name()).append(": ");
        out.append(Arrays.stream(grammar.states().getEnumConstants())
                .map(state -> state.name() + " " + grammar.unrecognised(state).render()).collect(Collectors.joining(", ")));
        out.append("\n");
        traces.forEach(trace -> out.append(trace.render()).append('\n'));
    }

    @ParameterizedTest
    @FixtureSource
    void tracesMatchGolden(Fixture fixture) {
        try (FixtureScan scan = FixtureScan.of(fixture, true)) {
            FunctionContext facts = scan.facts();
            StringBuilder out = new StringBuilder();
            render(out, HttpSecurityGrammar.GRAMMAR, Traces.security(facts));
            render(out, HttpClientGrammar.GRAMMAR, Traces.clients(facts));
            Golden.assertMatches("grammar/" + fixture.name() + ".txt", out.toString());
        }
    }

    /** The {@code trace} relation, explored in text. */
    @ParameterizedTest
    @FixtureSource
    void traceRelationMatchesGolden(Fixture fixture) {
        try (FixtureScan scan = FixtureScan.of(fixture, true)) {
            Golden.assertMatches("queries/grammar/" + fixture.name() + ".txt", QueryFile.run(scan, "grammar.query"));
        }
    }

    /** Every trace step is a row, in trace order, carrying its effect as text and its root. */
    @Test
    void traceRowsAreTheTraceFunctionsSteps() {
        try (FixtureScan scan = FixtureScan.of(Fixtures.named("boot-4.2"), true)) {
            List<TraceStep<?>> rows = scan.relation(GrammarFacts.TRACE).values();
            int security = Traces.security(scan.facts()).stream().mapToInt(trace -> trace.steps().size()).sum();
            int clients = Traces.clients(scan.facts()).stream().mapToInt(trace -> trace.steps().size()).sum();
            int reactive = Traces.reactiveSecurity(scan.facts()).stream().mapToInt(trace -> trace.steps().size()).sum();
            int authority = Traces.authority(scan.facts()).stream().mapToInt(trace -> trace.steps().size()).sum();
            int routers = Traces.all(scan.facts(), RouterGrammar.WEBMVC).stream().mapToInt(trace -> trace.steps().size()).sum()
                    + Traces.all(scan.facts(), RouterGrammar.WEBFLUX).stream().mapToInt(trace -> trace.steps().size()).sum();
            // RouterConfig's three beans, 28 steps (chainedRoutes 10); RoutedOrderRoutes' one route (fixture.routedcalls), 1.
            assertThat(routers).as("RouterConfig's three beans and RoutedOrderRoutes'").isEqualTo(29);
            assertThat(rows).hasSize(security + clients + reactive + authority + routers);
            TraceStep<?> permit = rows.stream().filter(row -> row.call().equals("dispatcherTypeMatchers") && row.outcome().equals("RESOLVED"))
                    .findFirst().orElseThrow();
            assertThat(permit.renderedEffect()).isEqualTo("Match(DISPATCHER_TYPE, [DispatcherType.FORWARD, DispatcherType.ERROR])");
            assertThat(permit.effect()).containsInstanceOf(Match.class);
            assertThat(permit.kind()).isEqualTo("Match");
            assertThat(permit.state()).isEqualTo("URLS");
            assertThat(permit.skipped()).isEqualTo("withObjectPostProcessor");
            assertThat(permit.text()).isEqualTo("URLS.dispatcherTypeMatchers(DispatcherType[]{0: DispatcherType.FORWARD, 1: DispatcherType.ERROR})"
                    + " => Match(DISPATCHER_TYPE, [DispatcherType.FORWARD, DispatcherType.ERROR]) (resolved past withObjectPostProcessor)");
            TraceStep<?> root = rows.stream().filter(row -> row.outcome().equals("ROOT") && row.location().equals(permit.root())).findFirst()
                    .orElseThrow();
            assertThat(root.args()).isEqualTo("p0(http)");
            assertThat(root.location().render()).startsWith("fixture.security.dispatch.DispatcherSecurityConfig#dispatch(");

            // receiver: the index of the step whose result the call was made on, in the same chain.
            List<TraceStep<?>> chain = rows.stream().filter(row -> row.root().equals(permit.root())).toList();
            TraceStep<?> dispatcher = chain.stream().filter(row -> row.call().equals("withObjectPostProcessor")).findFirst().orElseThrow();
            TraceStep<?> authorize = chain.stream().filter(row -> row.call().equals("authorizeHttpRequests")).findFirst().orElseThrow();
            TraceStep<?> securityMatcher = chain.stream().filter(row -> row.call().equals("securityMatcher")).findFirst().orElseThrow();
            assertThat(permit.receiver()).isEqualTo(dispatcher.index());
            assertThat(dispatcher.receiver()).as("the lambda's parameter comes from the customizing call").isEqualTo(authorize.index());
            assertThat(authorize.receiver()).as("http.securityMatcher(..).authorizeHttpRequests(..)").isEqualTo(securityMatcher.index());
            assertThat(securityMatcher.receiver()).as("the value entering the grammar").isEqualTo(root.index());
            assertThat(root.receiver()).isEqualTo(-1);
            assertThat(TraceStep.RECEIVER.get(permit)).isEqualTo((long) dispatcher.index());
        }
    }

    /** What an effect says once the fields that differ between Security versions (the API, the matcher kind) are left out. */
    private record VersionFree(String kind, List<Object> fields) {
    }

    private static List<VersionFree> versionFree(List<SecurityEffect> effects) {
        return effects.stream().map(effect -> switch (effect) {
            case Authorize authorize -> new VersionFree(authorize.kind(), List.of());
            case SecurityMatcher matcher -> new VersionFree(matcher.kind(), List.of(matcher.patterns()));
            case Match match -> new VersionFree(match.kind(), List.of(match.httpMethod(), match.patterns()));
            case AnyRequest any -> new VersionFree(any.kind(), List.of());
            case Access access -> new VersionFree(access.kind(), List.of(access.rule(), access.args()));
            case Not not -> new VersionFree(not.kind(), List.of(not.access().rule(), not.access().args()));
            case Configure configure -> new VersionFree(configure.kind(), List.of(configure.configurer()));
            case Disable disable -> new VersionFree(disable.kind(), List.of());
            case Ignore ignore -> new VersionFree(ignore.kind(), List.of(ignore.httpMethod(), ignore.patterns()));
            case ServletPath path -> new VersionFree(path.kind(), List.of(path.path()));
            case Authentication authentication -> new VersionFree(authentication.kind(), List.of(authentication.mechanism()));
            case BearerToken token -> new VersionFree(token.kind(), List.of(token.format()));
            case Setting setting -> new VersionFree(setting.kind(), List.of(setting.name(), setting.args()));
            case AddFilter filter -> new VersionFree(filter.kind(), List.of(filter.position(), filter.filter(), filter.anchor()));
            case CustomDsl dsl -> new VersionFree(dsl.kind(), List.of(dsl.configurer()));
        }).toList();
    }

    /** The fields {@link #versionFree} leaves out, in order. */
    private static List<Enum<?>> versionFields(List<SecurityEffect> effects) {
        List<Enum<?>> fields = new ArrayList<>();
        for (SecurityEffect effect : effects) {
            switch (effect) {
                case Authorize authorize -> fields.add(authorize.api());
                case SecurityMatcher matcher -> fields.add(matcher.matcher());
                case Match match -> fields.add(match.matcher());
                case Ignore ignore -> fields.add(ignore.matcher());
                case ServletPath path -> {
                }
                case AnyRequest any -> {
                }
                case Access access -> {
                }
                case Not not -> {
                }
                case Configure configure -> {
                }
                case Disable disable -> {
                }
                case Authentication authentication -> {
                }
                case BearerToken token -> {
                }
                case Setting setting -> {
                }
                case AddFilter filter -> {
                }
                case CustomDsl dsl -> {
                }
            }
        }
        return fields;
    }

    private record Config(String generation, String owner, String method, List<Enum<?>> versionFields) {
    }

    /**
     * The version matrix, typed. The same security, configured four ways: the 2.7 adapter's and() chain, and a
     * SecurityFilterChain bean with lambdas in each generation, each matching /public/**. Their effects are equal once
     * the API and matcher kind are left out, and those differ as the Security versions say:
     * <ul>
     *   <li>authorizeRequests is the expression API, authorizeHttpRequests (5.5 on) the AuthorizationManager one;</li>
     *   <li>Security 5.7 matches paths with antMatchers: requestMatchers(String...) arrived in 5.8, and 6.0 removed
     *       antMatchers, so 6.5 and 7.2 use requestMatchers.</li>
     * </ul>
     */
    @Test
    void idiomsAndGenerationsConfigureTheSameRules() {
        List<Config> configs = List.of(
                new Config("boot-2.7", "fixture.security.adapter.AdapterSecurityConfig", "configure",
                        List.of(MatcherKind.ANT, Api.EXPRESSIONS, MatcherKind.ANT, MatcherKind.ANT)),
                new Config("boot-2.7", "fixture.security.chain.FilterChainSecurityConfig", "api",
                        List.of(MatcherKind.ANT, Api.MANAGER, MatcherKind.ANT, MatcherKind.ANT)),
                new Config("boot-3.5", "fixture.security.chain.FilterChainSecurityConfig", "api",
                        List.of(MatcherKind.REQUEST, Api.MANAGER, MatcherKind.REQUEST, MatcherKind.REQUEST)),
                new Config("boot-4.2", "fixture.security.chain.FilterChainSecurityConfig", "api",
                        List.of(MatcherKind.REQUEST, Api.MANAGER, MatcherKind.REQUEST, MatcherKind.REQUEST)));
        List<VersionFree> expected = null;
        for (Config config : configs) {
            try (FixtureScan scan = FixtureScan.of(Fixtures.named(config.generation()), true)) {
                String name = config.generation() + " " + config.owner() + "#" + config.method();
                Trace<SecurityState, SecurityEffect> trace = Traces.of(scan.facts(), HttpSecurityGrammar.GRAMMAR,
                        method(scan, config.owner(), config.method()));
                assertThat(rendered(trace)).as(name).containsExactly("SecurityMatcher(" + config.versionFields().getFirst() + ", [\"/public/**\"])",
                        "Authorize(" + config.versionFields().get(1) + ")", matchText(config, "[\"/public/**\"]", Optional.empty()),
                        "Access(permitAll)",
                        matchText(config, "[\"/admin/**\"]", Optional.of("HttpMethod.POST")), "Access(hasRole, [\"ADMIN\"])", "AnyRequest",
                        "Access(authenticated)", "Authentication(HTTP_BASIC)", "Configure(csrf)", "Disable");
                assertThat(versionFields(trace.effects())).as(name).isEqualTo(config.versionFields());
                if (expected == null) {
                    expected = versionFree(trace.effects());
                } else {
                    assertThat(versionFree(trace.effects())).as(name).isEqualTo(expected);
                }

                // The kinds follow the methods the scanned Security has.
                boolean security5 = config.generation().equals("boot-2.7");
                assertThat(present(scan, SpringSecurity.ANT_MATCHERS)).as(name).isEqualTo(security5);
                assertThat(present(scan, SpringSecurity.REQUEST_MATCHERS_BY_PATTERN)).as(name).isEqualTo(!security5);
                assertThat(present(scan, SpringSecurity.AUTHORIZE_REQUESTS)).as(name).isEqualTo(!config.generation().equals("boot-4.2"));
            }
        }
    }

    private static String matchText(Config config, String patterns, Optional<String> httpMethod) {
        return "Match(" + config.versionFields().get(2) + httpMethod.map(method -> ", " + method).orElse("") + ", " + patterns + ")";
    }

    private static boolean present(FixtureScan scan, Symbol symbol) {
        return scan.vocabulary().resolve(symbol).how() == Resolved.How.PRESENT;
    }

    /** Security 6's deprecated and() chain with a securityMatcher, which 7 removed. */
    @Test
    void securityMatcherChainOnSix() {
        try (FixtureScan scan = FixtureScan.of(Fixtures.named("boot-3.5"), true)) {
            Trace<SecurityState, SecurityEffect> trace = Traces.of(scan.facts(), HttpSecurityGrammar.GRAMMAR,
                    method(scan, "fixture.security.chained.ChainedSecurityConfig", "legacy"));
            assertThat(rendered(trace)).containsExactly("SecurityMatcher(REQUEST, [\"/legacy/**\"])", "Authorize(MANAGER)",
                    "Match(REQUEST, [\"/legacy/public/**\"])", "Access(permitAll)", "AnyRequest", "Access(authenticated)", "Authentication(HTTP_BASIC)");
        }
    }

    /**
     * The per-state policy's test case: the grammar doesn't know withObjectPostProcessor, a registry setting, and the
     * rules after it are still traced. The registry becomes opaque (a rule or a registry), and dispatcherTypeMatchers,
     * which only a registry has, resolves it. A policy that drops the value instead loses every rule after the first
     * call, as the same grammar with that policy shows.
     */
    @ParameterizedTest
    @FixtureSource
    void rulesAfterAnUnrecognisedCallAreTraced(Fixture fixture) {
        try (FixtureScan scan = FixtureScan.of(fixture, true)) {
            MethodRef dispatch = method(scan, "fixture.security.dispatch.DispatcherSecurityConfig", "dispatch");
            String kind = fixture.bootMajor() == 2 ? "ANT" : "REQUEST";
            Trace<SecurityState, SecurityEffect> trace = Traces.of(scan.facts(), HttpSecurityGrammar.GRAMMAR, dispatch);
            assertThat(rendered(trace)).containsExactly("SecurityMatcher(" + kind + ", [\"/dispatch/**\"])", "Authorize(MANAGER)",
                    "Match(DISPATCHER_TYPE, [DispatcherType.FORWARD, DispatcherType.ERROR])", "Access(permitAll)",
                    "Match(" + kind + ", [\"/dispatch/admin/**\"])", "Access(hasRole, [\"ADMIN\"])", "AnyRequest", "Access(authenticated)");
            Trace.Step<SecurityState, SecurityEffect> unknown = step(trace, "withObjectPostProcessor");
            assertThat(unknown.outcome()).isEqualTo(Outcome.OPAQUE);
            assertThat(unknown.state()).isEqualTo("URLS");
            Trace.Step<SecurityState, SecurityEffect> resolved = step(trace, "dispatcherTypeMatchers");
            assertThat(resolved.outcome()).isEqualTo(Outcome.RESOLVED);
            assertThat(resolved.state()).isEqualTo("URLS");
            assertThat(resolved.skipped()).containsExactly(unknown);
            assertThat(trace.resolvedPast()).containsExactly(resolved);
            assertThat(trace.dropped()).isEmpty();
            // build() ends the chain: recognised (SecurityBuilder.build(), in every generation), with no effect.
            Trace.Step<SecurityState, SecurityEffect> build = step(trace, "build");
            assertThat(build.render().strip()).isEqualTo("HTTP.build()");
            assertThat(build.outcome()).isEqualTo(Outcome.RECOGNISED);
            assertThat(build.effect()).isEmpty();
            assertThat(trace.steps().getLast()).isEqualTo(build);
            assertThat(present(scan, SpringSecurity.BUILD)).isTrue();

            Grammar<SecurityState, SecurityEffect> dropping = HttpSecurityGrammar.GRAMMAR.withUnrecognised(state -> Unrecognised.drop());
            Trace<SecurityState, SecurityEffect> lost = Traces.of(scan.facts(), dropping, dispatch);
            assertThat(rendered(lost)).containsExactly("SecurityMatcher(" + kind + ", [\"/dispatch/**\"])", "Authorize(MANAGER)");
            assertThat(lost.dropped()).extracting(Trace.Step::method).containsExactly("withObjectPostProcessor");
        }
    }

    /**
     * A resolved step lists the unrecognised calls it read past since its value went opaque, so no consumer reads past a
     * modifier the grammar doesn't know without being told: withObjectPostProcessor, a registry setting, before the next
     * matcher. (5.7's servletPath before a rule is a modifier the grammar recognises: see
     * {@link #servletPathModifiesTheMatcherBeforeIt}.)
     */
    @ParameterizedTest
    @FixtureSource
    void aResolvedStepRecordsTheCallsItReadPast(Fixture fixture) {
        try (FixtureScan scan = FixtureScan.of(fixture, true)) {
            Trace<SecurityState, SecurityEffect> trace = Traces.of(scan.facts(), HttpSecurityGrammar.GRAMMAR,
                    method(scan, "fixture.security.dispatch.DispatcherSecurityConfig", "dispatch"));
            String expected = "dispatcherTypeMatchers(DispatcherType[]{0: DispatcherType.FORWARD, 1: DispatcherType.ERROR}) past withObjectPostProcessor";
            assertThat(trace.resolvedPast()).extracting(step -> step.method() + "(" + step.renderArgs() + ") past " + step.renderSkipped())
                    .containsExactly(expected);
            for (Trace.Step<SecurityState, SecurityEffect> resolved : trace.resolvedPast()) {
                assertThat(resolved.outcome()).isEqualTo(Outcome.RESOLVED);
                assertThat(resolved.skipped()).allSatisfy(skipped -> {
                    assertThat(skipped.outcome()).isEqualTo(Outcome.OPAQUE);
                    assertThat(skipped.index()).isLessThan(resolved.index());
                    assertThat(trace.steps().get(skipped.index())).isEqualTo(skipped);
                });
            }
        }
    }

    /**
     * 5.x's servletPath(..) after mvcMatchers(..) is a modifier: a {@code ServletPath} step, recognised in the rule
     * state with nothing read past, whose receiver is the matcher it modifies. The rule after it still pairs with the
     * matcher ({@link TraceStep#subject} crosses a modifier), and the matcher's row holds it among its followers, which
     * its {@code request} reads. 6.0 removed mvcMatchers and servletPath, so the later generations have none.
     */
    @ParameterizedTest
    @FixtureSource
    void servletPathModifiesTheMatcherBeforeIt(Fixture fixture) {
        try (FixtureScan scan = FixtureScan.of(fixture, true)) {
            Trace<SecurityState, SecurityEffect> trace = Traces.of(scan.facts(), HttpSecurityGrammar.GRAMMAR,
                    method(scan, "fixture.security.negated.NegatedSecurityConfig", "accounts"));
            List<Trace.Step<SecurityState, SecurityEffect>> paths = trace.steps().stream()
                    .filter(step -> step.effect().filter(ServletPath.class::isInstance).isPresent()).toList();
            assertThat(trace.resolvedPast()).isEmpty();
            if (fixture.bootMajor() != 2) {
                assertThat(paths).isEmpty();
                return;
            }
            assertThat(paths).hasSize(1);
            Trace.Step<SecurityState, SecurityEffect> path = paths.getFirst();
            assertThat(path.outcome()).isEqualTo(Outcome.RECOGNISED);
            assertThat(path.state()).isEqualTo("RULE");
            assertThat(trace.steps().get(path.receiver()).effect().orElseThrow().render()).isEqualTo("Match(MVC, [\"/reports/**\"])");

            List<TraceStep<SecurityEffect>> rows = TraceStep.rows(scan.scan(), HttpSecurityGrammar.GRAMMAR, trace);
            TraceStep<SecurityEffect> rule = rows.get(path.index() + 1);
            assertThat(rule.renderedEffect()).isEqualTo("Access(hasRole, [\"ANALYST\"])");
            assertThat(WebSecurityEffect.MATCHER.get(rule)).isEqualTo((long) path.receiver());
            assertThat(rows.get(path.receiver()).followers()).extracting(follower -> follower.effect().map(SecurityEffect::render).orElse(""))
                    .containsExactly("ServletPath(\"/app\")", "Access(hasRole, [\"ANALYST\"])");
            assertThat(HttpSecurityGrammar.SERVLET_PATH.get(rows.get(path.index()))).isEqualTo("/app");
        }
    }

    /**
     * not() negates the rule after it: authorizeRequests' AuthorizedUrl has it in 5.7 and 6.5, authorizeHttpRequests'
     * since 6.3. A negated rule is a Not wrapping its Access, so it is never among the Access effects, and the trace
     * reads the not() itself, so nothing is resolved past it.
     */
    @ParameterizedTest
    @FixtureSource
    void aNegatedRuleIsNeverAPlainOne(Fixture fixture) {
        try (FixtureScan scan = FixtureScan.of(fixture, true)) {
            Trace<SecurityState, SecurityEffect> trace = Traces.of(scan.facts(), HttpSecurityGrammar.GRAMMAR,
                    method(scan, "fixture.security.negated.NegatedSecurityConfig", "accounts"));
            List<String> expected = new ArrayList<>();
            if (fixture.bootMajor() == 2) {
                expected.addAll(List.of("SecurityMatcher(ANT, [\"/app/**\"])", "Authorize(EXPRESSIONS)", "Match(ANT, [\"/app/signup/**\"])",
                        "Not(Access(authenticated))", "Match(MVC, [\"/reports/**\"])", "ServletPath(\"/app\")", "Access(hasRole, [\"ANALYST\"])",
                        "Match(ANT, [\"/app/billing/**\"])", "Not(Access(hasRole, [\"TRIAL\"]))"));
            } else {
                expected.addAll(List.of("SecurityMatcher(REQUEST, [\"/accounts/**\"])", "Authorize(MANAGER)",
                        "Match(REQUEST, [\"/accounts/signup/**\"])", "Not(Access(authenticated))",
                        "Match(REQUEST, [\"/accounts/{username}/admin/**\"])", "Not(Access(hasVariable, [\"username\", fn Principal#getName]))",
                        "Match(REQUEST, [\"/accounts/{username}/**\"])", "Access(hasVariable, [\"username\", fn Principal#getName])",
                        "Match(REQUEST, [\"/accounts/billing/**\"])", "Not(Access(hasRole, [\"TRIAL\"]))"));
            }
            if (fixture.bootMajor() == 4) {
                expected.addAll(List.of("Match(REQUEST, [\"/accounts/audit/**\"])", "Access(hasAllRoles, [\"ADMIN\", \"AUDITOR\"])"));
            }
            expected.addAll(List.of("AnyRequest", "Access(authenticated)"));
            assertThat(rendered(trace)).containsExactlyElementsOf(expected);

            List<String> negatedRules = fixture.bootMajor() == 2 ? List.of("authenticated", "hasRole") : List.of("authenticated", "hasVariable", "hasRole");
            List<Not> negated = trace.effects().stream().filter(Not.class::isInstance).map(Not.class::cast).toList();
            assertThat(negated).extracting(not -> not.access().rule()).containsExactlyElementsOf(negatedRules);
            assertThat(negated.getLast().access().args()).containsExactly(Val.Const.of("TRIAL"));
            assertThat(trace.effects()).filteredOn(Access.class::isInstance).extracting(SecurityEffect::render)
                    .doesNotContain("Access(hasRole, [\"TRIAL\"])");

            // not() is read, with no effect of its own; so is not().hasVariable(..), whose equalTo(..) is the negated rule.
            List<Trace.Step<SecurityState, SecurityEffect>> nots = trace.steps().stream().filter(step -> step.method().equals("not")).toList();
            assertThat(nots).hasSize(negatedRules.size()).allSatisfy(not -> {
                assertThat(not.outcome()).isEqualTo(Outcome.RECOGNISED);
                assertThat(not.state()).isEqualTo("RULE");
                assertThat(not.effect()).isEmpty();
                Trace.Step<SecurityState, SecurityEffect> rule = trace.steps().get(not.index() + 1);
                if (rule.method().equals("hasVariable")) {
                    assertThat(rule.state()).isEqualTo("NEGATED");
                    assertThat(rule.effect()).isEmpty();
                    rule = trace.steps().get(rule.index() + 1);
                    assertThat(rule.state()).isEqualTo("NEGATED_VARIABLE");
                } else {
                    assertThat(rule.state()).isEqualTo("NEGATED");
                }
                assertThat(rule.outcome()).isEqualTo(Outcome.RECOGNISED);
                assertThat(rule.effect()).containsInstanceOf(Not.class);
            });
            assertThat(trace.resolvedPast().stream().flatMap(step -> step.skipped().stream()).map(Trace.Step::method)).doesNotContain("not");

            // Which AuthorizedUrl has not(), generation by generation (javap against Security 5.7.11, 6.5.11, 7.2.0).
            assertThat(present(scan, SpringSecurity.EXPRESSION_NOT)).isEqualTo(fixture.bootMajor() < 4);
            assertThat(present(scan, SpringSecurity.MANAGER_NOT)).isEqualTo(fixture.bootMajor() > 2);
        }
    }

    /**
     * A scan of {@code source} (one class, {@code probe.Probe}) compiled against the fixture's libraries, so the grammar
     * can be run on calls no fixture makes without adding fixture classes.
     */
    private static FixtureScan probe(Fixture fixture, Path dir, String source) throws IOException {
        Fixture.SourceSet main = fixture.main();
        Path file = Files.createDirectories(dir.resolve("src/probe")).resolve("Probe.java");
        Files.writeString(file, source);
        Path classes = Files.createDirectories(dir.resolve("classes"));
        String classpath = main.libraries().stream().map(library -> library.path().toString()).collect(Collectors.joining(File.pathSeparator));
        ByteArrayOutputStream errors = new ByteArrayOutputStream();
        int status = ToolProvider.getSystemJavaCompiler().run(null, null, errors, "-d", classes.toString(), "-classpath", classpath, "--release",
                Integer.toString(main.release()), "-g", "-parameters", "-proc:none", "-nowarn", file.toString());
        assertThat(status).as(errors.toString(StandardCharsets.UTF_8)).isZero();
        Inputs.Builder input = Inputs.builder().application(classes);
        main.libraries().forEach(library -> input.library(library.path()));
        return FixtureScan.of("probe-" + fixture.name(), input.librariesComplete(true).build());
    }

    private static Trace<SecurityState, SecurityEffect> probeTrace(FixtureScan scan, String method) {
        Tracer<SecurityState, SecurityEffect> tracer = new Tracer<>(HttpSecurityGrammar.GRAMMAR, scan.vocabulary(), scan.index(),
                SpringFlow.summaries(scan.scan()));
        return tracer.trace(method(scan, "probe.Probe", method));
    }

    private static <S extends Enum<S>, E extends Effect> List<String> lines(Trace<S, E> trace) {
        return trace.steps().stream().map(Trace.Step::render).toList();
    }

    /**
     * HttpSecurity's builder-level states keep their state only for a method declared to return the builder or
     * configurer: requiresChannel()'s registry and servletApi()'s configurer, which the grammar doesn't know, are opaque
     * (between HttpSecurity and a configurer) and not read as HttpSecurity. requiresChannel().anyRequest() is not a URL
     * rule. The Customizer forms return HttpSecurity, so they keep it.
     *
     * <p>Where an opaque value goes next:
     * <ul>
     *   <li>A call declared to return the type of a value it is nested in returns to that value (RETURNED, past the
     *       calls before it). frameOptions().sameOrigin() returns headers()' configurer, whose and() then closes to
     *       HttpSecurity, so csrf() is a configurer of HttpSecurity again (nesting alone lost it). The channel registry's
     *       and(), which the grammar doesn't know, is declared to return {@code H}, which the tracer binds to
     *       HttpSecurity from the generic signatures: it returns there.</li>
     *   <li>Otherwise nesting holds: servletApi().rolePrefix(..) returns servletApi()'s own configurer, not an enclosing
     *       value's type, so the value stays opaque, and servletApi()'s and() resolves it and returns to HttpSecurity,
     *       the scope it is nested in.</li>
     * </ul>
     */
    @ParameterizedTest
    @FixtureSource
    void unknownConfigurersAreNotReadAsHttpSecurity(Fixture fixture, @TempDir Path dir) throws IOException {
        boolean noArgConfigurers = fixture.bootMajor() < 4; // Security 7 removed them, and and()
        String source = """
                package probe;
                import org.springframework.security.config.annotation.web.builders.HttpSecurity;
                public class Probe {
                    public void customized(HttpSecurity http) throws Exception {
                        http.requiresChannel(channel -> channel.anyRequest().requiresSecure()).httpBasic(basic -> { });
                    }
                """ + (noArgConfigurers ? """
                    public void channel(HttpSecurity http) throws Exception {
                        http.requiresChannel().anyRequest().requiresSecure().and().httpBasic();
                    }
                    public void frames(HttpSecurity http) throws Exception {
                        http.headers().frameOptions().sameOrigin().and().csrf().disable();
                    }
                    public void jwt(HttpSecurity http) throws Exception {
                        http.oauth2ResourceServer().jwt().jwkSetUri("https://idp.example/jwks").and().and().csrf().disable();
                    }
                    public void servletApi(HttpSecurity http) throws Exception {
                        http.servletApi().rolePrefix("APP_").and().csrf().disable();
                    }
                """ : "") + "}\n";
        try (FixtureScan scan = probe(fixture, dir, source)) {
            assertThat(lines(probeTrace(scan, "customized"))).containsExactly(
                    "HTTP <- p0(http)",
                    "HTTP.requiresChannel(fn Probe#lambda$customized$0) (kept)",
                    // The kept call's lambda is searched; its parameter is opaque, and no candidate reads its calls.
                    "  HTTP|CONFIGURER.anyRequest() (opaque)",
                    "  HTTP|CONFIGURER.requiresSecure() (opaque)",
                    "HTTP.httpBasic(fn Probe#lambda$customized$1) => Authentication(HTTP_BASIC)");
            if (!noArgConfigurers) {
                return;
            }
            Trace<SecurityState, SecurityEffect> channel = probeTrace(scan, "channel");
            assertThat(lines(channel)).containsExactly(
                    "HTTP <- p0(http)",
                    "HTTP.requiresChannel() (opaque)",
                    "HTTP|CONFIGURER.anyRequest() (opaque)",
                    "HTTP|CONFIGURER.requiresSecure() (opaque)",
                    "HTTP|CONFIGURER.and() (returned past requiresChannel, anyRequest, requiresSecure)",
                    "HTTP.httpBasic() => Authentication(HTTP_BASIC)");
            assertThat(channel.effects()).extracting(SecurityEffect::render).containsExactly("Authentication(HTTP_BASIC)");

            Trace<SecurityState, SecurityEffect> servletApi = probeTrace(scan, "servletApi");
            assertThat(lines(servletApi)).containsExactly(
                    "HTTP <- p0(http)",
                    "HTTP.servletApi() (opaque)",
                    "HTTP|CONFIGURER.rolePrefix(\"APP_\") (opaque)",
                    "CONFIGURER.and() (resolved past servletApi, rolePrefix)",
                    "HTTP.csrf() => Configure(csrf)",
                    "CONFIGURER.disable() => Disable");
            assertThat(servletApi.resolvedPast()).extracting(Trace.Step::method).containsExactly("and");
            assertThat(servletApi.dropped()).isEmpty();

            Trace<SecurityState, SecurityEffect> frames = probeTrace(scan, "frames");
            assertThat(lines(frames)).containsExactly(
                    "HTTP <- p0(http)",
                    "HTTP.headers() => Configure(headers)",
                    "CONFIGURER.frameOptions() (opaque)",
                    "HTTP|CONFIGURER.sameOrigin() (returned past frameOptions)",
                    "CONFIGURER.and()",
                    "HTTP.csrf() => Configure(csrf)",
                    "CONFIGURER.disable() => Disable");
            assertThat(frames.effects()).extracting(SecurityEffect::render).containsExactly("Configure(headers)", "Configure(csrf)", "Disable");
            assertThat(frames.resolvedPast()).extracting(step -> step.outcome() + " " + step.method() + " past " + step.renderSkipped())
                    .containsExactly("RETURNED sameOrigin past frameOptions");

            // jwt() opens the token configurer, a configurer of its own: its and() returns oauth2ResourceServer()'s.
            assertThat(lines(probeTrace(scan, "jwt"))).containsExactly(
                    "HTTP <- p0(http)",
                    "HTTP.oauth2ResourceServer() => Authentication(OAUTH2_RESOURCE_SERVER)",
                    "CONFIGURER.jwt() => BearerToken(JWT)",
                    "CONFIGURER.jwkSetUri(\"https://idp.example/jwks\") => Setting(jwkSetUri, [\"https://idp.example/jwks\"])",
                    "CONFIGURER.and()",
                    "CONFIGURER.and()",
                    "HTTP.csrf() => Configure(csrf)",
                    "CONFIGURER.disable() => Disable");
        }
    }

    /**
     * Completeness per chain: a chain that read past calls the grammar doesn't recognise may be missing what they
     * configured, so it is partial, and only it. A call left opaque that nothing is called on afterwards loses nothing.
     * An exists restricted to one chain takes its completeness from that chain's.
     */
    @ParameterizedTest
    @FixtureSource
    void onlyAChainThatLostSomethingIsPartial(Fixture fixture, @TempDir Path dir) throws IOException {
        if (fixture.bootMajor() >= 4) {
            return; // Security 7 removed the no-argument configurers
        }
        String source = """
                package probe;
                import org.springframework.security.config.annotation.web.builders.HttpSecurity;
                public class Probe {
                    public void terminal(HttpSecurity http) throws Exception {
                        http.servletApi();
                    }
                    public void readPast(HttpSecurity http) throws Exception {
                        http.servletApi().rolePrefix("APP_").and().csrf();
                    }
                    public void plain(HttpSecurity http) throws Exception {
                        http.csrf().disable();
                    }
                }
                """;
        try (FixtureScan scan = probe(fixture, dir, source)) {
            assertThat(lines(probeTrace(scan, "terminal"))).containsExactly("HTTP <- p0(http)", "HTTP.servletApi() (opaque)");
            Rows<TraceStep<?>> rows = scan.relation(GrammarFacts.TRACE);
            java.util.function.Function<String, dev.crain.bjteprobe.core.Location> root = name -> rows.values().stream()
                    .filter(step -> step.method().name().equals(name)).findFirst().orElseThrow().root();
            assertThat(rows.completeness(root.apply("terminal"))).isEqualTo(Completeness.COMPLETE);
            assertThat(rows.completeness(root.apply("plain"))).isEqualTo(Completeness.COMPLETE);
            assertThat(rows.completeness(root.apply("readPast"))).isEqualTo(Completeness.PARTIAL);
            assertThat(rows.completeness()).isEqualTo(Completeness.PARTIAL);
            assertThat(rows.diagnostics()).extracting(Diagnostic::code).containsExactly("TRACE_READ_PAST");

            String query = """
                    with domain spring {
                        def configures(root: Location, what: String) = exists trace s where s.root == root and s.call == what
                        from trace c where c.outcome == "ROOT" select c.method, configures(c.root, "headers")
                    }
                    """;
            Queries.Ran ran = Queries.run("chains", query, scan.scan());
            assertThat(ran.results().getFirst().render().lines().filter(line -> line.startsWith("probe."))).containsExactly(
                    "probe.Probe#terminal(org.springframework.security.config.annotation.web.builders.HttpSecurity) | FALSE",
                    "probe.Probe#readPast(org.springframework.security.config.annotation.web.builders.HttpSecurity) | UNKNOWN  [partial]",
                    "probe.Probe#plain(org.springframework.security.config.annotation.web.builders.HttpSecurity) | FALSE");
        }
    }

    /**
     * A pattern or a rule's arguments passed as a constant array ({@code requestMatchers(ADMIN_PATHS)}, the tool
     * comparison's case) are what the class initialiser sets the array to, not the field's name. Where the code doesn't
     * fix the field (not final, set to something computed, an element written elsewhere), the effect keeps the field
     * read, {@code patterns} has no value, the step says why, and its chain is partial (TRACE_UNFIXED). A constant of its
     * own class ({@code HttpMethod.POST}) is still read by name.
     */
    @ParameterizedTest
    @FixtureSource
    void aConstantArrayIsReadForItsElements(Fixture fixture, @TempDir Path dir) throws IOException {
        String matchers = fixture.bootMajor() == 2 ? "antMatchers" : "requestMatchers"; // 5.7 has no requestMatchers(String...)
        String kind = fixture.bootMajor() == 2 ? "ANT" : "REQUEST";
        String source = """
                package probe;
                import org.springframework.http.HttpMethod;
                import org.springframework.security.config.annotation.web.builders.HttpSecurity;
                public class Probe {
                    static final String[] ADMIN_PATHS = {"/admin/**"};
                    static final String[] ROLES = {"ADMIN", "OPS"};
                    static final String[] RESET = {"/reset/**"};
                    static String[] OPEN = {"/open/**"};
                    static final String[] COMPUTED = {System.getProperty("path")};
                    static final String HOME = System.getProperty("home");
                    static void reset() {
                        RESET[0] = "/elsewhere/**";
                    }
                    public void fixed(HttpSecurity http) throws Exception {
                        http.authorizeHttpRequests(auth -> auth.MATCHERS(ADMIN_PATHS).hasRole("ADMIN")
                                .MATCHERS(HttpMethod.POST, ADMIN_PATHS).hasAnyRole(ROLES));
                    }
                    public void unfixed(HttpSecurity http) throws Exception {
                        http.authorizeHttpRequests(auth -> auth.MATCHERS(RESET).permitAll().MATCHERS(OPEN).denyAll()
                                .MATCHERS(COMPUTED).authenticated().MATCHERS(HOME).permitAll());
                    }
                }
                """.replace("MATCHERS", matchers);
        try (FixtureScan scan = probe(fixture, dir, source)) {
            assertThat(lines(probeTrace(scan, "fixed"))).containsExactly(
                    "HTTP <- p0(http)",
                    "HTTP.authorizeHttpRequests(fn Probe#lambda$fixed$0) => Authorize(MANAGER)",
                    "  URLS." + matchers + "(Probe.ADMIN_PATHS) => Match(" + kind + ", [\"/admin/**\"])",
                    "  RULE.hasRole(\"ADMIN\") => Access(hasRole, [\"ADMIN\"])",
                    "  URLS." + matchers + "(HttpMethod.POST, Probe.ADMIN_PATHS) => Match(" + kind + ", HttpMethod.POST, [\"/admin/**\"])",
                    "  RULE.hasAnyRole(Probe.ROLES) => Access(hasAnyRole, [\"ADMIN\", \"OPS\"])");
            Trace<SecurityState, SecurityEffect> unfixed = probeTrace(scan, "unfixed");
            assertThat(lines(unfixed)).containsExactly(
                    "HTTP <- p0(http)",
                    "HTTP.authorizeHttpRequests(fn Probe#lambda$unfixed$0) => Authorize(MANAGER)",
                    "  URLS." + matchers + "(Probe.RESET) => Match(" + kind + ", [Probe.RESET]) (Probe.RESET not fixed: Probe#reset stores into its elements)",
                    "  RULE.permitAll() => Access(permitAll)",
                    "  URLS." + matchers + "(Probe.OPEN) => Match(" + kind + ", [Probe.OPEN]) (Probe.OPEN not fixed: it isn't static final, so other "
                            + "code may set it)",
                    "  RULE.denyAll() => Access(denyAll)",
                    "  URLS." + matchers + "(Probe.COMPUTED) => Match(" + kind + ", [Probe.COMPUTED]) (Probe.COMPUTED not fixed: its class "
                            + "initialiser sets it to String[]{0: System#getProperty(\"path\")}, which isn't made of constants)",
                    "  RULE.authenticated() => Access(authenticated)",
                    "  URLS." + matchers + "(String[]{0: Probe.HOME}) => Match(" + kind + ", [Probe.HOME]) (Probe.HOME not fixed: its class "
                            + "initialiser sets it to System#getProperty(\"home\"), which isn't made of constants)",
                    "  RULE.permitAll() => Access(permitAll)");
            assertThat(unfixed.partialChains()).containsOnlyKeys(0);

            // In text: the fixed chain's patterns and rule arguments, and no value (UNKNOWN) where the code doesn't fix them,
            // in a chain that is partial and says why.
            String query = """
                    with domain spring {
                        from trace s where s.grammar == "httpSecurity" and (s.kind == "Match" or s.kind == "Access")
                        select s.method, s.patterns, s.httpMethod, s.ruleArgs
                    }
                    """;
            String rendered = Queries.run("patterns", query, scan.scan()).results().getFirst().render();
            String fixed = "probe.Probe#fixed(org.springframework.security.config.annotation.web.builders.HttpSecurity) | ";
            String open = "probe.Probe#unfixed(org.springframework.security.config.annotation.web.builders.HttpSecurity) | ";
            assertThat(rendered.lines().filter(line -> line.startsWith("probe."))).containsExactly(
                    fixed + "[\"/admin/**\"] | UNKNOWN | UNKNOWN",
                    fixed + "UNKNOWN | UNKNOWN | [\"ADMIN\"]",
                    fixed + "[\"/admin/**\"] | \"POST\" | UNKNOWN",
                    fixed + "UNKNOWN | UNKNOWN | [\"ADMIN\", \"OPS\"]",
                    open + "UNKNOWN | UNKNOWN | UNKNOWN", open + "UNKNOWN | UNKNOWN | []",
                    open + "UNKNOWN | UNKNOWN | UNKNOWN", open + "UNKNOWN | UNKNOWN | []",
                    open + "UNKNOWN | UNKNOWN | UNKNOWN", open + "UNKNOWN | UNKNOWN | []",
                    open + "UNKNOWN | UNKNOWN | UNKNOWN", open + "UNKNOWN | UNKNOWN | []");
            assertThat(rendered).contains("-- 12 rows, partial: ", "    because Probe.RESET not fixed: Probe#reset stores into its elements @ ",
                    "diagnostic WARNING TRACE_UNFIXED: httpSecurity: URLS." + matchers + " is given a value the code doesn't fix (Probe.RESET not fixed: ");

            // Per chain: the fixed chain has an /admin/** rule; whether the unfixed one has is UNKNOWN,
            // because of the values the code doesn't fix (the steps' evidence), in a partial result.
            String admin = """
                    with domain spring {
                        def adminRule(root: Location) = exists trace s
                            where s.root == root and s.grammar == "httpSecurity" and s.kind == "Match" and s.patterns[0] == "/admin/**"
                        from trace c where c.grammar == "httpSecurity" and c.outcome == "ROOT" select c.method, adminRule(c.root)
                    }
                    """;
            List<String> answer = Queries.run("admin", admin, scan.scan()).results().getFirst().render().lines().toList();
            assertThat(answer).contains("-- 2 rows, partial: c.method | adminRule(c.root)", fixed + "TRUE", open + "UNKNOWN");
            assertThat(answer.get(answer.indexOf(open + "UNKNOWN") + 1)).startsWith("    because Probe.RESET not fixed: Probe#reset stores into its elements @ ");
            Rows<TraceStep<?>> rows = scan.relation(GrammarFacts.TRACE);
            assertThat(rows.diagnostics()).filteredOn(diagnostic -> diagnostic.code().equals("TRACE_UNFIXED")).extracting(Diagnostic::message)
                    .hasSize(4).allMatch(message -> message.startsWith("httpSecurity: URLS." + matchers + " is given a value the code doesn't fix (Probe."));
            // A warning, as TRACE_DROPPED and TRACE_CUT are: what the step configures isn't known.
            assertThat(rows.diagnostics()).filteredOn(diagnostic -> diagnostic.code().equals("TRACE_UNFIXED")).extracting(Diagnostic::severity)
                    .containsOnly(Diagnostic.Severity.WARNING);
            assertThat(rows.facts()).filteredOn(row -> row.value().text().contains("Probe.RESET not fixed")).singleElement()
                    .satisfies(row -> assertThat(row.evidence()).extracting(evidence -> evidence.fact())
                            .containsExactly("Probe.RESET not fixed: Probe#reset stores into its elements"));
        }
    }

    /**
     * A constant array is fixed only if every use of it reads it (an allow-list, not a list of known writes): an
     * element load or its length, a call the grammar models, a JDK method that only reads, or an application method or
     * lambda whose code only reads the parameter. A helper that passes it on to requestMatchers only reads it. Anything
     * else may change it, and the reason names the use: a helper writing into its parameter, {@code toArray(arr)},
     * {@code Collections.reverse(Arrays.asList(arr))} (a view of the array), storing it in another field, returning it,
     * a helper whose lambda captures it and writes into it, and helpers that pass it round a cycle (which the check
     * can't finish, so it counts as unfixed).
     */
    @ParameterizedTest
    @FixtureSource
    void aConstantArrayIsFixedOnlyIfEveryUseReadsIt(Fixture fixture, @TempDir Path dir) throws IOException {
        String matchers = fixture.bootMajor() == 2 ? "antMatchers" : "requestMatchers";
        String kind = fixture.bootMajor() == 2 ? "ANT" : "REQUEST";
        String source = """
                package probe;
                import java.util.Arrays;
                import java.util.Collections;
                import java.util.List;
                import org.springframework.security.config.annotation.web.builders.HttpSecurity;
                public class Probe {
                    static final String[] READ = {"/read/**"};
                    static final String[] SCRIBBLED = {"/scribbled/**"};
                    static final String[] FILLED = {"/filled/**"};
                    static final String[] REVERSED = {"/reversed/**", "/other/**"};
                    static final String[] KEPT = {"/kept/**"};
                    static final String[] GIVEN = {"/given/**"};
                    static final String[] CAPTURED = {"/captured/**"};
                    static final String[] LOOPED = {"/looped/**"};
                    static String[] copy;
                    static void ping(String[] paths, int n) {
                        if (n > 0) {
                            pong(paths, n - 1);
                        }
                    }
                    static void pong(String[] paths, int n) {
                        if (n > 0) {
                            ping(paths, n - 1);
                        }
                    }
                    static void start() {
                        ping(LOOPED, 2);
                    }
                    static void scribble(String[] paths) {
                        paths[0] = "/elsewhere/**";
                    }
                    static void touch() {
                        scribble(SCRIBBLED);
                    }
                    static void fill(List<String> list) {
                        list.toArray(FILLED);
                    }
                    static void reverse() {
                        Collections.reverse(Arrays.asList(REVERSED));
                    }
                    static void keep() {
                        copy = KEPT;
                    }
                    static String[] given() {
                        return GIVEN;
                    }
                    static String joined() {
                        return String.join(",", READ) + READ.length + READ[0] + Arrays.toString(Arrays.copyOf(READ, 1));
                    }
                    public void helped(HttpSecurity http) throws Exception {
                        configure(http, READ);
                    }
                    private static void configure(HttpSecurity http, String[] paths) throws Exception {
                        http.authorizeHttpRequests(auth -> auth.MATCHERS(paths).hasRole("ADMIN"));
                    }
                    public void badlyHelped(HttpSecurity http) throws Exception {
                        configureBadly(http, CAPTURED);
                    }
                    private static void configureBadly(HttpSecurity http, String[] paths) throws Exception {
                        http.authorizeHttpRequests(auth -> {
                            paths[0] = "/elsewhere/**";
                            auth.MATCHERS(paths).permitAll();
                        });
                    }
                    public void direct(HttpSecurity http) throws Exception {
                        http.authorizeHttpRequests(auth -> auth.MATCHERS(READ).permitAll().MATCHERS(SCRIBBLED).permitAll()
                                .MATCHERS(FILLED).permitAll().MATCHERS(REVERSED).permitAll().MATCHERS(KEPT).permitAll()
                                .MATCHERS(GIVEN).permitAll().MATCHERS(CAPTURED).permitAll().MATCHERS(LOOPED).permitAll());
                    }
                }
                """.replace("MATCHERS", matchers);
        try (FixtureScan scan = probe(fixture, dir, source)) {
            Trace<SecurityState, SecurityEffect> direct = probeTrace(scan, "direct");
            assertThat(unnumbered(direct)).containsExactly(
                    "HTTP <- p0(http)",
                    "HTTP.authorizeHttpRequests(fn Probe#lambda$direct) => Authorize(MANAGER)",
                    "  URLS." + matchers + "(Probe.READ) => Match(" + kind + ", [\"/read/**\"])",
                    "  RULE.permitAll() => Access(permitAll)",
                    "  URLS." + matchers + "(Probe.SCRIBBLED) => Match(" + kind + ", [Probe.SCRIBBLED]) (Probe.SCRIBBLED not fixed: Probe#touch "
                            + "passes it to Probe#scribble(String[]), which stores into its elements)",
                    "  RULE.permitAll() => Access(permitAll)",
                    "  URLS." + matchers + "(Probe.FILLED) => Match(" + kind + ", [Probe.FILLED]) (Probe.FILLED not fixed: Probe#fill passes it "
                            + "to List#toArray(Object[]), which may write into it)",
                    "  RULE.permitAll() => Access(permitAll)",
                    "  URLS." + matchers + "(Probe.REVERSED) => Match(" + kind + ", [Probe.REVERSED]) (Probe.REVERSED not fixed: Probe#reverse "
                            + "passes it to Arrays#asList(Object[]), which may write into it)",
                    "  RULE.permitAll() => Access(permitAll)",
                    "  URLS." + matchers + "(Probe.KEPT) => Match(" + kind + ", [Probe.KEPT]) (Probe.KEPT not fixed: Probe#keep stores it in "
                            + "Probe.copy)",
                    "  RULE.permitAll() => Access(permitAll)",
                    "  URLS." + matchers + "(Probe.GIVEN) => Match(" + kind + ", [Probe.GIVEN]) (Probe.GIVEN not fixed: Probe#given returns it)",
                    "  RULE.permitAll() => Access(permitAll)",
                    "  URLS." + matchers + "(Probe.CAPTURED) => Match(" + kind + ", [Probe.CAPTURED]) (Probe.CAPTURED not fixed: Probe#badlyHelped "
                            + "passes it to Probe#configureBadly(HttpSecurity, String[]), which captures it in "
                            + "Probe#lambda$configureBadly(String[], AuthorizationManagerRequestMatcherRegistry), which stores into its elements)",
                    "  RULE.permitAll() => Access(permitAll)",
                    "  URLS." + matchers + "(Probe.LOOPED) => Match(" + kind + ", [Probe.LOOPED]) (Probe.LOOPED not fixed: Probe#start passes it "
                            + "to Probe#ping(String[], int), which passes it to Probe#pong(String[], int), which passes it to Probe#ping(String[], int), "
                            + "which is part of a cycle of calls passing it on)",
                    "  RULE.permitAll() => Access(permitAll)");
            assertThat(direct.partialChains()).containsOnlyKeys(0);
            // Given to a helper, the parameter is what the caller passed: READ, fixed; CAPTURED, which the helper's own
            // lambda writes into, not fixed.
            assertThat(unnumbered(Traces.of(scan.facts(), HttpSecurityGrammar.GRAMMAR, method(scan, "probe.Probe", "helped"))))
                    .contains("    URLS." + matchers + "(p0(paths)) => Match(" + kind + ", [\"/read/**\"])");
            assertThat(unnumbered(Traces.of(scan.facts(), HttpSecurityGrammar.GRAMMAR, method(scan, "probe.Probe", "badlyHelped"))))
                    .contains("    URLS." + matchers + "(p0(paths)) => Match(" + kind + ", [p0(paths)]) (p0(paths) not fixed: Probe#badlyHelped passes "
                            + "Probe.CAPTURED, and Probe.CAPTURED not fixed: Probe#badlyHelped passes it to Probe#configureBadly(HttpSecurity, String[]), "
                            + "which captures it in Probe#lambda$configureBadly(String[], AuthorizationManagerRequestMatcherRegistry), which stores into "
                            + "its elements)");
            Rows<TraceStep<?>> rows = scan.relation(GrammarFacts.TRACE);
            // direct's seven, and badlyHelped's.
            assertThat(rows.diagnostics()).filteredOn(diagnostic -> diagnostic.code().equals("TRACE_UNFIXED")).hasSize(8);
        }
    }

    /**
     * A helper in the scanned code that is given the builder is traced as part of its caller's chain, in call order,
     * even when it is the first thing done with the builder (the tool comparison's {@code ActuatorSecurity}: the bean
     * returns {@code configure(http).build()}), and what it returns goes on in that chain. A helper called only from
     * such callers is not a root of its own; two beans calling one helper each have its steps. A caller that isn't a
     * bean is a chain like any other: the tracer doesn't know beans. Past the nesting bound the helper is cut, and the
     * chain is partial.
     */
    @ParameterizedTest
    @FixtureSource
    void aHelperGivenTheBuilderIsPartOfItsCallersChain(Fixture fixture, @TempDir Path dir) throws IOException {
        boolean five = fixture.bootMajor() == 2; // 5.7: antMatcher(..) and antMatchers(..), not securityMatcher and requestMatchers
        String chainMatcher = five ? "antMatcher" : "securityMatcher";
        String matchers = five ? "antMatchers" : "requestMatchers";
        String source = """
                package probe;
                import org.springframework.context.annotation.Bean;
                import org.springframework.context.annotation.ComponentScan;
                import org.springframework.context.annotation.Configuration;
                import org.springframework.core.Ordered;
                import org.springframework.core.annotation.Order;
                import org.springframework.security.config.annotation.web.builders.HttpSecurity;
                import org.springframework.security.web.SecurityFilterChain;
                @Configuration
                @ComponentScan
                public class Probe {
                    @Bean
                    @Order(Ordered.HIGHEST_PRECEDENCE)
                    SecurityFilterChain actuator(HttpSecurity http) throws Exception {
                        return configure(http).build();
                    }
                    @Bean
                    SecurityFilterChain ops(HttpSecurity http) throws Exception {
                        http.csrf(csrf -> csrf.disable());
                        configure(http);
                        return http.build();
                    }
                    private static HttpSecurity configure(HttpSecurity http) throws Exception {
                        return http.CHAIN("/actuator/**")
                                .authorizeHttpRequests(auth -> auth.MATCHERS("/actuator/health").permitAll().anyRequest().hasRole("OPS"));
                    }
                    public void setup(HttpSecurity http) throws Exception {
                        basic(http);
                    }
                    private static void basic(HttpSecurity http) throws Exception {
                        http.httpBasic(basic -> { });
                    }
                }
                """.replace("CHAIN", chainMatcher).replace("MATCHERS", matchers);
        String kind = five ? "ANT" : "REQUEST";
        String chainKind = five ? "ANT" : "REQUEST";
        String chainArg = five ? "\"/actuator/**\"" : "String[]{0: \"/actuator/**\"}";
        String matchArg = five ? "String[]{0: \"/actuator/health\"}" : "String[]{0: \"/actuator/health\"}";
        List<String> configure = List.of(
                "  HTTP." + chainMatcher + "(" + chainArg + ") => SecurityMatcher(" + chainKind + ", [\"/actuator/**\"])",
                "  HTTP.authorizeHttpRequests(fn Probe#lambda$configure) => Authorize(MANAGER)",
                "    URLS." + matchers + "(" + matchArg + ") => Match(" + kind + ", [\"/actuator/health\"])",
                "    RULE.permitAll() => Access(permitAll)",
                "    URLS.anyRequest() => AnyRequest",
                "    RULE.hasRole(\"OPS\") => Access(hasRole, [\"OPS\"])");
        try (FixtureScan scan = probe(fixture, dir, source)) {
            List<Trace<SecurityState, SecurityEffect>> traces = Traces.security(scan.facts());
            assertThat(traces).extracting(trace -> trace.method().name()).containsExactlyInAnyOrder("actuator", "ops", "setup");

            List<String> actuator = new ArrayList<>(List.of("HTTP <- p0(http)"));
            actuator.addAll(configure);
            actuator.add("HTTP.build()");
            Trace<SecurityState, SecurityEffect> bean = Traces.of(scan.facts(), HttpSecurityGrammar.GRAMMAR, method(scan, "probe.Probe", "actuator"));
            assertThat(unnumbered(bean)).containsExactlyElementsOf(actuator);
            assertThat(bean.steps()).extracting(Trace.Step::root).containsOnly(0);
            assertThat(bean.partialChains()).isEmpty();

            List<String> ops = new ArrayList<>(List.of("HTTP <- p0(http)", "HTTP.csrf(fn Probe#lambda$ops) => Configure(csrf)",
                    "  CONFIGURER.disable() => Disable"));
            ops.addAll(configure);
            ops.add("HTTP.build()");
            assertThat(unnumbered(Traces.of(scan.facts(), HttpSecurityGrammar.GRAMMAR, method(scan, "probe.Probe", "ops")))).containsExactlyElementsOf(ops);

            assertThat(unnumbered(Traces.of(scan.facts(), HttpSecurityGrammar.GRAMMAR, method(scan, "probe.Probe", "setup")))).containsExactly(
                    "HTTP <- p0(http)",
                    "  HTTP.httpBasic(fn Probe#lambda$basic) => Authentication(HTTP_BASIC)");

            // "The rules of the chain the actuator bean builds" is one join on the bean's method.
            String rules = """
                    with domain spring {
                        from bean b, b.beanMethod m, trace s
                        where s.grammar == "httpSecurity" and s.method == m and s.kind == "Access"
                        select b.name, s.rule, s.ruleArgs
                    }
                    """;
            assertThat(Queries.run("rules", rules, scan.scan()).results().getFirst().render().lines().dropWhile(line -> !line.startsWith("-- ")))
                    .containsExactly("-- 4 rows, complete: b.name | s.rule | s.ruleArgs",
                            "\"actuator\" | \"permitAll\" | []", "\"actuator\" | \"hasRole\" | [\"OPS\"]",
                            "\"ops\" | \"permitAll\" | []", "\"ops\" | \"hasRole\" | [\"OPS\"]");

            // Past the nesting bound the helper isn't followed: the chain says where it stopped, and is partial.
            Tracer<SecurityState, SecurityEffect> shallow = new Tracer<>(HttpSecurityGrammar.GRAMMAR, scan.vocabulary(), scan.index(),
                    SpringFlow.summaries(scan.scan()), 0);
            Trace<SecurityState, SecurityEffect> cut = shallow.trace(method(scan, "probe.Probe", "actuator"));
            assertThat(lines(cut)).startsWith("HTTP <- p0(http)", "  HTTP.configure(p0(http)) (cut)");
            assertThat(cut.partialChains()).containsOnlyKeys(0);
        }
    }

    /**
     * A helper given the builder reads its parameters from the argument its caller passed at that call, through nested
     * helpers and the lambdas that capture them (for example, {@code admin} passes {@code new
     * String[]{"/admin/**"}} to {@code configure(http, paths)}, whose lambda calls {@code requestMatchers(paths)}).
     * Fixed: a literal, an array of constants, a fixed static constant, and a parameter fixed further up; each bean
     * calling the helper has its own values. Not fixed: a bean method's injected parameter, a value computed at run time,
     * a static field the code doesn't fix, and an array a helper writes into; the argument stays the parameter, the step
     * says why, the attribute has no value, and the chain is partial (TRACE_UNFIXED). An object-valued parameter (a
     * filter) stays a reference and makes nothing partial.
     */
    @ParameterizedTest
    @FixtureSource
    void aHelpersParameterIsReadFromItsCaller(Fixture fixture, @TempDir Path dir) throws IOException {
        boolean five = fixture.bootMajor() == 2; // 5.7: antMatchers(..), not requestMatchers
        String matchers = five ? "antMatchers" : "requestMatchers";
        String kind = five ? "ANT" : "REQUEST";
        String source = """
                package probe;
                import org.springframework.beans.factory.annotation.Value;
                import org.springframework.context.annotation.Bean;
                import org.springframework.context.annotation.ComponentScan;
                import org.springframework.context.annotation.Configuration;
                import org.springframework.security.config.annotation.web.builders.HttpSecurity;
                import org.springframework.security.web.SecurityFilterChain;
                import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
                import org.springframework.web.filter.CorsFilter;
                @Configuration
                @ComponentScan
                public class Probe {
                    static final String[] OPS_PATHS = {"/ops/**"};
                    static String[] OPEN = {"/open/**"};
                    @Bean
                    SecurityFilterChain admin(HttpSecurity http) throws Exception {
                        return configure(http, new String[]{"/admin/**"}, "ADMIN").build();
                    }
                    @Bean
                    SecurityFilterChain ops(HttpSecurity http) throws Exception {
                        return configure(http, OPS_PATHS, "OPS").build();
                    }
                    @Bean
                    SecurityFilterChain api(HttpSecurity http, @Value("${api.path}") String path) throws Exception {
                        return configure(http, new String[]{path}, "API").build();
                    }
                    @Bean
                    SecurityFilterChain computed(HttpSecurity http) throws Exception {
                        return configure(http, new String[]{System.getProperty("path")}, "COMPUTED").build();
                    }
                    @Bean
                    SecurityFilterChain open(HttpSecurity http) throws Exception {
                        return configure(http, OPEN, "OPEN").build();
                    }
                    @Bean
                    SecurityFilterChain nested(HttpSecurity http) throws Exception {
                        return outer(http, "/nested/**", "NESTED").build();
                    }
                    @Bean
                    SecurityFilterChain written(HttpSecurity http) throws Exception {
                        return scribbling(http, new String[]{"/written/**"}).build();
                    }
                    @Bean
                    SecurityFilterChain filtered(HttpSecurity http, CorsFilter filter) throws Exception {
                        return withFilter(http, filter).build();
                    }
                    private static HttpSecurity outer(HttpSecurity http, String path, String role) throws Exception {
                        return configure(http, new String[]{path, "/more/**"}, role);
                    }
                    private static HttpSecurity configure(HttpSecurity http, String[] paths, String role) throws Exception {
                        return http.authorizeHttpRequests(auth -> auth.MATCHERS(paths).hasRole(role));
                    }
                    private static HttpSecurity scribbling(HttpSecurity http, String[] paths) throws Exception {
                        paths[0] = "/elsewhere/**";
                        return http.authorizeHttpRequests(auth -> auth.MATCHERS(paths).permitAll());
                    }
                    private static HttpSecurity withFilter(HttpSecurity http, CorsFilter filter) {
                        return http.addFilterBefore(filter, UsernamePasswordAuthenticationFilter.class);
                    }
                }
                """.replace("MATCHERS", matchers);
        try (FixtureScan scan = probe(fixture, dir, source)) {
            List<Trace<SecurityState, SecurityEffect>> traces = Traces.security(scan.facts());
            assertThat(traces).extracting(trace -> trace.method().name())
                    .containsExactlyInAnyOrder("admin", "ops", "api", "computed", "open", "nested", "written", "filtered");
            java.util.function.Function<String, Trace<SecurityState, SecurityEffect>> of = name -> Traces.of(scan.facts(), HttpSecurityGrammar.GRAMMAR,
                    method(scan, "probe.Probe", name));

            // The array admin builds is what configure's lambda reads, complete.
            Trace<SecurityState, SecurityEffect> admin = of.apply("admin");
            assertThat(unnumbered(admin)).containsExactly(
                    "HTTP <- p0(http)",
                    "  HTTP.authorizeHttpRequests(fn Probe#lambda$configure(p1(paths), p2(role))) => Authorize(MANAGER)",
                    "    URLS." + matchers + "(p0(paths)) => Match(" + kind + ", [\"/admin/**\"])",
                    "    RULE.hasRole(p1(role)) => Access(hasRole, [\"ADMIN\"])",
                    "HTTP.build()");
            assertThat(admin.partialChains()).isEmpty();
            // ops calls the same helper with a fixed static constant, and has its own values.
            assertThat(unnumbered(of.apply("ops"))).contains(
                    "    URLS." + matchers + "(p0(paths)) => Match(" + kind + ", [\"/ops/**\"])",
                    "    RULE.hasRole(p1(role)) => Access(hasRole, [\"OPS\"])");
            assertThat(of.apply("ops").partialChains()).isEmpty();
            // Through a nested helper, two levels down: the literals nested passes outer, and the array outer builds of them.
            assertThat(unnumbered(of.apply("nested"))).containsExactly(
                    "HTTP <- p0(http)",
                    "    HTTP.authorizeHttpRequests(fn Probe#lambda$configure(p1(paths), p2(role))) => Authorize(MANAGER)",
                    "      URLS." + matchers + "(p0(paths)) => Match(" + kind + ", [\"/nested/**\", \"/more/**\"])",
                    "      RULE.hasRole(p1(role)) => Access(hasRole, [\"NESTED\"])",
                    "HTTP.build()");
            assertThat(of.apply("nested").partialChains()).isEmpty();

            // Not fixed: the parameter stays, the step says why, and the chain is partial.
            assertThat(unnumbered(of.apply("api"))).contains(
                    "    URLS." + matchers + "(p0(paths)) => Match(" + kind + ", [p0(paths)]) (p0(paths) not fixed: Probe#api passes String[]{0: p1(path)}, "
                            + "and p1(path) not fixed: it is Probe#api's parameter p1(path), which its caller passes)",
                    "    RULE.hasRole(p1(role)) => Access(hasRole, [\"API\"])");
            assertThat(unnumbered(of.apply("computed"))).contains(
                    "    URLS." + matchers + "(p0(paths)) => Match(" + kind + ", [p0(paths)]) (p0(paths) not fixed: Probe#computed passes "
                            + "String[]{0: System#getProperty(\"path\")}, which isn't made of constants)");
            assertThat(unnumbered(of.apply("open"))).contains(
                    "    URLS." + matchers + "(p0(paths)) => Match(" + kind + ", [p0(paths)]) (p0(paths) not fixed: Probe#open passes Probe.OPEN, "
                            + "and Probe.OPEN not fixed: it isn't static final, so other code may set it)");
            assertThat(unnumbered(of.apply("written"))).contains(
                    "    URLS." + matchers + "(p0(paths)) => Match(" + kind + ", [p0(paths)]) (p0(paths) not fixed: Probe#written passes it to "
                            + "Probe#scribbling(HttpSecurity, String[]), which stores into its elements)");
            for (String name : List.of("api", "computed", "open", "written")) {
                assertThat(of.apply(name).partialChains()).as(name).containsOnlyKeys(0);
            }
            // An object-valued parameter stays a reference, and makes nothing partial.
            Trace<SecurityState, SecurityEffect> filtered = of.apply("filtered");
            assertThat(unnumbered(filtered)).contains("  HTTP.addFilterBefore(p1(filter), UsernamePasswordAuthenticationFilter.class) "
                    + "=> AddFilter(BEFORE, p1(filter), UsernamePasswordAuthenticationFilter.class)");
            assertThat(filtered.partialChains()).isEmpty();

            // In text: each bean's patterns and role, UNKNOWN where the code doesn't fix them; partial chains only there.
            String query = """
                    with domain spring {
                        from bean b, b.beanMethod m, trace s
                        where s.grammar == "httpSecurity" and s.method == m and (s.kind == "Match" or s.kind == "Access")
                        select b.name, s.kind, s.patterns, s.ruleArgs
                    }
                    """;
            String rendered = Queries.run("helpers", query, scan.scan()).results().getFirst().render();
            assertThat(rendered.lines().filter(line -> line.startsWith("\""))).containsExactlyInAnyOrder(
                    "\"admin\" | \"Match\" | [\"/admin/**\"] | UNKNOWN", "\"admin\" | \"Access\" | UNKNOWN | [\"ADMIN\"]",
                    "\"ops\" | \"Match\" | [\"/ops/**\"] | UNKNOWN", "\"ops\" | \"Access\" | UNKNOWN | [\"OPS\"]",
                    "\"api\" | \"Match\" | UNKNOWN | UNKNOWN", "\"api\" | \"Access\" | UNKNOWN | [\"API\"]",
                    "\"computed\" | \"Match\" | UNKNOWN | UNKNOWN", "\"computed\" | \"Access\" | UNKNOWN | [\"COMPUTED\"]",
                    "\"open\" | \"Match\" | UNKNOWN | UNKNOWN", "\"open\" | \"Access\" | UNKNOWN | [\"OPEN\"]",
                    "\"nested\" | \"Match\" | [\"/nested/**\", \"/more/**\"] | UNKNOWN", "\"nested\" | \"Access\" | UNKNOWN | [\"NESTED\"]",
                    "\"written\" | \"Match\" | UNKNOWN | UNKNOWN", "\"written\" | \"Access\" | UNKNOWN | []");
            Rows<TraceStep<?>> rows = scan.relation(GrammarFacts.TRACE);
            java.util.function.Function<String, dev.crain.bjteprobe.core.Location> root = name -> rows.values().stream()
                    .filter(step -> step.method().name().equals(name)).findFirst().orElseThrow().root();
            for (String name : List.of("admin", "ops", "nested", "filtered")) {
                assertThat(rows.completeness(root.apply(name))).as(name).isEqualTo(Completeness.COMPLETE);
            }
            for (String name : List.of("api", "computed", "open", "written")) {
                assertThat(rows.completeness(root.apply(name))).as(name).isEqualTo(Completeness.PARTIAL);
            }
            assertThat(rows.diagnostics()).filteredOn(diagnostic -> diagnostic.code().equals("TRACE_UNFIXED"))
                    .extracting(diagnostic -> diagnostic.severity() + " " + diagnostic.message().substring(0, diagnostic.message().indexOf(" not fixed")))
                    .containsExactlyInAnyOrder("WARNING httpSecurity: URLS." + matchers + " is given a value the code doesn't fix (p0(paths)",
                            "WARNING httpSecurity: URLS." + matchers + " is given a value the code doesn't fix (p0(paths)",
                            "WARNING httpSecurity: URLS." + matchers + " is given a value the code doesn't fix (p0(paths)",
                            "WARNING httpSecurity: URLS." + matchers + " is given a value the code doesn't fix (p0(paths)");
        }
    }

    /**
     * A value the code doesn't fix is reported only where an attribute the grammar exposes reads it. A URI variable the
     * template keeps as {@code {id}} is held by the effect but read by no attribute: {@code url} is the template, the
     * step has no note and the chain is complete. A URL built from it is read by {@code url}, which has no value: the
     * step says why, the chain is partial, TRACE_UNFIXED. So is one built on two branches, where {@code url} would have
     * no value whatever the id: it still reads the id. And a pattern given a bean method's own parameter is read by
     * {@code patterns}.
     */
    @ParameterizedTest
    @FixtureSource
    void anUnfixedValueIsReportedOnlyWhereAnAttributeReadsIt(Fixture fixture, @TempDir Path dir) throws IOException {
        String matchers = fixture.bootMajor() == 2 ? "antMatchers" : "requestMatchers";
        String kind = fixture.bootMajor() == 2 ? "ANT" : "REQUEST";
        String source = """
                package probe;
                import org.springframework.security.config.annotation.web.builders.HttpSecurity;
                import org.springframework.web.client.RestTemplate;
                public class Probe {
                    private final RestTemplate rest;
                    public Probe(RestTemplate rest) {
                        this.rest = rest;
                    }
                    public String template(String id) {
                        return rest.getForObject("/users/{id}", String.class, id);
                    }
                    public String built(String id) {
                        return rest.getForObject("/users/" + id, String.class);
                    }
                    public String branched(String id, boolean internal) {
                        String host = internal ? "http://a" : "http://b";
                        return rest.getForObject(host + "/users/" + id, String.class);
                    }
                    public void secured(HttpSecurity http, String path) throws Exception {
                        http.authorizeHttpRequests(auth -> auth.MATCHERS(path).permitAll());
                    }
                }
                """.replace("MATCHERS", matchers);
        try (FixtureScan scan = probe(fixture, dir, source)) {
            Tracer<ClientState, ClientEffect> clients = new Tracer<>(HttpClientGrammar.GRAMMAR, scan.vocabulary(), scan.index(),
                    SpringFlow.summaries(scan.scan()));
            java.util.function.Function<String, Trace<ClientState, ClientEffect>> of = name -> clients.trace(method(scan, "probe.Probe", name));

            Trace<ClientState, ClientEffect> template = of.apply("template");
            assertThat(lines(template)).contains("REST_TEMPLATE.getForObject(\"/users/{id}\", String.class, Object[]{0: p0(id)}) "
                    + "=> Exchange(getForObject, [\"/users/{id}\", String.class, p0(id)])");
            assertThat(template.partialChains()).isEmpty();
            assertThat(lines(of.apply("built"))).contains("REST_TEMPLATE.getForObject(concat(\"/users/\", p0(id)), String.class, Object[]{}) "
                    + "=> Exchange(getForObject, [concat(\"/users/\", p0(id)), String.class]) (p0(id) not fixed: it is a parameter of Probe#built, "
                    + "which its caller passes)");
            assertThat(of.apply("built").partialChains()).hasSize(1);
            assertThat(of.apply("branched").steps()).filteredOn(step -> step.method().equals("getForObject")).singleElement()
                    .satisfies(step -> assertThat(step.unfixed()).containsExactly("p0(id) not fixed: it is a parameter of Probe#branched, "
                            + "which its caller passes"));
            assertThat(lines(probeTrace(scan, "secured"))).contains("  URLS." + matchers + "(String[]{0: p0(path)}) => Match(" + kind
                    + ", [p0(path)]) (p0(path) not fixed: it is Probe#secured's parameter p1(path), which its caller passes)");

            // In text: url is the template, complete, where only a URI variable isn't fixed; UNKNOWN, partial, where it is built of it.
            String query = """
                    with domain spring {
                        from trace s where s.grammar == "httpClient" and s.kind == "Exchange" select s.method.name, s.url
                    }
                    """;
            String rendered = Queries.run("urls", query, scan.scan()).results().getFirst().render();
            assertThat(rendered.lines().filter(line -> line.startsWith("\""))).containsExactly(
                    "\"template\" | \"/users/{id}\"", "\"built\" | UNKNOWN", "\"branched\" | UNKNOWN");
            Rows<TraceStep<?>> rows = scan.relation(GrammarFacts.TRACE);
            java.util.function.Function<String, dev.crain.bjteprobe.core.Location> root = name -> rows.values().stream()
                    .filter(step -> step.method().name().equals(name)).findFirst().orElseThrow().root();
            assertThat(rows.completeness(root.apply("template"))).isEqualTo(Completeness.COMPLETE);
            assertThat(rows.completeness(root.apply("built"))).isEqualTo(Completeness.PARTIAL);
            assertThat(rows.completeness(root.apply("branched"))).isEqualTo(Completeness.PARTIAL);
            assertThat(rows.diagnostics()).filteredOn(diagnostic -> diagnostic.code().equals("TRACE_UNFIXED"))
                    .extracting(diagnostic -> diagnostic.at().render().replaceAll("\\(.*", "")).containsExactlyInAnyOrder(
                            "probe.Probe#built", "probe.Probe#branched", "probe.Probe#lambda$secured$0");
        }
    }

    /** {@link #lines}, with each lambda named by its method alone ({@code lambda$configure}), whatever javac numbered it. */
    private static List<String> unnumbered(Trace<SecurityState, SecurityEffect> trace) {
        return lines(trace).stream().map(line -> line.replaceAll("(lambda\\$\\w+)\\$\\d+", "$1")).toList();
    }

    /** The matcher a rule applies to: its receiver, past the steps with no effect (not(), modifiers read past). */
    private static Trace.Step<SecurityState, SecurityEffect> matcher(Trace<SecurityState, SecurityEffect> trace,
            Trace.Step<SecurityState, SecurityEffect> rule) {
        Trace.Step<SecurityState, SecurityEffect> at = trace.steps().get(rule.receiver());
        while (at.effect().isEmpty() || at.effect().get() instanceof TraceStep.Modifier) {
            at = trace.steps().get(at.receiver());
        }
        return at;
    }

    /**
     * A rule pairs with its matcher by value: the access step's receiver is the matcher step, one hop through not() or
     * hasVariable(..), two through not().hasVariable(..), or through a modifier of the matcher (5.7's servletPath, a
     * {@code ServletPath} step). The not() step's receiver is the matcher. The {@code trace} relation's
     * receiver joins the same way in text, on {@code root} and {@code index} (grammar.query pairs every rule).
     */
    @ParameterizedTest
    @FixtureSource
    void aRulesReceiverIsItsMatcher(Fixture fixture) {
        try (FixtureScan scan = FixtureScan.of(fixture, true)) {
            Trace<SecurityState, SecurityEffect> trace = Traces.of(scan.facts(), HttpSecurityGrammar.GRAMMAR,
                    method(scan, "fixture.security.negated.NegatedSecurityConfig", "accounts"));
            List<String> pairs = trace.steps().stream()
                    .filter(step -> step.effect().filter(effect -> effect instanceof Access || effect instanceof Not).isPresent())
                    .map(rule -> rule.effect().orElseThrow().render() + " <- " + matcher(trace, rule).effect().orElseThrow().render())
                    .toList();
            List<String> expected = new ArrayList<>();
            if (fixture.bootMajor() == 2) {
                expected.addAll(List.of("Not(Access(authenticated)) <- Match(ANT, [\"/app/signup/**\"])",
                        "Access(hasRole, [\"ANALYST\"]) <- Match(MVC, [\"/reports/**\"])",
                        "Not(Access(hasRole, [\"TRIAL\"])) <- Match(ANT, [\"/app/billing/**\"])"));
            } else {
                expected.addAll(List.of("Not(Access(authenticated)) <- Match(REQUEST, [\"/accounts/signup/**\"])",
                        "Not(Access(hasVariable, [\"username\", fn Principal#getName])) <- Match(REQUEST, [\"/accounts/{username}/admin/**\"])",
                        "Access(hasVariable, [\"username\", fn Principal#getName]) <- Match(REQUEST, [\"/accounts/{username}/**\"])",
                        "Not(Access(hasRole, [\"TRIAL\"])) <- Match(REQUEST, [\"/accounts/billing/**\"])"));
            }
            if (fixture.bootMajor() == 4) {
                expected.add("Access(hasAllRoles, [\"ADMIN\", \"AUDITOR\"]) <- Match(REQUEST, [\"/accounts/audit/**\"])");
            }
            expected.add("Access(authenticated) <- AnyRequest");
            assertThat(pairs).containsExactlyElementsOf(expected);

            List<Trace.Step<SecurityState, SecurityEffect>> nots = trace.steps().stream().filter(step -> step.method().equals("not")).toList();
            assertThat(nots).hasSize(fixture.bootMajor() == 2 ? 2 : 3).allSatisfy(not -> {
                assertThat(trace.steps().get(not.receiver()).effect()).containsInstanceOf(Match.class);
                Trace.Step<SecurityState, SecurityEffect> negated = trace.steps().get(not.index() + 1);
                assertThat(negated.receiver()).isEqualTo(not.index());
            });

            // In text, through the trace relation: a negated rule's receiver is its not(), whose receiver is the matcher.
            String query = """
                    with domain spring {
                        from trace r, trace n, trace m
                        where r.kind == "Not" and n.root == r.root and n.index == r.receiver and m.root == r.root and m.index == n.receiver
                        select n.call, r.effect, m.effect
                    }
                    """;
            Queries.Ran ran = Queries.run("receiver", query, scan.scan());
            assertThat(ran.warnings()).isEmpty();
            String kind = fixture.bootMajor() == 2 ? "ANT" : "REQUEST";
            String prefix = fixture.bootMajor() == 2 ? "/app" : "/accounts";
            assertThat(ran.results().getFirst().render().lines().filter(line -> line.startsWith("\"not\""))).containsExactly(
                    "\"not\" | \"Not(Access(authenticated))\" | \"Match(" + kind + ", [\\\"" + prefix + "/signup/**\\\"])\"",
                    "\"not\" | \"Not(Access(hasRole, [\\\"TRIAL\\\"]))\" | \"Match(" + kind + ", [\\\"" + prefix + "/billing/**\\\"])\"");

            // The calls in authorizeHttpRequests' (or authorizeRequests') lambda start from the customizing call.
            Trace.Step<SecurityState, SecurityEffect> authorize = trace.steps().stream()
                    .filter(step -> step.effect().filter(Authorize.class::isInstance).isPresent()).findFirst().orElseThrow();
            assertThat(trace.steps().get(authorize.index() + 1).receiver()).isEqualTo(authorize.index());
        }
    }

    private static <S extends Enum<S>, E extends Effect> Trace.Step<S, E> step(Trace<S, E> trace, String method) {
        return trace.steps().stream().filter(step -> step.method().equals(method)).findFirst().orElseThrow();
    }

    /** Lambdas past the nesting bound aren't followed, and the trace says where it stopped. */
    @Test
    void theNestingBoundIsRecorded() {
        try (FixtureScan scan = FixtureScan.of(Fixtures.named("boot-4.2"), true)) {
            Tracer<SecurityState, SecurityEffect> shallow = new Tracer<>(HttpSecurityGrammar.GRAMMAR, scan.vocabulary(), scan.index(),
                    SpringFlow.summaries(scan.scan()), 0);
            Trace<SecurityState, SecurityEffect> trace = shallow.trace(method(scan, "fixture.security.chain.FilterChainSecurityConfig", "api"));
            assertThat(rendered(trace)).containsExactly("SecurityMatcher(REQUEST, [\"/public/**\"])", "Authorize(MANAGER)", "Authentication(HTTP_BASIC)",
                    "Configure(csrf)");
            assertThat(trace.dropped()).extracting(step -> step.outcome() + " " + step.state() + " " + step.method())
                    .containsExactly("CUT URLS lambda$api$0", "CUT CONFIGURER lambda$api$1");
        }
    }

    @ParameterizedTest
    @FixtureSource
    void clientCallsAndBaseUrls(Fixture fixture) {
        try (FixtureScan scan = FixtureScan.of(fixture, true)) {
            FunctionContext facts = scan.facts();
            assertThat(rendered(Traces.of(facts, HttpClientGrammar.GRAMMAR, method(scan, "fixture.client.Clients", "user"))))
                    .containsExactly("Exchange(getForObject, [\"/users/{id}\", String.class, p0(id)])");
            assertThat(rendered(Traces.of(facts, HttpClientGrammar.GRAMMAR, method(scan, "fixture.client.Clients", "order"))))
                    .containsExactly("Request(get)", "Uri([\"/orders/{id}\", p0(id)])", "Body(bodyToMono, [String.class])");
            List<String> constructor = rendered(Traces.of(facts, HttpClientGrammar.GRAMMAR, method(scan, "fixture.client.Clients", "<init>")));
            assertThat(constructor).contains("BaseUrl(\"http://users-service\")", "BaseUrl(\"http://orders-service\")");
            if (fixture.bootMajor() >= 3) {
                assertThat(rendered(Traces.of(facts, HttpClientGrammar.GRAMMAR, method(scan, "fixture.client.Clients", "invoice"))))
                        .containsExactly("Request(get)", "Uri([\"/invoices/{id}\", p0(id)])", "Body(body, [String.class])");
                assertThat(constructor).contains("BaseUrl(\"http://billing-service\")");
            }
        }
    }

    /** Effects keep their values as dataflow values, so consumers can read them without parsing text. */
    @Test
    void effectsHoldValues() {
        try (FixtureScan scan = FixtureScan.of(Fixtures.named("boot-4.2"), true)) {
            Trace<SecurityState, SecurityEffect> trace = Traces.of(scan.facts(), HttpSecurityGrammar.GRAMMAR,
                    method(scan, "fixture.security.chain.FilterChainSecurityConfig", "api"));
            Match admin = trace.effects().stream().filter(Match.class::isInstance).map(Match.class::cast)
                    .filter(match -> match.httpMethod().isPresent()).findFirst().orElseThrow();
            assertThat(admin.patterns()).containsExactly(Val.Const.of("/admin/**"));
            assertThat(admin.httpMethod().orElseThrow()).isInstanceOfSatisfying(Val.Static.class,
                    method -> assertThat(method.field().name()).isEqualTo("POST"));
        }
    }
}
