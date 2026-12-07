package dev.crain.bjteprobe.spring.beans;

import dev.crain.bjteprobe.code.AnnotationValue;
import dev.crain.bjteprobe.code.CodeIndex;
import dev.crain.bjteprobe.code.FieldInfo;
import dev.crain.bjteprobe.code.GenericType;
import dev.crain.bjteprobe.code.JvmType;
import dev.crain.bjteprobe.code.MethodInfo;
import dev.crain.bjteprobe.code.ParamInfo;
import dev.crain.bjteprobe.code.MethodRef;
import dev.crain.bjteprobe.code.TypeInfo;
import dev.crain.bjteprobe.code.ir.Block;
import dev.crain.bjteprobe.code.ir.Body;
import dev.crain.bjteprobe.code.ir.Expr;
import dev.crain.bjteprobe.code.ir.Stmt;
import dev.crain.bjteprobe.code.ir.Terminator;
import dev.crain.bjteprobe.code.ir.Var;
import dev.crain.bjteprobe.code.TypeName;
import dev.crain.bjteprobe.code.annotations.Annotated;
import dev.crain.bjteprobe.code.annotations.Merged;
import dev.crain.bjteprobe.code.annotations.MergedAnnotations;
import dev.crain.bjteprobe.code.annotations.MergedAnnotations.Search;
import dev.crain.bjteprobe.code.input.Origin;
import dev.crain.bjteprobe.core.Applicability;
import dev.crain.bjteprobe.core.Diagnostic;
import dev.crain.bjteprobe.core.Evidence;
import dev.crain.bjteprobe.core.Fact;
import dev.crain.bjteprobe.core.Location;
import dev.crain.bjteprobe.core.Scan;
import dev.crain.bjteprobe.core.Symbol;
import dev.crain.bjteprobe.core.StableId;
import dev.crain.bjteprobe.core.Tri;
import dev.crain.bjteprobe.query.schema.Extraction;
import dev.crain.bjteprobe.query.schema.FactStrategy;
import dev.crain.bjteprobe.query.schema.RelationDef;
import dev.crain.bjteprobe.spring.annotations.SpringAnnotations;
import dev.crain.bjteprobe.spring.autoconfig.AutoConfigFacts;
import dev.crain.bjteprobe.spring.autoconfig.Registration;
import dev.crain.bjteprobe.spring.beans.Bean.ConfigMode;
import dev.crain.bjteprobe.spring.beans.Bean.Kind;
import dev.crain.bjteprobe.spring.vocabulary.JakartaEe;
import dev.crain.bjteprobe.spring.vocabulary.SpringFramework;
import java.lang.reflect.AccessFlag;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.TreeMap;

/**
 * The bean model of annotation-based configuration, the same in every supported version. What differs between
 * versions arrives through other relations: which auto-configurations are registered (and so excluded from
 * scanning), and how annotations merge (so whether {@code @EnableWebSecurity} implies {@code @Configuration}).
 *
 * <p>Beans carry the labels of what they came from: an auto-configuration bean its registration's, a {@code @Bean}
 * method its configuration's. A class registered as an auto-configuration only under an unknown version is also a
 * component, UNKNOWN, since scanning excludes it only if the registration holds.
 */
public final class AnnotationConfigStrategy implements FactStrategy {
    @Override
    public String id() {
        return "beans.annotation-config";
    }

    @Override
    public Applicability applicability() {
        return Applicability.ALWAYS;
    }

    @Override
    public List<RelationDef<?>> produces() {
        return List.of(BeanFacts.BEAN, BeanFacts.INJECTION, BeanFacts.CONDITION, BeanFacts.COMPONENT_SCAN, BeanFacts.LIBRARY_IMPORT);
    }

    @Override
    public void extract(Extraction extraction) {
        new Builder(extraction).build();
    }

    /** A bean before it is labelled and emitted, with its injection points. */
    private record Defined(Bean bean, Fact<?> label, List<Injection> injections) {
    }

