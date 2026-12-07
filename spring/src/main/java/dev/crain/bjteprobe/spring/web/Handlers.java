package dev.crain.bjteprobe.spring.web;

import dev.crain.bjteprobe.code.CodeIndex;
import dev.crain.bjteprobe.code.MethodInfo;
import dev.crain.bjteprobe.code.MethodRef;
import dev.crain.bjteprobe.code.TypeInfo;
import dev.crain.bjteprobe.code.TypeName;
import dev.crain.bjteprobe.code.ir.Block;
import dev.crain.bjteprobe.code.ir.Body;
import dev.crain.bjteprobe.code.ir.Expr;
import dev.crain.bjteprobe.code.ir.Stmt;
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
import dev.crain.bjteprobe.query.schema.Extraction;
import dev.crain.bjteprobe.query.schema.FactAccess;
import dev.crain.bjteprobe.query.schema.FactStrategy;
import dev.crain.bjteprobe.query.schema.Fn1;
import dev.crain.bjteprobe.query.schema.RelationDef;
import dev.crain.bjteprobe.spring.annotations.AnnotationFacts;
import dev.crain.bjteprobe.spring.annotations.MergedAnnotation;
import dev.crain.bjteprobe.spring.annotations.SpringAnnotations;
import dev.crain.bjteprobe.spring.beans.Bean;
import dev.crain.bjteprobe.spring.beans.BeanFacts;
import dev.crain.bjteprobe.spring.beans.Enabled;
import dev.crain.bjteprobe.spring.beans.StartupRefused;
import dev.crain.bjteprobe.spring.environment.ConfigFacts;
import dev.crain.bjteprobe.spring.environment.Property;
import dev.crain.bjteprobe.spring.environment.PropertyKey;
import dev.crain.bjteprobe.spring.platform.SpringComponents;
import dev.crain.bjteprobe.spring.platform.WebApplication;
import dev.crain.bjteprobe.spring.platform.WebApplication.WebApplicationType;
import dev.crain.bjteprobe.spring.platform.WebApplicationTypes;
import dev.crain.bjteprobe.spring.vocabulary.SpringBoot;
import dev.crain.bjteprobe.spring.vocabulary.SpringFramework;
import dev.crain.bjteprobe.spring.web.Handler.Kind;
import dev.crain.bjteprobe.spring.web.Handler.Stack;
import dev.crain.bjteprobe.spring.web.MappingPaths.Patterns;
import dev.crain.bjteprobe.spring.web.MappingPaths.Rules;
import dev.crain.bjteprobe.spring.web.PathPrefixes.PathPrefix;
import dev.crain.bjteprobe.spring.web.RequestPattern.Part;
import dev.crain.bjteprobe.spring.web.RequestPattern.Text;
import java.lang.reflect.AccessFlag;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Function;

/**
 * The {@code handler} relation's annotated rows: every method Spring's {@code RequestMappingHandlerMapping} maps, for
 * every bean whose type passes {@code isHandler} ({@link HandlerDetection}), as Spring builds its
 * {@code RequestMappingInfo}:
 *
 * <ul>
 *   <li><b>Methods.</b> Those {@code MethodIntrospector} finds on the handler's class: its own and its superclasses'
 *       (an inherited method keeps its declaring class), and its interfaces' default methods; never a bridge or
 *       another compiler-made method, whose annotations javac copies. An abstract method is mapped through the method
 *       implementing it.</li>
 *   <li><b>Mapping.</b> {@code findMergedAnnotation(method, RequestMapping.class)} and the same on the class: merged
 *       after {@code @AliasFor} ({@code @GetMapping("/a")}, a composed annotation of the application's), searched
 *       through the type hierarchy, so an interface's or a superclass's mapping is inherited, a generic one through
 *       its erasure.</li>
 *   <li><b>Combination</b>, by version ({@link Rules}): the class's patterns with the method's
 *       ({@code AntPathMatcher.combine} or {@code PathPattern.combine}, by the stack's dialect), the methods' union,
 *       {@code params} and {@code headers} both, {@code consumes}, {@code produces} and 7.0's {@code version} the
 *       method's over the class's; then the first {@code addPathPrefix} prefix whose predicate accepts the class
 *       ({@link PathPrefixes}).</li>
 *   <li><b>The request as Security sees it.</b> {@code spring.mvc.servlet.path}'s prefix before each pattern (MVC), in
 *       the stack's dialect ({@code mvcPathMatching}, {@code webfluxPathMatching}); GET also answers HEAD; a placeholder
 *       is a hole, resolved at query time by {@code resolvePlaceholders}. {@code spring.webflux.base-path} is a
 *       context path, outside it.</li>
 * </ul>
 *
 * <p>Where something a row depends on isn't known (the stack, the dialect, the servlet path in a profile-specific
 * document, whether a conditional configurer's prefix applies), there is a row per reading, each UNKNOWN, saying when it
 * holds. The bodies cover Framework 5.3 on; below, {@code NO_BODY}. Read only when a query reads {@code handler}.
 *
 * <p>Not modelled: server-side {@code @HttpExchange} (6.1 on), a custom {@code RequestCondition}, the mapping lookup's
 * change in 6.1.4 (the first annotated method in the hierarchy rather than the nearest annotation, which differs only
 * where a method and one it overrides both carry mappings at different meta-distances), Kotlin's {@code $suspendImpl},
 * and {@code headers} naming {@code Accept} or {@code Content-Type}, which Spring moves to {@code produces} and
 * {@code consumes}.
 */
