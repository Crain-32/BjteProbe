package dev.crain.bjteprobe.spring;

import static org.assertj.core.api.Assertions.assertThat;

import dev.crain.bjteprobe.query.Queries;
import dev.crain.bjteprobe.query.schema.Domain;
import dev.crain.bjteprobe.query.schema.Schema;
import dev.crain.bjteprobe.query.syntax.Problem;
import dev.crain.bjteprobe.query.text.Parsed;
import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

/**
 * Only primitives are bound to the language: the code built-in, and nothing with Spring knowledge. Every Spring name
 * is the spring domain's, and a query that uses one without {@code with domain spring} is told to add it.
 */
class SpringDomainTest {
    private static List<Problem> problems(String text) {
        Parsed parsed = Queries.parse("t", text);
        assertThat(parsed.problems()).as("syntax problems").isEmpty();
        return Queries.check(parsed, Schema.installed(), Optional.empty()).problems();
    }

    @Test
    void theOnlyBuiltInsAreTheCodeBuiltIns() {
        Schema schema = Schema.installed();
        List<String> builtIns = Stream.of("type", "method", "field", "bean", "annotation", "has", "enabled", "trace", "property", "evaluate",
                        "order", "priorityOrdered", "objectClass", "getOrder", "defaultOrder", "component", "registration", "resolve")
                .filter(name -> schema.registrations(name).stream().anyMatch(entry -> entry.domain().isEmpty())).toList();
        assertThat(builtIns).containsExactly("type", "method", "field");
        assertThat(schema.domainOf(schema.setting("scope").orElseThrow())).isEmpty();
        // flowDepth, how deeply flow reads objects nested in their own kind, is the dataflow engine's precision, which
        // knows nothing of Spring: a built-in, as scope is. Summaries have no depth setting.
        assertThat(schema.domainOf(schema.setting("flowDepth").orElseThrow())).isEmpty();
        assertThat(schema.setting("callDepth")).isEmpty();
        assertThat(schema.domainOf(schema.flow().orElseThrow())).contains(Domain.of("spring.dataflow"));
        assertThat(schema.domainOf(schema.assumption("profiles").orElseThrow())).contains(Domain.of("spring.environment"));
        // The library domains spring includes are domains of their own, each its module's.
        assertThat(schema.domains()).extracting(Domain::bundle).containsOnly("spring", "jackson", "servlet", "validation", "jpa", "springData");
        assertThat(schema.included(Domain.of("spring"))).extracting(Domain::path).containsExactly("jackson", "jpa", "servlet", "springData", "validation");
    }

    /** Each kind of Spring name, used without the domain, is an error that says to add it; with it, the same query checks. */
    @Test
    void withoutTheDomainEachSpringNameSaysToAddIt() {
        List<String> queries = List.of(
                "exists bean b",
                "from type t where t has @Configuration select t",
                "from type t, t.annotation a select a",
                "from type t select getOrder(t)",
                "with scope Beans { exists type t }",
                "exists type t assuming config closed",
                "flow fixture.web.Greeting#message sink fixture.web.Greeting#new(..)",
                "def named(b: Bean) = from type t where t == b.class select t");
        for (String query : queries) {
            assertThat(problems(query)).as(query).isNotEmpty().allSatisfy(problem -> assertThat(problem.message()).contains("add 'with domain spring'"));
            assertThat(problems("with domain spring { " + query + " }")).as(query).noneMatch(problem -> problem.message().contains("domain"));
        }
        assertThat(problems("exists bean b").getFirst().message())
                .isEqualTo("There is no relation named bean here: bean is in domain spring (spring.beans): add 'with domain spring'");
        assertThat(problems("from type t where t has @Configuration select t").getFirst().code()).isEqualTo("UNKNOWN_FUNCTION");
        // The code built-in needs nothing, and one area is enough for its own names.
        assertThat(problems("from type t, method m where m.owner == t select t.name, m.name")).isEmpty();
        assertThat(problems("with callDepth 3 { exists type t }")).extracting(Problem::code).containsExactly("UNKNOWN_SETTING");
        assertThat(problems("with flowDepth 32 { exists type t }")).isEmpty();
        assertThat(problems("with flowDepth 0 { exists type t }")).extracting(Problem::message).singleElement().asString()
                .contains("flowDepth is at least 1, not 0");
        assertThat(problems("with domain spring.beans { from bean b where enabled(b) select b.name }")).isEmpty();
        assertThat(problems("with domain spring.beans { from bean b where b.class has @Configuration select b.name }"))
                .extracting(Problem::code).containsExactly("UNKNOWN_FUNCTION");
    }
}