    private static final class Builder {
        private final Extraction extraction;
        private final Scan scan;
        private final CodeIndex index;
        private final MergedAnnotations annotations;
        private final Set<String> componentScan;
        private final Set<String> component;
        private final Set<String> configuration;
        private final Set<String> bean;
        private final Set<String> importAnnotation;
        private final Set<String> conditional;
        private final Set<String> autowired;
        private final Set<String> value;
        private final Set<String> qualifier;
        private final Set<String> injectLike;
        /** {@code @Resource}, javax or jakarta by version ({@link JakartaEe#RESOURCE}): a setter it annotates is an injection method. */
        private final Set<String> resource;
        /** Application auto-configurations by class name, with the registration that makes them one. */
        private final Map<String, Fact<Registration>> autoConfigurations = new TreeMap<>();

        private final List<ComponentScan> scans = new ArrayList<>();
        private final List<Defined> beans = new ArrayList<>();
        /** Whether each application class has injection members, for a @Bean method's object ({@link #injects}). */
        private final Map<TypeName, Boolean> injecting = new HashMap<>();
        private final List<LibraryImport> libraryImports = new ArrayList<>();

        Builder(Extraction extraction) {
            this.extraction = extraction;
            this.scan = extraction.scan();
            this.index = scan.require(CodeIndex.class);
            this.annotations = SpringAnnotations.of(extraction);
            this.componentScan = Enabled.names(scan, SpringFramework.COMPONENT_SCAN);
            this.component = Enabled.names(scan, SpringFramework.COMPONENT);
            this.configuration = Enabled.names(scan, SpringFramework.CONFIGURATION);
            this.bean = Enabled.names(scan, SpringFramework.BEAN);
            this.importAnnotation = Enabled.names(scan, SpringFramework.IMPORT);
            this.conditional = Enabled.names(scan, SpringFramework.CONDITIONAL);
            this.autowired = Enabled.names(scan, SpringFramework.AUTOWIRED);
            this.value = Enabled.names(scan, SpringFramework.VALUE);
            this.qualifier = Enabled.names(scan, SpringFramework.QUALIFIER, JakartaEe.NAMED_QUALIFIER);
            // @Inject and @Resource of the family the version's post-processors read (or may, where the version isn't
            // known), not every one on the classpath: the other family's is no injection point.
            Set<String> inject = new TreeSet<>(Enabled.names(scan, SpringFramework.AUTOWIRED, SpringFramework.VALUE));
            inject.addAll(processedOrMaybe(scan, JakartaEe.INJECT));
            this.resource = processedOrMaybe(scan, JakartaEe.RESOURCE);
            inject.addAll(resource);
            this.injectLike = Set.copyOf(inject);
            for (Fact<Registration> registration : extraction.rows(AutoConfigFacts.REGISTRATION)) {
                if (registration.value().origin() == Origin.APPLICATION && registration.truth() != Tri.FALSE) {
                    autoConfigurations.merge(registration.value().className(), registration, (a, b) -> a.truth() == Tri.TRUE ? a : b);
                }
            }
        }

        private static Set<String> processedOrMaybe(Scan scan, Symbol symbol) {
            Set<String> names = new TreeSet<>(Enabled.processed(scan, Tri.TRUE, symbol));
            names.addAll(Enabled.processed(scan, Tri.UNKNOWN, symbol));
            return Set.copyOf(names);
        }