public final class Handlers {
    public static final RelationDef<Handler> HANDLER = RelationDef.of("handler", Handler.TYPE);

    /**
     * {@code resolvePlaceholders(r)}: a request pattern with its placeholders ({@code ${api.base}}, holes in a
     * {@code handler}'s {@code request}) resolved by the config under the statement's assumptions; one the config
     * doesn't decide stays a hole (see {@link MappingPaths#resolvePlaceholders}). A spring.web function: it reads the
     * environment's, as {@code resolve(text)} does.
     */
    public static final Fn1<RequestPattern, RequestPattern> RESOLVE_PLACEHOLDERS = Fn1.of("resolvePlaceholders", RequestPattern.TYPE, "pattern",
            RequestPattern.TYPE, MappingPaths::resolvePlaceholders);

    /** Framework 5.3.0 to 6.0.4: an empty mapping maps {@code ""} alone. */
    static final FactStrategy FIVE = body("5.3", VersionRange.between("5.3", "6.0.5"), new Rules(false, false, false));
    /** 6.0.5 to 6.0.9: a class and a method mapping with no paths together map {@code ""} and {@code "/"} (312db36849). */
    static final FactStrategy SIX_FIVE = body("6.0.5", VersionRange.between("6.0.5", "6.0.10"), new Rules(true, false, false));
    /** 6.0.10 to 6.2.7: so does a method mapping with no path and no class mapping, MVC and WebFlux (bbab4faf7a). */
    static final FactStrategy SIX_TEN = body("6.0.10", VersionRange.between("6.0.10", "6.2.8"), new Rules(true, true, false));
    /** 6.2.8 on (6.2.19, 7.1.0): {@code PathPattern.combine} drops a first pattern's trailing {@code /**} (4a46d957f3). */
    static final FactStrategy SIX_TWO_EIGHT = body("6.2.8", VersionRange.atLeast("6.2.8"), new Rules(true, true, true));

    private Handlers() {
    }

    public static List<FactStrategy> strategies() {
        return List.of(FIVE, SIX_FIVE, SIX_TEN, SIX_TWO_EIGHT, FunctionalHandlers.FUNCTIONAL);
    }

    private static FactStrategy body(String id, VersionRange range, Rules rules) {
        return FactStrategy.body("web.handler.annotated." + id, new Applicability.InRange(SpringComponents.SPRING_FRAMEWORK, range),
                List.of(HANDLER), extraction -> extract(extraction, rules));
    }

