package dev.crain.bjteprobe.spring.annotations;

import dev.crain.bjteprobe.code.AnnotationValue;
import dev.crain.bjteprobe.code.CodeIndex;
import dev.crain.bjteprobe.code.FieldInfo;
import dev.crain.bjteprobe.code.MethodInfo;
import dev.crain.bjteprobe.code.MethodRef;
import dev.crain.bjteprobe.code.TypeInfo;
import dev.crain.bjteprobe.code.TypeName;
import dev.crain.bjteprobe.code.annotations.Annotated;
import dev.crain.bjteprobe.code.ir.FieldRef;
import dev.crain.bjteprobe.code.annotations.Merged;
import dev.crain.bjteprobe.code.annotations.MergedAnnotations;
import dev.crain.bjteprobe.codequery.CodeFacts;
import dev.crain.bjteprobe.codequery.CodeScope;
import dev.crain.bjteprobe.codequery.CodeTypes;
import dev.crain.bjteprobe.codequery.Parameter;
import dev.crain.bjteprobe.core.Applicability;
import dev.crain.bjteprobe.core.Candidate;
import dev.crain.bjteprobe.core.Completeness;
import dev.crain.bjteprobe.core.Diagnostic;
import dev.crain.bjteprobe.core.Evidence;
import dev.crain.bjteprobe.core.Fact;
import dev.crain.bjteprobe.core.Location;
import dev.crain.bjteprobe.core.Scan;
import dev.crain.bjteprobe.core.Symbol;
import dev.crain.bjteprobe.core.Symbol.TypeSym;
import dev.crain.bjteprobe.core.Tri;
import dev.crain.bjteprobe.query.schema.AttrSym;
import dev.crain.bjteprobe.query.schema.Builtins;
import dev.crain.bjteprobe.query.schema.Extraction;
import dev.crain.bjteprobe.query.schema.FactAccess;
import dev.crain.bjteprobe.query.schema.FactStrategy;
import dev.crain.bjteprobe.query.schema.Fn2;
import dev.crain.bjteprobe.query.schema.FunctionContext;
import dev.crain.bjteprobe.query.schema.Matcher;
import dev.crain.bjteprobe.query.schema.MultiAttr;
import dev.crain.bjteprobe.query.schema.Prim;
import dev.crain.bjteprobe.query.schema.RelationDef;
import dev.crain.bjteprobe.query.schema.Rows;
import dev.crain.bjteprobe.query.syntax.Problem;
import dev.crain.bjteprobe.spring.spel.Spel;
import dev.crain.bjteprobe.spring.vocabulary.SpringVocabulary;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.ConcurrentHashMap;

/** The annotation facts, the merged-annotation function, and the {@code annotation} relation of merged rows. */
public final class AnnotationFacts {
    private static final TypeName REPEATABLE = TypeName.of("java.lang.annotation.Repeatable");

    /** One row per strategy that applies: whether convention-based overrides are honoured. */
    public static final RelationDef<AnnotationSemantics> ANNOTATION_SEMANTICS = RelationDef.of("annotationSemantics", AnnotationSemantics.TYPE);

    /**
     * Every annotation present on a class in scope, or on its fields, methods, constructors and their parameters:
     * written there or reached through meta-annotations, with attributes merged after {@code @AliasFor}. It searches
     * as {@link #HAS} does: the element itself, not its supertypes. The {@code scope} setting decides which classes,
     * as for the code relations.
     *
     * <ul>
     *   <li><b>One row per annotation type and element.</b> When an annotation is there both directly and through a
     *       meta-annotation, or through two, the row is the one Spring's lookup picks
     *       ({@code MergedAnnotations.get}): the nearest, so a direct use wins, then the first in declaration
     *       order.</li>
     *   <li><b>Repeatable annotations give one row per use</b> ({@code @PropertySource} twice is two rows, in
     *       declaration order), as Spring reads them ({@code MergedAnnotations.stream}, and {@code PropertySource}
     *       processing). The container javac writes ({@code @PropertySources}) keeps a row of its own too, as
     *       Spring's {@code isPresent} and {@code has} see it.</li>
     *   <li>A row whose annotation can't be read through (its class, or one on its meta path, is missing) is partial,
     *       and so is the relation: the annotations it carries are unknown.</li>
     *   <li>SpEL an attribute holds that Spring's parser rejects is a {@code MALFORMED_SPEL} warning, as well as the
     *       attribute's {@code problems}.</li>
     * </ul>
     */
    public static final RelationDef<MergedAnnotation> ANNOTATION = RelationDef.of("annotation", MergedAnnotation.TYPE);