        void build() {
            // Component scanning.
            List<String> packages = new ArrayList<>();
            for (TypeInfo type : index.applicationTypes()) {
                annotations.findAny(new Annotated.OnType(type.name()), componentScan, Search.DIRECT).ifPresent(found -> {
                    List<String> basePackages = new ArrayList<>(found.strings("basePackages"));
                    found.value("basePackageClasses").ifPresent(classes -> classLiterals(classes)
                            .forEach(name -> basePackages.add(name.packageName())));
                    if (basePackages.isEmpty()) {
                        basePackages.add(type.name().packageName());
                    }
                    basePackages.forEach(base -> scans.add(new ComponentScan(type.name(), base)));
                    packages.addAll(basePackages);
                });
            }
            Deque<Map.Entry<TypeInfo, Fact<?>>> sources = new ArrayDeque<>();
            for (TypeInfo type : index.applicationTypes()) {
                if (!scannable(type) || packages.stream().noneMatch(base -> inPackage(type.name(), base))) {
                    continue;
                }
                Optional<Merged> stereotype = annotations.findAny(new Annotated.OnType(type.name()), component, Search.DIRECT);
                if (stereotype.isEmpty()) {
                    continue;
                }
                Fact<?> label = Fact.of(null);
                Fact<Registration> registered = autoConfigurations.get(type.name().binaryName());
                if (registered != null && isConfiguration(type)) {
                    if (registered.truth() == Tri.TRUE) {
                        continue; // Boot's AutoConfigurationExcludeFilter
                    }
                    label = label.withTruth(Tri.UNKNOWN).because(new Evidence("A component unless the registration of "
                            + type.name().binaryName() + " holds, when scanning excludes it", registered.value().source()));
                }
                String name = stereotype.get().string("value").filter(explicit -> !explicit.isEmpty())
                        .orElseGet(() -> defaultName(type.name()));
                beans.add(classBean(name, Kind.COMPONENT, type, label));
                sources.add(Map.entry(type, label));
            }
            // The application's own auto-configurations, named by class as Boot does.
            for (Fact<Registration> registration : autoConfigurations.values()) {
                String className = registration.value().className();
                Optional<TypeInfo> type = index.type(TypeName.of(className));
                if (type.isEmpty()) {
                    extraction.diagnose(Diagnostic.warning("MISSING_AUTO_CONFIGURATION", className + " is registered but not on the classpath",
                            registration.value().source()));
                    continue;
                }
                Fact<?> label = Fact.of(null).and(registration);
                beans.add(classBean(className, Kind.AUTO_CONFIGURATION, type.get(), label));
                sources.add(Map.entry(type.get(), label));
            }
            // @Import and @Bean methods, following application imports.
            Set<TypeName> processed = new LinkedHashSet<>();
            while (!sources.isEmpty()) {
                Map.Entry<TypeInfo, Fact<?>> next = sources.removeFirst();
                TypeInfo source = next.getKey();
                if (!processed.add(source.name())) {
                    continue;
                }
                for (TypeName imported : imports(source)) {
                    Optional<TypeInfo> type = index.type(imported);
                    if (type.isPresent() && type.get().origin() == Origin.APPLICATION) {
                        if (beans.stream().noneMatch(existing -> existing.bean().beanClass().equals(imported) && existing.bean().kind() != Kind.BEAN_METHOD)) {
                            beans.add(classBean(imported.binaryName(), Kind.IMPORTED, type.get(), next.getValue()));
                        }
                        sources.add(Map.entry(type.get(), next.getValue()));
                    } else {
                        libraryImports.add(new LibraryImport(source.name(), imported));
                    }
                }
                beanMethods(source, next.getValue());
            }
            emit();
            reportNameConflicts();
        }

        private void emit() {
            scans.stream().distinct().sorted(Comparator.comparing(ComponentScan::declaredOn).thenComparing(ComponentScan::basePackage))
                    .forEach(item -> extraction.add(BeanFacts.COMPONENT_SCAN, Fact.of(item)));
            libraryImports.stream().distinct().sorted(Comparator.comparing(LibraryImport::importedBy).thenComparing(LibraryImport::imported))
                    .forEach(item -> extraction.add(BeanFacts.LIBRARY_IMPORT, Fact.of(item)));
            Map<StableId, Defined> unique = new LinkedHashMap<>();
            beans.forEach(defined -> unique.putIfAbsent(defined.bean().id(), defined));
            List<Defined> sorted = unique.values().stream()
                    .sorted(Comparator.comparing((Defined defined) -> defined.bean().name()).thenComparing(defined -> defined.bean().declaredBy()))
                    .toList();
            for (Defined defined : sorted) {
                Bean emitted = defined.bean();
                extraction.add(BeanFacts.BEAN, defined.label().withValue(emitted));
                for (int i = 0; i < emitted.conditions().size(); i++) {
                    extraction.add(BeanFacts.CONDITION, defined.label().withValue(new BeanCondition(
                            StableId.of(scan, "condition", emitted.id().value(), Integer.toString(i)), emitted, emitted.conditions().get(i))));
                }
                defined.injections().forEach(injection -> extraction.add(BeanFacts.INJECTION, defined.label().withValue(injection)));
            }
        }

        /** Top-level or static nested concrete classes, as Spring's scanner accepts. */
        private static boolean scannable(TypeInfo type) {
            return type.kind() == TypeInfo.Kind.CLASS || type.kind() == TypeInfo.Kind.RECORD
                    ? !type.is(AccessFlag.ABSTRACT) && (type.nesting().isTopLevel() || type.nesting().isStatic() && !type.nesting().isAnonymous())
                    : false;
        }

