package dev.crain.bjteprobe.classfile;

import dev.crain.bjteprobe.code.ClassEntry;
import dev.crain.bjteprobe.code.CodeIndex;
import dev.crain.bjteprobe.code.input.PomCoordinates;
import dev.crain.bjteprobe.code.GenericType;
import dev.crain.bjteprobe.code.Hierarchy;
import dev.crain.bjteprobe.code.MethodInfo;
import dev.crain.bjteprobe.code.MethodKey;
import dev.crain.bjteprobe.code.MethodRef;
import dev.crain.bjteprobe.code.ResourceRef;
import dev.crain.bjteprobe.code.TypeInfo;
import dev.crain.bjteprobe.code.TypeName;
import dev.crain.bjteprobe.code.input.ClassSource;
import dev.crain.bjteprobe.code.input.Input;
import dev.crain.bjteprobe.code.input.Origin;
import dev.crain.bjteprobe.code.ir.Body;
import dev.crain.bjteprobe.core.Diagnostic;
import dev.crain.bjteprobe.core.Location;
import dev.crain.bjteprobe.core.Tri;
import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassModel;
import java.lang.classfile.MethodModel;
import java.lang.reflect.AccessFlag;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.SortedSet;
import java.util.TreeSet;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentSkipListSet;

/**
 * The code index over an {@link Input}, reading class files with the JDK's ClassFile API on first use.
 * A class name maps to the first source on the classpath that has it; {@code java.*} always comes from the JDK the
 * engine runs on. Thread-safe.
 */