    private static void extract(Extraction extraction, Rules rules) {
        CodeIndex index = extraction.scan().facet(CodeIndex.class).orElse(null);
        if (index == null) {
            return;
        }
        List<Fact<Stack>> stacks = stacks(extraction);
        if (stacks.isEmpty()) {
            return;
        }
        MergedAnnotations annotations = SpringAnnotations.of(extraction);
        Set<String> requestMapping = AnnotationFacts.names(SpringFramework.REQUEST_MAPPING, extraction.scan());
        List<Fact<PathPrefix>> prefixes = extraction.rows(PathPrefixes.PATH_PREFIX).stream().filter(row -> row.truth() != Tri.FALSE).toList();
        Map<Stack, List<Fact<PathDialect>>> dialects = new LinkedHashMap<>();
        List<Fact<List<Part>>> servletPaths = null;
        for (Fact<Bean> bean : extraction.rows(BeanFacts.BEAN)) {
            if (bean.truth() == Tri.FALSE) {
                continue;
            }
            TypeName type = PathPrefixes.objectType(bean.value(), extraction);
            for (Fact<Stack> stack : stacks) {
                Fact<Tri> handler = HandlerDetection.isHandler(type, stack.value(), extraction);
                if (handler.value() == Tri.FALSE) {
                    continue;
                }
                Optional<Merged> typeMapping = annotations.findAny(new Annotated.OnType(type), requestMapping, MergedAnnotations.Search.TYPE_HIERARCHY);
                List<Fact<PathDialect>> stackDialects = dialects.computeIfAbsent(stack.value(), each -> each == Stack.SERVLET
                        ? PathMatching.mvcDialects(extraction) : PathMatching.webfluxDialects(extraction));
                List<Fact<List<Part>>> stackPaths;
                if (stack.value() == Stack.SERVLET) {
                    if (servletPaths == null) {
                        servletPaths = servletPaths(extraction);
                        refusedServletPaths(extraction);
                    }
                    stackPaths = servletPaths;
                } else {
                    stackPaths = List.of(Fact.of(List.of()));
                }
                List<Fact<Optional<PathPrefix>>> choices = prefixChoices(type, stack.value(), prefixes, extraction);
                Fact<?> label = label(bean, stack, handler.withTruth(handler.value() == Tri.TRUE ? handler.truth() : Tri.UNKNOWN));
                Tri enabled = Enabled.of(bean.value(), extraction, List.of()).value();
                for (Mapped method : methods(type, index, ref -> annotations.findAny(new Annotated.OnMethod(ref), requestMapping,
                        MergedAnnotations.Search.TYPE_HIERARCHY))) {
                    for (Fact<PathDialect> dialect : stackDialects) {
                        for (Fact<Optional<PathPrefix>> choice : choices) {
                            for (Fact<List<Part>> servletPath : stackPaths) {
                                Handler row = row(bean.value(), type, stack.value(), method.invoked().ref(), typeMapping, method.mapping(),
                                        dialect.value(), choice.value(), servletPath.value(), rules);
                                extraction.add(HANDLER, label(label, dialect, choice, servletPath).withValue(row));
                                // Refused whichever servlet path applies: the readings are alternatives, the pattern the same.
                                refusedPatterns(extraction, row, dialect.value(), label(label, dialect, choice).truth().and(enabled));
                            }
                        }
                    }
                }
            }
        }
    }

    /**
     * A pattern PathPatternParser rejects: {@code **} or a capture of the rest ({@code {*rest}}) before the end
     * ("No more pattern data allowed after {*...} or ** pattern element"), which stops the application when Spring
     * registers the mapping ({@code STARTUP_REFUSED}). Framework 5.3 combines a class's {@code /cls/**} with a method's
     * {@code /m} into such a pattern; 6.0 on doesn't.
     */
    private static void refusedPatterns(Extraction extraction, Handler row, PathDialect dialect, Tri reached) {
        if (dialect.kind() != PathDialect.Kind.PATH_PATTERN) {
            return;
        }
        for (String pattern : row.patterns()) {
            String[] segments = pattern.split("/", -1);
            for (int i = 0; i < segments.length - 1; i++) {
                if (segments[i].equals("**") || segments[i].startsWith("{*")) {
                    StartupRefused.of(reached, "The mapping " + pattern + " of " + render(row.method()), "PathPatternParser rejects " + segments[i]
                            + " before the end of a pattern (PatternParseException: No more pattern data allowed after {*...} or ** pattern element)",
                            "if Spring maps it with a PathPatternParser", row.source()).ifPresent(extraction::diagnose);
                    break;
                }
            }
        }
    }

