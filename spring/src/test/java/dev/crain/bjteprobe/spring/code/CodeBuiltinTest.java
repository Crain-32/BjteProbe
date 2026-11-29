package dev.crain.bjteprobe.spring.code;

import static dev.crain.bjteprobe.query.dsl.Dsl.from;
import static org.assertj.core.api.Assertions.assertThat;

import dev.crain.bjteprobe.classfile.Inputs;
import dev.crain.bjteprobe.code.MethodRef;
import dev.crain.bjteprobe.code.TypeName;
import dev.crain.bjteprobe.code.ir.FieldRef;
import dev.crain.bjteprobe.code.calls.CallSite;
import dev.crain.bjteprobe.codequery.CodeFacts;
import dev.crain.bjteprobe.codequery.CodeTypes;
import dev.crain.bjteprobe.code.calls.FieldAccess;
import dev.crain.bjteprobe.codequery.Parameter;
import dev.crain.bjteprobe.codequery.Visibility;
import dev.crain.bjteprobe.query.Queries;
import dev.crain.bjteprobe.query.dsl.Query;
import dev.crain.bjteprobe.query.dsl.TypeRef;
import dev.crain.bjteprobe.query.dsl.Var;
import dev.crain.bjteprobe.query.eval.Result;
import dev.crain.bjteprobe.spring.FixtureScan;
import dev.crain.bjteprobe.spring.annotations.AnnotationFacts;
import dev.crain.bjteprobe.spring.annotations.MergedAnnotation;
import dev.crain.bjteprobe.testkit.Fixture;
import dev.crain.bjteprobe.testkit.FixtureSource;
import dev.crain.bjteprobe.testkit.Fixtures;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;

/**
 * The code built-in's parameters, return types, modifiers, call sites and field accesses: the Java DSL builds the tree
 * the text does and prints it, and both run alike; and the cases the main source sets don't have (names from the local
 * variable table, or none; Java 8 class files).
 */
class CodeBuiltinTest {
    private static final TypeRef CLIENTS = TypeRef.named("fixture.client.Clients");
    private FixtureScan scan;

    @AfterEach
    void close() {
        if (scan != null) {
            scan.close();
        }
    }

    @ParameterizedTest
    @FixtureSource
    void javaReadsParametersAndReturnTypesAsTextDoes(Fixture fixture) {
        scan = FixtureScan.of(fixture, true);
        Var<MethodRef> m = CodeFacts.METHOD.as("m");
        Var<Parameter> p = m.get(CodeTypes.PARAMETERS).as("p");
        assertSame(from(m, p).where(m.get(CodeTypes.METHOD_OWNER).subtypeOf(CLIENTS.term()).and(p.get(CodeTypes.PARAMETER_TYPE).get(CodeTypes.KIND).eq("PRIMITIVE")))
                        .select(m, p.get(CodeTypes.PARAMETER_INDEX), p.get(CodeTypes.PARAMETER_NAME), p.get(CodeTypes.PARAMETER_TYPE),
                                p.get(CodeTypes.NAME_SOURCE), p.get(CodeTypes.PARAMETER_METHOD)),
                """
                from method m, m.parameters p
                where m.owner == fixture.client.Clients and p.type.kind == "PRIMITIVE"
                select m, p.index, p.name, p.type, p.nameSource, p.method
                """, 1);
        assertSame(from(m).where(m.get(CodeTypes.RETURN_TYPE).subtypeOf(TypeRef.named("org.reactivestreams.Publisher").term()))
                        .select(m, m.get(CodeTypes.RETURNS), m.get(CodeTypes.RETURN_TYPE), m.get(CodeTypes.METHOD_PUBLIC), m.get(CodeTypes.METHOD_SYNTHETIC)),
                """
                from method m
                where m.returnType == org.reactivestreams.Publisher
                select m, m.returns, m.returnType, m.public, m.synthetic
                """, fixture.bootMajor() == 4 ? 9 : 8);
    }

