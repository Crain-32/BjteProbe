package dev.crain.bjteprobe.spring.web;

import dev.crain.bjteprobe.code.CodeIndex;
import dev.crain.bjteprobe.code.TypeName;
import dev.crain.bjteprobe.code.annotations.Annotated;
import dev.crain.bjteprobe.code.annotations.Merged;
import dev.crain.bjteprobe.code.annotations.MergedAnnotations;
import dev.crain.bjteprobe.codequery.CodeTypes;
import dev.crain.bjteprobe.core.Applicability;
import dev.crain.bjteprobe.core.Evidence;
import dev.crain.bjteprobe.core.Fact;
import dev.crain.bjteprobe.core.Location;
import dev.crain.bjteprobe.core.Symbol;
import dev.crain.bjteprobe.core.Tri;
import dev.crain.bjteprobe.core.VersionRange;
import dev.crain.bjteprobe.query.schema.Attr;
import dev.crain.bjteprobe.query.schema.Builtins;
import dev.crain.bjteprobe.query.schema.EntityType;
import dev.crain.bjteprobe.query.schema.EnumType;
import dev.crain.bjteprobe.query.schema.Extraction;
import dev.crain.bjteprobe.query.schema.FactAccess;
import dev.crain.bjteprobe.query.schema.FactStrategy;
import dev.crain.bjteprobe.query.schema.Fn1;
import dev.crain.bjteprobe.query.schema.FunctionContext;
import dev.crain.bjteprobe.query.schema.Prim;
import dev.crain.bjteprobe.query.schema.RelationDef;
import dev.crain.bjteprobe.spring.annotations.AnnotationFacts;
import dev.crain.bjteprobe.spring.annotations.SpringAnnotations;
import dev.crain.bjteprobe.spring.platform.SpringComponents;
import dev.crain.bjteprobe.spring.vocabulary.SpringFramework;
import dev.crain.bjteprobe.spring.vocabulary.SpringWeb;
import dev.crain.bjteprobe.spring.web.Handler.Stack;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Which beans Spring's annotated handler mappings take as handlers, by version: the {@code handlerDetection} relation
 * (a version fact) and the {@code isHandler(t)} function that reads it. {@code RequestMappingHandlerMapping.isHandler}
 * (MVC and WebFlux alike) asks {@code AnnotatedElementUtils.hasAnnotation(beanType, ..)}, which searches the type
 * hierarchy with meta-annotations:
 *
 * <ul>
 *   <li>Framework 5.3 (5.3.31): {@code @Controller} or {@code @RequestMapping}, so a {@code @Component} with a
 *       type-level {@code @RequestMapping} is a handler;</li>
 *   <li>6.0 on (6.0.0, 6.0.23, 6.2.19, 7.1.0): {@code @Controller} only.</li>
 * </ul>
 *
 * <p>Checked with {@code javap -c} of both classes in spring-webmvc and spring-webflux 5.3.31, 6.0.0, 6.0.23 (MVC),
 * 6.2.19 and 7.1.0. A row per stack whose dispatcher is on the classpath and per annotation; below 5.3 no
 * body ({@code NO_BODY}).
 */
public final class HandlerDetection {
    /**
     * A row of {@code handlerDetection}: an annotation that makes a bean's type a handler on a stack.
     *
     * @param annotation what {@code isHandler} asks the type hierarchy for
     * @param source     the {@code isHandler} method read
     */
    public record HandlerAnnotation(Stack stack, TypeName annotation, String reason, Location source) {
        public static final EntityType<HandlerAnnotation> TYPE = EntityType.of("HandlerDetection", HandlerAnnotation.class,
                row -> row.stack() + " @" + row.annotation().simpleName());
        public static final Attr<HandlerAnnotation, Stack> STACK = TYPE.attr("stack", EnumType.of(Stack.class), HandlerAnnotation::stack);
        public static final Attr<HandlerAnnotation, TypeName> ANNOTATION = TYPE.attr("annotation", CodeTypes.TYPE, HandlerAnnotation::annotation);
        public static final Attr<HandlerAnnotation, String> REASON = TYPE.attr("reason", Prim.STRING, HandlerAnnotation::reason);
        public static final Attr<HandlerAnnotation, Location> SOURCE = TYPE.attr("source", Builtins.LOCATION, HandlerAnnotation::source);
    }

    public static final RelationDef<HandlerAnnotation> HANDLER_DETECTION = RelationDef.of("handlerDetection", HandlerAnnotation.TYPE);

    private static final Applicability.InRange FIVE = new Applicability.InRange(SpringComponents.SPRING_FRAMEWORK, VersionRange.between("5.3", "6.0"));
    private static final Applicability.InRange SIX_ON = new Applicability.InRange(SpringComponents.SPRING_FRAMEWORK, VersionRange.atLeast("6.0"));

    static final FactStrategy FRAMEWORK_FIVE = FactStrategy.body("web.handler-detection.5.3", FIVE, List.of(HANDLER_DETECTION),
            extraction -> rows(extraction, List.of(SpringFramework.CONTROLLER, SpringFramework.REQUEST_MAPPING),
                    "isHandler accepts a type annotated (in its hierarchy) with @Controller or @RequestMapping (5.3.31)"));
    static final FactStrategy FRAMEWORK_SIX = FactStrategy.body("web.handler-detection.6.0", SIX_ON, List.of(HANDLER_DETECTION),
            extraction -> rows(extraction, List.of(SpringFramework.CONTROLLER),
                    "isHandler accepts a type annotated (in its hierarchy) with @Controller only: a type-level @RequestMapping no longer "
                            + "makes a handler (6.0.0, 6.0.23, 6.2.19, 7.1.0)"));