    /**
     * A {@code spring.mvc.servlet.path} Boot refuses ({@code STARTUP_REFUSED}): one with a wildcard ("Path must not
     * contain wildcards"), or one that doesn't start with {@code /}, which makes the error page's location relative
     * ("Error page location [sv/error] must start with a '/'"). For sure where the value applies (the last declaration in a
     * document every profile reads), maybe where it is in a profile-specific document.
     */
    private static void refusedServletPaths(Extraction extraction) {
        List<Property> declared = values(extraction, SpringBoot.MVC_SERVLET_PATH);
        List<Property> everywhere = declared.stream().filter(property -> !property.document().profileSpecific()).toList();
        for (Property property : declared) {
            Tri applies = property.document().profileSpecific() ? Tri.UNKNOWN : Tri.of(property == everywhere.getLast());
            String value = property.value().trim();
            String what = property.key() + "=" + property.value() + " in " + property.document().render();
            if (value.contains("*")) {
                StartupRefused.of(applies, what, "Boot maps the DispatcherServlet at a path without wildcards (IllegalArgumentException: Path must "
                        + "not contain wildcards)", "if that document applies", property.source()).ifPresent(extraction::diagnose);
            } else if (!value.isEmpty() && !value.startsWith("/")) {
                StartupRefused.of(applies, what, "the error page's location under it doesn't start with a / (IllegalArgumentException: Error page "
                        + "location [" + value + "/error] must start with a '/')", "if that document applies", property.source()).ifPresent(extraction::diagnose);
            }
        }
    }

    /**
     * The label of a row resting on {@code parts}: their truth, completeness and assumptions, and the evidence of those
     * that aren't TRUE, which says when the row holds. A TRUE part's evidence (the stack Boot deduces, the dialect's
     * defaults) is its own relation's to show.
     */
    private static Fact<Object> label(Fact<?>... parts) {
        Fact<Object> label = Fact.of(null);
        for (Fact<?> part : parts) {
            label = label.and(part.truth() == Tri.TRUE ? new Fact<>(null, part.truth(), part.completeness(), List.of(), part.assumptions()) : part);
        }
        return label;
    }

    /** One row: the class's and the method's mappings combined, prefixed, and read as a request. */
    private static Handler row(Bean bean, TypeName type, Stack stack, MethodRef method, Optional<Merged> typeMapping, Merged methodMapping,
            PathDialect dialect, Optional<PathPrefix> prefix, List<Part> servletPath, Rules rules) {
        Patterns patterns = Patterns.of(methodMapping.strings("path"));
        if (typeMapping.isPresent()) {
            patterns = MappingPaths.combine(Patterns.of(typeMapping.get().strings("path")), patterns, dialect, rules);
        }
        if (patterns.empty() && rules.rootWhenEmpty()) {
            patterns = Patterns.ROOT;
        }
        Location source = MergedAnnotation.location(methodMapping.declaredOn());
        List<List<Part>> paths = new ArrayList<>();
        for (String pattern : patterns.values()) {
            paths.add(MappingPaths.parts(pattern, source));
        }
        if (prefix.isPresent()) {
            paths = prefixed(prefix.get().parts(), paths, dialect, rules, source);
        }
        Set<String> methods = new TreeSet<>();
        typeMapping.ifPresent(mapping -> methods.addAll(mapping.enumNames("method")));
        methods.addAll(methodMapping.enumNames("method"));
        List<RequestPattern> requests = new ArrayList<>();
        for (List<Part> path : paths) {
            requests.add(RequestPattern.of(join(servletPath, path), dialect));
        }
        // A request this maps: Security's MvcRequestMatcher reads it as the mapping does, not by its fallback.
        RequestPattern request = RequestPattern.union(requests).handlerMethods(methods).asMapped();
        MethodRef mappingMethod = methodMapping.declaredOn() instanceof Annotated.OnMethod on ? on.method() : method;
        return new Handler(Kind.ANNOTATED, bean, method, type, stack, paths.stream().map(MappingPaths::text).toList(), List.copyOf(methods),
                request, overriding(typeMapping, methodMapping, "consumes"), overriding(typeMapping, methodMapping, "produces"),
                both(typeMapping, methodMapping, "params"), both(typeMapping, methodMapping, "headers"), version(typeMapping, methodMapping),
                mappingMethod, source, method);
    }