public final class ClassFileCodeIndex implements CodeIndex, Hierarchy {
    private final Input input;
    private final Map<String, ClassSource> owners = new HashMap<>();
    private final Map<TypeName, Optional<TypeInfo>> cache = new ConcurrentHashMap<>();
    private final Set<TypeName> missing = new ConcurrentSkipListSet<>();
    private final List<Diagnostic> diagnostics = Collections.synchronizedList(new ArrayList<>());
    private final JdkClasses jdk = new JdkClasses();
    private volatile List<TypeInfo> applicationTypes;
    private volatile List<TypeName> applicationNames;
    private volatile List<ClassEntry> classes;
    private final Map<TypeName, ClassModel> recentModels = new LinkedHashMap<>(64, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<TypeName, ClassModel> eldest) {
            return size() > 32;
        }
    };

    private ClassFileCodeIndex(Input input) {
        this.input = input;
        List<String> libraryDuplicates = new ArrayList<>();
        for (ClassSource source : input.sources()) {
            for (String className : source.classNames()) {
                ClassSource first = owners.putIfAbsent(className, source);
                if (first == null) {
                    continue;
                }
                if (first.origin() == Origin.APPLICATION || source.origin() == Origin.APPLICATION) {
                    diagnostics.add(Diagnostic.warning("DUPLICATE_CLASS",
                            className.replace('/', '.') + " in " + first.name() + " hides the copy in " + source.name(),
                            Location.resource(source.name(), className + ".class")));
                } else {
                    libraryDuplicates.add(className.replace('/', '.') + " (" + first.name() + ", " + source.name() + ")");
                }
            }
        }
        if (!libraryDuplicates.isEmpty()) {
            Collections.sort(libraryDuplicates);
            diagnostics.add(Diagnostic.info("DUPLICATE_LIBRARY_CLASSES", libraryDuplicates.size()
                    + " classes are in more than one library; the first on the classpath wins. First: " + libraryDuplicates.getFirst(),
                    Location.NOWHERE));
        }
    }

    public static ClassFileCodeIndex of(Input input) {
        return new ClassFileCodeIndex(input);
    }

    // ---- CodeIndex ----

    @Override
    public Optional<TypeInfo> type(TypeName name) {
        return cache.computeIfAbsent(name, this::load);
    }

    @Override
    public Origin origin(TypeName name) {
        return type(name).map(TypeInfo::origin).orElse(Origin.MISSING);
    }

    @Override
    public List<TypeInfo> applicationTypes() {
        List<TypeInfo> types = applicationTypes;
        if (types == null) {
            TreeSet<String> names = new TreeSet<>();
            owners.forEach((className, source) -> {
                if (source.origin() == Origin.APPLICATION) {
                    names.add(className);
                }
            });
            types = names.stream().map(TypeName::ofInternal).map(this::type).flatMap(Optional::stream).toList();
            applicationTypes = types;
        }
        return types;
    }

    @Override
    public List<TypeName> applicationNames() {
        List<TypeName> names = applicationNames;
        if (names == null) {
            List<TypeName> all = new ArrayList<>();
            owners.forEach((className, source) -> {
                if (source.origin() == Origin.APPLICATION && listed(className)) {
                    all.add(TypeName.ofInternal(className));
                }
            });
            Collections.sort(all);
            names = List.copyOf(all);
            applicationNames = names;
        }
        return names;
    }

    /** Whether {@link #classes()} lists the class: not a {@code module-info} or {@code package-info}. */
    private static boolean listed(String className) {
        String simple = className.substring(className.lastIndexOf('/') + 1);
        return !simple.equals("module-info") && !simple.equals("package-info");
    }

    @Override
    public List<ClassEntry> classes() {
        List<ClassEntry> entries = classes;
        if (entries == null) {
            List<ClassEntry> all = new ArrayList<>(owners.size());
            owners.forEach((className, source) -> {
                if (listed(className)) {
                    all.add(new ClassEntry(TypeName.ofInternal(className), source.origin(), source.name(),
                            source.artifact().flatMap(artifact -> artifact.pom().map(PomCoordinates::artifactId).or(artifact::nameFromFile))));
                }
            });
            Collections.sort(all);
            entries = List.copyOf(all);
            classes = entries;
        }
        return entries;
    }

    @Override
    public Hierarchy hierarchy() {
        return this;
    }

    @Override
    public List<ResourceRef> resources(String path) {
        List<ResourceRef> found = new ArrayList<>();
        for (ClassSource source : input.sources()) {
            if (source.resources().contains(path)) {
                found.add(new ResourceRef(source.name(), source.origin(), path));
            }
        }
        return found;
    }

    @Override
    public List<ResourceRef> resourcesUnder(String prefix, Origin origin) {
        List<ResourceRef> found = new ArrayList<>();
        for (ClassSource source : input.sources(origin)) {
            for (String path : source.resources().tailSet(prefix)) {
                if (!path.startsWith(prefix)) {
                    break;
                }
                found.add(new ResourceRef(source.name(), source.origin(), path));
            }
        }
        return found;
    }

    @Override
    public Optional<byte[]> read(ResourceRef resource) {
        for (ClassSource source : input.sources()) {
            if (source.name().equals(resource.source()) && source.resources().contains(resource.path())) {
                return source.resource(resource.path());
            }
        }
        return Optional.empty();
    }

    @Override
    public SortedSet<TypeName> missingTypes() {
        return Collections.unmodifiableSortedSet(new TreeSet<>(missing));
    }

    @Override
    public List<Diagnostic> diagnostics() {
        synchronized (diagnostics) {
            return diagnostics.stream().sorted().toList();
        }
    }

    private record ClassBytes(byte[] bytes, Origin origin, String sourceName) {
    }

    private Optional<ClassBytes> classBytes(TypeName name) {
        String internal = name.internalName();
        ClassSource source = internal.startsWith("java/") ? null : owners.get(internal);
        if (source != null) {
            return source.classBytes(internal).map(bytes -> new ClassBytes(bytes, source.origin(), source.name()));
        }
        return jdk.read(internal).map(bytes -> new ClassBytes(bytes, Origin.JDK, "jdk"));
    }

    private Optional<TypeInfo> load(TypeName name) {
        if (!isClassName(name)) {
            // A primitive or an array, as a declaration's type: no class file, and nothing missing.
            return Optional.empty();
        }
        Optional<ClassBytes> found = classBytes(name);
        if (found.isEmpty()) {
            missing.add(name);
            return Optional.empty();
        }
        try {
            return Optional.of(ClassReader.read(ClassFile.of().parse(found.get().bytes()), found.get().origin(), found.get().sourceName()));
        } catch (IllegalArgumentException | IllegalStateException unreadable) {
            missing.add(name);
            diagnostics.add(Diagnostic.warning("UNREADABLE_CLASS", "Cannot read class file: " + unreadable.getMessage(),
                    Location.resource(found.get().sourceName(), name.internalName() + ".class")));
            return Optional.empty();
        }
    }

    private static final java.util.Set<String> PRIMITIVES = java.util.Set.of("void", "boolean", "byte", "char", "short", "int", "long", "float",
            "double");

    /** Whether a name can be a class's: not a primitive's keyword ({@code int}) nor an array ({@code java.lang.String[]}). */
    private static boolean isClassName(TypeName name) {
        return !name.binaryName().endsWith("[]") && !PRIMITIVES.contains(name.binaryName());
    }

    // ---- Method bodies ----

    /** Lifted on every call (it is cheap); callers that need a body repeatedly keep it. */
    @Override
    public Optional<Body> body(MethodRef method) {
        return lift(method, this::accessor);
    }

    private Optional<Body> lift(MethodRef method, Lifter.Accessors accessors) {
        Optional<ClassModel> model = classModel(method.owner());
        if (model.isEmpty()) {
            return Optional.empty();
        }
        for (MethodModel candidate : model.get().methods()) {
            if (candidate.methodName().equalsString(method.name()) && candidate.methodType().equalsString(method.descriptor())) {
                try {
                    return Lifter.lift(method, candidate, accessors);
                } catch (RuntimeException failure) {
                    diagnostics.add(Diagnostic.warning("LIFT_FAILED", "Cannot lift " + method.render() + ": " + failure,
                            Location.member(method.owner().binaryName(), method.key().render())));
                    return Optional.empty();
                }
            }
        }
        return Optional.empty();
    }

    /** A javac {@code access$NNN} accessor (static, synthetic), lifted without inlining anything into it. */
    private Optional<Body> accessor(MethodRef method) {
        boolean isAccessor = Lifter.ACCESSOR.matcher(method.name()).matches() && type(method.owner())
                .flatMap(info -> info.method(method.key()))
                .filter(info -> info.isStatic() && info.is(AccessFlag.SYNTHETIC))
                .isPresent();
        return isAccessor ? lift(method, Lifter.Accessors.NONE) : Optional.empty();
    }

    /** Parsed classes, kept for the few most recently lifted so lifting a class's methods one by one parses it once. */
    private Optional<ClassModel> classModel(TypeName name) {
        synchronized (recentModels) {
            ClassModel recent = recentModels.get(name);
            if (recent != null) {
                return Optional.of(recent);
            }
        }
        Optional<ClassModel> parsed;
        try {
            parsed = classBytes(name).map(found -> ClassFile.of().parse(found.bytes()));
        } catch (IllegalArgumentException | IllegalStateException unreadable) {
            return Optional.empty();
        }
        parsed.ifPresent(model -> {
            synchronized (recentModels) {
                recentModels.put(name, model);
            }
        });
        return parsed;
    }

    // ---- Hierarchy ----

    @Override
    public List<TypeName> superclasses(TypeName type) {
        List<TypeName> chain = new ArrayList<>();
        Optional<TypeName> next = type(type).flatMap(TypeInfo::superclass);
        while (next.isPresent() && !chain.contains(next.get())) {
            chain.add(next.get());
            next = type(next.get()).flatMap(TypeInfo::superclass);
        }
        return chain;
    }

    @Override
    public SortedSet<TypeName> supertypes(TypeName type) {
        return closure(type).supertypes;
    }

    @Override
    public Tri isSubtype(TypeName type, TypeName supertype) {
        if (type.equals(supertype) || supertype.equals(TypeName.OBJECT)) {
            return Tri.TRUE;
        }
        Closure closure = closure(type);
        if (closure.supertypes.contains(supertype)) {
            return Tri.TRUE;
        }
        return closure.complete ? Tri.FALSE : Tri.UNKNOWN;
    }

    @Override
    public SortedSet<TypeName> applicationSubtypes(TypeName type) {
        TreeSet<TypeName> subtypes = new TreeSet<>();
        for (TypeInfo candidate : applicationTypes()) {
            if (!candidate.name().equals(type) && isSubtype(candidate.name(), type).isTrue()) {
                subtypes.add(candidate.name());
            }
        }
        return subtypes;
    }

    private record Closure(SortedSet<TypeName> supertypes, boolean complete) {
    }

    private Closure closure(TypeName type) {
        TreeSet<TypeName> seen = new TreeSet<>();
        boolean complete = true;
        Deque<TypeName> work = new ArrayDeque<>();
        work.add(type);
        while (!work.isEmpty()) {
            Optional<TypeInfo> info = type(work.removeFirst());
            if (info.isEmpty()) {
                complete = false;
                continue;
            }
            List<TypeName> direct = new ArrayList<>(info.get().interfaces());
            info.get().superclass().ifPresent(direct::addFirst);
            for (TypeName supertype : direct) {
                if (seen.add(supertype)) {
                    work.add(supertype);
                }
            }
        }
        return new Closure(Collections.unmodifiableSortedSet(seen), complete);
    }

    @Override
    public Optional<MethodInfo> resolve(TypeName owner, MethodKey key) {
        Optional<TypeInfo> info = type(owner);
        if (info.isEmpty()) {
            return Optional.empty();
        }
        if (!info.get().isInterface()) {
            for (TypeName current = owner; ; ) {
                Optional<TypeInfo> currentInfo = type(current);
                if (currentInfo.isEmpty()) {
                    break;
                }
                Optional<MethodInfo> declared = currentInfo.get().method(key);
                if (declared.isPresent()) {
                    return declared;
                }
                Optional<TypeName> superclass = currentInfo.get().superclass();
                if (superclass.isEmpty()) {
                    break;
                }
                current = superclass.get();
            }
        } else {
            Optional<MethodInfo> declared = info.get().method(key);
            if (declared.isPresent()) {
                return declared;
            }
            Optional<MethodInfo> fromObject = type(TypeName.OBJECT).flatMap(object -> object.method(key))
                    .filter(method -> method.is(AccessFlag.PUBLIC) && !method.isStatic());
            if (fromObject.isPresent()) {
                return fromObject;
            }
        }
        List<MethodInfo> candidates = maximallySpecific(owner, key);
        return candidates.stream().filter(method -> !method.is(AccessFlag.ABSTRACT)).findFirst()
                .or(() -> candidates.stream().findFirst());
    }

    @Override
    public Optional<MethodInfo> dispatch(TypeName runtimeType, MethodRef named) {
        Optional<MethodInfo> resolved = resolve(named.owner(), named.key());
        if (resolved.isPresent() && resolved.get().is(AccessFlag.PRIVATE) && !resolved.get().isStatic()) {
            return resolved; // JVMS 5.4.6: a private method is selected as resolved, whatever the receiver's class
        }
        MethodKey key = named.key();
        for (TypeName current = runtimeType; ; ) {
            Optional<TypeInfo> info = type(current);
            if (info.isEmpty()) {
                return Optional.empty();
            }
            Optional<MethodInfo> declared = info.get().method(key)
                    .filter(method -> !method.isStatic() && !method.is(AccessFlag.PRIVATE));
            if (declared.isPresent()) {
                Tri selected = resolved.map(method -> overrides(declared.get(), method)).orElse(Tri.TRUE);
                if (selected == Tri.UNKNOWN) {
                    return Optional.empty();
                }
                if (selected == Tri.TRUE) {
                    return declared.get().is(AccessFlag.ABSTRACT) ? Optional.empty() : declared;
                }
            }
            Optional<TypeName> superclass = info.get().superclass();
            if (superclass.isEmpty()) {
                break;
            }
            current = superclass.get();
        }
        List<MethodInfo> defaults = maximallySpecific(runtimeType, key).stream()
                .filter(method -> !method.is(AccessFlag.ABSTRACT))
                .toList();
        return defaults.size() == 1 ? Optional.of(defaults.getFirst()) : Optional.empty();
    }

    @Override
    public Tri overrides(MethodInfo method, MethodInfo overridden) {
        if (method.ref().equals(overridden.ref())) {
            return Tri.TRUE;
        }
        if (!method.key().equals(overridden.key()) || method.isStatic() || overridden.isStatic()
                || method.is(AccessFlag.PRIVATE) || overridden.is(AccessFlag.PRIVATE)) {
            return Tri.FALSE;
        }
        TypeName declaring = overridden.ref().owner();
        if (overridden.is(AccessFlag.PUBLIC) || overridden.is(AccessFlag.PROTECTED)
                || method.ref().owner().packageName().equals(declaring.packageName())) {
            return Tri.TRUE;
        }
        // Package-private in another package: overridden through a method of a class between the two (JVMS 5.4.5).
        Optional<TypeName> between = type(method.ref().owner()).flatMap(TypeInfo::superclass);
        while (between.isPresent() && !between.get().equals(declaring)) {
            Optional<TypeInfo> info = type(between.get());
            if (info.isEmpty()) {
                return Tri.UNKNOWN;
            }
            Optional<MethodInfo> middle = info.get().method(method.key());
            if (middle.isPresent() && overrides(method, middle.get()) == Tri.TRUE
                    && overrides(middle.get(), overridden) == Tri.TRUE) {
                return Tri.TRUE;
            }
            between = info.get().superclass();
        }
        return Tri.FALSE;
    }

    /** Superinterface methods with this key that no other candidate's interface overrides (JVMS 5.4.3.3). */
    private List<MethodInfo> maximallySpecific(TypeName type, MethodKey key) {
        List<MethodInfo> declared = new ArrayList<>();
        for (TypeName supertype : supertypes(type)) {
            type(supertype).filter(TypeInfo::isInterface).flatMap(info -> info.method(key))
                    .filter(method -> !method.isStatic() && !method.is(AccessFlag.PRIVATE))
                    .ifPresent(declared::add);
        }
        List<MethodInfo> specific = new ArrayList<>();
        for (MethodInfo candidate : declared) {
            boolean overridden = declared.stream().anyMatch(other -> other != candidate
                    && isSubtype(other.ref().owner(), candidate.ref().owner()).isTrue());
            if (!overridden) {
                specific.add(candidate);
            }
        }
        return specific;
    }

    @Override
    public Optional<List<GenericType>> typeArguments(TypeName type, TypeName generic) {
        if (type.equals(generic)) {
            return type(type).map(info -> info.typeParameters().stream().map(p -> (GenericType) new GenericType.Variable(p.name())).toList());
        }
        return supertype(type, generic).map(GenericType.Declared::arguments).filter(arguments -> !arguments.isEmpty());
    }

    @Override
    public Optional<GenericType.Declared> supertype(TypeName type, TypeName generic) {
        if (type.equals(generic)) {
            return type(type).map(this::own);
        }
        return supertype(type, generic, Map.of(), new HashSet<>());
    }

    /** A class as its own members see it: its type variables, and its enclosing class's for an inner class. */
    private GenericType.Declared own(TypeInfo info) {
        List<GenericType> variables = info.typeParameters().stream().<GenericType>map(parameter -> new GenericType.Variable(parameter.name()))
                .toList();
        Optional<GenericType.Declared> outer = info.nesting().isStatic() ? Optional.empty()
                : info.nesting().outer().flatMap(this::type).map(this::own)
                        .filter(enclosing -> !enclosing.arguments().isEmpty() || enclosing.outer().isPresent());
        return new GenericType.Declared(info.name(), variables, outer);
    }

    /** What {@code declared}'s class's type variables, and its enclosing classes', are bound to in it. */
    private Map<String, GenericType> bindings(GenericType.Declared declared) {
        Map<String, GenericType> bound = new HashMap<>();
        declared.outer().ifPresent(enclosing -> bound.putAll(bindings(enclosing)));
        type(declared.name()).ifPresent(info -> {
            List<GenericType.Parameter> parameters = info.typeParameters();
            if (declared.arguments().size() == parameters.size()) {
                for (int i = 0; i < parameters.size(); i++) {
                    bound.put(parameters.get(i).name(), declared.arguments().get(i));
                }
            }
        });
        return bound;
    }

    private Optional<GenericType.Declared> supertype(TypeName type, TypeName generic, Map<String, GenericType> bindings,
            Set<TypeName> visiting) {
        if (!visiting.add(type)) {
            return Optional.empty();
        }
        Optional<TypeInfo> info = type(type);
        if (info.isEmpty()) {
            return Optional.empty();
        }
        Set<GenericType> direct = new LinkedHashSet<>();
        if (info.get().genericSuperclass().isPresent() || !info.get().genericInterfaces().isEmpty()) {
            info.get().genericSuperclass().ifPresent(direct::add);
            direct.addAll(info.get().genericInterfaces());
        } else {
            info.get().superclass().ifPresent(superclass -> direct.add(GenericType.raw(superclass)));
            info.get().interfaces().forEach(supertype -> direct.add(GenericType.raw(supertype)));
        }
        for (GenericType supertype : direct) {
            if (!(supertype.substitute(bindings) instanceof GenericType.Declared declared)) {
                continue;
            }
            if (declared.name().equals(generic)) {
                return Optional.of(declared);
            }
            if (type(declared.name()).isEmpty()) {
                continue;
            }
            // The supertype's own variables, and for an inner class its enclosing class's, which its supertypes may name.
            Optional<GenericType.Declared> found = supertype(declared.name(), generic, bindings(declared), visiting);
            if (found.isPresent()) {
                return found;
            }
        }
        return Optional.empty();
    }
}
