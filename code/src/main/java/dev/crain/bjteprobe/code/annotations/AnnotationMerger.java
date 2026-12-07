package dev.crain.bjteprobe.code.annotations;

import dev.crain.bjteprobe.code.AnnotationInfo;
import dev.crain.bjteprobe.code.AnnotationValue;
import dev.crain.bjteprobe.code.CodeIndex;
import dev.crain.bjteprobe.code.GenericType;
import dev.crain.bjteprobe.code.JvmType;
import dev.crain.bjteprobe.code.MethodInfo;
import dev.crain.bjteprobe.code.ParamInfo;
import dev.crain.bjteprobe.code.TypeInfo;
import dev.crain.bjteprobe.code.TypeName;
import dev.crain.bjteprobe.core.Diagnostic;
import dev.crain.bjteprobe.core.Location;
import java.lang.reflect.AccessFlag;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Annotation merging as a framework defines it ({@link MergeRules}), computed from class files. For an annotation
 * written on an element (the root), each meta-annotation's attributes take, in order:
 * <ol>
 *   <li>the root's value of an attribute that aliases it through an {@code @AliasFor} chain (even the root's
 *       default);</li>
 *   <li>with {@link MergeRules#conventionOverrides()}, the root's value of a same-named attribute other than
 *       {@code value};</li>
 *   <li>the value written on the meta-annotation closest to the root among those that alias it (or, with
 *       convention overrides, share its name);</li>
 *   <li>its own written value, or its default.</li>
 * </ol>
 * Attributes that alias each other within one annotation (a mirror set) share whichever value is written.
 * This follows {@code AnnotationTypeMapping} in Spring Framework 5.3 to 7.0.
 */
public final class AnnotationMerger implements MergedAnnotations {
    private static final TypeName ANNOTATION = TypeName.of("java.lang.annotation.Annotation");
    private static final TypeName REPEATABLE = TypeName.of("java.lang.annotation.Repeatable");

    private final CodeIndex index;
    private final MergeRules rules;
    private final Map<TypeName, Optional<TypeModel>> models = new ConcurrentHashMap<>();
    private final Set<Diagnostic> diagnostics = Collections.synchronizedSet(new LinkedHashSet<>());

    public AnnotationMerger(CodeIndex index, MergeRules rules) {
        this.index = index;
        this.rules = rules;
    }

    public MergeRules rules() {
        return rules;
    }

    /** Problems found in annotation declarations, such as two aliased attributes given different values. */
    public List<Diagnostic> diagnostics() {
        synchronized (diagnostics) {
            return diagnostics.stream().sorted().toList();
        }
    }

    // ---- Search ----

    private record Aggregate(Annotated element, List<AnnotationInfo> annotations) {
    }

    @Override
    public List<Merged> all(Annotated element, Search search) {
        List<Aggregate> aggregates = search == Search.DIRECT ? direct(element) : hierarchy(element);
        List<Merged> merged = new ArrayList<>();
        for (Aggregate aggregate : aggregates) {
            for (AnnotationInfo root : expandContainers(visible(aggregate.annotations()))) {
                merged.addAll(mergeTree(root, aggregate.element()));
            }
        }
        // Stable: within one distance, earlier aggregates and declaration order come first.
        merged.sort(java.util.Comparator.comparingInt(Merged::distance));
        return List.copyOf(merged);
    }

    private List<Aggregate> direct(Annotated element) {
        return switch (element) {
            case Annotated.OnType onType -> index.type(onType.type())
                    .map(type -> List.of(new Aggregate(element, type.annotations()))).orElse(List.of());
            case Annotated.OnMethod onMethod -> method(onMethod).map(method -> List.of(new Aggregate(element, method.annotations())))
                    .orElse(List.of());
            case Annotated.OnField onField -> index.type(onField.owner()).flatMap(type -> type.field(onField.name()))
                    .map(field -> List.of(new Aggregate(element, field.annotations()))).orElse(List.of());
            case Annotated.OnParameter onParameter -> method(new Annotated.OnMethod(onParameter.method()))
                    .filter(method -> onParameter.index() < method.params().size())
                    .map(method -> List.of(new Aggregate(element, method.params().get(onParameter.index()).annotations())))
                    .orElse(List.of());
        };
    }

    private List<Aggregate> hierarchy(Annotated element) {
        List<Aggregate> aggregates = new ArrayList<>(direct(element));
        switch (element) {
            case Annotated.OnType onType -> {
                for (TypeName supertype : typeHierarchy(onType.type())) {
                    aggregates.addAll(direct(new Annotated.OnType(supertype)));
                }
            }
            case Annotated.OnMethod onMethod -> {
                for (MethodInfo overridden : overridden(onMethod)) {
                    aggregates.addAll(direct(new Annotated.OnMethod(overridden.ref())));
                }
            }
            case Annotated.OnParameter onParameter -> {
                for (MethodInfo overridden : overridden(new Annotated.OnMethod(onParameter.method()))) {
                    aggregates.addAll(direct(new Annotated.OnParameter(overridden.ref(), onParameter.index())));
                }
            }
            case Annotated.OnField onField -> {
            }
        }
        return aggregates;
    }

    /** The {@code TYPE_HIERARCHY} order: interfaces of a type before its superclass, recursively. Object is skipped. */
    private List<TypeName> typeHierarchy(TypeName type) {
        List<TypeName> order = new ArrayList<>();
        Set<TypeName> seen = new HashSet<>();
        seen.add(type);
        collectHierarchy(type, order, seen);
        return order;
    }

    private void collectHierarchy(TypeName type, List<TypeName> order, Set<TypeName> seen) {
        Optional<TypeInfo> info = index.type(type);
        if (info.isEmpty()) {
            return;
        }
        for (TypeName supertype : info.get().interfaces()) {
            if (seen.add(supertype)) {
                order.add(supertype);
                collectHierarchy(supertype, order, seen);
            }
        }
        Optional<TypeName> superclass = info.get().superclass().filter(name -> !name.equals(TypeName.OBJECT));
        if (superclass.isPresent() && seen.add(superclass.get())) {
            order.add(superclass.get());
            collectHierarchy(superclass.get(), order, seen);
        }
    }

    private Optional<MethodInfo> method(Annotated.OnMethod onMethod) {
        return index.type(onMethod.method().owner()).flatMap(type -> type.method(onMethod.method().key()));
    }

    /** Methods in supertypes that {@code onMethod} overrides, in hierarchy order. */
    private List<MethodInfo> overridden(Annotated.OnMethod onMethod) {
        Optional<MethodInfo> method = method(onMethod);
        if (method.isEmpty() || method.get().isStatic() || method.get().is(AccessFlag.PRIVATE) || method.get().isConstructor()) {
            return List.of();
        }
        List<MethodInfo> found = new ArrayList<>();
        for (TypeName supertype : typeHierarchy(onMethod.method().owner())) {
            index.type(supertype).ifPresent(type -> type.methods(method.get().name()).stream()
                    .filter(candidate -> !candidate.isStatic() && !candidate.is(AccessFlag.PRIVATE) && !candidate.isSynthetic())
                    .filter(candidate -> overrides(method.get(), candidate))
                    .forEach(found::add));
        }
        return found;
    }

    /** Same parameter count, and each parameter's erasure equal or a type variable of the supertype. */
    private static boolean overrides(MethodInfo method, MethodInfo candidate) {
        if (method.params().size() != candidate.params().size()) {
            return false;
        }
        for (int i = 0; i < method.params().size(); i++) {
            JvmType own = method.params().get(i).type();
            ParamInfo other = candidate.params().get(i);
            boolean variable = other.genericType().filter(GenericType.Variable.class::isInstance).isPresent();
            if (!own.equals(other.type()) && !variable) {
                return false;
            }
        }
        return true;
    }

    private List<AnnotationInfo> visible(List<AnnotationInfo> annotations) {
        return annotations.stream().filter(AnnotationInfo::runtimeVisible).filter(annotation -> !rules.ignores(annotation.type())).toList();
    }

    /** A repeatable annotation's container stays, and each annotation it contains becomes a root of its own. */
    private List<AnnotationInfo> expandContainers(List<AnnotationInfo> annotations) {
        List<AnnotationInfo> expanded = new ArrayList<>();
        for (AnnotationInfo annotation : annotations) {
            expanded.add(annotation);
            Optional<TypeModel> model = model(annotation.type());
            if (model.isPresent() && model.get().contained().isPresent()
                    && annotation.value("value").orElse(null) instanceof AnnotationValue.Arr array) {
                for (AnnotationValue value : array.values()) {
                    if (value instanceof AnnotationValue.Nested nested) {
                        expanded.add(nested.annotation());
                    }
                }
            }
        }
        return expanded;
    }

    // ---- Annotation type models ----

    private record AttrRef(TypeName type, String name) {
    }

    private record Attr(String name, JvmType type, Optional<AnnotationValue> defaultValue, Optional<AttrRef> aliasFor) {
    }

    /** An annotation type: its attributes in declaration order, and the meta-annotations merging follows. */
    private record TypeModel(TypeName type, Map<String, Attr> attributes, List<AnnotationInfo> metaAnnotations,
            Optional<TypeName> contained) {
    }

    private Optional<TypeModel> model(TypeName type) {
        Optional<TypeModel> cached = models.get(type);
        if (cached != null) {
            return cached;
        }
        Optional<TypeModel> built = build(type);
        models.putIfAbsent(type, built);
        return built;
    }

    private Optional<TypeModel> build(TypeName type) {
        Optional<TypeInfo> info = index.type(type).filter(candidate -> candidate.kind() == TypeInfo.Kind.ANNOTATION);
        if (info.isEmpty()) {
            return Optional.empty();
        }
        Map<String, Attr> attributes = new LinkedHashMap<>();
        for (MethodInfo method : info.get().methods()) {
            if (method.isStatic() || !method.params().isEmpty() || method.name().startsWith("<")) {
                continue;
            }
            attributes.put(method.name(), new Attr(method.name(), method.returnType(), method.annotationDefault(), aliasFor(type, method)));
        }
        Optional<TypeName> contained = Optional.empty();
        Attr value = attributes.get("value");
        if (attributes.size() == 1 && value != null && value.type() instanceof JvmType.Array array
                && array.component() instanceof JvmType.Reference reference) {
            boolean repeatableHere = index.type(reference.name()).flatMap(candidate -> candidate.annotation(REPEATABLE))
                    .flatMap(repeatable -> repeatable.value("value"))
                    .filter(container -> container instanceof AnnotationValue.ClassLit literal
                            && literal.type() instanceof JvmType.Reference target && target.name().equals(type))
                    .isPresent();
            if (repeatableHere) {
                contained = Optional.of(reference.name());
            }
        }
        return Optional.of(new TypeModel(type, attributes, visible(info.get().annotations()), contained));
    }

    private Optional<AttrRef> aliasFor(TypeName owner, MethodInfo method) {
        Optional<AnnotationInfo> alias = method.annotations().stream().filter(annotation -> annotation.type().equals(rules.aliasFor())).findFirst();
        if (alias.isEmpty()) {
            return Optional.empty();
        }
        TypeName target = alias.get().value("annotation")
                .filter(AnnotationValue.ClassLit.class::isInstance)
                .map(value -> ((AnnotationValue.ClassLit) value).type())
                .filter(JvmType.Reference.class::isInstance)
                .map(type -> ((JvmType.Reference) type).name())
                .filter(name -> !name.equals(ANNOTATION))
                .orElse(owner);
        String attribute = alias.get().value("attribute").or(() -> alias.get().value("value"))
                .filter(AnnotationValue.Str.class::isInstance)
                .map(value -> ((AnnotationValue.Str) value).value())
                .filter(name -> !name.isEmpty())
                .orElse(target.equals(owner) ? "" : method.name());
        if (attribute.isEmpty()) {
            diagnostics.add(Diagnostic.warning("BAD_ALIAS", "@AliasFor on " + method.name() + " names neither another annotation nor an attribute",
                    Location.member(owner.binaryName(), method.key().render())));
            return Optional.empty();
        }
        return Optional.of(new AttrRef(target, attribute));
    }

    // ---- Merging ----

    /** One annotation in the meta-annotation tree of a root: what is written on it, and how it was reached. */
    private record Node(TypeName type, Optional<TypeModel> model, Map<String, AnnotationValue> written, Node source, int distance,
            List<TypeName> path) {
        boolean onPath(TypeName candidate) {
            for (Node node = this; node != null; node = node.source()) {
                if (node.type().equals(candidate)) {
                    return true;
                }
            }
            return false;
        }

        Node root() {
            Node node = this;
            while (node.source() != null) {
                node = node.source();
            }
            return node;
        }
    }

    private List<Merged> mergeTree(AnnotationInfo annotation, Annotated element) {
        List<Node> nodes = new ArrayList<>();
        Deque<Node> queue = new ArrayDeque<>();
        queue.add(new Node(annotation.type(), model(annotation.type()), annotation.values(), null, 0, List.of(annotation.type())));
        while (!queue.isEmpty()) {
            Node node = queue.removeFirst();
            nodes.add(node);
            if (node.model().isEmpty()) {
                continue;
            }
            for (AnnotationInfo meta : expandContainers(node.model().get().metaAnnotations())) {
                if (!node.onPath(meta.type())) {
                    List<TypeName> path = new ArrayList<>(node.path());
                    path.add(meta.type());
                    queue.add(new Node(meta.type(), model(meta.type()), meta.values(), node, node.distance() + 1, path));
                }
            }
        }
        List<Merged> merged = new ArrayList<>();
        for (Node node : nodes) {
            boolean complete = node.model().isPresent() && pathComplete(node);
            TreeMap<String, AnnotationValue> values = new TreeMap<>();
            if (node.model().isPresent()) {
                for (String attribute : node.model().get().attributes().keySet()) {
                    resolve(node, attribute).ifPresent(value -> values.put(attribute, value));
                }
            } else {
                values.putAll(node.written());
            }
            merged.add(new Merged(node.type(), values, node.path(), node.distance(), element, complete));
        }
        return merged;
    }

    private static boolean pathComplete(Node node) {
        for (Node current = node; current != null; current = current.source()) {
            if (current.model().isEmpty()) {
                return false;
            }
        }
        return true;
    }

    private Optional<AnnotationValue> resolve(Node node, String attribute) {
        Node root = node.root();
        if (node == root) {
            return valueOf(root, attribute);
        }
        Set<AttrRef> aliases = collectAliases(node, attribute);
        TypeModel rootModel = root.model().orElseThrow();
        for (String rootAttribute : rootModel.attributes().keySet()) {
            if (aliases.contains(new AttrRef(root.type(), rootAttribute))) {
                return valueOf(root, rootAttribute);
            }
        }
        if (rules.conventionOverrides()) {
            for (String mirror : mirrors(node, attribute, aliases)) {
                if (!mirror.equals("value") && rootModel.attributes().containsKey(mirror)) {
                    return valueOf(root, mirror);
                }
            }
        }
        // The written value of the aliasing meta-annotation closest to the root wins.
        Node source = node;
        String sourceAttribute = attribute;
        for (Node current = node; current != null && current != root; current = current.source()) {
            for (String candidate : current.model().map(model -> model.attributes().keySet()).orElse(Set.of())) {
                if (aliases.contains(new AttrRef(current.type(), candidate))) {
                    source = current;
                    sourceAttribute = candidate;
                }
            }
        }
        if (rules.conventionOverrides() && !attribute.equals("value")) {
            for (Node current = node; current != null && current != root; current = current.source()) {
                if (current.distance() < source.distance()
                        && current.model().map(model -> model.attributes().containsKey(attribute)).orElse(false)) {
                    source = current;
                    sourceAttribute = attribute;
                }
            }
        }
        return valueOf(source, sourceAttribute);
    }

    /** {@code attribute} of {@code node} plus every attribute below it (towards the root) that aliases one of them. */
    private Set<AttrRef> collectAliases(Node node, String attribute) {
        Set<AttrRef> aliases = new LinkedHashSet<>();
        aliases.add(new AttrRef(node.type(), attribute));
        for (Node current = node; current != null; current = current.source()) {
            TypeName currentType = current.type();
            boolean grew = true;
            while (grew) {
                grew = false;
                for (Attr candidate : current.model().map(model -> model.attributes().values()).orElse(List.of())) {
                    AttrRef self = new AttrRef(currentType, candidate.name());
                    Optional<AttrRef> target = candidate.aliasFor();
                    if (target.isPresent() && aliases.contains(target.get()) && aliases.add(self)) {
                        grew = true;
                    }
                    // A same-annotation alias pair works in both directions.
                    if (aliases.contains(self) && target.isPresent() && target.get().type().equals(currentType) && aliases.add(target.get())) {
                        grew = true;
                    }
                }
            }
        }
        return aliases;
    }

    /** {@code attribute} and the other attributes of the same annotation that alias it. */
    private List<String> mirrors(Node node, String attribute, Set<AttrRef> aliases) {
        List<String> mirrors = new ArrayList<>();
        mirrors.add(attribute);
        for (AttrRef alias : aliases) {
            if (alias.type().equals(node.type()) && !alias.name().equals(attribute)) {
                mirrors.add(alias.name());
            }
        }
        return mirrors;
    }

    /**
     * {@code attribute} first, then the other attributes of the same annotation that are aliases of it: declared as
     * a pair, or (implicitly) aliasing attributes that are themselves aliases, at any depth. For an {@code @Get}
     * meta-annotated with {@code @Route}, {@code value} and {@code path} are mirrors because they alias
     * {@code @Route}'s mirrored pair.
     */
    private List<String> mirrorSet(TypeModel model, String attribute) {
        List<String> set = new ArrayList<>();
        set.add(attribute);
        Set<AttrRef> reach = closure(new AttrRef(model.type(), attribute));
        for (String other : model.attributes().keySet()) {
            if (!other.equals(attribute)) {
                Set<AttrRef> otherReach = closure(new AttrRef(model.type(), other));
                if (otherReach.stream().anyMatch(reach::contains)) {
                    set.add(other);
                }
            }
        }
        return set;
    }

    /** Everything an attribute aliases, following @AliasFor targets and same-annotation pairs. */
    private Set<AttrRef> closure(AttrRef start) {
        Set<AttrRef> seen = new LinkedHashSet<>();
        Deque<AttrRef> work = new ArrayDeque<>();
        work.add(start);
        while (!work.isEmpty()) {
            AttrRef current = work.removeFirst();
            if (!seen.add(current)) {
                continue;
            }
            Optional<TypeModel> model = model(current.type());
            if (model.isEmpty()) {
                continue;
            }
            Attr attr = model.get().attributes().get(current.name());
            if (attr != null) {
                attr.aliasFor().ifPresent(work::add);
            }
            for (Attr other : model.get().attributes().values()) {
                if (other.aliasFor().filter(current::equals).isPresent()) {
                    work.add(new AttrRef(current.type(), other.name()));
                }
            }
        }
        return seen;
    }

    /** What is written for {@code attribute} on {@code node}, or on an attribute that mirrors it there, or its default. */
    private Optional<AnnotationValue> valueOf(Node node, String attribute) {
        Optional<TypeModel> model = node.model();
        if (model.isEmpty()) {
            return Optional.ofNullable(node.written().get(attribute));
        }
        Attr own = model.get().attributes().get(attribute);
        List<String> set = mirrorSet(model.get(), attribute);
        AnnotationValue chosen = null;
        String chosenFrom = null;
        for (String name : set) {
            AnnotationValue written = node.written().get(name);
            if (written == null) {
                continue;
            }
            if (chosen == null) {
                chosen = written;
                chosenFrom = name;
            } else if (!Objects.equals(chosen, written)) {
                diagnostics.add(Diagnostic.warning("ALIAS_CONFLICT", "@" + node.type().simpleName() + " gives aliased attributes "
                        + chosenFrom + " and " + name + " different values; Spring rejects this", Location.type(node.type().binaryName())));
            }
        }
        if (chosen != null) {
            return Optional.of(chosen);
        }
        return own == null ? Optional.empty() : own.defaultValue();
    }
}
