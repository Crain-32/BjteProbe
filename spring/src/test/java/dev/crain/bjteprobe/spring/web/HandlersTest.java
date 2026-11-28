package dev.crain.bjteprobe.spring.web;

import static org.assertj.core.api.Assertions.assertThat;

import dev.crain.bjteprobe.classfile.Inputs;
import dev.crain.bjteprobe.core.Applicability;
import dev.crain.bjteprobe.core.Tri;
import dev.crain.bjteprobe.core.Version;
import dev.crain.bjteprobe.core.VersionRange;
import dev.crain.bjteprobe.query.Queries;
import dev.crain.bjteprobe.query.eval.Result;
import dev.crain.bjteprobe.query.schema.FactStrategy;
import dev.crain.bjteprobe.query.schema.RelationDef;
import dev.crain.bjteprobe.spring.FixtureScan;
import dev.crain.bjteprobe.spring.QueryFile;
import dev.crain.bjteprobe.spring.platform.SpringComponents;
import dev.crain.bjteprobe.testkit.Fixture;
import dev.crain.bjteprobe.testkit.FixtureSource;
import dev.crain.bjteprobe.testkit.Fixtures;
import dev.crain.bjteprobe.testkit.Golden;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;

/**
 * Annotated handlers at the fixtures' versions (Framework 5.3.31 with Boot 2.7.18, 6.2.19 with 3.5.16, 7.1.0 with
 * 4.2.0), the main application and the WebFlux-only {@code reactive} one; and the version facts' boundaries, read by
 * assuming a version on one scan (javap-checked against Maven Central's jars: {@link HandlerDetection},
 * {@link Bindings}, {@link Responses}).
 */
class HandlersTest {
    private FixtureScan scan;

    @AfterEach
    void close() {
        if (scan != null) {
            scan.close();
        }
    }

    @ParameterizedTest
    @FixtureSource
    void handlersMatchGolden(Fixture fixture) {
        scan = FixtureScan.of(fixture, true);
        Golden.assertMatches("queries/handlers/" + fixture.name() + ".txt", QueryFile.run(scan, "handlers.query"));
    }

    @ParameterizedTest
    @FixtureSource
    void reactiveHandlersMatchGolden(Fixture fixture) {
        scan = FixtureScan.of(fixture, "reactive");
        Golden.assertMatches("queries/handlers/" + fixture.name() + "-reactive.txt", QueryFile.run(scan, "handlers.query"));
    }

    /** Each version fact's bodies cover Framework 5.3 on, without gaps or overlaps, up to an open newest range. */
    @Test
    void theBodiesCoverEveryVersionFromTheFirstSupported() {
        Map<RelationDef<?>, List<FactStrategy>> facts = Map.of(
                HandlerDetection.HANDLER_DETECTION, HandlerDetection.strategies(),
                Handlers.HANDLER, Handlers.strategies(),
                Bindings.SIMPLE_VALUE_TYPE, Bindings.strategies(),
                Bindings.PARAMETER_NAME_DISCOVERY, Bindings.strategies(),
                Bindings.PARAMETER_ANNOTATION_INHERITANCE, Bindings.strategies(),
                Responses.RESPONSE_WRAPPER, Responses.strategies());
        facts.forEach((relation, strategies) -> {
            List<VersionRange> ranges = strategies.stream().filter(strategy -> strategy.produces().contains(relation))
                    .flatMap(strategy -> strategy.covers().stream())
                    .peek(range -> assertThat(range.component()).isEqualTo(SpringComponents.SPRING_FRAMEWORK))
                    .map(Applicability.InRange::range).sorted(Comparator.comparing(range -> range.lower().orElseThrow())).toList();
            assertThat(ranges).as(relation.name()).isNotEmpty();
            assertThat(ranges.getFirst().lower()).as(relation.name()).contains(Version.parse("5.3"));
            Optional<Version> end = ranges.getFirst().lower();
            for (VersionRange range : ranges) {
                assertThat(range.lower()).as(relation.name() + " " + range).isEqualTo(end);
                end = range.upper();
            }
            assertThat(end).as(relation.name() + ": the newest range is open").isEmpty();
        });
    }

    /** A @Component with a type-level @RequestMapping is a handler through 5.3, not from 6.0.0 (javap of isHandler). */
    @Test
    void aRequestMappingOnlyComponentIsAHandlerUntilSixZero() {
        scan = FixtureScan.of(Fixtures.named("boot-3.5"), true);
        String query = "with domain spring { from bean b where b.name == \"componentOnlyHandler\" select isHandler(b.class)"
                + " assuming version(\"spring-framework\", \"%s\") }";
        assertThat(cell(query.formatted("5.3.31"))).isEqualTo("TRUE");
        assertThat(cell(query.formatted("6.0.0"))).isEqualTo("FALSE");
        assertThat(cell("with domain spring { from handler h where h.type == fixture.handlers.ComponentOnlyHandler select h.patterns"
                + " assuming version(\"spring-framework\", \"5.3.31\") }")).isEqualTo("[\"/component-only/ping\"]");
    }