    @ParameterizedTest
    @FixtureSource
    void javaReadsCallsAndFieldAccessesAsTextDoes(Fixture fixture) {
        scan = FixtureScan.of(fixture, true);
        Var<MethodRef> m = CodeFacts.METHOD.as("m");
        Var<CallSite> c = m.get(CodeTypes.CALLS).as("c");
        Var<MethodRef> e = c.get(CodeTypes.CALL_TARGET).get(CodeTypes.ENCLOSING).as("e");
        assertSame(from(m, c, e).where(m.get(CodeTypes.METHOD_OWNER).subtypeOf(TypeRef.named("fixture.security.ignoring.IgnoringConfig").term())
                        .and(c.get(CodeTypes.CALL_KIND).eq(CallSite.CallKind.LAMBDA)))
                        .select(m, c.get(CodeTypes.CALL_TARGET), c.get(CodeTypes.RECEIVER), e, c.get(CodeTypes.CALL_LOCATION)),
                """
                from method m, m.calls c, c.target.enclosing e
                where m.owner == fixture.security.ignoring.IgnoringConfig and c.kind == "LAMBDA"
                select m, c.target, c.receiver, e, c.location
                """, 1);
        Var<CallSite> caller = m.get(CodeTypes.CALLERS).as("c");
        assertSame(from(m, caller).where(m.subtypeOf(TypeRef.named("fixture.web.Greeting").constructors())
                        .and(caller.get(CodeTypes.RECEIVER).eq(CallSite.Receiver.NEW)))
                        .select(caller.get(CodeTypes.CALL_METHOD), caller.get(CodeTypes.CALL_KIND), caller.get(CodeTypes.CALL_METHOD).get(CodeTypes.METHOD_BRIDGE)),
                """
                from method m, m.callers c
                where m == fixture.web.Greeting#new(..) and c.receiver == "NEW"
                select c.method, c.kind, c.method.bridge
                """, 2);
        Var<FieldRef> f = CodeFacts.FIELD.as("f");
        Var<FieldAccess> a = f.get(CodeTypes.READS).as("a");
        Var<FieldAccess> w = f.get(CodeTypes.WRITES).as("w");
        assertSame(from(f, a, w).where(f.get(CodeTypes.FIELD_OWNER).subtypeOf(CLIENTS.term()))
                        .select(f, a.get(CodeTypes.ACCESS_METHOD), a.get(CodeTypes.ACCESS_KIND), a.get(CodeTypes.ACCESS_FIELD), w.get(CodeTypes.ACCESS_LOCATION)),
                """
                from field f, f.reads a, f.writes w
                where f.owner == fixture.client.Clients
                select f, a.method, a.kind, a.field, w.location
                """, fixture.bootMajor() == 2 ? 3 : 4);
    }

