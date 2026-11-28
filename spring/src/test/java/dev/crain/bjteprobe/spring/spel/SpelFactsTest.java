package dev.crain.bjteprobe.spring.spel;

import static dev.crain.bjteprobe.query.dsl.Dsl.from;
import static org.assertj.core.api.Assertions.assertThat;

import dev.crain.bjteprobe.code.MethodInfo;
import dev.crain.bjteprobe.code.TypeInfo;
import dev.crain.bjteprobe.code.annotations.Annotated;
import dev.crain.bjteprobe.code.annotations.MergedAnnotations;
import dev.crain.bjteprobe.core.Evidence;
import dev.crain.bjteprobe.core.Fact;
import dev.crain.bjteprobe.core.Location;
import dev.crain.bjteprobe.core.Tri;
import dev.crain.bjteprobe.query.Queries;
import dev.crain.bjteprobe.query.eval.Result;
import dev.crain.bjteprobe.query.dsl.Query;
import dev.crain.bjteprobe.query.dsl.Row1;
import dev.crain.bjteprobe.query.dsl.Row2;
import dev.crain.bjteprobe.query.dsl.Var;
import dev.crain.bjteprobe.query.schema.Rows;
import dev.crain.bjteprobe.spring.FixtureScan;
import dev.crain.bjteprobe.spring.annotations.SpringAnnotations;
import dev.crain.bjteprobe.spring.beans.BeanFacts;
import dev.crain.bjteprobe.spring.beans.Injection;
import dev.crain.bjteprobe.spring.environment.ConfigFacts;
import dev.crain.bjteprobe.spring.environment.ConfigAssumptions.ConfigClosed;
import dev.crain.bjteprobe.spring.environment.ConfigView;
import dev.crain.bjteprobe.spring.vocabulary.SpringSecurity;
import dev.crain.bjteprobe.testkit.Fixture;
import dev.crain.bjteprobe.testkit.FixtureSource;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;

/** SpEL against each fixture's configuration: placeholders first, then evaluation, labelled by the config-files rule. */
class SpelFactsTest {
    private FixtureScan scan;

    @AfterEach
    void close() {
        if (scan != null) {
            scan.close();
        }
    }

    private Fact<Object> value(ConfigView view, String text) {
        return SpelFacts.value(scan.facts(), view, text, Location.NOWHERE).value();
    }

    private Fact<Tri> condition(ConfigView view, String expression) {
        return SpelFacts.condition(scan.facts(), view, expression, "@ConditionalOnExpression(\"" + expression + "\")", Location.NOWHERE);
    }

    private static List<String> reasons(Fact<?> fact) {
        return fact.evidence().stream().map(Evidence::fact).toList();
    }

    @ParameterizedTest
    @FixtureSource
    void valuesFollowTheConfigFilesRule(Fixture fixture) {
        scan = FixtureScan.of(fixture, true);
        ConfigView open = ConfigView.of(scan.facts(), List.of());
        ConfigView closed = ConfigView.of(scan.facts(), List.of(new ConfigClosed()));

        // The files set fixture.retry.max-attempts: known, assuming nothing.
        Fact<Object> doubled = value(open, "#{${fixture.retry.max-attempts} * 2}");
        assertThat(doubled.value()).isEqualTo(10);
        assertThat(doubled.truth()).isEqualTo(Tri.TRUE);
        assertThat(doubled.assumptions()).isEmpty();
        assertThat(value(open, "max=#{${fixture.retry.max-attempts}}, min=#{1}").value()).isEqualTo("max=5, min=1");

        // No file sets fixture.audit.enabled: the default written in the placeholder decides it.
        for (ConfigView view : List.of(open, closed)) {
            Fact<Object> defaulted = value(view, "#{${fixture.audit.enabled:false} or false}");
            assertThat(defaulted.value()).isEqualTo(false);
            assertThat(defaulted.truth()).isEqualTo(Tri.TRUE);
            assertThat(defaulted.assumptions()).isEmpty();
            assertThat(reasons(defaulted)).containsExactly("#{${fixture.audit.enabled:false} or false} uses the default for"
                    + " fixture.audit.enabled, which the config files don't set");
        }

        // Without a default, the runtime writes the text Spring parses.
        Fact<Object> unresolved = value(closed, "#{${fixture.audit.enabled} or false}");
        assertThat(unresolved.value()).isNull();
        assertThat(unresolved.truth()).isEqualTo(Tri.UNKNOWN);
        assertThat(reasons(unresolved)).containsExactly("#{${fixture.audit.enabled} or false} depends on [fixture.audit.enabled],"
                + " which the config files don't set");

        Fact<Object> malformed = value(open, "#{${fixture.retry.max-attempts} >}");
        assertThat(malformed.truth()).isEqualTo(Tri.UNKNOWN);
        assertThat(reasons(malformed)).containsExactly("#{5 >} is malformed SpEL, so Spring fails to start: '>' has no right operand");

        Fact<Object> bean = value(open, "#{@clock.millis() > ${fixture.retry.max-attempts}}");
        assertThat(reasons(bean)).containsExactly("@clock is a bean, which the running application has");
    }