    /**
     * An unannotated UUID is a model attribute through 6.0 and a request parameter from 6.1.0 (ClassUtils's list); a
     * superclass method's @PathVariable reaches its override from 6.1.3 (a public one; a protected one from 6.2.11), so
     * before, the unannotated String binds as a request parameter.
     */
    @Test
    void bindingsChangeAtSixOneAndSixOneThree() {
        scan = FixtureScan.of(Fixtures.named("boot-3.5"), true);
        String uuid = "with domain spring { from method m, m.parameters p where m == fixture.handlers.BindingController#read(..)"
                + " and p.index == 7 select binding(p) assuming version(\"spring-framework\", \"%s\") }";
        assertThat(cell(uuid.formatted("6.0.23"))).isEqualTo("MODEL_ATTRIBUTE");
        assertThat(cell(uuid.formatted("6.1.0"))).isEqualTo("REQUEST_PARAM");
        String inherited = "with domain spring { from method m, m.parameters p where m == fixture.handlers.WarehouseController#one(..)"
                + " select binding(p) assuming version(\"spring-framework\", \"%s\") }";
        assertThat(cell(inherited.formatted("5.3.31"))).isEqualTo("REQUEST_PARAM");
        assertThat(cell(inherited.formatted("6.1.2"))).isEqualTo("REQUEST_PARAM");
        assertThat(cell(inherited.formatted("6.1.3"))).isEqualTo("PATH_VARIABLE");
        String protectedOne = "with domain spring { from method m, m.parameters p where m == fixture.handlers.WarehouseController#remove(..)"
                + " select binding(p) assuming version(\"spring-framework\", \"%s\") }";
        assertThat(cell(protectedOne.formatted("6.2.10"))).isEqualTo("REQUEST_PARAM");
        assertThat(cell(protectedOne.formatted("6.2.11"))).isEqualTo("PATH_VARIABLE");
        String fromInterface = "with domain spring { from method m, m.parameters p where m == fixture.handlers.CatalogController#item(..)"
                + " select binding(p) assuming version(\"spring-framework\", \"5.3.31\") }";
        assertThat(cell(fromInterface)).isEqualTo("PATH_VARIABLE");
    }

    /**
     * Compiled without -parameters, a binding by the parameter's name has one in Framework 5.3 (the local variable
     * table), and none from 6.1.0: UNKNOWN, saying the request fails.
     */
    @ParameterizedTest
    @FixtureSource
    void aNameOnlyTheLocalVariableTableHasBindsUntilSixOne(Fixture fixture) {
        if (fixture.sourceSets().get("noparams") == null) {
            return;
        }
        scan = FixtureScan.of(fixture, "noparams");
        String text = "with domain spring { from method m, m.parameters p where m.owner == fixture.noparams.NoParamsController"
                + " and m.name == \"get\" select p.index, p.nameSource, binding(p) }";
        Result.Table table = (Result.Table) Queries.run("t", text, scan.scan()).results().getFirst();
        String rendered = table.render();
        assertThat(rendered).contains("0 | LOCAL_VARIABLE_TABLE | PATH_VARIABLE");
        if (fixture.bootMajor() == 2) {
            assertThat(rendered).contains("1 | LOCAL_VARIABLE_TABLE | REQUEST_PARAM").doesNotContain("[UNKNOWN]");
        } else {
            assertThat(rendered).contains("PATH_VARIABLE  [UNKNOWN]").contains("Spring fails the request");
        }
    }

    /**
     * spring.mvc.servlet.path prefixes every MVC handler's request, not its patterns; declared in a profile's document,
     * each reading is a row, UNKNOWN.
     */
    @Test
    void theServletPathPrefixesTheRequest(@TempDir Path dir) throws IOException {
        Fixture fixture = Fixtures.named("boot-3.5");
        scan = withConfig(fixture, fixture.main(), dir, Map.of("application.properties", "spring.mvc.servlet.path=/app/\n"));
        String query = "with domain spring { from handler h where h.method == fixture.web.GreetingController#greet(..)"
                + " select h.patterns, h.request }";
        assertThat(cell(query)).isEqualTo("[\"/greetings/{name}\"] | GET,HEAD /app/greetings/{name} (PATH_PATTERN)");
        scan.close();
        scan = withConfig(fixture, fixture.main(), dir.resolve("profiled"), Map.of("application.properties", "fixture.x=1\n",
                "application-edge.properties", "spring.mvc.servlet.path=/edge\n"));
        Result.Table table = (Result.Table) Queries.run("t", query, scan.scan()).results().getFirst();
        assertThat(table.render()).contains("GET,HEAD /greetings/{name} (PATH_PATTERN)  [UNKNOWN]")
                .contains("GET,HEAD /edge/greetings/{name} (PATH_PATTERN)  [UNKNOWN]");
    }