    /** The prefix combined with each pattern, as {@code RequestMappingInfo.paths(prefix).build().combine(info)}. */
    private static List<List<Part>> prefixed(List<Part> prefix, List<List<Part>> paths, PathDialect dialect, Rules rules, Location source) {
        List<List<Part>> out = new ArrayList<>();
        if (MappingPaths.textual(prefix) && paths.stream().allMatch(MappingPaths::textual)) {
            Patterns prefixes = Patterns.of(List.of(MappingPaths.text(prefix)));
            Patterns combined = MappingPaths.combine(prefixes, Patterns.of(paths.stream().map(MappingPaths::text).toList()), dialect, rules);
            for (String pattern : combined.values()) {
                out.add(MappingPaths.parts(pattern, source));
            }
            return out;
        }
        for (List<Part> path : paths) {
            out.add(join(prefix, path));
        }
        return out;
    }

    /** Two runs of parts with one slash between them. */
    static List<Part> join(List<Part> first, List<Part> second) {
        if (first.isEmpty()) {
            return second;
        }
        List<Part> parts = new ArrayList<>(first);
        List<Part> rest = new ArrayList<>(second);
        boolean ends = parts.getLast() instanceof Text last && last.text().endsWith("/");
        boolean starts = !rest.isEmpty() && rest.getFirst() instanceof Text head && head.text().startsWith("/");
        if (ends && starts) {
            rest.set(0, new Text(((Text) rest.getFirst()).text().substring(1)));
        } else if (!ends && !starts && !rest.isEmpty()) {
            parts.add(new Text("/"));
        }
        parts.addAll(rest);
        return parts;
    }

    private static List<String> overriding(Optional<Merged> type, Merged method, String attribute) {
        List<String> own = method.strings(attribute);
        return !own.isEmpty() || type.isEmpty() ? own : type.get().strings(attribute);
    }

    private static List<String> both(Optional<Merged> type, Merged method, String attribute) {
        Set<String> all = new LinkedHashSet<>();
        type.ifPresent(mapping -> all.addAll(mapping.strings(attribute)));
        all.addAll(method.strings(attribute));
        return List.copyOf(all);
    }

    private static String version(Optional<Merged> type, Merged method) {
        String own = method.string("version").orElse("");
        return !own.isEmpty() || type.isEmpty() ? own : type.get().string("version").orElse("");
    }

    /** A method Spring maps on a handler class: the method it invokes, and its mapping annotation. */
    record Mapped(MethodInfo invoked, Merged mapping) {
    }

    /**
     * The methods {@code MethodIntrospector.selectMethods} maps on {@code type}, with their mappings ({@code mapping}
     * reads a method's mapping annotation, its overridden methods' included): its own and its superclasses' (not
     * {@code Object}'s), the most specific of each signature, and its interfaces' default methods; no constructor, and
     * no abstract method (it is mapped through its implementation).
     *
     * <p>A compiler-made bridge is no method of its own, but it decides which superclass methods Spring maps. Where it
     * stands for an override (a generic method the class overrides with its own type), the superclass method of its
     * signature is that override, which Spring's {@code BridgeMethodResolver.findBridgedMethod} maps once. Where it
     * stands for a method the class inherits ({@link #bridgedMethod}), Spring maps the bridge, which
     * {@code ClassUtils.getMostSpecificMethod} finds on the class, and invokes the inherited method: a visibility bridge
     * (javac's public copy of a public method of a package-private superclass), or a bridge implementing a generic
     * interface method with an inherited one, whose mapping is read through the bridge, the interface's included. Such a
     * bridge with a signature of its own isn't mapped where the inherited method has a mapping of its own, as
     * {@code MethodIntrospector} skips a bridge whose bridged method has one.
     */
    static List<Mapped> methods(TypeName type, CodeIndex index, Function<MethodRef, Optional<Merged>> mapping) {
        Map<String, Optional<Mapped>> found = new LinkedHashMap<>();
        Set<String> bridged = new LinkedHashSet<>();
        TypeName current = type;
        Set<TypeName> seen = new LinkedHashSet<>();
        while (current != null && !current.equals(TypeName.OBJECT) && seen.add(current)) {
            Optional<TypeInfo> info = index.type(current);
            if (info.isEmpty()) {
                break;
            }
            for (MethodInfo method : info.get().methods()) {
                String key = method.name() + method.ref().descriptor();
                if (found.containsKey(key) || bridged.contains(key)) {
                    continue;
                }
                if (mappable(method)) {
                    found.put(key, mapping.apply(method.ref()).map(merged -> new Mapped(method, merged)));
                } else if (method.is(AccessFlag.BRIDGE)) {
                    Optional<MethodInfo> inherited = bridgedMethod(type, method, index)
                            .filter(target -> index.hierarchy().superclasses(method.ref().owner()).contains(target.ref().owner()));
                    if (inherited.isEmpty()) {
                        bridged.add(key);
                        continue;
                    }
                    MethodInfo target = inherited.get();
                    Optional<Merged> own = mapping.apply(target.ref());
                    if (!target.key().equals(method.key()) && own.isPresent()) {
                        bridged.add(key);
                        continue;
                    }
                    found.put(key, own.or(() -> mapping.apply(method.ref())).map(merged -> new Mapped(target, merged)));
                }
            }
            current = info.get().superclass().orElse(null);
        }
        for (TypeName supertype : index.hierarchy().supertypes(type)) {
            index.type(supertype).filter(TypeInfo::isInterface).ifPresent(info -> info.methods().stream().filter(Handlers::mappable)
                    .filter(method -> !bridged.contains(method.name() + method.ref().descriptor()))
                    .forEach(method -> found.computeIfAbsent(method.name() + method.ref().descriptor(),
                            key -> mapping.apply(method.ref()).map(merged -> new Mapped(method, merged)))));
        }
        return found.values().stream().flatMap(Optional::stream).filter(mapped -> !mapped.invoked().is(AccessFlag.ABSTRACT)).toList();
    }