    @ParameterizedTest
    @FixtureSource
    void conditionOnExpressionIsDecidedWhereTheFilesDecide(Fixture fixture) {
        scan = FixtureScan.of(fixture, true);
        ConfigView open = ConfigView.of(scan.facts(), List.of());
        ConfigView closed = ConfigView.of(scan.facts(), List.of(new ConfigClosed()));

        Fact<Tri> set = condition(open, "${fixture.retry.max-attempts} > 3");
        assertThat(set.value()).isEqualTo(Tri.TRUE);
        assertThat(reasons(set)).containsExactly("@ConditionalOnExpression(\"${fixture.retry.max-attempts} > 3\") evaluates #{5 > 3} to true");
        assertThat(condition(open, "#{${fixture.retry.max-attempts} > 10}").value()).isEqualTo(Tri.FALSE);
        assertThat(reasons(condition(open, "#{null}"))).singleElement().asString().endsWith("to null, which Boot reads as false");

        // The default decides an unset key, whether or not the files are the whole configuration.
        for (ConfigView view : List.of(open, closed)) {
            Fact<Tri> unset = condition(view, "${fixture.audit.enabled:false}");
            assertThat(unset.value()).isEqualTo(Tri.FALSE);
            assertThat(unset.assumptions()).isEmpty();
            assertThat(reasons(unset)).containsExactly("#{${fixture.audit.enabled:false}} uses the default for fixture.audit.enabled,"
                    + " which the config files don't set", "@ConditionalOnExpression(\"${fixture.audit.enabled:false}\") evaluates"
                    + " #{false} to false");
        }
        // Without a default, the runtime decides it unless the files are the whole configuration.
        assertThat(condition(open, "${fixture.audit.enabled}").value()).isEqualTo(Tri.UNKNOWN);

        // Boot casts the result to Boolean: a string fails.
        Fact<Tri> string = condition(open, "'yes'");
        assertThat(string.value()).isEqualTo(Tri.UNKNOWN);
        assertThat(reasons(string)).singleElement().asString().endsWith("to yes, which is not a Boolean, so Boot fails to start");
    }

    /** Boot 2.7 runs on Framework 5.3, which can't index after a dot; 3.5 and 4.2 run on 6.2 and 7.0, which can. */
    @ParameterizedTest
    @FixtureSource
    void spelIsReadWithTheScannedFrameworksRules(Fixture fixture) {
        scan = FixtureScan.of(fixture, true);
        boolean boot2 = fixture.bootMajor() == 2;
        Rows<SpelSyntax> syntax = scan.relation(SpelFacts.SPEL_SYNTAX);
        assertThat(syntax.values()).containsExactly(boot2 ? SpelSyntax.LENGTH_LIMIT : SpelSyntax.DOTTED_INDEX);
        assertThat(syntax.strategies()).filteredOn(ran -> ran.applicability() == Tri.TRUE).extracting(Rows.Ran::strategy)
                .containsExactly(boot2 ? "spel.framework-5.3.27" : "spel.framework-6.2");

        Fact<Object> indexed = value(ConfigView.of(scan.facts(), List.of()), "#{{1, 2}.[0]}");
        assertThat(indexed.truth()).isEqualTo(Tri.UNKNOWN);
        assertThat(reasons(indexed)).containsExactly(boot2
                ? "#{{1, 2}.[0]} is malformed SpEL, so Spring fails to start: Unexpected '[' after '.': indexing after a dot needs Framework 6.2"
                : "Indexing isn't evaluated");
    }

