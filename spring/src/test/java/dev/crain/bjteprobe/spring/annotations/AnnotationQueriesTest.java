package dev.crain.bjteprobe.spring.annotations;

import static dev.crain.bjteprobe.query.dsl.Dsl.from;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.crain.bjteprobe.codequery.CodeFacts;
import dev.crain.bjteprobe.core.Completeness;
import dev.crain.bjteprobe.core.Diagnostic;
import dev.crain.bjteprobe.core.Evidence;
import dev.crain.bjteprobe.core.Location;
import dev.crain.bjteprobe.core.Tri;
import dev.crain.bjteprobe.query.Queries;
import dev.crain.bjteprobe.query.dsl.Query;
import dev.crain.bjteprobe.query.dsl.Row2;
import dev.crain.bjteprobe.query.dsl.Row4;
import dev.crain.bjteprobe.query.dsl.Var;
import dev.crain.bjteprobe.query.eval.Result;
import dev.crain.bjteprobe.query.schema.AttrSym;
import dev.crain.bjteprobe.query.schema.AttrUnion;
import dev.crain.bjteprobe.code.MethodRef;
import dev.crain.bjteprobe.code.TypeName;
import dev.crain.bjteprobe.spring.FixtureScan;
import dev.crain.bjteprobe.spring.beans.Bean;
import dev.crain.bjteprobe.spring.beans.BeanFacts;
import dev.crain.bjteprobe.spring.QueryFile;
import dev.crain.bjteprobe.spring.spel.Spel;
import dev.crain.bjteprobe.spring.spel.SpelFacts;
import dev.crain.bjteprobe.spring.vocabulary.SpringBoot;
import dev.crain.bjteprobe.spring.vocabulary.SpringFramework;
import dev.crain.bjteprobe.spring.vocabulary.SpringBoot.ConditionalOnExpression;
import dev.crain.bjteprobe.spring.vocabulary.SpringSecurity;
import dev.crain.bjteprobe.spring.vocabulary.SpringSecurity.PostFilter;
import dev.crain.bjteprobe.spring.vocabulary.SpringSecurity.PreAuthorize;
import dev.crain.bjteprobe.spring.vocabulary.SpringSecurity.PreFilter;
import dev.crain.bjteprobe.testkit.Fixture;
import dev.crain.bjteprobe.testkit.FixtureSource;
import dev.crain.bjteprobe.testkit.Golden;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.params.ParameterizedTest;

/** The annotation relation, narrowing and typed SpEL attributes, as {@code queries/annotations.query} asks them of each generation. */
class AnnotationQueriesTest {
    private FixtureScan scan;

    @AfterEach
    void close() {
        if (scan != null) {
            scan.close();
        }
    }

    @ParameterizedTest
    @FixtureSource
    void annotationQueriesMatchGolden(Fixture fixture) {
        scan = FixtureScan.of(fixture, true);
        Golden.assertMatches("queries/annotations/" + fixture.name() + ".txt", QueryFile.run(scan, "annotations.query"));
    }

    /**
     * Java's subtypeOf is ==, eq on a symbol is ===, and get(AttrSym) reads the narrowed row's attribute, naming its
     * annotation: the same trees as the text, which the shared checker narrows and types.
     */
    @ParameterizedTest
    @FixtureSource
    void javaNarrowsAsTextDoes(Fixture fixture) {
        scan = FixtureScan.of(fixture, true);
        Var<MergedAnnotation> a = AnnotationFacts.ANNOTATION.as("a");
        assertSame(from(a).where(a.subtypeOf(SpringSecurity.PRE_AUTHORIZE)).select(a.get(PreAuthorize.VALUE).get(Spel.TEXT), a.get(MergedAnnotation.SOURCE)),
                spring("from annotation a where a == @PreAuthorize select a.@PreAuthorize.value.text, a.source"));
        assertSame(from(a).where(a.eq(SpringSecurity.PRE_AUTHORIZE)).select(a.get(MergedAnnotation.ELEMENT)),
                spring("from annotation a where a === @PreAuthorize select a.element"));
        assertSame(from(a).where(a.subtypeOf(SpringSecurity.PRE_AUTHORIZE).or(a.subtypeOf(SpringSecurity.POST_AUTHORIZE))
                        .and(a.get(PreAuthorize.VALUE).get(Spel.MALFORMED).eq(Tri.TRUE))).select(a.get(MergedAnnotation.ELEMENT)),
                spring("from annotation a where (a == @PreAuthorize or a == @PostAuthorize) and a.@PreAuthorize.value.malformed == true select a.element"));
        Query<Row2<String, String>> conditions = from(a).where(a.subtypeOf(SpringBoot.CONDITIONAL_ON_EXPRESSION))
                .select(a.get(MergedAnnotation.ELEMENT), SpelFacts.EVALUATE.call(a.get(ConditionalOnExpression.VALUE)));
        assertSame(conditions, spring("from annotation a where a == @ConditionalOnExpression select a.element, evaluate(a.@ConditionalOnExpression.value)"));

        // A union of annotations, narrowed where the variable binds: their shared attribute reads bare, as text's a.value
        // after an or, and one only @PreFilter has stays qualified.
        AttrUnion<Spel> filters = AttrSym.union(PreFilter.VALUE, PostFilter.VALUE);
        Var<MethodRef> m = CodeFacts.METHOD.as("m");
        Var<MergedAnnotation> f = m.get(AnnotationFacts.METHOD_ANNOTATIONS).of(filters).as("a");
        Query<Row4<MethodRef, TypeName, Spel, String>> both = from(m, f)
                .select(m, f.get(MergedAnnotation.ANNOTATION), f.get(filters), f.get(PreFilter.FILTER_TARGET));
        assertSame(both, spring("from method m, m.annotation a where a == @PreFilter or a == @PostFilter "
                + "select m, a.annotation, a.value, a.@PreFilter.filterTarget"));
        assertThat(both.rows(scan.scan())).extracting(row -> row.value().third().text()).isNotEmpty();

        // evaluate cites where the annotation is written.
        assertThat(conditions.rows(scan.scan())).isNotEmpty().allSatisfy(row -> assertThat(row.evidence()).extracting(Evidence::at)
                .allMatch(at -> at.render().startsWith("fixture.config.ExpressionConfig#")));
        // Without a narrowing, the checker says what to add.
        assertThatThrownBy(() -> from(a).select(a.get(PreAuthorize.VALUE)).evaluate(scan.scan()))
                .isInstanceOf(Queries.QueryException.class)
                .hasMessageContaining("NEEDS_NARROWING: a.@PreAuthorize.value reads @PreAuthorize's value, so the where clause must narrow a to @PreAuthorize");
    }