        private static boolean inPackage(TypeName type, String base) {
            String pkg = type.packageName();
            return base.isEmpty() || pkg.equals(base) || pkg.startsWith(base + ".");
        }

        private boolean isConfiguration(TypeInfo type) {
            return annotations.findAny(new Annotated.OnType(type.name()), configuration, Search.DIRECT).isPresent();
        }

        /** Spring's AnnotationBeanNameGenerator: the short class name, decapitalized as java.beans does. */
        static String defaultName(TypeName type) {
            String binary = type.binaryName();
            String shortName = binary.substring(binary.lastIndexOf('.') + 1).replace('$', '.');
            if (shortName.length() > 1 && Character.isUpperCase(shortName.charAt(0)) && Character.isUpperCase(shortName.charAt(1))) {
                return shortName;
            }
            return Character.toLowerCase(shortName.charAt(0)) + shortName.substring(1);
        }

        private Defined classBean(String name, Kind kind, TypeInfo type, Fact<?> label) {
            Bean defined = new Bean(StableId.of(scan, "bean", kind.name(), type.name().binaryName()), name, kind, type.name(), Optional.empty(),
                    Optional.empty(), type.name(), mode(type), conditions(new Annotated.OnType(type.name())), Location.type(type.name().binaryName()));
            return new Defined(defined, label, classInjection(defined, type));
        }

        private ConfigMode mode(TypeInfo type) {
            Optional<Merged> config = annotations.findAny(new Annotated.OnType(type.name()), configuration, Search.DIRECT);
            if (config.isPresent()) {
                return config.get().bool("proxyBeanMethods").orElse(true) ? ConfigMode.FULL : ConfigMode.LITE;
            }
            return beanMethodsOf(type).isEmpty() ? ConfigMode.NONE : ConfigMode.LITE;
        }

        private List<TypeName> imports(TypeInfo type) {
            List<TypeName> imported = new ArrayList<>();
            for (Merged merged : annotations.all(new Annotated.OnType(type.name()), Search.DIRECT)) {
                if (importAnnotation.contains(merged.type().binaryName())) {
                    merged.value("value").ifPresent(classes -> imported.addAll(classLiterals(classes)));
                }
            }
            return imported;
        }

        private List<MethodInfo> beanMethodsOf(TypeInfo type) {
            List<MethodInfo> methods = new ArrayList<>();
            for (TypeInfo current = type; current != null; ) {
                for (MethodInfo method : current.methods()) {
                    if (!method.isSynthetic() && !method.isConstructor()
                            && annotations.findAny(new Annotated.OnMethod(method.ref()), bean, Search.DIRECT).isPresent()
                            && methods.stream().noneMatch(existing -> existing.key().equals(method.key()))) {
                        methods.add(method);
                    }
                }
                Optional<TypeInfo> superclass = current.superclass().filter(name -> !name.equals(TypeName.OBJECT)).flatMap(index::type)
                        .filter(info -> info.origin() == Origin.APPLICATION);
                current = superclass.orElse(null);
            }
            return methods;
        }

        private void beanMethods(TypeInfo source, Fact<?> label) {
            List<Condition> classConditions = conditions(new Annotated.OnType(source.name()));
            for (MethodInfo method : beanMethodsOf(source)) {
                Merged beanAnnotation = annotations.findAny(new Annotated.OnMethod(method.ref()), bean, Search.DIRECT).orElseThrow();
                List<String> names = beanAnnotation.strings("name").isEmpty() ? beanAnnotation.strings("value") : beanAnnotation.strings("name");
                String name = names.isEmpty() ? method.name() : names.getFirst();
                List<Condition> conditions = new ArrayList<>(classConditions);
                conditions.addAll(conditions(new Annotated.OnMethod(method.ref())));
                TypeName returned = method.returnType() instanceof JvmType.Reference reference ? reference.name() : TypeName.OBJECT;
                Optional<GenericType> type = method.genericReturnType().or(() -> Optional.of(generic(method.returnType())));
                Bean defined = new Bean(StableId.of(scan, "bean", Kind.BEAN_METHOD.name(), source.name().binaryName(), method.key().render()), name,
                        Kind.BEAN_METHOD, returned, type, Optional.of(method.ref()), source.name(), ConfigMode.NONE, conditions,
                        Location.member(source.name().binaryName(), method.key().render()));
                List<Injection> points = new ArrayList<>();
                for (int i = 0; i < method.params().size(); i++) {
                    points.add(parameterPoint(defined, Injection.Kind.METHOD_PARAMETER, method, i));
                }
                // Spring injects the object the method returns as it does a component (AutowiredAnnotationBeanPostProcessor
                // reads the object's class): its fields and methods, not its constructor, which the method calls.
                madeObject(defined, method).ifPresent(made -> points.addAll(classInjection(defined, made, false)));
                beans.add(new Defined(defined, label, points));
            }
        }

