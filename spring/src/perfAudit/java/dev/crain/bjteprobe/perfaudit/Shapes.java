package dev.crain.bjteprobe.perfaudit;

import static dev.crain.bjteprobe.query.dsl.Dsl.from;

import dev.crain.bjteprobe.code.ir.FieldRef;
import dev.crain.bjteprobe.code.MethodRef;
import dev.crain.bjteprobe.code.TypeName;
import dev.crain.bjteprobe.codequery.CodeFacts;
import dev.crain.bjteprobe.codequery.CodeTypes;
import dev.crain.bjteprobe.query.dsl.Def1;
import dev.crain.bjteprobe.query.dsl.Dsl;
import dev.crain.bjteprobe.query.dsl.Ordering;
import dev.crain.bjteprobe.query.dsl.Query;
import dev.crain.bjteprobe.query.dsl.TypeRef;
import dev.crain.bjteprobe.query.dsl.Var;
import dev.crain.bjteprobe.spring.annotations.AnnotationFacts;
import dev.crain.bjteprobe.spring.annotations.MergedAnnotation;
import dev.crain.bjteprobe.spring.beans.Bean;
import dev.crain.bjteprobe.spring.beans.BeanFacts;
import dev.crain.bjteprobe.spring.beans.Injection;
import dev.crain.bjteprobe.spring.environment.ConfigFacts;
import dev.crain.bjteprobe.spring.environment.Property;
import dev.crain.bjteprobe.spring.flow.Flow;
import dev.crain.bjteprobe.spring.grammar.GrammarFacts;
import dev.crain.bjteprobe.spring.grammar.TraceStep;
import dev.crain.bjteprobe.spring.spel.Spel;
import dev.crain.bjteprobe.spring.vocabulary.SpringFramework;
import dev.crain.bjteprobe.spring.vocabulary.SpringSecurity;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.ToDoubleFunction;

/**
 * The query shapes the benchmark times, each written in text and, where the Java DSL can write it, in Java. A shape's
 * {@code combinations} estimates how many binding combinations the nested-loop evaluator visits, from the
 * relations' row counts, so a run can skip one that would take too long and say so.
 */
final class Shapes {
    private Shapes() {
    }

    record Shape(String id, String what, boolean spring, Function<Projects.Project, String> text,
            Optional<Function<Projects.Project, Query<?>>> java, ToDoubleFunction<Map<String, Integer>> combinations,
            Predicate<Projects.Project> applies) {
    }

    private static Shape code(String id, String what, Function<Projects.Project, String> text, Function<Projects.Project, Query<?>> java,
            ToDoubleFunction<Map<String, Integer>> combinations) {
        return new Shape(id, what, false, text, Optional.ofNullable(java), combinations, project -> true);
    }

    private static Shape spring(String id, String what, Function<Projects.Project, String> text, Function<Projects.Project, Query<?>> java,
            ToDoubleFunction<Map<String, Integer>> combinations) {
        return new Shape(id, what, true, project -> "with domain spring {\n" + text.apply(project) + "\n}", Optional.ofNullable(java),
                combinations, Projects.Project::spring);
    }

    private static double n(Map<String, Integer> rows, String relation) {
        return rows.getOrDefault(relation, 0);
    }

    // ---- the code built-in ----

    static final Def1<TypeName, MethodRef> METHODS_OF = Def1.def("methodsOf", Def1.param("t", CodeTypes.TYPE), t -> {
        Var<MethodRef> m = CodeFacts.METHOD.as("m");
        return from(m).where(m.get(CodeTypes.METHOD_OWNER).eq(t)).select(m);
    });