    /**
     * The method a bridge calls, as it runs on an object of class {@code type}: the bridged method Spring's
     * {@code BridgeMethodResolver} finds, read from the bridge's code. Empty where the code can't be read or names no
     * method of the bridge's name.
     */
    static Optional<MethodInfo> bridgedMethod(TypeName type, MethodInfo bridge, CodeIndex index) {
        Optional<Body> body = index.body(bridge.ref());
        if (body.isEmpty()) {
            return Optional.empty();
        }
        for (Block block : body.get().blocks()) {
            for (Stmt statement : block.statements()) {
                Expr expr = switch (statement) {
                    case Stmt.Assign assign -> assign.expr();
                    case Stmt.Eval eval -> eval.expr();
                    default -> null;
                };
                if (expr instanceof Expr.Invoke invoke && invoke.method().name().equals(bridge.name()) && invoke.kind() != Expr.InvokeKind.STATIC) {
                    return invoke.kind() == Expr.InvokeKind.SPECIAL ? index.hierarchy().resolve(invoke.method().owner(), invoke.method().key())
                            : index.hierarchy().dispatch(type, invoke.method());
                }
            }
        }
        return Optional.empty();
    }

    /**
     * The bridge Spring maps {@code invoked} through on handler class {@code type}: a bridge declared between them that
     * stands for the inherited method ({@link #methods}). Empty where none does.
     */
    static Optional<MethodRef> bridgeFor(TypeName type, MethodRef invoked, CodeIndex index) {
        for (TypeName current = type; current != null && !current.equals(invoked.owner()); ) {
            Optional<TypeInfo> info = index.type(current);
            if (info.isEmpty()) {
                return Optional.empty();
            }
            for (MethodInfo method : info.get().methods(invoked.name())) {
                if (method.is(AccessFlag.BRIDGE) && bridgedMethod(type, method, index).filter(target -> target.ref().equals(invoked)).isPresent()) {
                    return Optional.of(method.ref());
                }
            }
            current = info.get().superclass().orElse(null);
        }
        return Optional.empty();
    }

    private static boolean mappable(MethodInfo method) {
        return !method.isSynthetic() && !method.is(AccessFlag.BRIDGE) && !method.name().startsWith("<");
    }