        /**
         * The conditions on {@code element}, as written there: each annotation meta-annotated with {@code @Conditional},
         * and a bare {@code @Conditional(X.class)}, whose condition class only the running application evaluates. A
         * repeated annotation is a condition each time it is written; the container javac writes for it isn't one of
         * its own, since what it holds is.
         */
        private List<Condition> conditions(Annotated element) {
            List<Merged> all = annotations.all(element, Search.DIRECT);
            Set<TypeName> conditionalRoots = new LinkedHashSet<>();
            for (Merged merged : all) {
                if (conditional.contains(merged.type().binaryName())) {
                    conditionalRoots.add(merged.metaPath().getFirst());
                }
            }
            List<Merged> roots = all.stream().filter(merged -> merged.distance() == 0).toList();
            Set<TypeName> rootTypes = new HashSet<>();
            roots.forEach(root -> rootTypes.add(root.type()));
            List<Condition> conditions = new ArrayList<>();
            for (Merged root : roots) {
                if (conditionalRoots.contains(root.type()) && !container(root, rootTypes)) {
                    conditions.add(new Condition(root.type(), root.values()));
                }
            }
            return conditions;
        }

        /**
         * The application class of the object a {@code @Bean} method returns, where the code says it: the class of the
         * new object every {@code return} of its code returns, as written there ({@code return new Foo();}, or a
         * variable assigned {@code new Foo()}), else its declared type where that is a concrete application class.
         * The code is read only where some application class the object may be (the declared type, or one of its
         * application subtypes) has injection members, and without dataflow, so the bean model stays cheap. Empty
         * otherwise.
         */
        private Optional<TypeInfo> madeObject(Bean defined, MethodInfo method) {
            TypeName declared = defined.beanClass();
            List<TypeName> may = new ArrayList<>(index.hierarchy().applicationSubtypes(declared));
            may.add(declared);
            if (may.stream().noneMatch(type -> injects(defined, type))) {
                return Optional.empty();
            }
            MethodRef code = defined.factoryCode(index.hierarchy()).orElse(method.ref());
            Optional<TypeInfo> found = returnedNew(code).flatMap(index::type);
            if (found.isEmpty()) {
                found = index.type(declared).filter(info -> !info.isInterface() && !info.is(AccessFlag.ABSTRACT));
            }
            return found.filter(info -> info.origin() == Origin.APPLICATION);
        }

        /** Whether an application class has injection members (fields, methods), read once per class. */
        private boolean injects(Bean owner, TypeName type) {
            return injecting.computeIfAbsent(type, key -> index.type(key).filter(info -> info.origin() == Origin.APPLICATION && !info.isInterface())
                    .map(info -> !classInjection(owner, info, false).isEmpty()).orElse(false));
        }

        /** The class of the new object every return of {@code method} returns, as its code writes it; empty otherwise. */
        private Optional<TypeName> returnedNew(MethodRef method) {
            Optional<Body> body = index.body(method);
            if (body.isEmpty()) {
                return Optional.empty();
            }
            Map<Var, TypeName> made = new HashMap<>();
            for (Block block : body.get().blocks()) {
                for (Stmt statement : block.statements()) {
                    if (statement instanceof Stmt.Assign assign && assign.expr() instanceof Expr.New allocated) {
                        made.put(assign.target(), allocated.type());
                    }
                }
            }
            Set<TypeName> returned = new TreeSet<>();
            for (Block block : body.get().blocks()) {
                if (block.terminator() instanceof Terminator.Return exit) {
                    TypeName type = exit.value().map(made::get).orElse(null);
                    if (type == null) {
                        return Optional.empty();
                    }
                    returned.add(type);
                }
            }
            return returned.size() == 1 ? Optional.of(returned.iterator().next()) : Optional.empty();
        }

