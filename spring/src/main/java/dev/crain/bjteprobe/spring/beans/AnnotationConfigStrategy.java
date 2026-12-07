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
 *
 * <p>On a scan whose libraries are incomplete, an annotation whose class isn't in the scan can't be read through: it
 * may be meta-annotated with {@code @Component}, {@code @ComponentScan} or {@code @Conditional}, as
 * {@code @SpringBootApplication} and {@code @Service} are. A class carrying one may be a component (an UNKNOWN bean),
 * may declare a component scan of packages nobody can read (so every component outside the readable scans is
 * UNKNOWN), and may be conditional ({@link Condition#readable()}). The relations are then partial, with an
 * {@code UNREADABLE_ANNOTATIONS} warning naming those annotations. Where the libraries are complete, a missing
 * annotation class is one the running application can't load either, so Spring ignores it, and so does the model.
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
        /** Whether the scan has every library, so that an annotation class it lacks is absent rather than unread. */
        private final boolean librariesComplete;
        /** The annotations the model reads by their own name, whose meaning needs nothing they are annotated with. */
        private final Set<String> ownNames;
        /**
         * Each annotation that can't be read through and that a decision here depended on, by type, with the elements
         * it is on: first those that may declare a component scan, then the rest.
         */
        private final Map<TypeName, Set<String>> unreadScan = new TreeMap<>();
        private final Map<TypeName, Set<String>> unread = new TreeMap<>();

        private final List<ComponentScan> scans = new ArrayList<>();
        private final List<Defined> beans = new ArrayList<>();
        /** Whether each application class has injection members, for a @Bean method's object ({@link #injects}). */
        private final Map<TypeName, Boolean> injecting = new HashMap<>();
        private final List<LibraryImport> libraryImports = new ArrayList<>();
        /** Overloaded {@code @Bean} methods Spring refuses, as "declaring class#name": not also a name conflict. */
        private final Set<String> overloadsRefused = new TreeSet<>();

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
            this.librariesComplete = extraction.platform().librariesComplete();
            Set<String> own = new TreeSet<>(component);
            List.of(componentScan, bean, importAnnotation, conditional, autowired, value, qualifier, injectLike).forEach(own::addAll);
            this.ownNames = Set.copyOf(own);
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
            // Component scanning. A class with an annotation that can't be read through may declare a scan too, of
            // packages nobody can read.
            List<String> packages = new ArrayList<>();
            List<Map.Entry<Merged, String>> unreadScans = new ArrayList<>();
            for (TypeInfo type : index.applicationTypes()) {
                List<Merged> unreadable = unreadable(new Annotated.OnType(type.name()));
                if (!unreadable.isEmpty()) {
                    unreadScans.add(Map.entry(unreadable.getFirst(), type.name().binaryName()));
                }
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
                if (!scannable(type)) {
                    continue;
                }
                boolean scanned = packages.stream().anyMatch(base -> inPackage(type.name(), base));
                if (!scanned && unreadScans.isEmpty()) {
                    continue;
                }
                Optional<Merged> stereotype = annotations.findAny(new Annotated.OnType(type.name()), component, Search.DIRECT);
                List<Merged> unreadable = stereotype.isPresent() ? List.of() : unreadable(new Annotated.OnType(type.name()));
                if (stereotype.isEmpty() && unreadable.isEmpty()) {
                    continue;
                }
                Fact<?> label = Fact.of(null);
                Location at = Location.type(type.name().binaryName());
                if (stereotype.isEmpty()) {
                    note(unread, unreadable.getFirst(), type.name().binaryName());
                    label = label.withTruth(Tri.UNKNOWN).because(new Evidence("A component only if " + describe(unreadable.getFirst(),
                            type.name().binaryName()) + " is meta-annotated with @Component, which can't be read: its class isn't in the scan", at));
                }
                if (!scanned) {
                    Map.Entry<Merged, String> first = unreadScans.getFirst();
                    unreadScans.forEach(entry -> note(unreadScan, entry.getKey(), entry.getValue()));
                    label = label.withTruth(Tri.UNKNOWN).because(new Evidence(type.name().binaryName() + " is in no package a readable "
                            + "component scan covers, and " + describe(first.getKey(), first.getValue()) + (unreadScans.size() > 1
                            ? " (or " + (unreadScans.size() - 1) + " more)" : "") + " may declare one: its class isn't in the scan", at));
                }
                Fact<Registration> registered = autoConfigurations.get(type.name().binaryName());
                if (registered != null && isConfiguration(type)) {
                    if (registered.truth() == Tri.TRUE) {
                        continue; // Boot's AutoConfigurationExcludeFilter
                    }
                    label = label.withTruth(Tri.UNKNOWN).because(new Evidence("A component unless the registration of "
                            + type.name().binaryName() + " holds, when scanning excludes it", registered.value().source()));
                }
                // A stereotype that can't be read names the bean by its value, as Spring's stereotypes do.
                String name = (stereotype.isPresent() ? stereotype.get() : unreadable.getFirst()).string("value")
                        .filter(explicit -> !explicit.isEmpty()).orElseGet(() -> defaultName(type.name()));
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
            reportUnread();
            reportEmptyProfiles();
            reportCglibSeparatorNames();
        }

        /**
         * A component whose class name has {@code $$} after its package ({@code Outer$$Dollar}, a member class named
         * {@code $Dollar}) and no explicit name: where the scan's Framework cuts its default name there
         * ({@code beanNameCheck} {@code CGLIB_SEPARATOR_NAME}), Spring names it as the class before {@code $$}, and if
         * another bean has that name the scanner refuses the two. For sure where the check holds and both beans are
         * defined. The bean's own row keeps the name the model gives it.
         */
        private void reportCglibSeparatorNames() {
            List<Defined> cut = beans.stream().filter(defined -> defined.bean().kind() == Kind.COMPONENT && separatorName(defined.bean()).isPresent())
                    .toList();
            if (cut.isEmpty()) {
                return;
            }
            List<Fact<BeanNameCheck>> checks = extraction.rows(BeanFacts.BEAN_NAME_CHECK).stream()
                    .filter(check -> check.truth() != Tri.FALSE && check.value().check().equals(BeanNameCheck.CGLIB_SEPARATOR_NAME)).toList();
            for (Defined defined : cut) {
                String name = separatorName(defined.bean()).orElseThrow();
                for (Defined other : beans) {
                    if (other.bean().id().equals(defined.bean().id()) || !other.bean().name().equals(name)) {
                        continue;
                    }
                    for (Fact<BeanNameCheck> check : checks) {
                        Tri reached = check.truth().and(defined.label().truth()).and(other.label().truth());
                        StartupRefused.of(reached, "The component " + defined.bean().beanClass().binaryName() + ", whose default name this Framework "
                                + "cuts at $$ to " + name + ", the name of " + other.bean().declaredBy().binaryName(), "the scanner refuses two "
                                + "components of one name (" + check.value().exception().simpleName() + ")", "if this Framework cuts the name there "
                                + "and both are defined", defined.bean().source()).ifPresent(extraction::diagnose);
                    }
                }
            }
        }

        /** The default name a component gets where its class name is cut at {@code $$}, if it has {@code $$} and no explicit name. */
        private static Optional<String> separatorName(Bean bean) {
            String binary = bean.beanClass().binaryName();
            int simple = binary.lastIndexOf('.') + 1;
            int separator = binary.indexOf("$$", simple);
            if (separator < 0 || !bean.name().equals(defaultName(bean.beanClass()))) {
                return Optional.empty();
            }
            return Optional.of(defaultName(TypeName.of(binary.substring(0, separator))));
        }

        /**
         * {@code @Profile({})}: Spring refuses it when it evaluates the condition ({@code Profiles.of}: "Must specify at
         * least one profile expression"), in every version. For sure where the bean is defined and its other conditions
         * hold, maybe where they may.
         */
        private void reportEmptyProfiles() {
            Set<String> profile = Enabled.names(scan, SpringFramework.PROFILE);
            Map<StableId, Defined> unique = new LinkedHashMap<>();
            beans.forEach(defined -> unique.putIfAbsent(defined.bean().id(), defined));
            for (Defined defined : unique.values()) {
                Bean bean = defined.bean();
                List<Condition> empty = bean.conditions().stream().filter(condition -> condition.readable()
                        && profile.contains(condition.annotation().binaryName()) && Enabled.strings(condition.attributes(), "value").isEmpty()).toList();
                if (empty.isEmpty()) {
                    continue;
                }
                Tri reached = defined.label().truth();
                for (Condition condition : bean.conditions()) {
                    if (!empty.contains(condition)) {
                        reached = reached.and(Enabled.holds(condition, bean.source(), extraction, List.of()).value());
                    }
                }
                StartupRefused.of(reached, "@Profile() on bean " + bean.name(), "Spring requires at least one profile expression "
                        + "(IllegalArgumentException: Must specify at least one profile expression)", "if Spring defines the bean and its other "
                        + "conditions hold", bean.source()).ifPresent(extraction::diagnose);
            }
        }

        /**
         * The annotations on {@code element} that can't be read through, nearest first, where the libraries are
         * incomplete: those whose class isn't in the scan, except the ones the model reads by name.
         */
        private List<Merged> unreadable(Annotated element) {
            if (librariesComplete) {
                return List.of();
            }
            return annotations.all(element, Search.DIRECT).stream()
                    .filter(merged -> !merged.complete() && !ownNames.contains(merged.type().binaryName())).toList();
        }

        private static String describe(Merged unreadable, String element) {
            return "@" + unreadable.type().binaryName() + " on " + element;
        }

        private static void note(Map<TypeName, Set<String>> notes, Merged unreadable, String element) {
            notes.computeIfAbsent(unreadable.type(), key -> new TreeSet<>()).add(element);
        }

        /**
         * One warning naming the annotations that couldn't be read through (those that may declare a component scan
         * first), each with the first element it is on, and the relations partial.
         */
        private void reportUnread() {
            if (unreadScan.isEmpty() && unread.isEmpty()) {
                return;
            }
            Map<TypeName, Set<String>> all = new LinkedHashMap<>(unreadScan);
            unread.forEach((type, elements) -> all.merge(type, elements, (a, b) -> {
                Set<String> merged = new TreeSet<>(a);
                merged.addAll(b);
                return merged;
            }));
            List<String> listed = all.entrySet().stream().map(entry -> "@" + entry.getKey().binaryName() + " on " + entry.getValue().iterator().next()
                    + (entry.getValue().size() > 1 ? " (and " + (entry.getValue().size() - 1) + " more)" : "")).toList();
            extraction.diagnose(Diagnostic.warning("UNREADABLE_ANNOTATIONS", (listed.size() == 1 ? "An annotation" : listed.size() + " annotations")
                    + " on application classes can't be read through, because their class isn't in the scan and the libraries are incomplete, "
                    + "so the components, component scans and conditions they may declare are unknown: "
                    + String.join("; ", listed.subList(0, Math.min(5, listed.size()))) + (listed.size() > 5 ? "; and " + (listed.size() - 5) + " more" : ""),
                    Location.NOWHERE));
            extraction.partial();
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
            List<MethodInfo> methods = beanMethodsOf(source);
            reportOverloads(source, methods, label, classConditions);
            for (MethodInfo method : methods) {
                Merged beanAnnotation = annotations.findAny(new Annotated.OnMethod(method.ref()), bean, Search.DIRECT).orElseThrow();
                List<String> names = beanAnnotation.strings("name").isEmpty() ? beanAnnotation.strings("value") : beanAnnotation.strings("name");
                String name = names.isEmpty() ? method.name() : names.getFirst();
                if (name.isEmpty()) {
                    reportEmptyName(source, method, label, classConditions);
                }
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
         * Overloaded {@code @Bean} methods (two of one name declared by one class) in a {@code @Configuration} class
         * whose {@code enforceUniqueMethods} is true: Spring refuses them when it parses the class
         * ({@code ConfigurationClass.validate}, "contains overloaded @Bean methods with name"). The attribute is
         * Framework 6.0's, true by default; where the annotation has none (5.3) Spring picks one of them, and the
         * definitions of one name are left to the name check.
         */
        private void reportOverloads(TypeInfo source, List<MethodInfo> methods, Fact<?> label, List<Condition> classConditions) {
            Map<String, Map<TypeName, Integer>> declared = new TreeMap<>();
            boolean overloaded = false;
            for (MethodInfo method : methods) {
                overloaded |= declared.computeIfAbsent(method.name(), key -> new TreeMap<>()).merge(method.ref().owner(), 1, Integer::sum) > 1;
            }
            if (!overloaded) {
                return;
            }
            Optional<Merged> config = annotations.findAny(new Annotated.OnType(source.name()), configuration, Search.DIRECT);
            if (config.isEmpty() || !config.get().bool("enforceUniqueMethods").orElse(false)) {
                return;
            }
            declared.forEach((name, owners) -> owners.forEach((owner, count) -> {
                if (count < 2) {
                    return;
                }
                Tri reached = label.truth();
                for (Condition condition : classConditions) {
                    reached = reached.and(Enabled.holds(condition, Location.type(source.name().binaryName()), extraction, List.of()).value());
                }
                overloadsRefused.add(owner.binaryName() + "#" + name);
                StartupRefused.of(reached, "@Configuration class " + source.name().binaryName() + " with overloaded @Bean methods " + name
                        + " (" + owner.simpleName() + ")", "Spring refuses overloaded @Bean methods of one name while enforceUniqueMethods is true "
                        + "(BeanDefinitionParsingException: contains overloaded @Bean methods with name '" + name + "')",
                        "if Spring defines the configuration and its conditions hold", Location.type(source.name().binaryName()))
                        .ifPresent(extraction::diagnose);
            }));
        }

        /**
         * {@code @Bean("")}: where the scan's Framework refuses an empty name ({@code beanNameCheck} {@code EMPTY_NAME}),
         * the application doesn't start once Spring registers the bean. For sure where the check holds, the configuration
         * is defined and its conditions and the method's hold.
         */
        private void reportEmptyName(TypeInfo source, MethodInfo method, Fact<?> label, List<Condition> classConditions) {
            Location at = Location.member(source.name().binaryName(), method.key().render());
            for (Fact<BeanNameCheck> check : extraction.rows(BeanFacts.BEAN_NAME_CHECK)) {
                if (check.truth() == Tri.FALSE || !check.value().check().equals(BeanNameCheck.EMPTY_NAME)) {
                    continue;
                }
                Tri reached = check.truth().and(label.truth());
                List<Condition> all = new ArrayList<>(classConditions);
                all.addAll(conditions(new Annotated.OnMethod(method.ref())));
                for (Condition condition : all) {
                    reached = reached.and(Enabled.holds(condition, at, extraction, List.of()).value());
                }
                StartupRefused.of(reached, "@Bean(\"\") on " + source.name().binaryName() + "#" + method.name(), "this Framework refuses an empty bean "
                        + "name (" + check.value().exception().simpleName() + ": " + check.value().failure() + ")",
                        "if this Framework refuses it, Spring defines the configuration and the conditions hold", at).ifPresent(extraction::diagnose);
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
            // An unreadable annotation is a condition of its own once, unless its root is already one.
            Set<TypeName> seen = new LinkedHashSet<>(conditionalRoots);
            for (Merged merged : unreadable(element)) {
                if (seen.add(merged.metaPath().getFirst())) {
                    note(unread, merged, render(element));
                    conditions.add(new Condition(merged.type(), merged.values(), false));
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

        private static String render(Annotated element) {
            return switch (element) {
                case Annotated.OnType type -> type.type().binaryName();
                case Annotated.OnMethod method -> method.method().owner().binaryName() + "#" + method.method().key().name();
                case Annotated.OnField field -> field.owner().binaryName() + "#" + field.name();
                case Annotated.OnParameter parameter -> parameter.method().owner().binaryName() + "#" + parameter.method().key().name();
            };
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
                // Overloads Spring refuses are reported as such (reportOverloads), not as definitions that override.
                boolean overloads = enabled.stream().allMatch(definition -> definition.kind() == Kind.BEAN_METHOD
                        && definition.factoryMethod().map(method -> overloadsRefused.contains(method.owner().binaryName() + "#" + method.key().name()))
                                .orElse(false));
                if (enabled.size() > 1 && !overloads) {
                    extraction.diagnose(Diagnostic.warning("BEAN_NAME_CONFLICT", "Bean name " + name + " is defined by "
                            + enabled.stream().map(definition -> definition.declaredBy().binaryName()).toList()
                            + "; Spring Boot refuses to override bean definitions by default", enabled.get(1).source()));
                }
            });
        }
    }
}