    /** Methods', fields' and classes' modifiers, read alike from Java and text over fixture.modifiers. */
    @ParameterizedTest
    @FixtureSource
    void javaReadsModifiersAsTextDoes(Fixture fixture) {
        scan = FixtureScan.of(fixture, true);
        Var<MethodRef> m = CodeFacts.METHOD.as("m");
        assertSame(from(m).where(m.get(CodeTypes.METHOD_OWNER).get(CodeTypes.PACKAGE).eq("fixture.modifiers")
                                .and(m.get(CodeTypes.METHOD_VISIBILITY).eq(Visibility.PROTECTED)))
                        .select(m, m.get(CodeTypes.METHOD_FINAL), m.get(CodeTypes.METHOD_DEFAULT),
                                m.get(CodeTypes.METHOD_SYNCHRONIZED), m.get(CodeTypes.METHOD_NATIVE),
                                m.get(CodeTypes.METHOD_VARARGS), m.get(CodeTypes.METHOD_PROTECTED)),
                """
                from method m
                where m.owner.package == "fixture.modifiers" and m.visibility == "PROTECTED"
                select m, m.final, m.default, m.synchronized, m.native, m.varargs, m.protected
                """, 2);
        Var<FieldRef> f = CodeFacts.FIELD.as("f");
        assertSame(from(f).where(f.get(CodeTypes.FIELD_OWNER).get(CodeTypes.PACKAGE).eq("fixture.modifiers")
                                .and(f.get(CodeTypes.FIELD_SYNTHETIC)))
                        .select(f, f.get(CodeTypes.FIELD_VISIBILITY), f.get(CodeTypes.FIELD_PUBLIC),
                                f.get(CodeTypes.FIELD_PROTECTED), f.get(CodeTypes.FIELD_PRIVATE),
                                f.get(CodeTypes.FIELD_FINAL),
                                f.get(CodeTypes.FIELD_VOLATILE), f.get(CodeTypes.FIELD_TRANSIENT),
                                f.get(CodeTypes.FIELD_ENUM_CONSTANT)),
                """
                from field f
                where f.owner.package == "fixture.modifiers" and f.synthetic
                select f, f.visibility, f.public, f.protected, f.private, f.final, f.volatile, f.transient,
                    f.enumConstant
                """, 3);
        Var<TypeName> t = CodeFacts.TYPE.as("t");
        assertSame(from(t).where(t.get(CodeTypes.PACKAGE).eq("fixture.modifiers")
                                .and(t.get(CodeTypes.TYPE_VISIBILITY).ne(Visibility.PUBLIC)))
                        .select(t, t.get(CodeTypes.TYPE_PUBLIC), t.get(CodeTypes.TYPE_PROTECTED),
                                t.get(CodeTypes.TYPE_PRIVATE),
                                t.get(CodeTypes.TYPE_STATIC), t.get(CodeTypes.TYPE_FINAL),
                                t.get(CodeTypes.TYPE_ABSTRACT),
                                t.get(CodeTypes.TYPE_SYNTHETIC), t.get(CodeTypes.TYPE_SEALED)),
                """
                from type t
                where t.package == "fixture.modifiers" and t.visibility != "PUBLIC"
                select t, t.public, t.protected, t.private, t.static, t.final, t.abstract, t.synthetic, t.sealed
                """, 5);
    }

    /** {@code p.annotation} is the spring domain's, so the Java query's text brings it in. */
    @ParameterizedTest
    @FixtureSource
    void javaReadsParameterAnnotationsInTheSpringDomain(Fixture fixture) {
        scan = FixtureScan.of(fixture, true);
        Var<MethodRef> m = CodeFacts.METHOD.as("m");
        Var<Parameter> p = m.get(CodeTypes.PARAMETERS).as("p");
        Var<MergedAnnotation> a = p.get(AnnotationFacts.PARAMETER_ANNOTATIONS).as("a");
        assertSame(from(m, p, a).where(m.get(CodeTypes.METHOD_OWNER).subtypeOf(TypeRef.named("fixture.web.GreetingController").term()))
                        .select(p, a.get(MergedAnnotation.ANNOTATION)),
                """
                with domain spring {
                    from method m, m.parameters p, p.annotation a where m.owner == fixture.web.GreetingController select p, a.annotation
                }
                """, 3);
    }

    /** Without {@code -parameters}, a method with code is named from its local variable table, an abstract one not at all. */
    @Test
    void parameterNamesComeFromWhereTheClassFileHasThem() {
        Fixture.SourceSet noparams = Fixtures.named("boot-4.2").sourceSet("noparams");
        scan = FixtureScan.of("boot-4.2-noparams", Inputs.builder().application(noparams.classes().getFirst()).build());
        assertThat(rows("""
                from method m, m.parameters p where m.owner.package == "fixture.noparams" select m, p.name, p.nameSource, p.type
                """)).containsExactly(
                "fixture.noparams.NoParamsController#get(java.lang.String) | \"id\" | LOCAL_VARIABLE_TABLE | java.lang.String",
                "fixture.noparams.NoParamsLookup#find(java.lang.String) | UNKNOWN | NONE | java.lang.String");
    }