    /** Without Framework's jar, a 3.5 classes-only scan could be on 6.1 or 6.2: where their SpEL rules disagree, UNKNOWN. */
    @ParameterizedTest
    @FixtureSource("boot-3.5")
    void anUnknownFrameworkVersionMakesTheRulesThatDifferUnknown(Fixture fixture) {
        scan = FixtureScan.of(fixture, false);
        assertThat(SpelSyntax.readings(scan.facts())).extracting(SpelSyntax.Reading::syntax)
                .containsExactly(SpelSyntax.UNICODE_NAMES, SpelSyntax.PARSE_EXCEPTIONS, SpelSyntax.DOTTED_INDEX);
        ConfigView view = ConfigView.of(scan.facts(), List.of());

        Fact<Object> agreed = value(view, "#{${fixture.retry.max-attempts} + 1}");
        assertThat(agreed.value()).isEqualTo(6);
        assertThat(agreed.truth()).isEqualTo(Tri.TRUE);

        Fact<Object> indexed = value(view, "#{{1, 2}.[0]}");
        assertThat(indexed.truth()).isEqualTo(Tri.UNKNOWN);
        assertThat(reasons(indexed)).containsExactly("#{{1, 2}.[0]} reads differently with each version's SpEL rules:"
                + " #{{1, 2}.[0]} is malformed SpEL, so Spring fails to start: Unexpected '[' after '.': indexing after a dot needs"
                + " Framework 6.2 under version(\"spring-framework\", \"[6.1,6.1.15)\");"
                + " #{{1, 2}.[0]} is malformed SpEL, so Spring fails to start: Unexpected '[' after '.': indexing after a dot needs"
                + " Framework 6.2 under version(\"spring-framework\", \"[6.1.15,6.2)\");"
                + " Indexing isn't evaluated under version(\"spring-framework\", \"[6.2,)\")");
    }

    /**
     * evaluate(i.value) and resolve(i.value) cite the @Value they read: the injection's field, not nowhere. The Java DSL
     * builds the same query as the text, so it does too.
     */
    @ParameterizedTest
    @FixtureSource
    void injectionEvidenceCitesTheValueSite(Fixture fixture) {
        scan = FixtureScan.of(fixture, true);
        Var<Injection> i = BeanFacts.INJECTION.as("i");
        Query<Row2<String, String>> evaluated = from(i).where(i.get(Injection.VALUE).ne(""))
                .select(i.get(Injection.MEMBER), SpelFacts.EVALUATE.call(i.get(Injection.VALUE)));
        String text = "with domain spring { from injection i where i.value != \"\" select i.member, evaluate(i.value) }";
        assertThat(Queries.parse(evaluated.toText())).isEqualTo(Queries.parse(text));
        assertThat(evaluated.evaluate(scan.scan()).render()).isEqualTo(Queries.run("t", text, scan.scan()).results().getLast().render());

        // region reads systemProperties, which only the running application has.
        Location region = Location.member("fixture.config.LimitsSettings", "region");
        assertThat(evaluated.rows(scan.scan())).filteredOn(row -> row.value().first().equals("region")).singleElement()
                .satisfies(row -> assertThat(row.evidence()).extracting(Evidence::at).containsOnly(region));
        Query<Row1<String>> resolved = from(i).where(i.get(Injection.MEMBER).eq("region")).select(ConfigFacts.RESOLVE.call(i.get(Injection.VALUE)));
        assertThat(resolved.rows(scan.scan())).singleElement().satisfies(row -> assertThat(row.evidence()).extracting(Evidence::at)
                .containsOnly(region));
        // A literal argument was read nowhere.
        assertThat(Queries.run("t", "with domain spring { from injection i where i.member == \"region\" select resolve(\"${fixture.region:eu}\") }",
                scan.scan())
                .results().getLast().render()).endsWith("@ -\n");
    }

