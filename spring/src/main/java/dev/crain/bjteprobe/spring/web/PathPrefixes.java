package dev.crain.bjteprobe.spring.web;

import dev.crain.bjteprobe.code.CodeIndex;
import dev.crain.bjteprobe.code.JvmType;
import dev.crain.bjteprobe.code.MethodInfo;
import dev.crain.bjteprobe.code.MethodKey;
import dev.crain.bjteprobe.code.input.Origin;
import dev.crain.bjteprobe.code.TypeName;
import dev.crain.bjteprobe.code.annotations.Annotated;
import dev.crain.bjteprobe.code.annotations.Merged;
import dev.crain.bjteprobe.code.annotations.MergedAnnotations;
import dev.crain.bjteprobe.codequery.CodeTypes;
import dev.crain.bjteprobe.core.Applicability;
import dev.crain.bjteprobe.core.Diagnostic;
import dev.crain.bjteprobe.core.Evidence;
import dev.crain.bjteprobe.core.Fact;
import dev.crain.bjteprobe.core.Location;
import dev.crain.bjteprobe.core.Symbol;
import dev.crain.bjteprobe.core.Tri;
import dev.crain.bjteprobe.dataflow.CallFact;
import dev.crain.bjteprobe.dataflow.Invocation;
import dev.crain.bjteprobe.dataflow.Summaries;
import dev.crain.bjteprobe.dataflow.Val;
import dev.crain.bjteprobe.query.schema.Attr;
import dev.crain.bjteprobe.query.schema.Builtins;
import dev.crain.bjteprobe.query.schema.EntityType;
import dev.crain.bjteprobe.query.schema.EnumType;
import dev.crain.bjteprobe.query.schema.Extraction;
import dev.crain.bjteprobe.query.schema.FactAccess;
import dev.crain.bjteprobe.query.schema.FactStrategy;
import dev.crain.bjteprobe.query.schema.Prim;
import dev.crain.bjteprobe.query.schema.RelationDef;
import dev.crain.bjteprobe.spring.annotations.AnnotationFacts;
import dev.crain.bjteprobe.spring.annotations.SpringAnnotations;
import dev.crain.bjteprobe.spring.beans.Bean;
import dev.crain.bjteprobe.spring.beans.BeanFacts;
import dev.crain.bjteprobe.spring.beans.BeanOrder;
import dev.crain.bjteprobe.spring.grammar.TraceStep;
import dev.crain.bjteprobe.spring.vocabulary.SpringWeb;
import dev.crain.bjteprobe.spring.web.Handler.Stack;
import dev.crain.bjteprobe.spring.web.RequestPattern.Part;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * The path prefixes the application's configurers add to handler mappings: the {@code pathPrefix} relation, read from
 * each {@code WebMvcConfigurer} bean's {@code configurePathMatch} and each {@code WebFluxConfigurer} bean's
 * {@code configurePathMatching}, where the code calls {@code PathMatchConfigurer.addPathPrefix(prefix, predicate)}.
 * Read through dataflow ({@link Summaries}), so the prefix is what the code fixes (a constant, a concatenation, a
 * placeholder Spring resolves) and a hole where it doesn't; the predicate is read when it is one of
 * {@code HandlerTypePredicate}'s factories or its builder, and otherwise its applicability is undetermined.
 *
 * <p>{@code RequestMappingHandlerMapping.getPathPrefix} takes the first prefix, in the order they were added, whose
 * predicate accepts the handler type ({@link #applies}), and resolves its placeholders. Not read: a configurer that
 * passes the {@code PathMatchConfigurer} to a method of its own (the relation is then partial, saying so), a
 * {@code WebMvcRegistrations} handler mapping of the application's own, and the order of several configurers' prefixes
 * (Spring's bean order).
 */
public final class PathPrefixes {
    /**
     * A row of {@code pathPrefix}: one {@code addPathPrefix} call.
     *
     * @param configurer the configurer bean whose method adds it
     * @param prefix     the prefix as written; a placeholder as written, a part the code doesn't fix as {@code <?>}
     * @param parts      the prefix as text and holes
     * @param selector   which handler types it is for
     * @param index      its place among the configurer's prefixes
     * @param source     the {@code addPathPrefix} call
     */
    public record PathPrefix(Bean configurer, Stack stack, String prefix, List<Part> parts, Selector selector, long index, Location source) {
        public static final EntityType<PathPrefix> TYPE = EntityType.of("PathPrefix", PathPrefix.class,
                row -> row.prefix() + " for " + row.selector().render());
        public static final Attr<PathPrefix, Bean> CONFIGURER = TYPE.attr("configurer", Bean.TYPE, PathPrefix::configurer);
        public static final Attr<PathPrefix, Stack> STACK = TYPE.attr("stack", EnumType.of(Stack.class), PathPrefix::stack);
        public static final Attr<PathPrefix, String> PREFIX = TYPE.attr("prefix", Prim.STRING, PathPrefix::prefix);
        /** The predicate as read: {@code forAnnotation(fixture.Api)}, or {@code ?} with what the code passes. */
        public static final Attr<PathPrefix, String> PREDICATE = TYPE.attr("predicate", Prim.STRING, row -> row.selector().render());
        public static final Attr<PathPrefix, Long> INDEX = TYPE.attr("index", Prim.INT, PathPrefix::index);
        public static final Attr<PathPrefix, Location> SOURCE = TYPE.attr("source", Builtins.LOCATION, PathPrefix::source);

        public PathPrefix {
            parts = List.copyOf(parts);
        }
    }

    /**
     * Which handler types a {@code HandlerTypePredicate} accepts: any of its base packages, assignable types or
     * annotations (none at all: every type), or, where the code doesn't show one, {@code unread} says what it passes.
     */
    public record Selector(List<String> packages, List<TypeName> types, List<TypeName> annotations, String unread) {
        static final Selector ANY = new Selector(List.of(), List.of(), List.of(), null);

        public Selector {
            packages = List.copyOf(packages);
            types = List.copyOf(types);
            annotations = List.copyOf(annotations);
        }

        static Selector unread(String why) {
            return new Selector(List.of(), List.of(), List.of(), why);
        }

        Selector plus(List<String> morePackages, List<TypeName> moreTypes, List<TypeName> moreAnnotations) {
            if (unread != null) {
                return this;
            }
            List<String> p = new ArrayList<>(packages);
            p.addAll(morePackages);
            List<TypeName> t = new ArrayList<>(types);
            t.addAll(moreTypes);
            List<TypeName> a = new ArrayList<>(annotations);
            a.addAll(moreAnnotations);
            return new Selector(p, t, a, null);
        }

        /** {@code forAnnotation(fixture.Api)}, {@code forAnyHandlerType()}, {@code ?(..)}. */
        public String render() {
            if (unread != null) {
                return "?(" + unread + ")";
            }
            List<String> parts = new ArrayList<>();
            packages.forEach(name -> parts.add("forBasePackage(" + name + ")"));
            types.forEach(type -> parts.add("forAssignableType(" + type.binaryName() + ")"));
            annotations.forEach(type -> parts.add("forAnnotation(" + type.binaryName() + ")"));
            return parts.isEmpty() ? "forAnyHandlerType()" : String.join(" or ", parts);
        }
    }

    public static final RelationDef<PathPrefix> PATH_PREFIX = RelationDef.of("pathPrefix", PathPrefix.TYPE);

    public static final FactStrategy PREFIXES = FactStrategy.of("web.path-prefixes", Applicability.ALWAYS, List.of(PATH_PREFIX), PathPrefixes::extract);

    private PathPrefixes() {
    }

    private static void extract(Extraction extraction) {
        CodeIndex index = extraction.scan().facet(CodeIndex.class).orElse(null);
        if (index == null) {
            return;
        }
        Summaries summaries = null;
        for (Fact<Bean> row : extraction.rows(BeanFacts.BEAN)) {
            if (row.truth() == Tri.FALSE) {
                continue;
            }
            TypeName type = objectType(row.value(), extraction);
            for (Stack stack : Stack.values()) {
                Symbol.TypeSym configurerType = stack == Stack.SERVLET ? SpringWeb.WEB_MVC_CONFIGURER : SpringWeb.WEB_FLUX_CONFIGURER;
                Set<String> configurers = AnnotationFacts.names(configurerType, extraction.scan());
                if (configurers.stream().noneMatch(name -> index.hierarchy().isSubtype(type, TypeName.of(name)) == Tri.TRUE)) {
                    continue;
                }
                Symbol.TypeSym configurerArgument = stack == Stack.SERVLET ? SpringWeb.MVC_PATH_MATCH_CONFIGURER : SpringWeb.WEBFLUX_PATH_MATCH_CONFIGURER;
                String method = stack == Stack.SERVLET ? "configurePathMatch" : "configurePathMatching";
                for (String argument : AnnotationFacts.names(configurerArgument, extraction.scan())) {
                    MethodKey key = new MethodKey(method, "(" + JvmType.of(TypeName.of(argument)).descriptor() + ")V");
                    MethodInfo declared = index.hierarchy().resolve(type, key).orElse(null);
                    if (declared == null || index.origin(declared.ref().owner()) != Origin.APPLICATION) {
                        continue;
                    }
                    if (summaries == null) {
                        summaries = Summaries.of(index);
                    }
                    read(extraction, summaries, row, stack, declared);
                }
            }
        }
    }

    /** The class of a bean's object: a {@code @Bean} method's object where the code shows it, else its declared class. */
    static TypeName objectType(Bean bean, FactAccess facts) {
        if (bean.kind() != Bean.Kind.BEAN_METHOD) {
            return bean.beanClass();
        }
        TypeName known = BeanOrder.objectClass(bean, facts).value();
        return known != null ? known : bean.beanClass();
    }

    private static void read(Extraction extraction, Summaries summaries, Fact<Bean> bean, Stack stack, MethodInfo method) {
        Location where = Location.member(method.ref().owner().binaryName(), method.ref().key().render());
        var analysis = summaries.analysis(method.ref());
        if (analysis.isEmpty()) {
            extraction.diagnose(Diagnostic.warning("PATH_PREFIX_UNREAD", CodeTypes.render(method.ref()) + " can't be analysed, so the path "
                    + "prefixes it adds are unknown", where));
            extraction.partial();
            return;
        }
        Set<String> owners = AnnotationFacts.names(SpringWeb.ADD_PATH_PREFIX.owner(), extraction.scan());
        long index = 0;
        for (CallFact call : analysis.get().flow().calls()) {
            Invocation invocation = call.invocation();
            boolean prefix = invocation.method().name().equals("addPathPrefix") && owners.contains(invocation.method().owner().binaryName())
                    && invocation.args().size() == 2;
            if (!prefix) {
                if (invocation.args().stream().anyMatch(argument -> argument instanceof Val.Param param && param.index() == 0)) {
                    extraction.diagnose(Diagnostic.warning("PATH_PREFIX_UNREAD", CodeTypes.render(method.ref()) + " passes its "
                            + "PathMatchConfigurer to " + CodeTypes.render(invocation.method()) + ", which may add path prefixes that aren't read",
                            TraceStep.location(invocation.site())));
                    extraction.partial();
                }
                continue;
            }
            Location site = TraceStep.location(invocation.site());
            List<Part> parts = MappingPaths.parts(invocation.args().get(0), site);
            Selector selector = selector(invocation.args().get(1), extraction);
            extraction.add(PATH_PREFIX, bean.withValue(new PathPrefix(bean.value(), stack, MappingPaths.text(parts), parts, selector, index++, site))
                    .because(new Evidence(CodeTypes.render(method.ref()) + " adds the path prefix " + MappingPaths.text(parts) + " for "
                            + selector.render(), site)));
        }
    }

    /** The predicate's reading, from {@code HandlerTypePredicate}'s factories and builder. */
    private static Selector selector(Val value, FactAccess facts) {
        Set<String> predicate = AnnotationFacts.names(SpringWeb.HANDLER_TYPE_PREDICATE, facts.scan());
        Set<String> builder = AnnotationFacts.names(SpringWeb.HANDLER_TYPE_PREDICATE_BUILDER, facts.scan());
        if (!(value instanceof Val.Call call)) {
            return Selector.unread(value.render());
        }
        String owner = call.method().owner().binaryName();
        String name = call.method().name();
        List<Val> args = call.args();
        if (predicate.contains(owner)) {
            return switch (name) {
                case "forAnyHandlerType" -> Selector.ANY;
                case "builder" -> Selector.ANY;
                case "forAnnotation" -> classes(args, value).map(types -> Selector.ANY.plus(List.of(), List.of(), types))
                        .orElse(Selector.unread(value.render()));
                case "forAssignableType" -> classes(args, value).map(types -> Selector.ANY.plus(List.of(), types, List.of()))
                        .orElse(Selector.unread(value.render()));
                case "forBasePackageClass" -> classes(args, value).map(types -> Selector.ANY.plus(packages(types), List.of(), List.of()))
                        .orElse(Selector.unread(value.render()));
                case "forBasePackage" -> strings(args).map(names -> Selector.ANY.plus(names.stream().map(PathPrefixes::dotted).toList(),
                        List.of(), List.of())).orElse(Selector.unread(value.render()));
                default -> Selector.unread(value.render());
            };
        }
        if (builder.contains(owner) && call.receiver().isPresent()) {
            Selector before = selector(call.receiver().get(), facts);
            return switch (name) {
                case "build" -> before;
                case "annotation" -> classes(args, value).map(types -> before.plus(List.of(), List.of(), types)).orElse(Selector.unread(value.render()));
                case "assignableType" -> classes(args, value).map(types -> before.plus(List.of(), types, List.of()))
                        .orElse(Selector.unread(value.render()));
                case "basePackageClass" -> classes(args, value).map(types -> before.plus(packages(types), List.of(), List.of()))
                        .orElse(Selector.unread(value.render()));
                case "basePackage" -> strings(args).map(names -> before.plus(names.stream().map(PathPrefixes::dotted).toList(), List.of(),
                        List.of())).orElse(Selector.unread(value.render()));
                default -> Selector.unread(value.render());
            };
        }
        return Selector.unread(value.render());
    }

    /** {@code HandlerTypePredicate}'s {@code addBasePackage}: a package name with a trailing dot, as it compares them. */
    private static String dotted(String name) {
        return name.endsWith(".") ? name : name + ".";
    }

    private static List<String> packages(List<TypeName> types) {
        return types.stream().map(type -> dotted(type.packageName())).toList();
    }

    /** The class literals of a varargs argument, when the code fixes every one. */
    private static java.util.Optional<List<TypeName>> classes(List<Val> args, Val whole) {
        List<Val> elements = elements(args);
        if (elements == null) {
            return java.util.Optional.empty();
        }
        List<TypeName> types = new ArrayList<>();
        for (Val element : elements) {
            if (!(element instanceof Val.ClassLit literal)) {
                return java.util.Optional.empty();
            }
            types.add(CodeTypes.declared(literal.type()));
        }
        return java.util.Optional.of(types);
    }

    /** The strings of a varargs argument, when the code fixes every one. */
    private static java.util.Optional<List<String>> strings(List<Val> args) {
        List<Val> elements = elements(args);
        if (elements == null) {
            return java.util.Optional.empty();
        }
        List<String> texts = new ArrayList<>();
        for (Val element : elements) {
            if (!(element instanceof Val.Const constant && constant.value() instanceof String text)) {
                return java.util.Optional.empty();
            }
            texts.add(text);
        }
        return java.util.Optional.of(texts);
    }

    private static List<Val> elements(List<Val> args) {
        if (args.size() != 1) {
            return null;
        }
        if (args.getFirst() instanceof Val.ArrayOf array && array.anyIndex().isEmpty()) {
            return List.copyOf(array.elements().values());
        }
        return null;
    }

    /**
     * Whether {@code predicate} accepts {@code type}, as {@code HandlerTypePredicate.test} decides: a base package its
     * name starts with, a type it is assignable to, an annotation {@code AnnotationUtils.findAnnotation} finds on it
     * (its hierarchy, through meta-annotations); every type for none; UNKNOWN where the predicate or the type can't be
     * read.
     */
    static Fact<Tri> applies(Selector selector, TypeName type, FactAccess facts) {
        Location at = Location.type(type.binaryName());
        if (selector.unread() != null) {
            return Fact.of(Tri.UNKNOWN, new Evidence("the path prefix's predicate isn't read: " + selector.render(), at));
        }
        if (selector.packages().isEmpty() && selector.types().isEmpty() && selector.annotations().isEmpty()) {
            return Fact.of(Tri.TRUE);
        }
        Tri answer = Tri.FALSE;
        for (String name : selector.packages()) {
            if (type.binaryName().startsWith(name)) {
                return Fact.of(Tri.TRUE, new Evidence(type.binaryName() + " is in the package " + name, at));
            }
        }
        CodeIndex index = facts.scan().facet(CodeIndex.class).orElse(null);
        for (TypeName supertype : selector.types()) {
            Tri subtype = index == null ? Tri.UNKNOWN : supertype.equals(type) ? Tri.TRUE : index.hierarchy().isSubtype(type, supertype);
            if (subtype == Tri.TRUE) {
                return Fact.of(Tri.TRUE, new Evidence(type.simpleName() + " is a " + supertype.simpleName(), at));
            }
            answer = answer.or(subtype);
        }
        if (!selector.annotations().isEmpty()) {
            List<Merged> all = SpringAnnotations.of(facts).all(new Annotated.OnType(type), MergedAnnotations.Search.TYPE_HIERARCHY);
            Set<TypeName> found = all.stream().map(Merged::type).collect(Collectors.toSet());
            for (TypeName annotation : selector.annotations()) {
                if (found.contains(annotation)) {
                    return Fact.of(Tri.TRUE, new Evidence(type.simpleName() + " has @" + annotation.simpleName(), at));
                }
            }
            if (all.stream().anyMatch(merged -> !merged.complete())) {
                answer = answer.or(Tri.UNKNOWN);
            }
        }
        return Fact.of(answer, new Evidence(answer == Tri.FALSE ? type.simpleName() + " isn't one " + selector.render() + " accepts"
                : "whether " + selector.render() + " accepts " + type.simpleName() + " isn't known", at));
    }
}