        /** Whether {@code root} is a repeatable annotation's container whose annotations are roots of their own. */
        private static boolean container(Merged root, Set<TypeName> rootTypes) {
            return root.values().get("value") instanceof AnnotationValue.Arr array && !array.values().isEmpty()
                    && array.values().stream().allMatch(value -> value instanceof AnnotationValue.Nested nested
                            && rootTypes.contains(nested.annotation().type()));
        }

        private List<Injection> classInjection(Bean owner, TypeInfo type) {
            return classInjection(owner, type, true);
        }

        private List<Injection> classInjection(Bean owner, TypeInfo type, boolean withConstructor) {
            List<Injection> points = new ArrayList<>();
            List<MethodInfo> constructors = type.methods().stream().filter(MethodInfo::isConstructor).filter(method -> !method.isSynthetic()).toList();
            List<MethodInfo> annotated = constructors.stream()
                    .filter(method -> annotations.findAny(new Annotated.OnMethod(method.ref()), autowired, Search.DIRECT).isPresent()).toList();
            // Several @Autowired(required = false) constructors are all candidates
            // (AutowiredAnnotationBeanPostProcessor.determineCandidateConstructors): Spring uses the greediest it can
            // satisfy (ConstructorResolver.autowireConstructor), so each one's parameters are points, optional, and
            // candidates(i) says which constructor Spring uses.
            boolean optionalCandidates = annotated.size() > 1 && annotated.stream().allMatch(method -> annotations
                    .findAny(new Annotated.OnMethod(method.ref()), autowired, Search.DIRECT).flatMap(merged -> merged.bool("required"))
                    .orElse(true) == Boolean.FALSE);
            List<MethodInfo> used = constructors.size() == 1 ? List.of(constructors.getFirst())
                    : optionalCandidates ? annotated : annotated.stream().limit(1).toList();
            for (MethodInfo method : withConstructor ? used : List.<MethodInfo>of()) {
                Merged onConstructor = optionalCandidates
                        ? annotations.findAny(new Annotated.OnMethod(method.ref()), autowired, Search.DIRECT).orElseThrow() : null;
                for (int i = 0; i < method.params().size(); i++) {
                    ParamInfo param = method.params().get(i);
                    if (!param.flags().contains(AccessFlag.MANDATED) && !param.flags().contains(AccessFlag.SYNTHETIC)) {
                        points.add(parameterPoint(owner, Injection.Kind.CONSTRUCTOR_PARAMETER, method, i, onConstructor));
                    }
                }
            }
            Set<MethodRef> defaults = new HashSet<>();
            for (TypeInfo current = type; current != null; ) {
                for (FieldInfo field : current.fields()) {
                    Annotated element = new Annotated.OnField(current.name(), field.name());
                    Optional<Merged> injected = annotations.findAny(element, injectLike, Search.DIRECT);
                    if (injected.isPresent()) {
                        points.add(point(owner, Injection.Kind.FIELD, field.name(), -1,
                                seenBy(type.name(), current.name(), field.genericType().orElse(generic(field.type()))), element, injected.get()));
                    }
                }
                List<MethodInfo> methods = new ArrayList<>(current.methods());
                methods.addAll(interfaceDefaults(current, defaults));
                for (MethodInfo method : methods) {
                    // A @Resource method of one parameter (CommonAnnotationBeanPostProcessor.buildResourceMetadata) is
                    // an injection method too, as an @Autowired one is. Either is injected only where it is the
                    // method the bean's class runs (ClassUtils.getMostSpecificMethod): a subclass's override, with
                    // the annotation or without, replaces it.
                    if (!method.isConstructor() && !method.isStatic() && runs(type, method)
                            && (annotations.findAny(new Annotated.OnMethod(method.ref()), autowired, Search.DIRECT).isPresent()
                                    || method.params().size() == 1 && !method.isSynthetic()
                                            && annotations.findAny(new Annotated.OnMethod(method.ref()), resource, Search.DIRECT).isPresent())) {
                        // @Autowired(required = false) on the method makes each parameter optional
                        // (AutowiredMethodElement: with one it can't resolve, Spring doesn't call the method).
                        Merged onMethod = annotations.findAny(new Annotated.OnMethod(method.ref()), autowired, Search.DIRECT).orElse(null);
                        for (int i = 0; i < method.params().size(); i++) {
                            points.add(parameterPoint(owner, Injection.Kind.METHOD_PARAMETER, method, i, onMethod, type.name()));
                        }
                    }
                }
                Optional<TypeInfo> superclass = current.superclass().filter(name -> !name.equals(TypeName.OBJECT)).flatMap(index::type)
                        .filter(info -> info.origin() == Origin.APPLICATION);
                current = superclass.orElse(null);
            }
            return points;
        }