    /**
     * The first prefix, in the order they were added, whose predicate accepts {@code type}, or none: a choice per
     * reading where a predicate, or whether a conditional configurer is enabled, isn't known.
     */
    private static List<Fact<Optional<PathPrefix>>> prefixChoices(TypeName type, Stack stack, List<Fact<PathPrefix>> prefixes, FactAccess facts) {
        List<Fact<Optional<PathPrefix>>> choices = new ArrayList<>();
        Fact<Optional<PathPrefix>> rest = Fact.of(Optional.empty());
        // PathMatchConfigurer keeps its prefixes in a LinkedHashMap keyed by the prefix (6.2.8, both stacks): adding a
        // prefix again keeps its place and replaces its predicate. Every configurer adds to the one PathMatchConfigurer,
        // in bean order, which isn't read: with several configurers, which prefix comes first isn't known.
        Map<String, Fact<PathPrefix>> effective = new LinkedHashMap<>();
        Set<String> configurers = new LinkedHashSet<>();
        for (Fact<PathPrefix> row : prefixes) {
            if (row.value().stack() == stack) {
                effective.put(row.value().prefix(), row);
                configurers.add(row.value().configurer().name());
            }
        }
        boolean ordered = configurers.size() <= 1;
        for (Fact<PathPrefix> row : effective.values()) {
            PathPrefix prefix = row.value();
            Fact<Tri> applies = PathPrefixes.applies(prefix.selector(), type, facts);
            if (applies.value() == Tri.FALSE) {
                continue;
            }
            Tri value = applies.value();
            Evidence when = null;
            if (!prefix.configurer().conditions().isEmpty()) {
                value = value.and(Tri.UNKNOWN);
                when = new Evidence("if the configurer bean " + prefix.configurer().name() + " is enabled", prefix.source());
            } else if (!ordered) {
                value = value.and(Tri.UNKNOWN);
                when = new Evidence("if no other configurer's prefix comes first: configurers " + configurers + " add prefixes in bean order, "
                        + "which isn't read", prefix.source());
            }
            Fact<Optional<PathPrefix>> chosen = rest.and(row).and(applies.withValue(null)).withValue(Optional.of(prefix));
            if (value == Tri.TRUE) {
                choices.add(chosen.because(new Evidence("the path prefix " + prefix.prefix() + " applies", prefix.source())));
                return choices;
            }
            chosen = chosen.withTruth(Tri.UNKNOWN).because(new Evidence("the path prefix " + prefix.prefix() + " applies "
                    + (when != null ? when.fact() : "if " + prefix.selector().render() + " accepts " + type.simpleName()), prefix.source()));
            choices.add(chosen);
            rest = rest.withTruth(Tri.UNKNOWN).because(new Evidence("unless the path prefix " + prefix.prefix() + " applies", prefix.source()));
        }
        choices.add(rest);
        return choices;
    }

    // ---- The stack, and the servlet path ----

    /**
     * The stacks that serve handlers: Boot's web application type ({@code webApplicationType}), or with a declared
     * {@code spring.main.web-application-type} in a document every profile reads, that; a profile-specific declaration
     * makes each a reading, UNKNOWN. Without Boot's deduction, the dispatcher on the classpath: Spring MVC's, else
     * WebFlux's. {@code NONE} serves nothing.
     */
    static List<Fact<Stack>> stacks(FactAccess facts) {
        List<Fact<Stack>> stacks = new ArrayList<>();
        for (Fact<WebApplication> row : facts.rows(WebApplicationTypes.WEB_APPLICATION_TYPE)) {
            if (row.truth() != Tri.FALSE) {
                stack(row.value().type()).ifPresent(stack -> stacks.add(row.withValue(stack)));
            }
        }
        if (stacks.isEmpty() && facts.rows(WebApplicationTypes.WEB_APPLICATION_TYPE).isEmpty()) {
            Tri mvc = facts.scan().vocabulary().present(SpringFramework.DISPATCHER_SERVLET);
            Tri webflux = facts.scan().vocabulary().present(SpringFramework.DISPATCHER_HANDLER);
            if (mvc != Tri.FALSE) {
                stacks.add(Fact.of(Stack.SERVLET, new Evidence("Spring MVC's DispatcherServlet is on the classpath", Location.NOWHERE))
                        .withTruth(mvc));
            }
            if (webflux != Tri.FALSE && mvc != Tri.TRUE) {
                stacks.add(Fact.of(Stack.REACTIVE, new Evidence("WebFlux's DispatcherHandler is on the classpath", Location.NOWHERE))
                        .withTruth(webflux.and(mvc.not())));
            }
        }
        List<Property> declared = values(facts, SpringBoot.WEB_APPLICATION_TYPE_PROPERTY);
        List<Property> everywhere = declared.stream().filter(property -> !property.document().profileSpecific()).toList();
        List<Property> profiled = declared.stream().filter(property -> property.document().profileSpecific()).toList();
        if (!everywhere.isEmpty()) {
            Property decides = everywhere.getLast();
            stacks.clear();
            Evidence because = new Evidence(decides.key() + "=" + decides.value() + " in " + decides.document().render(), decides.source());
            parse(decides.value()).flatMap(Handlers::stack).ifPresent(stack -> stacks.add(Fact.of(stack, because)));
        }
        if (!profiled.isEmpty()) {
            List<Fact<Stack>> readings = new ArrayList<>();
            stacks.forEach(stack -> readings.add(stack.withTruth(Tri.UNKNOWN).because(new Evidence("unless a profile-specific document's "
                    + profiled.getFirst().key() + " applies", profiled.getFirst().source()))));
            for (Property property : profiled) {
                parse(property.value()).flatMap(Handlers::stack).ifPresent(stack -> readings.add(Fact.of(stack, new Evidence(property.key() + "="
                        + property.value() + " when " + property.document().render() + " applies", property.source())).withTruth(Tri.UNKNOWN)));
            }
            return readings;
        }
        return stacks;
    }