    /**
     * Java 8 class files: a StringBuilder chain is a concatenation, not calls; a call to an {@code access$NNN} accessor
     * is what the accessor does, so the inner class reads {@code base} and calls {@code secret()} itself. The
     * accessor's own code is read too, a synthetic method.
     */
    @Test
    void oldClassFilesReadAsTheIrNormalisesThem() {
        Fixture.SourceSet old = Fixtures.named("boot-2.7").sourceSet("old");
        scan = FixtureScan.of("boot-2.7-old", Inputs.builder().application(old.classes().getFirst()).build());
        assertThat(rows("from method m, m.calls c where m.owner.package == \"fixture.old\" select m.name, c.kind, c.target, c.receiver"))
                .containsExactly(
                        "\"new\" | SPECIAL | java.lang.Object#new() | THIS",
                        "\"innerPath\" | NEW | fixture.old.UrlBuilder$Inner#new(fixture.old.UrlBuilder) | NEW",
                        "\"innerPath\" | VIRTUAL | fixture.old.UrlBuilder$Inner#path() | NEW",
                        "\"new\" | SPECIAL | java.lang.Object#new() | THIS",
                        "\"path\" | SPECIAL | fixture.old.UrlBuilder#secret() | FIELD");
        assertThat(rows("from field f, f.reads a where f == fixture.old.UrlBuilder#base select a.method, a.method.synthetic"))
                .containsExactly(
                        "fixture.old.UrlBuilder#userUrl(java.lang.String) | FALSE",
                        "fixture.old.UrlBuilder#access$000(fixture.old.UrlBuilder) | TRUE",
                        "fixture.old.UrlBuilder$Inner#path() | FALSE");
        assertThat(rows("from method m, m.callers c where m == fixture.old.UrlBuilder#secret() select c.method"))
                .containsExactly("fixture.old.UrlBuilder#access$100(fixture.old.UrlBuilder)", "fixture.old.UrlBuilder$Inner#path()");
    }

    /** A primitive or an array is a type that is no class: no class's subtype, read without looking for a class file. */
    @Test
    void primitivesAndArraysAreTypesThatAreNoClass() {
        scan = FixtureScan.of(Fixtures.named("boot-4.2"), true);
        assertThat(rows("""
                from method m where m == fixture.generics.Repository#count() or m == fixture.web.GreetingController#greet(..)
                select m.returnType, m.returnType.kind, m.returnType == java.lang.Object, m.returnType.origin
                """)).containsExactly("long | \"PRIMITIVE\" | FALSE | \"JDK\"", "fixture.web.Greeting | \"RECORD\" | TRUE | \"APPLICATION\"");
        assertThat(scan.index().missingTypes()).noneMatch(type -> type.binaryName().equals("long") || type.binaryName().endsWith("[]"));
        Result arrays = Queries.run("t", """
                with scope ["spring-web"] {
                    from method m, m.parameters p where m === RestTemplate#getForObject(String, Class, Object[]) and p.index == 2
                    select p.type, p.type.kind, p.type == java.lang.Object, p.type == java.io.Serializable, p.type == java.lang.String
                }
                """, scan.scan()).results().getLast();
        assertThat(arrays.render()).contains("java.lang.Object[] | \"ARRAY\" | TRUE | TRUE | FALSE");
    }

    private List<String> rows(String text) {
        Result result = Queries.run("t", text, scan.scan()).results().getLast();
        List<String> lines = result.render().lines().toList();
        int header = 0;
        while (!lines.get(header).startsWith("-- ")) {
            header++;
        }
        assertThat(lines.get(header)).contains("complete");
        return lines.subList(header + 1, lines.size()).stream().filter(line -> !line.startsWith("diagnostic ")).toList();
    }

    /** The Java query builds the text's tree, prints text that parses back to it, and gives the text's result, with {@code rows} rows. */
    private void assertSame(Query<?> query, String text, int rows) {
        assertThat(query.document()).isEqualTo(Queries.parse(text));
        assertThat(Queries.parse(query.toText())).isEqualTo(query.document());
        String fromText = Queries.run("t", text, scan.scan()).results().getLast().render();
        assertThat(query.evaluate(scan.scan()).render()).isEqualTo(fromText);
        assertThat(fromText).contains("-- " + rows + (rows == 1 ? " row, complete" : " rows, complete"));
    }
}