    /** spring.webflux.base-path is a context path: a reactive handler's request has no prefix. */
    @ParameterizedTest
    @FixtureSource
    void theWebfluxBasePathIsNoPrefix(Fixture fixture, @TempDir Path dir) throws IOException {
        scan = withConfig(fixture, fixture.sourceSet("reactive"), dir, Map.of("application.properties", "spring.webflux.base-path=/base\n"));
        String query = "with domain spring { from handler h where h.method == fixture.webflux.ReactiveGreetingController#greet(..)"
                + " select h.stack, h.request.paths }";
        assertThat(cell(query)).isEqualTo("REACTIVE | [\"/rx/greetings/{name}\"]");
    }

    /** resolvePlaceholders fills a placeholder the config decides, and keeps one a profile document may change a hole. */
    @Test
    void placeholdersResolveAtQueryTime() {
        scan = FixtureScan.of(Fixtures.named("boot-2.7"), true);
        String query = "with domain spring { from handler h where h.method == fixture.handlers.PlaceholderController#feature()"
                + " select resolvePlaceholders(h.request).paths%s }";
        assertThat(cell(query.formatted(""))).isEqualTo("[\"/ph/features/<?>\"]");
        assertThat(cell(query.formatted(" assuming profiles(\"legacy\")"))).startsWith("[\"/ph/features/on\"]");
        assertThat(cell(query.formatted(" assuming profiles(\"default\")"))).startsWith("[\"/ph/features/off\"]");
    }

    /**
     * The mappings SecuredPathsController puts where the security fixtures' rules reach them, checked on the handlers'
     * requests against the rules' patterns as literal PathPattern requests ({@code MatcherRequests} gives the rules'
     * own requests): /public/** and POST /admin/** cover their mappings in every generation; an exact GET /status covers
     * the mapping only where it matches no trailing slash, Framework 6.0 on, while in 5.3 /status/ escapes it.
     */
    @ParameterizedTest
    @FixtureSource
    void theSecuredMappingsAreReachedAsTheFixturesSay(Fixture fixture) {
        scan = FixtureScan.of(fixture, true);
        Map<String, RequestPattern> requests = new HashMap<>();
        for (Handler handler : scan.relation(Handlers.HANDLER).values()) {
            if (handler.type().simpleName().equals("SecuredPathsController")) {
                requests.put(handler.method().name(), handler.request());
            }
        }
        RequestPattern publicRule = RequestPattern.of("/public/**", PathDialect.PATH_PATTERN);
        RequestPattern adminRule = RequestPattern.of("/admin/**", PathDialect.PATH_PATTERN).methods(List.of("POST"));
        RequestPattern statusRule = RequestPattern.of("/status", PathDialect.PATH_PATTERN).methods(List.of("GET", "HEAD"));
        assertThat(RequestRelations.covers(publicRule, requests.get("info")).value()).isEqualTo(Tri.TRUE);
        assertThat(RequestRelations.covers(adminRule, requests.get("reset")).value()).isEqualTo(Tri.TRUE);
        assertThat(RequestRelations.covers(publicRule, requests.get("reset")).value()).isEqualTo(Tri.FALSE);
        assertThat(RequestRelations.covers(statusRule, requests.get("status")).value()).isEqualTo(fixture.bootMajor() == 2 ? Tri.FALSE : Tri.TRUE);
        assertThat(RequestRelations.overlaps(statusRule, requests.get("status")).value()).isEqualTo(Tri.TRUE);
    }

    /** The one row's cells, as the table prints them, without the header or an assumed version. */
    private String cell(String text) {
        Result.Table table = (Result.Table) Queries.run("t", text, scan.scan()).results().getFirst();
        List<String> lines = table.render().lines().filter(line -> !line.startsWith("    ") && !line.startsWith("diagnostic ")).toList();
        int header = 0;
        while (header < lines.size() && !lines.get(header).startsWith("-- ")) {
            header++;
        }
        assertThat(lines.size()).as(table.render()).isEqualTo(header + 2);
        return lines.get(header + 1).replaceFirst("  assuming version\\(.*\\)$", "");
    }

    /** A source set's classes and its libraries, with config files of {@code files} in place of its own. */
    private static FixtureScan withConfig(Fixture fixture, Fixture.SourceSet sourceSet, Path dir, Map<String, String> files) throws IOException {
        Path resources = Files.createDirectories(dir.resolve("resources"));
        for (Map.Entry<String, String> file : files.entrySet()) {
            Files.writeString(resources.resolve(file.getKey()), file.getValue());
        }
        Inputs.Builder input = Inputs.builder();
        sourceSet.classes().forEach(input::application);
        input.application(resources);
        sourceSet.libraries().forEach(library -> input.library(library.path()));
        return FixtureScan.of("handlers-" + fixture.name(), input.librariesComplete(true).build());
    }
}