    /**
     * {@code type has @A}: {@code A} is on the class, written there or reached through meta-annotations, with the
     * scanned Framework's merging rules. Only the class itself is searched, not its supertypes. UNKNOWN when the
     * class is missing, or when an annotation on it can't be read through (its own class is missing).
     */
    public static final Fn2<TypeName, TypeSym, Tri> HAS = Fn2.of("has", Prim.BOOL, "type", CodeTypes.TYPE, "annotation", Builtins.ANNOTATION,
            AnnotationFacts::has);

    /**
     * {@code a == @PreAuthorize}: the row is that annotation, written directly or through a meta-annotation (the
     * branch); {@code a === @PreAuthorize}: written directly (the node). It narrows {@code a} in a where clause, and
     * reads the symbol's typed attributes ({@link AttrSym}) by the spellings the scanned jars use. An annotation's
     * elements are its merged attributes, defaults included, unless its class is missing (the text shorthand
     * {@code a.text} for {@code a.value.text} needs one).
     */
    public static final Matcher<MergedAnnotation, TypeSym> MATCHER = Matcher.narrowing(MergedAnnotation.TYPE, Builtins.ANNOTATION,
            (row, symbol, reach, context) -> Fact.of(Tri.of(names(symbol, context.scan()).contains(row.type().binaryName())
                    && (reach == Matcher.Reach.BRANCH || row.direct()))),
            AnnotationFacts::read,
            (row, facts) -> row.merged().complete() ? Optional.of(List.copyOf(row.merged().values().keySet())) : Optional.empty());

    /**
     * {@code t.annotation}: a class's rows of {@link #ANNOTATION}, for a variable to range over
     * ({@code from type t, t.annotation a}). The rows are the relation's for that element, whatever the {@code scope}:
     * the scope decides which classes the relations list, not what is on a class reached another way
     * ({@code from bean b, b.class.annotation a}).
     */
    public static final MultiAttr<TypeName, MergedAnnotation> TYPE_ANNOTATIONS = CodeTypes.TYPE.many("annotation", MergedAnnotation.TYPE,
            (type, facts) -> on(new Annotated.OnType(type), facts));
    /** {@code m.annotation}: a method's or constructor's rows of {@link #ANNOTATION} (not its parameters'), as {@link #TYPE_ANNOTATIONS}. */
    public static final MultiAttr<MethodRef, MergedAnnotation> METHOD_ANNOTATIONS = CodeTypes.METHOD.many("annotation", MergedAnnotation.TYPE,
            (method, facts) -> on(new Annotated.OnMethod(method), facts));
    /** {@code f.annotation}: a field's rows of {@link #ANNOTATION}, as {@link #TYPE_ANNOTATIONS}. */
    public static final MultiAttr<FieldRef, MergedAnnotation> FIELD_ANNOTATIONS = CodeTypes.FIELD.many("annotation", MergedAnnotation.TYPE,
            (field, facts) -> on(new Annotated.OnField(field.owner(), field.name()), facts));
    /**
     * {@code p.annotation}: a parameter's rows of {@link #ANNOTATION} (its {@code PARAMETER} rows), as
     * {@link #TYPE_ANNOTATIONS}: {@code from method m, m.parameters p, p.annotation a where a == @RequestBody}.
     */
    public static final MultiAttr<Parameter, MergedAnnotation> PARAMETER_ANNOTATIONS = CodeTypes.PARAMETER.many("annotation", MergedAnnotation.TYPE,
            (parameter, facts) -> on(new Annotated.OnParameter(parameter.method(), parameter.index()), facts));

    private static final Object REPEATABLE_MEMO = new Object();

    /** Extracts {@link #ANNOTATION}, for the classes the {@code scope} setting lists. */
    public static final FactStrategy ANNOTATIONS = FactStrategy.of("annotations.merged", Applicability.ALWAYS, List.of(ANNOTATION),
            List.of(CodeScope.SETTING), AnnotationFacts::extract);

    private AnnotationFacts() {
    }

