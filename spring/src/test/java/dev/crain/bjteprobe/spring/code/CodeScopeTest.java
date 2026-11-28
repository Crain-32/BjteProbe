package dev.crain.bjteprobe.spring.code;

import static dev.crain.bjteprobe.query.dsl.Dsl.from;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.crain.bjteprobe.code.ClassEntry;
import dev.crain.bjteprobe.code.TypeName;
import dev.crain.bjteprobe.code.input.Origin;
import dev.crain.bjteprobe.codequery.CodeFacts;
import dev.crain.bjteprobe.codequery.CodeScope;
import dev.crain.bjteprobe.query.Queries;
import dev.crain.bjteprobe.query.dsl.Query;
import dev.crain.bjteprobe.query.dsl.Row1;
import dev.crain.bjteprobe.query.dsl.Settings;
import dev.crain.bjteprobe.query.dsl.Var;
import dev.crain.bjteprobe.query.eval.Evaluator;
import dev.crain.bjteprobe.query.schema.Schema;
import dev.crain.bjteprobe.query.syntax.Problem;
import dev.crain.bjteprobe.query.tree.Statement;
import dev.crain.bjteprobe.spring.FixtureScan;
import dev.crain.bjteprobe.spring.beans.BeanFacts;
import dev.crain.bjteprobe.testkit.Fixtures;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class CodeScopeTest {
    private static CodeScope read(String text) {
        Statement.With with = (Statement.With) Queries.parse("with scope " + text + " { exists bean b }").statements().getFirst();
        return CodeScope.SETTING.read(with.settings().getFirst().value());
    }

    @Test
    void scopesReadAndPrintAsWithBlocksWriteThem() {
        assertThat(read("App")).isEqualTo(CodeScope.APP);
        assertThat(read("All")).isEqualTo(CodeScope.ALL);
        CodeScope list = read("[App, \"fixture.web.*\", \"spring-web\"]");
        assertThat(list).isEqualTo(CodeScope.of(true, List.of("fixture.web"), List.of("spring-web")));
        assertThat(list.render()).isEqualTo("[App, \"fixture.web.*\", \"spring-web\"]");
        assertThat(read("[\"spring-web-6.2.1.jar\"]").render()).isEqualTo("[\"spring-web-6.2.1.jar\"]");
        for (String text : List.of("Everything", "[]", "[All]", "[\"\"]", "[\".*\"]", "[1]", "App and 1", "[Beans, All]")) {
            assertThatThrownBy(() -> read(text)).as(text).isInstanceOf(IllegalArgumentException.class);
        }
    }

    /**
     * Conditions compose with and and or ("and" tighter), a list being a union; Beans is predefined by the beans area.
     * They print back as a with block writes them.
     */
    @Test
    void scopesAreConditionsComposedWithAndAndOr() {
        assertThat(BeanFacts.BEANS.render()).isEqualTo("Beans");
        CodeScope both = read("Beans and [\"fixture.config.*\", \"spring-web\"]");
        assertThat(both).isEqualTo(BeanFacts.BEANS.and(CodeScope.of(false, List.of("fixture.config"), List.of("spring-web"))));
        assertThat(both.render()).isEqualTo("Beans and [\"fixture.config.*\", \"spring-web\"]");
        assertThat(read("App or \"spring-web\"")).isEqualTo(read("[App, \"spring-web\"]"));
        assertThat(read("App or \"spring-web\"").render()).isEqualTo("[App, \"spring-web\"]");
        assertThat(read("(App or Beans) and \"fixture.*\"").render()).isEqualTo("[App, Beans] and \"fixture.*\"");
        assertThat(read("App and Beans or All").render()).isEqualTo("App and Beans or All");
        assertThat(read("App and (Beans or All)").render()).isEqualTo("App and (Beans or All)");
        assertThat(read("\"spring-web\"").render()).isEqualTo("[\"spring-web\"]");
        assertThat(read("[App]")).isEqualTo(CodeScope.APP);
        // Java sets a composed scope as any other, and its with block reads back to it.
        Var<TypeName> t = CodeFacts.TYPE.as("t");
        Query<Row1<TypeName>> query = Settings.inheritAndOverride().with(CodeScope.SETTING, BeanFacts.BEANS.and(CodeScope.APP))
                .call(() -> from(t).select(t));
        // Beans is the spring domain's word, so the block brings the domain in.
        assertThat(query.toText()).startsWith("with domain spring, scope Beans and App {\n    from type t\n");
        assertThat(Queries.parse(query.toText())).isEqualTo(query.document());
    }

    @Test
    void theCheckerReportsAScopeItCantRead() {
        var parsed = Queries.parse("t", "with domain spring, scope [All] { exists bean b }");
        assertThat(Queries.check(parsed, Schema.installed(), Optional.empty()).problems()).extracting(Problem::code)
                .containsExactly("SETTING_VALUE");
    }

    @Test
    void packagesIncludeTheirSubpackagesAndModulesMatchByFileOrArtifactName() {
        ClassEntry web = new ClassEntry(TypeName.of("org.springframework.web.client.RestTemplate"), Origin.LIBRARY, "spring-web-6.2.1.jar",
                Optional.of("spring-web"));
        ClassEntry app = new ClassEntry(TypeName.of("fixture.web.GreetingController"), Origin.APPLICATION, "classes", Optional.empty());
        assertThat(CodeScope.APP.includes(app)).isTrue();
        assertThat(CodeScope.APP.includes(web)).isFalse();
        assertThat(CodeScope.ALL.includes(web)).isTrue();
        assertThat(read("[\"org.springframework.*\"]").includes(web)).isTrue();
        assertThat(read("[\"org.springframework.web.client.*\"]").includes(web)).isTrue();
        assertThat(read("[\"org.springframework.web.client.RestTemplate.*\"]").includes(web)).isFalse();
        assertThat(read("[\"spring-web\"]").includes(web)).isTrue();
        assertThat(read("[\"spring-web-6.2.1.jar\"]").includes(web)).isTrue();
        assertThat(read("[\"spring-web\"]").includes(app)).isFalse();
    }

    @Test
    void scopesListClassesFromTheClasspath() {
        try (FixtureScan scan = FixtureScan.of(Fixtures.named("boot-4.2"), true)) {
            List<TypeName> app = CodeScope.APP.types(scan.index());
            List<TypeName> all = CodeScope.ALL.types(scan.index());
            assertThat(app).contains(TypeName.of("fixture.lineage.Chain")).allMatch(name -> name.binaryName().startsWith("fixture."));
            assertThat(all).containsAll(app).hasSizeGreaterThan(app.size() * 10);
            assertThat(read("[\"fixture.lineage.*\"]").types(scan.index())).isNotEmpty()
                    .allMatch(name -> name.binaryName().startsWith("fixture.lineage."));
            List<TypeName> springWeb = read("[\"spring-web\"]").types(scan.index());
            assertThat(springWeb).contains(TypeName.of("org.springframework.web.client.RestTemplate"))
                    .noneMatch(name -> name.binaryName().startsWith("fixture."));
            assertThat(read("[\"nope.*\", \"spring-web\", \"no-such-jar\"]").unmatched(scan.index())).containsExactly("nope.*", "no-such-jar");
            // Beans reads the bean relation: the classes Spring makes beans of, application and library.
            var facts = Evaluator.of(scan.scan()).context(List.of());
            List<TypeName> beans = BeanFacts.BEANS.types(scan.index(), facts);
            assertThat(beans).contains(TypeName.of("fixture.config.AuditConfig")).doesNotContain(TypeName.of("fixture.lineage.Chain"));
            assertThat(read("Beans and App").types(scan.index(), facts)).isNotEmpty().allMatch(name -> name.binaryName().startsWith("fixture."));
            assertThatThrownBy(() -> BeanFacts.BEANS.types(scan.index())).isInstanceOf(IllegalStateException.class);
        }
    }
}