    /** A variable over a method's annotations is m.get(METHOD_ANNOTATIONS).as("a"), and narrows as a relation's row does. */
    @ParameterizedTest
    @FixtureSource
    void javaNavigatesAsTextDoes(Fixture fixture) {
        scan = FixtureScan.of(fixture, true);
        Var<MethodRef> m = CodeFacts.METHOD.as("m");
        Var<MergedAnnotation> a = m.get(AnnotationFacts.METHOD_ANNOTATIONS).as("a");
        assertSame(from(m, a).where(a.subtypeOf(SpringSecurity.PRE_AUTHORIZE)).select(m, a.get(PreAuthorize.VALUE).get(Spel.TEXT)),
                spring("from method m, m.annotation a where a == @PreAuthorize select m, a.@PreAuthorize.value.text"));
        Var<Bean> b = BeanFacts.BEAN.as("b");
        Var<MergedAnnotation> c = b.get(Bean.CLASS).get(AnnotationFacts.TYPE_ANNOTATIONS).as("c");
        assertSame(from(b, c).where(c.eq(SpringFramework.CONFIGURATION)).select(b.get(Bean.NAME)),
                spring("from bean b, b.class.annotation c where c === @Configuration select b.name"));
    }

    /** A @PreAuthorize Spring rejects, written directly or through a composed annotation, shows from any query of the relation. */
    @ParameterizedTest
    @FixtureSource
    void malformedPreAuthorizeIsVisible(Fixture fixture) {
        scan = FixtureScan.of(fixture, true);
        Result result = Queries.run("t", spring("from annotation a where a == @PreAuthorize and a.value.malformed select a.element"), scan.scan())
                .results().getLast();
        assertThat(((Result.Table) result).rows()).extracting(row -> row.value().getFirst()).containsExactly("fixture.methodsecurity.IsAuditor",
                "fixture.methodsecurity.ReportService#export()", "fixture.methodsecurity.ReportService#audit(java.lang.String)");
        // One warning per place the text is written: IsAuditor's @PreAuthorize, however many methods carry it.
        assertThat(result.diagnostics()).filteredOn(diagnostic -> diagnostic.code().equals("MALFORMED_SPEL")).extracting(Diagnostic::at)
                .containsExactly(Location.type("fixture.methodsecurity.IsAuditor"),
                        Location.member("fixture.methodsecurity.ReportService", "export()Ljava/lang/String;"));
    }

    /**
     * Without the libraries, Spring's annotations can't be read through: their rows are partial, and so is the relation.
     * What the application's class files write is still there, a composed annotation's @PreAuthorize included.
     */
    @ParameterizedTest
    @FixtureSource
    void annotationsWhoseClassIsMissingArePartial(Fixture fixture) {
        scan = FixtureScan.of(fixture, false);
        Result.Table table = (Result.Table) Queries.run("t", spring("from annotation a where a == @PreAuthorize and a.class == "
                + "fixture.methodsecurity.TenantService select a.element, a.value.text"), scan.scan()).results().getLast();
        assertThat(table.completeness()).isEqualTo(Completeness.PARTIAL);
        assertThat(table.rows()).singleElement().satisfies(row -> {
            assertThat(row.value()).containsExactly("fixture.methodsecurity.TenantService#purge(java.lang.String)",
                    "hasRole('ADMIN') and #tenant == authentication.name");
            assertThat(row.completeness()).isEqualTo(Completeness.PARTIAL);
        });
        assertThat(table.diagnostics()).extracting(Diagnostic::code).contains("UNREADABLE_ANNOTATIONS");
    }

    private void assertSame(Query<?> query, String text) {
        assertThat(query.document()).isEqualTo(Queries.parse(text));
        assertThat(Queries.parse(query.toText())).isEqualTo(query.document());
        assertThat(query.evaluate(scan.scan()).render()).isEqualTo(Queries.run("t", text, scan.scan()).results().getLast().render());
    }

    /** Every query here reads the spring domain's names, which a Java query's document brings in. */
    private static String spring(String query) {
        return "with domain spring { " + query + " }";
    }
}