    /**
     * What only the running application could work out has no value: it prints as UNKNOWN, unquoted, unlike the string
     * "UNKNOWN", and comparing it is UNKNOWN, so a filter on it keeps the row.
     */
    @ParameterizedTest
    @FixtureSource
    void anUndeterminedValuePrintsAsUnknown(Fixture fixture) {
        scan = FixtureScan.of(fixture, true);
        String query = "with domain spring { from injection i where evaluate(i.value) == \"eu\" select i.member, evaluate(i.value), \"UNKNOWN\" }";
        Result.Table table = (Result.Table) Queries.run("t", query, scan.scan()).results().getLast();
        assertThat(table.rows()).singleElement().satisfies(row -> {
            assertThat(row.value()).containsExactly("region", null, "UNKNOWN");
            assertThat(row.truth()).isEqualTo(Tri.UNKNOWN);
        });
        assertThat(table.render()).contains("\n\"region\" | UNKNOWN | \"UNKNOWN\"  [UNKNOWN]\n");
    }

    /**
     * Every @PreAuthorize on a method, written or through a composed annotation, is SpEL the parser accepts, but for
     * the two the fixtures write malformed on purpose (fixture.methodsecurity.ReportService).
     */
    @ParameterizedTest
    @FixtureSource
    void everyPreAuthorizeParses(Fixture fixture) {
        try (FixtureScan scan = FixtureScan.of(fixture, true)) {
            MergedAnnotations annotations = SpringAnnotations.of(scan.facts());
            Set<String> preAuthorize = scan.vocabulary().resolve(SpringSecurity.PRE_AUTHORIZE).names();
            Map<String, SpelNode> found = new TreeMap<>();
            Map<String, String> malformed = new TreeMap<>();
            // The fixtures written for this test; the method-security ones in subpackages have their own query golden.
            for (TypeInfo type : scan.index().applicationTypes().stream().filter(type -> type.name().packageName().equals("fixture.methodsecurity"))
                    .toList()) {
                for (MethodInfo method : type.methods()) {
                    annotations.findAny(new Annotated.OnMethod(method.ref()), preAuthorize, MergedAnnotations.Search.DIRECT)
                            .flatMap(merged -> merged.string("value"))
                            .ifPresent(expression -> {
                                SpelParser.Parsed parsed = SpelParser.parse(method.ref().toString(), expression);
                                String name = type.name().binaryName() + "#" + method.name();
                                if (type.name().simpleName().equals("ReportService")) {
                                    malformed.put(name, parsed.problems().getFirst().message());
                                } else {
                                    assertThat(parsed.rendered()).as(expression).isEmpty();
                                    found.put(name, parsed.root().orElseThrow());
                                }
                            });
                }
            }
            assertThat(malformed).containsOnlyKeys("fixture.methodsecurity.ReportService#audit", "fixture.methodsecurity.ReportService#export");
            assertThat(found).containsOnlyKeys("fixture.methodsecurity.AdminService#resetAll", "fixture.methodsecurity.TenantService#purge");
            assertThat(SpelPrinter.print(found.get("fixture.methodsecurity.TenantService#purge")))
                    .isEqualTo("hasRole('ADMIN') and #tenant == authentication.name");
            assertThat(SpelEvaluator.evaluate(found.get("fixture.methodsecurity.AdminService#resetAll")))
                    .isInstanceOf(SpelEvaluator.Unknown.class);
        }
    }

    @Test
    void valuesAreWrittenAsSpringConvertsThemToStrings() {
        assertThat(SpelEvaluator.string(List.of(1, "a"))).isEqualTo("1,a");
        assertThat(SpelEvaluator.string(null)).isEmpty();
        assertThat(SpelEvaluator.string(2.0)).isEqualTo("2.0");
    }
}