    private static Optional<WebApplicationType> parse(String value) {
        try {
            return Optional.of(WebApplicationType.valueOf(value.trim().toUpperCase(Locale.ROOT)));
        } catch (IllegalArgumentException notAType) {
            return Optional.empty();
        }
    }

    private static Optional<Stack> stack(WebApplicationType type) {
        return switch (type) {
            case SERVLET -> Optional.of(Stack.SERVLET);
            case REACTIVE -> Optional.of(Stack.REACTIVE);
            case NONE -> Optional.empty();
        };
    }

    /**
     * The servlet path's prefix ({@code spring.mvc.servlet.path}, as Boot's {@code DispatcherServletPath.getPrefix}
     * reads it), as parts: none by default; a declaration in a document every profile reads (the last); one in a
     * profile-specific document a reading of its own, UNKNOWN.
     */
    static List<Fact<List<Part>>> servletPaths(FactAccess facts) {
        List<Property> declared = values(facts, SpringBoot.MVC_SERVLET_PATH);
        List<Property> everywhere = declared.stream().filter(property -> !property.document().profileSpecific()).toList();
        List<Property> profiled = declared.stream().filter(property -> property.document().profileSpecific()).toList();
        Fact<List<Part>> base = Fact.of(List.of());
        if (!everywhere.isEmpty()) {
            Property decides = everywhere.getLast();
            base = Fact.of(MappingPaths.parts(MappingPaths.servletPrefix(decides.value()), decides.source()), new Evidence("the DispatcherServlet "
                    + "is mapped at " + decides.key() + "=" + decides.value() + " in " + decides.document().render(), decides.source()));
        }
        if (profiled.isEmpty()) {
            return List.of(base);
        }
        List<Fact<List<Part>>> readings = new ArrayList<>();
        readings.add(base.withTruth(Tri.UNKNOWN).because(new Evidence("unless a profile-specific document's " + profiled.getFirst().key()
                + " applies", profiled.getFirst().source())));
        for (Property property : profiled) {
            readings.add(Fact.of(MappingPaths.parts(MappingPaths.servletPrefix(property.value()), property.source()), new Evidence("the "
                    + "DispatcherServlet is mapped at " + property.key() + "=" + property.value() + " when " + property.document().render()
                    + " applies", property.source())).withTruth(Tri.UNKNOWN));
        }
        return readings;
    }

    /** The application's config entries for a property, by its relaxed name, in Boot's precedence order. */
    private static List<Property> values(FactAccess facts, Symbol.PropertySym property) {
        List<String> keys = facts.scan().vocabulary().resolve(property).names().stream().map(PropertyKey::canonical).toList();
        return facts.rows(ConfigFacts.PROPERTY).stream().map(Fact::value).filter(entry -> keys.contains(entry.canonicalKey())).toList();
    }

    /** {@code fixture.web.GreetingController#greet(java.lang.String)}, for evidence. */
    static String render(MethodRef method) {
        return CodeTypes.render(method);
    }
}