        /**
         * The default methods of the application interfaces {@code type} implements, theirs and their superinterfaces',
         * each once ({@code seen}): ReflectionUtils.doWithLocalMethods offers them with the class's own methods, so an
         * {@code @Autowired} default method is an injection method of the class that implements it.
         */
        private List<MethodInfo> interfaceDefaults(TypeInfo type, Set<MethodRef> seen) {
            List<MethodInfo> found = new ArrayList<>();
            for (TypeName name : type.interfaces()) {
                Optional<TypeInfo> direct = index.type(name).filter(info -> info.origin() == Origin.APPLICATION);
                if (direct.isEmpty()) {
                    continue;
                }
                List<TypeName> interfaces = new ArrayList<>(List.of(name));
                interfaces.addAll(index.hierarchy().supertypes(name));
                for (TypeName each : interfaces) {
                    index.type(each).filter(info -> info.isInterface() && info.origin() == Origin.APPLICATION).ifPresent(info -> info.methods().stream()
                            .filter(method -> !method.isStatic() && !method.is(AccessFlag.ABSTRACT) && !method.isSynthetic()
                                    && !method.is(AccessFlag.PRIVATE) && seen.add(method.ref()))
                            .forEach(found::add));
                }
            }
            return found;
        }

        /**
         * Whether {@code method} is the one an object of {@code type} runs for its signature, as the JVM selects it
         * ({@link dev.crain.bjteprobe.code.Hierarchy#dispatch}), which is the method Spring's
         * {@code ClassUtils.getMostSpecificMethod} finds; TRUE where the selection needs a class the scan doesn't have.
         */
        private boolean runs(TypeInfo type, MethodInfo method) {
            if (method.is(AccessFlag.PRIVATE) || method.ref().owner().equals(type.name())) {
                return true;
            }
            return index.hierarchy().dispatch(type.name(), method.ref()).map(selected -> selected.ref().equals(method.ref())).orElse(true);
        }

        private Injection parameterPoint(Bean owner, Injection.Kind kind, MethodInfo method, int i) {
            return parameterPoint(owner, kind, method, i, null);
        }

        private Injection parameterPoint(Bean owner, Injection.Kind kind, MethodInfo method, int i, Merged onMethod) {
            return parameterPoint(owner, kind, method, i, onMethod, method.ref().owner());
        }

        /**
         * A parameter's point, its type as {@code view}, the bean's class, sees it ({@link #seenBy}); Spring's
         * {@code MethodParameter} for an injection method is resolved against the bean's class.
         */
        private Injection parameterPoint(Bean owner, Injection.Kind kind, MethodInfo method, int i, Merged onMethod, TypeName view) {
            ParamInfo param = method.params().get(i);
            Annotated element = new Annotated.OnParameter(method.ref(), i);
            Optional<Merged> injected = annotations.findAny(element, injectLike, Search.DIRECT);
            // Of several constructors' parameters, each is told apart by its constructor's descriptor.
            String distinct = onMethod != null && method.isConstructor() ? method.name() + method.ref().descriptor() : method.name();
            return point(owner, kind, method.name(), distinct, i, seenBy(view, method.ref().owner(), param.genericType().orElse(generic(param.type()))),
                    element, injected.orElse(onMethod));
        }

        private Injection point(Bean owner, Injection.Kind kind, String member, int position, GenericType type, Annotated element, Merged injected) {
            return point(owner, kind, member, member, position, type, element, injected);
        }