    private static Fact<Tri> has(TypeName type, TypeSym annotation, FunctionContext context) {
        if (!CodeTypes.isClass(type)) {
            // A primitive or an array, as a declaration's type: nothing is written on it.
            return Fact.of(Tri.FALSE);
        }
        CodeIndex index = context.scan().require(CodeIndex.class);
        Location at = Location.type(type.binaryName());
        if (index.type(type).isEmpty()) {
            return Fact.of(Tri.UNKNOWN, new Evidence(type.binaryName() + " isn't on the scanned classpath", at)).partial();
        }
        Set<String> names = names(annotation, context.scan());
        List<Merged> all = SpringAnnotations.of(context).all(new Annotated.OnType(type), MergedAnnotations.Search.DIRECT);
        if (all.stream().anyMatch(found -> names.contains(found.type().binaryName()))) {
            return Fact.of(Tri.TRUE);
        }
        return all.stream().filter(found -> !found.complete()).findFirst()
                .map(unread -> Fact.of(Tri.UNKNOWN, new Evidence("@" + unread.type().simpleName() + " can't be read through: its class is missing", at))
                        .partial())
                .orElse(Fact.of(Tri.FALSE));
    }

    /** A symbol's spellings in this scan; every candidate when none is there, since a missing library's names are still written in class files. */
    public static Set<String> names(Symbol symbol, Scan scan) {
        Set<String> names = new TreeSet<>(scan.vocabulary().resolve(symbol).names());
        if (names.isEmpty()) {
            symbol.candidates().forEach(candidate -> names.add(candidate.name()));
        }
        return names;
    }

    /** An attribute's merged value by the first of its spellings the row holds, read where the annotation is written. */
    private static Matcher.Read read(MergedAnnotation row, AttrSym<?> attribute, FactAccess facts) {
        Set<String> present = names(attribute.spellings(), facts.scan());
        for (Candidate candidate : attribute.spellings().candidates()) {
            Optional<AnnotationValue> value = present.contains(candidate.name()) ? row.merged().value(candidate.name()) : Optional.empty();
            if (value.isPresent()) {
                return new Matcher.Read(attribute.decode(value.get()), row.source());
            }
        }
        return new Matcher.Read(null, row.source());
    }

    private static void extract(Extraction extraction) {
        Map<TypeName, Boolean> repeatable = new HashMap<>();
        List<MergedAnnotation> unreadable = new ArrayList<>();
        List<MergedAnnotation> rows = new ArrayList<>();
        // Only called when the scan has a code index.
        CodeFacts.eachType(extraction, true, (type, info) -> {
            MergedAnnotations annotations = SpringAnnotations.of(extraction);
            CodeIndex index = extraction.scan().require(CodeIndex.class);
            for (Annotated element : elements(info.orElseThrow())) {
                for (Merged merged : rows(annotations.all(element, MergedAnnotations.Search.DIRECT), index, repeatable)) {
                    MergedAnnotation row = new MergedAnnotation(element, merged);
                    rows.add(row);
                    if (merged.complete()) {
                        extraction.add(ANNOTATION, Fact.of(row));
                    } else {
                        unreadable.add(row);
                        extraction.add(ANNOTATION, Fact.of(row).partial());
                    }
                }
            }
        });
        if (!unreadable.isEmpty()) {
            extraction.diagnose(unreadable(unreadable, "in scope"));
            extraction.partial();
        }
        malformedSpel(extraction, rows);
    }

    private static Diagnostic unreadable(List<MergedAnnotation> unreadable, String where) {
        List<String> types = unreadable.stream().map(row -> row.type().binaryName()).distinct().toList();
        return Diagnostic.warning("UNREADABLE_ANNOTATIONS", unreadable.size() + " annotations " + where + " can't be read through, because "
                + "their class is missing, so the annotations they carry are unknown: " + String.join(", ", types.subList(0, Math.min(5, types.size())))
                + (types.size() > 5 ? " and " + (types.size() - 5) + " more" : ""), Location.NOWHERE);
    }