    static final List<Shape> ALL = List.of(
            code("scan", "one relation, every row", p -> "from method m select m",
                    p -> {
                        Var<MethodRef> m = CodeFacts.METHOD.as("m");
                        return from(m).select(m);
                    }, r -> n(r, "method")),
            code("filter", "one relation, a where on an attribute", p -> "from method m where m.params == 0 select m, m.owner",
                    p -> {
                        Var<MethodRef> m = CodeFacts.METHOD.as("m");
                        return from(m).where(m.get(CodeTypes.PARAMS).eq(0L)).select(m, m.get(CodeTypes.METHOD_OWNER));
                    }, r -> n(r, "method")),
            code("join2", "two-way join on equality", p -> "from type t, method m where m.owner == t select t, m",
                    p -> {
                        Var<TypeName> t = CodeFacts.TYPE.as("t");
                        Var<MethodRef> m = CodeFacts.METHOD.as("m");
                        return from(t, m).where(m.get(CodeTypes.METHOD_OWNER).eq(t)).select(t, m);
                    }, r -> n(r, "type") * n(r, "method")),
            code("join2-sel", "two-way join, a selective conjunct on the outer variable first",
                    p -> "from type t, method m where t.simpleName == \"" + p.anchors().simpleName() + "\" and m.owner == t select m",
                    p -> {
                        Var<TypeName> t = CodeFacts.TYPE.as("t");
                        Var<MethodRef> m = CodeFacts.METHOD.as("m");
                        return from(t, m).where(t.get(CodeTypes.SIMPLE_NAME).eq(p.anchors().simpleName()).and(m.get(CodeTypes.METHOD_OWNER).eq(t))).select(m);
                    }, r -> n(r, "type") * n(r, "method")),
            code("join2-sel-rev", "the same, bindings in the other order",
                    p -> "from method m, type t where t.simpleName == \"" + p.anchors().simpleName() + "\" and m.owner == t select m",
                    p -> {
                        Var<TypeName> t = CodeFacts.TYPE.as("t");
                        Var<MethodRef> m = CodeFacts.METHOD.as("m");
                        return from(m, t).where(t.get(CodeTypes.SIMPLE_NAME).eq(p.anchors().simpleName()).and(m.get(CodeTypes.METHOD_OWNER).eq(t))).select(m);
                    }, r -> n(r, "type") * n(r, "method")),
            code("join3", "three-way join on equality", p -> "from type t, method m, field f where m.owner == t and f.owner == t select t, m, f",
                    p -> {
                        Var<TypeName> t = CodeFacts.TYPE.as("t");
                        Var<MethodRef> m = CodeFacts.METHOD.as("m");
                        Var<FieldRef> f = CodeFacts.FIELD.as("f");
                        return from(t, m, f).where(m.get(CodeTypes.METHOD_OWNER).eq(t).and(f.get(CodeTypes.FIELD_OWNER).eq(t))).select(t, m, f);
                    }, r -> n(r, "type") * n(r, "method") * n(r, "field")),
            code("join3-sel", "three-way join, a selective conjunct first",
                    p -> "from type t, method m, field f where t.simpleName == \"" + p.anchors().simpleName()
                            + "\" and m.owner == t and f.owner == t select m, f",
                    p -> {
                        Var<TypeName> t = CodeFacts.TYPE.as("t");
                        Var<MethodRef> m = CodeFacts.METHOD.as("m");
                        Var<FieldRef> f = CodeFacts.FIELD.as("f");
                        return from(t, m, f).where(t.get(CodeTypes.SIMPLE_NAME).eq(p.anchors().simpleName()).and(m.get(CodeTypes.METHOD_OWNER).eq(t))
                                .and(f.get(CodeTypes.FIELD_OWNER).eq(t))).select(m, f);
                    }, r -> n(r, "type") * n(r, "method") * n(r, "field")),
            code("def-rows", "a definition's rows bound per outer row (correlated)",
                    p -> "def methodsOf(t: Type) = from method m where m.owner == t select m\nfrom type t, methodsOf(t) m select t, m",
                    p -> {
                        Var<TypeName> t = CodeFacts.TYPE.as("t");
                        Var<MethodRef> m = METHODS_OF.call(t).as("m");
                        return from(t, m).select(t, m);
                    }, r -> n(r, "type") * n(r, "method")),
            code("subquery", "an uncorrelated subquery as a binding",
                    p -> "from type t, (from method m where m.params == 0 select m) z where z.owner == t select t, z",
                    p -> {
                        Var<TypeName> t = CodeFacts.TYPE.as("t");
                        Var<MethodRef> m = CodeFacts.METHOD.as("m");
                        Var<MethodRef> z = Dsl.subquery(from(m).where(m.get(CodeTypes.PARAMS).eq(0L)).select(m), "z");
                        return from(t, z).where(z.get(CodeTypes.METHOD_OWNER).eq(t)).select(t, z);
                    }, r -> n(r, "type") * n(r, "method") * 2),
            code("not-exists", "a not over a definition whose body is exists (anti-join)",
                    p -> "def hasField(t: Type) = exists field f where f.owner == t\nfrom type t where not hasField(t) select t",
                    null, r -> n(r, "type") * n(r, "field")),
            code("exists-false", "exists with no matching row: every row is read",
                    p -> "exists method m where m.name == \"noSuchMethod\"",
                    p -> {
                        Var<MethodRef> m = CodeFacts.METHOD.as("m");
                        return Dsl.exists(from(m).where(m.get(CodeTypes.METHOD_NAME).eq("noSuchMethod")));
                    }, r -> n(r, "method")),
            code("exists-true", "exists where most rows match (no early exit)",
                    p -> "exists method m where m.params == 0",
                    p -> {
                        Var<MethodRef> m = CodeFacts.METHOD.as("m");
                        return Dsl.exists(from(m).where(m.get(CodeTypes.PARAMS).eq(0L)));
                    }, r -> n(r, "method")),
            code("grouped", "groupedBy with count(), orderedBy count()",
                    p -> "from method m select m.owner, count() groupedBy m.owner orderedBy count()",
                    p -> {
                        Var<MethodRef> m = CodeFacts.METHOD.as("m");
                        return from(m).select(m.get(CodeTypes.METHOD_OWNER), Dsl.count()).groupedBy(m.get(CodeTypes.METHOD_OWNER)).orderedBy(Dsl.count());
                    }, r -> n(r, "method")),
            code("ordered", "orderedBy with then and and",
                    p -> "from method m select m, m.name orderedBy m.params then m.name and m.returns, m.owner.name",
                    p -> {
                        Var<MethodRef> m = CodeFacts.METHOD.as("m");
                        return from(m).select(m, m.get(CodeTypes.METHOD_NAME))
                                .orderedBy(m.get(CodeTypes.PARAMS).then(Ordering.by(m.get(CodeTypes.METHOD_NAME)).and(m.get(CodeTypes.RETURNS))),
                                        m.get(CodeTypes.METHOD_OWNER).get(CodeTypes.NAME));
                    }, r -> n(r, "method")),
            code("list", "list selection [0], [0:1] and the whole list, on a function's list",
                    p -> "with domain perfaudit {\nfrom method m where m.params > 1 select paramTypes(m)[0], paramTypes(m)[0:1], paramTypes(m)\n}",
                    p -> {
                        Var<MethodRef> m = CodeFacts.METHOD.as("m");
                        return from(m).where(Dsl.gt(m.get(CodeTypes.PARAMS), 1L)).select(Dsl.at(AuditSchema.PARAM_TYPES.call(m), 0),
                                Dsl.slice(AuditSchema.PARAM_TYPES.call(m), 0, 1), AuditSchema.PARAM_TYPES.call(m));
                    }, r -> n(r, "method")),

            // ---- the spring domain ----

            spring("beans", "every bean", p -> "from bean b select b.name, b.class",
                    p -> {
                        Var<Bean> b = BeanFacts.BEAN.as("b");
                        return from(b).select(b.get(Bean.NAME), b.get(Bean.CLASS));
                    }, r -> n(r, "bean")),
            spring("bean-has", "beans whose class has an annotation (merged)", p -> "from bean b where b.class has @RestController select b.name",
                    p -> {
                        Var<Bean> b = BeanFacts.BEAN.as("b");
                        return from(b).where(b.get(Bean.CLASS).has(SpringFramework.REST_CONTROLLER)).select(b.get(Bean.NAME));
                    }, r -> n(r, "bean")),
            spring("enabled", "a function with evidence per row (conditions)", p -> "from bean b select b.name, enabled(b)",
                    p -> {
                        Var<Bean> b = BeanFacts.BEAN.as("b");
                        return from(b).select(b.get(Bean.NAME), BeanFacts.ENABLED.call(b));
                    }, r -> n(r, "bean")),
            spring("bean-order", "orderedBy two functions read through dataflow", p -> "from bean b select b.name orderedBy priorityOrdered(b) then order(b)",
                    p -> {
                        Var<Bean> b = BeanFacts.BEAN.as("b");
                        return from(b).select(b.get(Bean.NAME)).orderedBy(BeanFacts.PRIORITY_ORDERED.call(b).then(BeanFacts.ORDER.call(b)));
                    }, r -> n(r, "bean")),
            spring("property", "environment: properties and their resolved values", p -> "from property p select p.key, p.value, propertyValue(p.key)",
                    p -> {
                        Var<Property> q = ConfigFacts.PROPERTY.as("p");
                        return from(q).select(q.get(Property.KEY), q.get(Property.VALUE), ConfigFacts.PROPERTY_VALUE.call(q.get(Property.KEY)));
                    }, r -> n(r, "property")),
            spring("annotation", "the annotation relation, every row", p -> "from annotation a select a.element, a.annotation",
                    p -> {
                        Var<MergedAnnotation> a = AnnotationFacts.ANNOTATION.as("a");
                        return from(a).select(a.get(MergedAnnotation.ELEMENT), a.get(MergedAnnotation.ANNOTATION));
                    }, r -> n(r, "annotation")),
            spring("navigate", "navigation over a multi-valued attribute", p -> "from method m, m.annotation a select m, a.annotation",
                    p -> {
                        Var<MethodRef> m = CodeFacts.METHOD.as("m");
                        Var<MergedAnnotation> a = m.get(AnnotationFacts.METHOD_ANNOTATIONS).as("a");
                        return from(m, a).select(m, a.get(MergedAnnotation.ANNOTATION));
                    }, r -> n(r, "method") * 2),
            spring("navigate-single", "navigation through a single-valued attribute, narrowed",
                    p -> "from bean b, b.class.annotation a where a === @Configuration select b.name, a.source",
                    p -> {
                        Var<Bean> b = BeanFacts.BEAN.as("b");
                        Var<MergedAnnotation> a = b.get(Bean.CLASS).get(AnnotationFacts.TYPE_ANNOTATIONS).as("a");
                        return from(b, a).where(a.eq(SpringFramework.CONFIGURATION)).select(b.get(Bean.NAME), a.get(MergedAnnotation.SOURCE));
                    }, r -> n(r, "bean") * 3),
            spring("union", "union narrowing: a == @A or a == @B, then a typed attribute",
                    p -> "from annotation a where a == @PreAuthorize or a == @PostAuthorize select a.element, a.value.text",
                    // Java names one annotation's attribute (a.@PreAuthorize.value.text): the two plans differ, so the text and Java times don't compare directly.
                    p -> {
                        Var<MergedAnnotation> a = AnnotationFacts.ANNOTATION.as("a");
                        return from(a).where(a.subtypeOf(SpringSecurity.PRE_AUTHORIZE).or(a.subtypeOf(SpringSecurity.POST_AUTHORIZE)))
                                .select(a.get(MergedAnnotation.ELEMENT), a.get(SpringSecurity.PreAuthorize.VALUE).get(Spel.TEXT));
                    }, r -> n(r, "annotation")),
            spring("trace", "grammar traces: the security configuration's access rules",
                    p -> "from trace s where s.kind == \"Access\" or s.kind == \"Not\" select s.effect, s.outcome, s.root",
                    p -> {
                        Var<TraceStep<?>> s = GrammarFacts.TRACE.as("s");
                        return from(s).where(s.get(TraceStep.KIND).eq("Access").or(s.get(TraceStep.KIND).eq("Not")))
                                .select(s.get(TraceStep.EFFECT), s.get(TraceStep.OUTCOME), s.get(TraceStep.ROOT));
                    }, r -> n(r, "trace")),
            spring("bean-join2", "two-way join: beans and their injection points", p -> "from bean b, injection i where i.bean == b select b.name, i.type",
                    p -> {
                        Var<Bean> b = BeanFacts.BEAN.as("b");
                        Var<Injection> i = BeanFacts.INJECTION.as("i");
                        return from(b, i).where(i.get(Injection.BEAN).eq(b)).select(b.get(Bean.NAME), i.get(Injection.TYPE_NAME));
                    }, r -> n(r, "bean") * n(r, "injection")),
            spring("bean-join3", "three-way join: a bean, an injection point, a bean of that type",
                    p -> "from bean b, injection i, bean c where i.bean == b and c.type == i.type select b.name, c.name",
                    p -> {
                        Var<Bean> b = BeanFacts.BEAN.as("b");
                        Var<Injection> i = BeanFacts.INJECTION.as("i");
                        Var<Bean> c = BeanFacts.BEAN.as("c");
                        return from(b, i, c).where(i.get(Injection.BEAN).eq(b).and(c.get(Bean.GENERIC_TYPE).eq(i.get(Injection.TYPE_NAME))))
                                .select(b.get(Bean.NAME), c.get(Bean.NAME));
                    }, r -> n(r, "bean") * n(r, "injection") * n(r, "bean")),
            spring("bean-not-exists", "anti-join: beans nothing injects into (not over an exists definition)",
                    p -> "def injected(b: Bean) = exists injection i where i.bean == b\nfrom bean b where not injected(b) select b.name",
                    null, r -> n(r, "bean") * n(r, "injection")),
            spring("bean-grouped", "groupedBy over a join's variable", p -> "from injection i select i.bean, count() groupedBy i.bean orderedBy count()",
                    p -> {
                        Var<Injection> i = BeanFacts.INJECTION.as("i");
                        return from(i).select(i.get(Injection.BEAN), Dsl.count()).groupedBy(i.get(Injection.BEAN)).orderedBy(Dsl.count());
                    }, r -> n(r, "injection")),
            new Shape("flow", "dataflow: where a field's value reaches a constructor", true,
                    p -> "with domain spring {\nflow " + p.anchors().flowSubject().orElseThrow() + " sink " + p.anchors().flowSink().orElseThrow() + "#new(..)\n}",
                    Optional.of(p -> {
                        String[] subject = p.anchors().flowSubject().orElseThrow().split("#");
                        return Flow.of(TypeRef.named(subject[0]).field(subject[1])).sink(TypeRef.named(p.anchors().flowSink().orElseThrow()).constructors()).query();
                    }), r -> 1, p -> p.spring() && p.anchors().flowSubject().isPresent()));

    static Optional<Shape> named(String id) {
        return ALL.stream().filter(shape -> shape.id().equals(id)).findFirst();
    }
}