        /**
         * A member's type as the bean's class sees it: the type variables of the class or interface that declares it
         * bound as the bean's class binds them ({@code ResolvableType.forField(field, beanClass)}, and for a method's
         * parameter its {@code MethodParameter} with the bean's class as containing class): {@code T dep} in
         * {@code Base<T>} is a {@code Foo} in {@code Child extends Base<Foo>}. As written where the bean's class
         * doesn't bind them, or a class between can't be read.
         */
        private GenericType seenBy(TypeName beanClass, TypeName declaring, GenericType written) {
            if (beanClass.equals(declaring)) {
                return written;
            }
            Optional<TypeInfo> info = index.type(declaring);
            Optional<List<GenericType>> arguments = index.hierarchy().typeArguments(beanClass, declaring);
            if (info.isEmpty() || arguments.isEmpty() || info.get().typeParameters().size() != arguments.get().size()) {
                return written;
            }
            Map<String, GenericType> bindings = new HashMap<>();
            for (int i = 0; i < arguments.get().size(); i++) {
                bindings.put(info.get().typeParameters().get(i).name(), arguments.get().get(i));
            }
            return written.substitute(bindings);
        }

        private Injection point(Bean owner, Injection.Kind kind, String member, String distinct, int position, GenericType type, Annotated element,
                Merged injected) {
            Optional<String> qualified = annotations.findAny(element, qualifier, Search.DIRECT).flatMap(found -> found.string("value"))
                    .filter(name -> !name.isEmpty());
            // An annotation named Nullable, of any package, on the field or parameter makes it optional too
            // (DependencyDescriptor.isRequired, MethodParameter.isOptional: 5.3.31, 6.2.19; Nullness in 7.1.0).
            boolean nullable = Autowiring.nullable(index, element);
            boolean required = !nullable && (injected == null || !autowired.contains(injected.type().binaryName()) || injected.bool("required").orElse(true));
            Optional<String> expression = annotations.findAny(element, value, Search.DIRECT).flatMap(found -> found.string("value"));
            return new Injection(StableId.of(scan, "injection", owner.id().value(), kind.name(), distinct, Integer.toString(position)), owner, kind,
                    member, position, type, qualified, required, expression, location(element));
        }

        /** Where an injection point is: its field, or the method or constructor whose parameter it is. */
        private static Location location(Annotated element) {
            return switch (element) {
                case Annotated.OnField field -> Location.member(field.owner().binaryName(), field.name());
                case Annotated.OnParameter parameter -> Location.member(parameter.method().owner().binaryName(), parameter.method().key().render());
                case Annotated.OnMethod method -> Location.member(method.method().owner().binaryName(), method.method().key().render());
                case Annotated.OnType type -> Location.type(type.type().binaryName());
            };
        }

        private static GenericType generic(JvmType type) {
            return switch (type) {
                case JvmType.Reference reference -> GenericType.raw(reference.name());
                case JvmType.Array array -> new GenericType.ArrayOf(generic(array.component()));
                case JvmType.Primitive primitive -> new GenericType.Primitive(primitive);
            };
        }

        private static List<TypeName> classLiterals(AnnotationValue value) {
            List<AnnotationValue> values = value instanceof AnnotationValue.Arr array ? array.values() : List.of(value);
            List<TypeName> names = new ArrayList<>();
            for (AnnotationValue item : values) {
                if (item instanceof AnnotationValue.ClassLit literal && literal.type() instanceof JvmType.Reference reference) {
                    names.add(reference.name());
                }
            }
            return names;
        }

        /** Two beans with one name, both possibly enabled by what the files say: Boot refuses to start. */
        private void reportNameConflicts() {
            Map<String, List<Bean>> byName = new TreeMap<>();
            beans.forEach(defined -> byName.computeIfAbsent(defined.bean().name(), key -> new ArrayList<>()).add(defined.bean()));
            byName.forEach((name, definitions) -> {
                List<Bean> enabled = definitions.stream().distinct()
                        .filter(definition -> Enabled.of(definition, extraction, List.of()).value() != Tri.FALSE).toList();
                if (enabled.size() > 1) {
                    extraction.diagnose(Diagnostic.warning("BEAN_NAME_CONFLICT", "Bean name " + name + " is defined by "
                            + enabled.stream().map(definition -> definition.declaredBy().binaryName()).toList()
                            + "; Spring Boot refuses to override bean definitions by default", enabled.get(1).source()));
                }
            });
        }
    }
}