    /**
     * The rows {@link #ANNOTATION} has for one element, by the same rules, for the code types' {@code annotation}
     * attributes. Partial, with the relation's diagnostics, where an annotation can't be read through; empty and
     * partial when the element's class can't be read. (A malformed SpEL attribute shows in its {@code problems}; the
     * {@code MALFORMED_SPEL} warning is the relation's.)
     */
    static Rows<MergedAnnotation> on(Annotated element, FactAccess facts) {
        Optional<CodeIndex> index = facts.scan().facet(CodeIndex.class);
        if (index.isEmpty()) {
            return new Rows<>(List.of(), Completeness.PARTIAL, List.of(Diagnostic.warning("NO_CODE_INDEX",
                    "The scan has no code index, so it lists no code", Location.NOWHERE)), List.of());
        }
        TypeName owner = MergedAnnotation.owner(element);
        if (element instanceof Annotated.OnType && !CodeTypes.isClass(owner)) {
            // A primitive or an array, as a declaration's type (p.type, m.returnType): nothing is written on it.
            return MultiAttr.complete(List.of());
        }
        if (index.get().type(owner).isEmpty()) {
            return new Rows<>(List.of(), Completeness.PARTIAL, List.of(Diagnostic.warning("UNREADABLE_CLASSES", owner.binaryName()
                    + " can't be read, so the annotations on " + MergedAnnotation.element(element) + " are unknown", Location.type(owner.binaryName()))),
                    List.of());
        }
        Map<TypeName, Boolean> repeatable = facts.memo(REPEATABLE_MEMO, ConcurrentHashMap::new);
        List<Fact<MergedAnnotation>> rows = new ArrayList<>();
        List<MergedAnnotation> unreadable = new ArrayList<>();
        for (Merged merged : rows(SpringAnnotations.of(facts).all(element, MergedAnnotations.Search.DIRECT), index.get(), repeatable)) {
            MergedAnnotation row = new MergedAnnotation(element, merged);
            if (merged.complete()) {
                rows.add(Fact.of(row));
            } else {
                unreadable.add(row);
                rows.add(Fact.of(row).partial());
            }
        }
        return unreadable.isEmpty() ? new Rows<>(rows, Completeness.COMPLETE, List.of(), List.of())
                : new Rows<>(rows, Completeness.PARTIAL, List.of(unreadable(unreadable, "on " + MergedAnnotation.element(element))), List.of());
    }

    /** The class, its fields, then its methods and constructors, each followed by its parameters. */
    private static List<Annotated> elements(TypeInfo type) {
        List<Annotated> elements = new ArrayList<>();
        elements.add(new Annotated.OnType(type.name()));
        for (FieldInfo field : type.fields()) {
            elements.add(new Annotated.OnField(type.name(), field.name()));
        }
        for (MethodInfo method : type.methods()) {
            if (CodeTypes.listed(method)) {
                elements.add(new Annotated.OnMethod(method.ref()));
                for (int i = 0; i < method.params().size(); i++) {
                    elements.add(new Annotated.OnParameter(method.ref(), i));
                }
            }
        }
        return elements;
    }

    /**
     * One row per annotation type, the nearest (they come nearest first, then in declaration order), except that a
     * repeatable annotation keeps every use.
     */
    private static List<Merged> rows(List<Merged> all, CodeIndex index, Map<TypeName, Boolean> repeatable) {
        Set<TypeName> seen = new HashSet<>();
        List<Merged> rows = new ArrayList<>();
        for (Merged merged : all) {
            if (seen.add(merged.type()) || repeatable.computeIfAbsent(merged.type(),
                    type -> index.type(type).flatMap(info -> info.annotation(REPEATABLE)).isPresent())) {
                rows.add(merged);
            }
        }
        return rows;
    }

    /**
     * A warning for each SpEL attribute whose text, as written, Spring's parser rejects: one per place it is written,
     * however many elements a composed annotation puts it on.
     */
    private static void malformedSpel(Extraction extraction, List<MergedAnnotation> rows) {
        List<AttrSym<?>> spel = SpringVocabulary.attributes().stream().filter(attribute -> attribute.type() == Spel.TYPE).toList();
        Map<AttrSym<?>, Set<String>> owners = new HashMap<>();
        spel.forEach(attribute -> owners.put(attribute, names(attribute.owner(), extraction.scan())));
        Set<Diagnostic> reported = new LinkedHashSet<>();
        for (MergedAnnotation row : rows) {
            for (AttrSym<?> attribute : spel) {
                if (!owners.get(attribute).contains(row.type().binaryName())
                        || !(read(row, attribute, extraction).value() instanceof Spel value)) {
                    continue;
                }
                value.problems(extraction).filter(Spel.Problems::malformed).ifPresent(problems -> reported.add(Diagnostic.warning("MALFORMED_SPEL",
                        "@" + row.type().simpleName() + "(" + Prim.STRING.render(value.text()) + ") is malformed SpEL, which Spring rejects: "
                                + problems.problems().stream().filter(Problem::isError).findFirst().orElseThrow().message(),
                        row.source())));
            }
        }
        reported.forEach(extraction::diagnose);
    }
}