    /**
     * {@code isHandler(t)}: whether Spring's annotated handler mappings take a bean of type {@code t} as a handler, at
     * this version ({@code handlerDetection}): TRUE when the type or a supertype carries an accepted annotation,
     * directly or through meta-annotations; UNKNOWN where a supertype or an annotation can't be read; FALSE otherwise.
     */
    public static final Fn1<TypeName, Tri> IS_HANDLER = Fn1.of("isHandler", Prim.BOOL, "type", CodeTypes.TYPE, HandlerDetection::isHandler)
            .covering(new Applicability.InRange(SpringComponents.SPRING_FRAMEWORK, VersionRange.atLeast("5.3")));

    private HandlerDetection() {
    }

    public static List<FactStrategy> strategies() {
        return List.of(FRAMEWORK_FIVE, FRAMEWORK_SIX);
    }

    private static void rows(Extraction extraction, List<Symbol.TypeSym> annotations, String reason) {
        for (Stack stack : Stack.values()) {
            Symbol.TypeSym dispatcher = stack == Stack.SERVLET ? SpringFramework.DISPATCHER_SERVLET : SpringFramework.DISPATCHER_HANDLER;
            Tri present = extraction.scan().vocabulary().present(dispatcher);
            if (present == Tri.FALSE) {
                continue;
            }
            Symbol.TypeSym mapping = stack == Stack.SERVLET ? SpringWeb.MVC_REQUEST_MAPPING_HANDLER_MAPPING
                    : SpringWeb.WEBFLUX_REQUEST_MAPPING_HANDLER_MAPPING;
            Location source = Location.member(name(extraction, mapping), "isHandler");
            for (Symbol.TypeSym annotation : annotations) {
                Fact<HandlerAnnotation> row = Fact.of(new HandlerAnnotation(stack, TypeName.of(name(extraction, annotation)), reason, source),
                        new Evidence(reason, source));
                extraction.add(HANDLER_DETECTION, present == Tri.TRUE ? row : row.withTruth(Tri.UNKNOWN)
                        .because(new Evidence(dispatcher.id() + " may be on the classpath", Location.NOWHERE)));
            }
        }
    }

    private static String name(Extraction extraction, Symbol.TypeSym symbol) {
        return extraction.scan().vocabulary().resolve(symbol).names().stream().findFirst().orElse(symbol.candidates().getFirst().name());
    }

    private static Fact<Tri> isHandler(TypeName type, FunctionContext context) {
        return isHandler(type, null, context);
    }

    /**
     * Whether {@code type} is a handler on {@code stack} (any stack for null), labelled by the detection rows it rests on
     * and citing the annotation found.
     */
    static Fact<Tri> isHandler(TypeName type, Stack stack, FactAccess facts) {
        List<Fact<HandlerAnnotation>> rows = facts.rows(HANDLER_DETECTION).stream()
                .filter(row -> row.truth() != Tri.FALSE && (stack == null || row.value().stack() == stack)).toList();
        if (!CodeTypes.isClass(type)) {
            return Fact.of(Tri.FALSE);
        }
        if (rows.isEmpty()) {
            return Fact.of(Tri.FALSE, new Evidence("no annotated handler mapping: neither Spring MVC nor WebFlux is on the classpath",
                    Location.NOWHERE));
        }
        Location at = Location.type(type.binaryName());
        if (facts.scan().facet(CodeIndex.class).flatMap(index -> index.type(type)).isEmpty()) {
            return Fact.of(Tri.UNKNOWN, new Evidence(type.binaryName() + " isn't on the scanned classpath", at)).partial();
        }
        List<Merged> all = SpringAnnotations.of(facts).all(new Annotated.OnType(type), MergedAnnotations.Search.TYPE_HIERARCHY);
        for (Fact<HandlerAnnotation> row : rows) {
            for (Merged merged : all) {
                if (merged.type().equals(row.value().annotation())) {
                    String where = merged.declaredOn() instanceof Annotated.OnType on && !on.type().equals(type)
                            ? " (on its supertype " + on.type().binaryName() + ")" : "";
                    return row.withValue(Tri.TRUE).because(new Evidence(type.simpleName() + " has @" + row.value().annotation().simpleName()
                            + where + ": a handler", at));
                }
            }
        }
        Set<String> unread = new LinkedHashSet<>();
        all.stream().filter(merged -> !merged.complete()).forEach(merged -> unread.add("@" + merged.type().simpleName()));
        List<TypeName> missing = new ArrayList<>();
        facts.scan().facet(CodeIndex.class).ifPresent(index -> index.hierarchy().supertypes(type).stream()
                .filter(supertype -> index.type(supertype).isEmpty()).forEach(missing::add));
        Fact<Tri> answer = rows.getFirst().withValue(Tri.FALSE);
        for (Fact<HandlerAnnotation> row : rows.subList(1, rows.size())) {
            answer = answer.and(row);
        }
        if (!unread.isEmpty() || !missing.isEmpty()) {
            return answer.withValue(Tri.UNKNOWN).because(new Evidence(type.simpleName() + "'s annotations can't all be read: "
                    + String.join(", ", unread) + (missing.isEmpty() ? "" : (unread.isEmpty() ? "" : "; ") + "missing supertypes "
                    + missing.stream().map(TypeName::binaryName).toList()), at)).partial();
        }
        Set<String> accepted = new LinkedHashSet<>();
        rows.forEach(row -> accepted.add("@" + row.value().annotation().simpleName()));
        return answer.because(new Evidence(type.simpleName() + " has none of " + String.join(", ", accepted) + " in its type hierarchy", at));
    }

    /** The annotation symbols' names in this scan, for a test that a merged annotation is one of them. */
    static Set<String> names(Symbol symbol, FactAccess facts) {
        return AnnotationFacts.names(symbol, facts.scan());
    }
}
