package dev.crain.bjteprobe.spring.annotations;

import dev.crain.bjteprobe.code.MethodRef;
import dev.crain.bjteprobe.code.TypeName;
import dev.crain.bjteprobe.code.annotations.Annotated;
import dev.crain.bjteprobe.code.annotations.Merged;
import dev.crain.bjteprobe.codequery.CodeTypes;
import dev.crain.bjteprobe.core.Location;
import dev.crain.bjteprobe.core.Tri;
import dev.crain.bjteprobe.query.schema.Attr;
import dev.crain.bjteprobe.query.schema.Builtins;
import dev.crain.bjteprobe.query.schema.EntityType;
import dev.crain.bjteprobe.query.schema.MemberRef;
import dev.crain.bjteprobe.query.schema.Prim;
import java.util.List;
import java.util.stream.Collectors;

/**
 * A row of the {@code annotation} relation: an annotation present on a class, method, field or parameter, written
 * there or reached through meta-annotations, with its attributes merged after {@code @AliasFor} as Spring merges
 * them. Its typed attributes ({@code a.value}) are read once a where clause narrows the row to an annotation symbol
 * ({@link AnnotationFacts#MATCHER}). Its own attributes' names are kept apart from every typed attribute's (the
 * schema refuses a clash), so {@code a.source} means the same whatever {@code a} is narrowed to.
 *
 * @param element where it is present
 * @param merged  the annotation as Spring's lookup sees it there
 */
public record MergedAnnotation(Annotated element, Merged merged) {
    public static final EntityType<MergedAnnotation> TYPE = EntityType.of("MergedAnnotation", MergedAnnotation.class, MergedAnnotation::render);
    /** The annotation's class. */
    public static final Attr<MergedAnnotation, TypeName> ANNOTATION = TYPE.attr("annotation", CodeTypes.TYPE, MergedAnnotation::type);
    /** What it is on, as a query writes it: {@code com.acme.A}, {@code com.acme.A#run(java.lang.String)}, {@code com.acme.A#name}, or a method and {@code param 0}. */
    public static final Attr<MergedAnnotation, String> ELEMENT = TYPE.attr("element", Prim.STRING, row -> element(row.element()));
    /** {@code TYPE}, {@code FIELD}, {@code METHOD}, {@code CONSTRUCTOR} or {@code PARAMETER}, as Java's {@code ElementType} names them. */
    public static final Attr<MergedAnnotation, String> KIND = TYPE.attr("kind", Prim.STRING, row -> kind(row.element()));
    /** The class the element is, or is declared in. */
    public static final Attr<MergedAnnotation, TypeName> CLASS = TYPE.attr("class", CodeTypes.TYPE, row -> owner(row.element()));
    /** TRUE when it is written on the element, FALSE when it is there through meta-annotations. */
    public static final Attr<MergedAnnotation, Tri> DIRECT = TYPE.attr("direct", Prim.BOOL, row -> Tri.of(row.direct()));
    /** The annotation written on the element that brings it there: itself when direct, {@code @IsAdmin} for a {@code @PreAuthorize} it carries. */
    public static final Attr<MergedAnnotation, TypeName> ROOT = TYPE.attr("root", CodeTypes.TYPE, row -> row.merged().metaPath().getFirst());
    /**
     * Where it is written: on the element when direct, otherwise on the declaration of the annotation that carries
     * it as a meta-annotation. A merged attribute's value may come from an annotation nearer the element, through
     * {@code @AliasFor}.
     */
    public static final Attr<MergedAnnotation, Location> SOURCE = TYPE.attr("source", Builtins.LOCATION, MergedAnnotation::source);
    /**
     * Every attribute's merged value, as Java writes it, by name: {@code value={"classpath:a.properties"}, name=""}.
     * Untyped, for any annotation; a narrowed row reads its symbol's typed attributes by name ({@code a.value}).
     */
    public static final Attr<MergedAnnotation, String> ATTRIBUTES = TYPE.attr("attributes", Prim.STRING, row -> row.merged().values().entrySet()
            .stream().map(entry -> entry.getKey() + "=" + entry.getValue().render()).collect(Collectors.joining(", ")));

    public TypeName type() {
        return merged.type();
    }

    public boolean direct() {
        return merged.distance() == 0;
    }

    /** See {@link #SOURCE}. */
    public Location source() {
        List<TypeName> path = merged.metaPath();
        return direct() ? location(element) : Location.type(path.get(path.size() - 2).binaryName());
    }

    /** {@code @org.springframework.security.access.prepost.PreAuthorize on fixture.AdminService#reset()}. */
    public String render() {
        return "@" + type().binaryName() + " on " + element(element);
    }

    /** See {@link #ELEMENT}. */
    public static String element(Annotated element) {
        return switch (element) {
            case Annotated.OnType type -> type.type().binaryName();
            case Annotated.OnMethod method -> CodeTypes.render(method.method());
            case Annotated.OnField field -> field.owner().binaryName() + "#" + field.name();
            case Annotated.OnParameter parameter -> CodeTypes.render(parameter.method()) + " param " + parameter.index();
        };
    }

    /** Where the element is, as other code facts cite it. */
    public static Location location(Annotated element) {
        return switch (element) {
            case Annotated.OnType type -> Location.type(type.type().binaryName());
            case Annotated.OnMethod method -> member(method.method());
            case Annotated.OnField field -> Location.member(field.owner().binaryName(), field.name());
            case Annotated.OnParameter parameter -> member(parameter.method());
        };
    }

    private static Location member(MethodRef method) {
        return Location.member(method.owner().binaryName(), method.key().render());
    }

    private static String kind(Annotated element) {
        return switch (element) {
            case Annotated.OnType ignored -> "TYPE";
            case Annotated.OnMethod method -> method.method().name().equals(MemberRef.CONSTRUCTOR) ? "CONSTRUCTOR" : "METHOD";
            case Annotated.OnField ignored -> "FIELD";
            case Annotated.OnParameter ignored -> "PARAMETER";
        };
    }

    /** The class the element is, or is declared in. */
    public static TypeName owner(Annotated element) {
        return switch (element) {
            case Annotated.OnType type -> type.type();
            case Annotated.OnMethod method -> method.method().owner();
            case Annotated.OnField field -> field.owner();
            case Annotated.OnParameter parameter -> parameter.method().owner();
        };
    }
}
