package dev.crain.bjteprobe.spring.flow;

import dev.crain.bjteprobe.code.AnnotationInfo;
import dev.crain.bjteprobe.code.AnnotationValue;
import dev.crain.bjteprobe.code.CodeIndex;
import dev.crain.bjteprobe.code.FieldInfo;
import dev.crain.bjteprobe.code.GenericType;
import dev.crain.bjteprobe.code.JvmType;
import dev.crain.bjteprobe.code.MethodInfo;
import dev.crain.bjteprobe.code.MethodRef;
import dev.crain.bjteprobe.code.ParamInfo;
import dev.crain.bjteprobe.code.ResourceRef;
import dev.crain.bjteprobe.code.TypeInfo;
import dev.crain.bjteprobe.code.TypeName;
import dev.crain.bjteprobe.code.annotations.Annotated;
import dev.crain.bjteprobe.code.annotations.MergedAnnotations.Search;
import dev.crain.bjteprobe.code.annotations.MergedAnnotations;
import dev.crain.bjteprobe.code.input.Origin;
import dev.crain.bjteprobe.code.ir.Block;
import dev.crain.bjteprobe.code.ir.Body;
import dev.crain.bjteprobe.code.ir.Expr;
import dev.crain.bjteprobe.code.ir.Phi;
import dev.crain.bjteprobe.code.ir.Stmt;
import dev.crain.bjteprobe.code.ir.Terminator;
import dev.crain.bjteprobe.code.ir.Var;
import dev.crain.bjteprobe.codequery.CodeTypes;
import dev.crain.bjteprobe.codequery.JavaBeans;
import dev.crain.bjteprobe.codequery.LiveCode;
import dev.crain.bjteprobe.codequery.LiveCodeContributor;
import dev.crain.bjteprobe.core.Fact;
import dev.crain.bjteprobe.core.Symbol;
import dev.crain.bjteprobe.core.Tri;
import dev.crain.bjteprobe.jackson.JacksonLiveCode;
import dev.crain.bjteprobe.query.schema.FactAccess;
import dev.crain.bjteprobe.spring.annotations.AnnotationFacts;
import dev.crain.bjteprobe.spring.annotations.SpringAnnotations;
import dev.crain.bjteprobe.spring.beans.Bean;
import dev.crain.bjteprobe.spring.beans.BeanFacts;
import dev.crain.bjteprobe.spring.environment.ConfigFacts;
import dev.crain.bjteprobe.spring.environment.Property;
import dev.crain.bjteprobe.spring.vocabulary.SpringBoot;
import dev.crain.bjteprobe.spring.vocabulary.SpringFramework;
import dev.crain.bjteprobe.spring.web.Handler;
import dev.crain.bjteprobe.spring.web.Handlers;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Properties;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The spring domain's {@code ignoreDeadCode} entry points, found by {@link LiveCode} through
 * {@code META-INF/services/dev.crain.bjteprobe.codequery.LiveCodeContributor}, and run only where a statement has
 * the spring domain (or one of its areas) in scope, or calls a definition that names it.
 *
 * <p><b>Beans</b> (read here rather than in the engine's core): every method of a bean's class and of its
 * application supertypes, and every bean's {@code @Bean} method. And every {@code WebApplicationInitializer}, which a
 * servlet container makes ({@code SpringServletContainerInitializer}'s {@code @HandlesTypes}).
 *
 * <p><b>Classes Spring makes by name</b> (the generic provider): a class is live, each of its methods an entry point as
 * for a bean, wherever it is named
 * <ul>
 *   <li>by a class literal ({@code RegBean.class}) or a constant string holding its name ({@code "probe.SelectedPlain"},
 *       in a selector's {@code selectImports}; or a {@code static final} constant) in reached code. That covers the
 *       creation calls {@link BeanFields} reads ({@code X.class.getDeclaredConstructor().newInstance()},
 *       {@code BeanUtils.instantiateClass(X.class)}), a registrar's {@code new RootBeanDefinition(X.class)}, an
 *       initializer's {@code registerBean(X.class)} and an extra primary source
 *       ({@code new SpringApplication(App.class, Extra.class)}). A constant string that is an application package's
 *       name ({@code scanner.scan("app.plugins")}) makes every class under it live;</li>
 *   <li>in an annotation on a reached class, or on its methods, fields and parameters: any {@code Class}-valued
 *       attribute ({@code @Conditional(PCond.class)}, {@code @Import}'s), and any string attribute naming a class
 *       ({@code @Value("#{T(probe.SpelUtil).val()}")}); an application annotation used there is read the same way
 *       (a meta-annotation's {@code @Import});</li>
 *   <li>in the application's resources: {@code META-INF/spring.factories} (every key), {@code META-INF/spring.handlers}
 *       (an XML namespace handler), {@code META-INF/spring/*.imports}, and every {@code .properties}, {@code .yml},
 *       {@code .yaml} and {@code .xml} file (an XML {@code <bean class="..">}, {@code spring.main.sources=..}), a class
 *       or package name in them as in code; and the classpath files {@code spring.config.import} brings in
 *       ({@code classpath:extra.conf[.properties]}), read the same way.</li>
 * </ul>
 * {@code @ServletComponentScan}'s components are the servlet domain's provider's.
 *
 * <p><b>What Spring binds</b> (the core doesn't count an object a library makes as made, so the domain says which ones
 * its library makes): a handler's parameters and result, and a reached method's of a controller or controller advice,
 * which the data binder makes and fills and the message converters hand to Jackson (jackson's rule,
 * {@code JacksonLiveCode#bound}); a reached {@code @ConfigurationProperties} class, or the result of a {@code @Bean}
 * method annotated so, which the Boot binder binds; the {@code @ConfigurationProperties} classes in a reached
 * {@code @ConfigurationPropertiesScan}'s packages; and a reached class's member classes that are configuration
 * candidates (an imported configuration's nested {@code @Configuration}). A bound type is made whole with its
 * application subtypes, and the same for its properties' types ({@link JavaBeans}); its property editor by name
 * ({@code QCodeEditor}); a {@code @Value} parameter's or field's type; a {@code ParameterizedTypeReference}'s
 * arguments. A string "names" a class when a dotted word in it is an application class's name (binary, or with
 * {@code .} for a nested class's {@code $}): generous, since a class kept live is read as by default.
 *
 * <p><b>Where a name isn't constant, nothing is dead</b>, as where reached code can't be read. In reached code:
 * {@code Class.forName(s)}, {@code ClassLoader.loadClass(s)}, {@code ClassUtils.forName(s, ..)},
 * {@code MethodHandles.Lookup.findClass(s)}, {@code BeanDefinition.setBeanClassName(s)},
 * {@code BeanDefinitionBuilder.genericBeanDefinition(s)}, {@code new RootBeanDefinition(s)} and a
 * {@code DeferredImportSelector.Group}'s {@code new Entry(metadata, s)} with an {@code s} that isn't a constant; a
 * creation call ({@code Class.newInstance}, {@code Constructor.newInstance}, {@code BeanUtils.instantiateClass},
 * {@code createBean}/{@code autowire}) whose class isn't a literal or an existing object's {@code getClass()} (a
 * {@code @Value("${impl}") Class<?>} field, say); a selector's or group's method that builds a string, or returns names
 * other than an array of constants; and {@code BeanDefinitionReaderUtils.createBeanDefinition(parent, s, ..)}
 * with an {@code s} that isn't a constant.
 *
 * <p>Strings, resources and package names are read as tokens; a class literal anywhere counts, even one only logged
 * ({@code LoggerFactory.getLogger(X.class)}). Generous where Spring's own reading is narrower (sound: a class kept live
 * is read as by default): every handler parameter is bound both ways, whatever its binding; a member class is read
 * whether or not its outer class is a configuration.
 */
public final class SpringLiveCode implements LiveCodeContributor {
    private static final Pattern WORD = Pattern.compile("[A-Za-z_$][A-Za-z0-9_$]*(?:\\.[A-Za-z_$][A-Za-z0-9_$]*)*");
    private static final String IMPORTS_SUFFIX = ".imports";
    /** What a selector's or group's method may return names in, beside {@code selectImports}' {@code String[]}. */
    private static final List<String> NAMES_RETURNED = List.of("Ljava/lang/String;", "[Ljava/lang/String;", "Ljava/util/List;", "Ljava/util/Collection;",
            "Ljava/util/Set;", "Ljava/lang/Iterable;", "Ljava/util/stream/Stream;");
    private static final List<String> TEXT_RESOURCES = List.of(".properties", ".yml", ".yaml", ".xml");

    @Override
    public String domain() {
        return "spring";
    }

    @Override
    public void contribute(LiveCode.Round round) {
        Names names = Names.of(round);
        if (round.first()) {
            for (Fact<Bean> row : round.facts().rows(BeanFacts.BEAN)) {
                if (row.truth() == Tri.FALSE) {
                    continue;
                }
                Bean bean = row.value();
                round.made(bean.beanClass());
                bean.factoryCode(round.index().hierarchy()).ifPresent(round::entry);
            }
            registrationFiles(round, names);
            for (TypeInfo type : round.index().applicationTypes()) {
                if (names.initializers.stream().anyMatch(initializer -> round.index().hierarchy().isSubtype(type.name(), TypeName.of(initializer)) == Tri.TRUE)) {
                    round.made(type.name());
                }
            }
            for (Fact<Handler> row : round.facts().rows(Handlers.HANDLER)) {
                if (row.truth() != Tri.FALSE) {
                    exchanged(row.value().method(), Optional.of(row.value().type()), round, names);
                }
            }
        }
        for (TypeName type : round.classesSince()) {
            round.index().type(type).ifPresent(info -> annotated(info, round, names));
        }
        for (MethodRef method : round.reachedSince()) {
            code(method, round, names);
            bound(method, round, names);
        }
    }

    // ---- objects Spring and the libraries it brings in make and bind ----

    /**
     * A handler's (or a controller advice's) parameters and result: the data binder makes a model attribute and calls
     * its setters ({@code GET /fs?name=a} calls {@code FForm.setName}), and the message converters hand a
     * {@code @RequestBody}, an {@code HttpEntity}'s body and the response to Jackson ({@code JacksonLiveCode#bound}),
     * the types in their signatures too ({@code @RequestBody List<LDto>}). Both are applied to every parameter and the
     * result, whatever its binding: generous, since a type kept live is read as by default, and a parameter's binding
     * may be inherited from a declaration the engine reads differently.
     */
    private static void exchanged(MethodRef method, Optional<TypeName> handlerType, LiveCode.Round round, Names names) {
        Optional<MethodInfo> found = round.index().type(method.owner()).flatMap(type -> type.method(method.key()));
        if (found.isEmpty()) {
            return;
        }
        List<GenericType> types = new ArrayList<>();
        found.get().params().forEach(param -> types.add(JavaBeans.of(param)));
        types.add(JavaBeans.returned(found.get()));
        if (types.stream().anyMatch(SpringLiveCode::variable)) {
            // A handler declared in a generic class or interface (GbBase<T>'s gb(@RequestBody T t)): what T is, the
            // classes below it say (GbCtl extends GbBase<GbDto>); each type argument their signatures give is bound.
            List<TypeName> below = new ArrayList<>(round.index().hierarchy().applicationSubtypes(method.owner()));
            handlerType.ifPresent(below::add);
            for (TypeName each : below) {
                round.index().type(each).ifPresent(info -> {
                    info.genericSuperclass().ifPresent(types::add);
                    types.addAll(info.genericInterfaces());
                });
            }
        }
        for (GenericType type : types) {
            springBound(round, type, names);
            JacksonLiveCode.bound(round, type);
        }
    }

    /** Whether {@code type} holds a type variable. */
    private static boolean variable(GenericType type) {
        return switch (type) {
            case GenericType.Variable ignored -> true;
            case GenericType.Declared declared -> declared.arguments().stream().anyMatch(SpringLiveCode::variable);
            case GenericType.ArrayOf array -> variable(array.component());
            case GenericType.Wildcard wildcard -> wildcard.type().filter(SpringLiveCode::variable).isPresent();
            case GenericType.Primitive ignored -> false;
        };
    }

    /**
     * A type Spring's binders (the data binder, the Boot binder, a {@code @Value}'s conversion) make and fill: made
     * whole with what its properties hold ({@link JavaBeans}), and each type's property editor found by name
     * ({@code BeanUtils.findEditorByConvention}: {@code app.QCode}'s {@code app.QCodeEditor}).
     */
    private static void springBound(LiveCode.Round round, GenericType type, Names names) {
        for (TypeName bound : JavaBeans.bind(round, type, info -> false)) {
            TypeName editor = names.classes.get(bound.binaryName() + "Editor");
            if (editor != null) {
                round.made(editor);
            }
        }
    }

    /**
     * What a reached method makes Spring bind: a {@code @Bean} method annotated {@code @ConfigurationProperties}, the
     * Boot binder binds its result; a method of a controller or a controller advice, see {@link #exchanged}.
     */
    private static void bound(MethodRef method, LiveCode.Round round, Names names) {
        Optional<MethodInfo> found = round.index().type(method.owner()).flatMap(type -> type.method(method.key()));
        if (found.isEmpty() || method.name().startsWith("<")) {
            return;
        }
        if (found.get().annotations().stream().anyMatch(annotation -> names.configurationProperties.contains(annotation.type().binaryName()))) {
            springBound(round, JavaBeans.returned(found.get()), names);
        }
        if (names.controller(method.owner(), round)) {
            exchanged(method, Optional.empty(), round, names);
        }
    }

    /**
     * A {@code @ConfigurationProperties} class the walk reached: the Boot binder makes what its properties hold and
     * calls their setters ({@code np.inner.x=1} calls {@code NInner.setX}); one a reached
     * {@code @ConfigurationPropertiesScan} finds in its packages is made, as Boot registers it.
     */
    private static void properties(TypeInfo type, LiveCode.Round round, Names names) {
        if (type.annotations().stream().anyMatch(annotation -> names.configurationProperties.contains(annotation.type().binaryName()))) {
            springBound(round, GenericType.raw(type.name()), names);
        }
        for (AnnotationInfo annotation : type.annotations()) {
            if (!names.configurationPropertiesScan.contains(annotation.type().binaryName())) {
                continue;
            }
            List<String> packages = new ArrayList<>();
            for (String attribute : List.of("value", "basePackages")) {
                annotation.value(attribute).ifPresent(value -> strings(value, packages));
            }
            annotation.value("basePackageClasses").ifPresent(value -> classLiterals(value).forEach(each -> packages.add(each.packageName())));
            if (packages.isEmpty()) {
                packages.add(type.name().packageName());
            }
            for (TypeInfo other : round.index().applicationTypes()) {
                String pkg = other.name().packageName();
                if (packages.stream().anyMatch(base -> pkg.equals(base) || pkg.startsWith(base + "."))
                        && other.annotations().stream().anyMatch(each -> names.configurationProperties.contains(each.type().binaryName()))) {
                    round.made(other.name());
                }
            }
        }
    }

    /**
     * A reached class's member classes that Spring processes as configurations of their own: one with a stereotype,
     * {@code @ComponentScan}, {@code @Import} or {@code @ImportResource} (or an annotation meta-annotated so), or a
     * {@code @Bean} method ({@code ConfigurationClassParser.processMemberClasses}). Generous: the reached class needn't
     * be a configuration itself.
     */
    private static void members(TypeInfo type, LiveCode.Round round, Names names) {
        MergedAnnotations merged = SpringAnnotations.of(round.facts());
        for (TypeName member : names.members.getOrDefault(type.name(), List.of())) {
            round.index().type(member).filter(info -> !info.isInterface()).ifPresent(info -> {
                boolean candidate = merged.findAny(new Annotated.OnType(member), names.configurationCandidates, Search.DIRECT).isPresent()
                        || info.methods().stream().anyMatch(method -> method.annotations().stream().anyMatch(annotation -> names.beanMethod.contains(annotation.type().binaryName())));
                if (candidate) {
                    round.made(member);
                }
            });
        }
    }

    private static void strings(AnnotationValue value, List<String> into) {
        switch (value) {
            case AnnotationValue.Str text -> into.add(text.value());
            case AnnotationValue.Arr array -> array.values().forEach(each -> strings(each, into));
            default -> {
            }
        }
    }

    private static List<TypeName> classLiterals(AnnotationValue value) {
        List<TypeName> found = new ArrayList<>();
        switch (value) {
            case AnnotationValue.ClassLit literal -> {
                if (literal.type() instanceof JvmType.Reference reference) {
                    found.add(reference.name());
                }
            }
            case AnnotationValue.Arr array -> array.values().forEach(each -> found.addAll(classLiterals(each)));
            default -> {
            }
        }
        return found;
    }

    // ---- annotations ----

    private static void annotated(TypeInfo type, LiveCode.Round round, Names names) {
        List<AnnotationInfo> all = new ArrayList<>(type.annotations());
        for (MethodInfo method : type.methods()) {
            all.addAll(method.annotations());
            method.annotationDefault().ifPresent(value -> value(value, round, names));
            for (ParamInfo param : method.params()) {
                all.addAll(param.annotations());
            }
        }
        for (FieldInfo field : type.fields()) {
            all.addAll(field.annotations());
            field.constantValue().filter(String.class::isInstance).ifPresent(value -> named((String) value, round, names));
        }
        for (AnnotationInfo annotation : all) {
            annotation(annotation, round, names);
        }
        properties(type, round, names);
        members(type, round, names);
        // A @Value parameter or field: Spring converts the string to its type (a static of/from/valueOf, a constructor,
        // an editor).
        for (MethodInfo method : type.methods()) {
            for (ParamInfo param : method.params()) {
                if (param.annotations().stream().anyMatch(annotation -> names.value.contains(annotation.type().binaryName()))) {
                    springBound(round, JavaBeans.of(param), names);
                }
            }
        }
        for (FieldInfo field : type.fields()) {
            if (field.annotations().stream().anyMatch(annotation -> names.value.contains(annotation.type().binaryName()))) {
                springBound(round, JavaBeans.of(field), names);
            }
        }
        // new ParameterizedTypeReference<List<PtDto>>() { }: the message converters read the type it gives.
        type.genericSuperclass().filter(superclass -> superclass instanceof GenericType.Declared declared
                && names.typeReferences.contains(declared.name().binaryName())).ifPresent(superclass -> {
                    for (GenericType argument : ((GenericType.Declared) superclass).arguments()) {
                        springBound(round, argument, names);
                        JacksonLiveCode.bound(round, argument);
                    }
                });
    }

    private static void annotation(AnnotationInfo annotation, LiveCode.Round round, Names names) {
        // An application annotation (a meta-annotation's @Import, say): its own annotations are read once it is reached.
        if (round.index().origin(annotation.type()) == Origin.APPLICATION) {
            round.made(annotation.type());
        }
        annotation.values().values().forEach(value -> value(value, round, names));
    }

    private static void value(AnnotationValue value, LiveCode.Round round, Names names) {
        switch (value) {
            case AnnotationValue.ClassLit literal -> literal(literal.type(), round);
            case AnnotationValue.Str text -> named(text.value(), round, names);
            case AnnotationValue.Nested nested -> annotation(nested.annotation(), round, names);
            case AnnotationValue.Arr array -> array.values().forEach(each -> value(each, round, names));
            case AnnotationValue.Prim ignored -> {
            }
            case AnnotationValue.EnumConst ignored -> {
            }
        }
    }

    // ---- code ----

    private static void code(MethodRef method, LiveCode.Round round, Names names) {
        Optional<Body> lifted = round.index().body(method);
        if (lifted.isEmpty()) {
            return;
        }
        Body body = lifted.get();
        // A package scan by name (a registrar's scanner.scan("app.plugins")): the body's constants may name packages.
        boolean scans = false;
        for (Block block : body.blocks()) {
            for (Stmt statement : block.statements()) {
                if (expression(statement) instanceof Expr.Invoke call && names.scans(call.method(), round.index())) {
                    scans = true;
                    Optional<Var> packages = call.args().isEmpty() ? Optional.empty() : Optional.of(call.args().getFirst());
                    if (packages.isEmpty() || !(constant(body, packages.get(), new HashSet<>()) || constantArray(body, packages.get()))) {
                        round.everything(CodeTypes.render(method) + " scans packages it doesn't name by constants, so Spring may make any class");
                        return;
                    }
                }
            }
        }
        // A selector's (or a deferred selector's group's) code gives Spring class names: what it builds, or returns other
        // than an array it fills with constants, may name any class.
        boolean selecting = names.isSelector(method.owner(), names.selectors, round.index());
        boolean selector = selecting && names.selectImports.contains(method.name()) && method.descriptor().endsWith(")[Ljava/lang/String;");
        // A group's names go through new Entry(..), read below; a selector's other methods (an auto-configuration
        // selector's getCandidateConfigurations) may return names.
        if (selecting && !selector && names.isSelector(method.owner(), names.importSelectors, round.index())
                && NAMES_RETURNED.stream().anyMatch(returned -> method.descriptor().endsWith(")" + returned))) {
            round.everything(CodeTypes.render(method) + " returns names an import selector gives Spring, so Spring may make any class");
            return;
        }
        for (Block block : body.blocks()) {
            for (Stmt statement : block.statements()) {
                Expr expr = expression(statement);
                if (expr instanceof Expr.ClassConst constant) {
                    literal(constant.type(), round);
                } else if (expr instanceof Expr.Const constant && constant.value() instanceof String text) {
                    named(text, round, names, scans);
                } else if (expr instanceof Expr.Invoke call && names.takesName(call.method(), round.index())) {
                    Optional<Var> name = firstString(call);
                    if (name.isPresent() && !constant(body, name.get(), new HashSet<>())) {
                        round.everything(CodeTypes.render(method) + " names a class by a name that isn't a constant, with " + call.method().owner().simpleName()
                                + "." + call.method().name() + ", so it may make any class");
                        return;
                    }
                } else if (expr instanceof Expr.Invoke call && names.readerUtils(call.method()) && call.args().size() > 1
                        && !constant(body, call.args().get(1), new HashSet<>())) {
                    // BeanDefinitionReaderUtils.createBeanDefinition(parentName, className, classLoader): the second names the class.
                    round.everything(CodeTypes.render(method) + " names a class by a name that isn't a constant, with " + call.method().owner().simpleName()
                            + "." + call.method().name() + ", so Spring may make any class");
                    return;
                } else if (expr instanceof Expr.New made && names.takesNameNew(made, round.index())) {
                    Var name = made.args().get(made.type().binaryName().equals(names.groupEntry) ? 1 : 0);
                    if (!constant(body, name, new HashSet<>())) {
                        round.everything(CodeTypes.render(method) + " names a class by a name that isn't a constant, with new " + made.type().simpleName()
                                + ", so Spring may make any class");
                        return;
                    }
                } else if (expr instanceof Expr.Invoke call && names.creates(call.method(), round.index()) && !created(body, call)) {
                    round.everything(CodeTypes.render(method) + " makes an object of a class that isn't a literal, with " + call.method().owner().simpleName()
                            + "." + call.method().name() + ", so it may make any class");
                    return;
                } else if (expr instanceof Expr.Concat && selecting) {
                    round.everything(CodeTypes.render(method) + " builds a name in an import selector, so Spring may make any class");
                    return;
                }
                if (selector && statement instanceof Stmt.ArrayPut put && !name(body, put.value())) {
                    round.everything(CodeTypes.render(method) + " selects imports by a name that isn't a constant, so Spring may make any class");
                    return;
                }
            }
            if (selector && block.terminator() instanceof Terminator.Return ret && ret.value().isPresent() && !array(body, ret.value().get(), new HashSet<>())) {
                round.everything(CodeTypes.render(method) + " returns imports it doesn't build from constants, so Spring may make any class");
                return;
            }
        }
    }

    /**
     * Whether a creation call's class is known: a class literal, or an existing object's {@code getClass()} (or a choice
     * of them), for {@code Class.newInstance()} and {@code createBean(Class)}; through {@code getDeclaredConstructor(..)}
     * or {@code getConstructor(..)} for {@code Constructor.newInstance(..)} and {@code instantiateClass(Constructor, ..)}.
     */
    private static boolean created(Body body, Expr.Invoke call) {
        String descriptor = call.method().descriptor();
        Optional<Var> of;
        if (call.method().name().equals("newInstance")) {
            of = call.receiver();
        } else {
            of = call.args().isEmpty() ? Optional.empty() : Optional.of(call.args().getFirst());
        }
        if (of.isEmpty()) {
            return false;
        }
        boolean constructor = descriptor.startsWith("([Ljava/lang/Object;)") || descriptor.startsWith("(Ljava/lang/reflect/Constructor;");
        return constructor ? constructorOf(body, of.get(), new HashSet<>()) : classOf(body, of.get(), new HashSet<>());
    }

    private static boolean constructorOf(Body body, Var var, Set<Var> seen) {
        if (!seen.add(var)) {
            return true;
        }
        Optional<Expr> definition = body.definition(var);
        if (definition.isPresent()) {
            return definition.get() instanceof Expr.Invoke call && call.method().name().contains("Constructor") && call.receiver().isPresent()
                    && classOf(body, call.receiver().get(), new HashSet<>());
        }
        Optional<Phi> phi = body.phi(var);
        return phi.isPresent() && phi.get().inputs().values().stream().allMatch(input -> constructorOf(body, input, seen));
    }

    private static boolean classOf(Body body, Var var, Set<Var> seen) {
        if (!seen.add(var)) {
            return true;
        }
        Optional<Expr> definition = body.definition(var);
        if (definition.isPresent()) {
            return definition.get() instanceof Expr.ClassConst
                    || definition.get() instanceof Expr.Invoke call && call.method().name().equals("getClass") && call.args().isEmpty() && call.receiver().isPresent();
        }
        Optional<Phi> phi = body.phi(var);
        return phi.isPresent() && phi.get().inputs().values().stream().allMatch(input -> classOf(body, input, seen));
    }

    private static Expr expression(Stmt statement) {
        return switch (statement) {
            case Stmt.Assign assign -> assign.expr();
            case Stmt.Eval eval -> eval.expr();
            default -> null;
        };
    }

    /** Whether {@code var} is an array the method makes and fills with string constants only (a varargs call's). */
    private static boolean constantArray(Body body, Var var) {
        if (!(body.definition(var).orElse(null) instanceof Expr.NewArray)) {
            return false;
        }
        for (Block block : body.blocks()) {
            for (Stmt statement : block.statements()) {
                if (statement instanceof Stmt.ArrayPut put && put.array().equals(var) && !constant(body, put.value(), new HashSet<>())) {
                    return false;
                }
            }
        }
        return true;
    }

    /** The first {@code String} argument of a class-loading call: the name ({@code forName(Module, String)}'s second). */
    private static Optional<Var> firstString(Expr.Invoke call) {
        List<String> params = parameters(call.method().descriptor());
        for (int i = 0; i < params.size() && i < call.args().size(); i++) {
            if (params.get(i).equals("Ljava/lang/String;")) {
                return Optional.of(call.args().get(i));
            }
        }
        return Optional.empty();
    }

    private static List<String> parameters(String descriptor) {
        List<String> found = new ArrayList<>();
        int i = 1;
        while (i < descriptor.length() && descriptor.charAt(i) != ')') {
            int start = i;
            while (descriptor.charAt(i) == '[') {
                i++;
            }
            i = descriptor.charAt(i) == 'L' ? descriptor.indexOf(';', i) + 1 : i + 1;
            found.add(descriptor.substring(start, i));
        }
        return found;
    }

    /** Whether {@code var} is a string constant, or a choice of them. */
    private static boolean constant(Body body, Var var, Set<Var> seen) {
        if (!seen.add(var)) {
            return true;
        }
        Optional<Expr> definition = body.definition(var);
        if (definition.isPresent()) {
            return definition.get() instanceof Expr.Const constant && constant.value() instanceof String;
        }
        Optional<Phi> phi = body.phi(var);
        return phi.isPresent() && phi.get().inputs().values().stream().allMatch(input -> constant(body, input, seen));
    }

    /** Whether {@code var} is a constant name: a string constant, or {@code X.class.getName()} (or a choice of them). */
    private static boolean name(Body body, Var var) {
        Optional<Expr> definition = body.definition(var);
        if (definition.orElse(null) instanceof Expr.Invoke call && call.receiver().isPresent() && call.args().isEmpty()
                && call.method().name().startsWith("get") && call.method().name().endsWith("Name")
                && body.definition(call.receiver().get()).orElse(null) instanceof Expr.ClassConst) {
            return true;
        }
        return constant(body, var, new HashSet<>());
    }

    /** Whether {@code var} is an array the method makes itself (its elements then checked by their stores), or a choice of them. */
    private static boolean array(Body body, Var var, Set<Var> seen) {
        if (!seen.add(var)) {
            return true;
        }
        Optional<Expr> definition = body.definition(var);
        if (definition.isPresent()) {
            return definition.get() instanceof Expr.NewArray || definition.get() instanceof Expr.Const constant && constant.value() == null;
        }
        Optional<Phi> phi = body.phi(var);
        return phi.isPresent() && phi.get().inputs().values().stream().allMatch(input -> array(body, input, seen));
    }

    private static void literal(JvmType type, LiveCode.Round round) {
        if (type instanceof JvmType.Reference reference) {
            round.made(reference.name());
        } else if (type instanceof JvmType.Array array) {
            literal(array.component(), round);
        }
    }

    /** Every application class a word of {@code text} names; with {@code packages}, every class under a package it names. */
    private static void named(String text, LiveCode.Round round, Names names, boolean packages) {
        Matcher matcher = WORD.matcher(text);
        while (matcher.find()) {
            String word = matcher.group();
            TypeName type = names.classes.get(word);
            if (type != null) {
                round.made(type);
            }
            if (packages) {
                for (TypeName each : names.packages.getOrDefault(word, List.of())) {
                    round.made(each);
                }
            }
        }
    }

    private static void named(String text, LiveCode.Round round, Names names) {
        named(text, round, names, false);
    }

    // ---- registration files ----

    private static void registrationFiles(LiveCode.Round round, Names names) {
        CodeIndex index = round.index();
        imported(round, names);
        for (String path : names.factories) {
            for (ResourceRef resource : index.resources(path)) {
                if (resource.origin() != Origin.APPLICATION) {
                    continue;
                }
                Properties properties = new Properties();
                try {
                    properties.load(new ByteArrayInputStream(index.read(resource).orElse(new byte[0])));
                } catch (IOException | IllegalArgumentException malformed) {
                    continue;
                }
                properties.stringPropertyNames().forEach(key -> {
                    for (String className : properties.getProperty(key, "").split(",")) {
                        named(className.strip(), round, names);
                    }
                });
            }
        }
        for (ResourceRef resource : index.resourcesUnder("", Origin.APPLICATION)) {
            if (TEXT_RESOURCES.stream().anyMatch(resource.path()::endsWith)) {
                // A package name only in XML (<context:component-scan base-package="..">): a properties or YAML key
                // ("logging.level.app") isn't a scan.
                named(new String(index.read(resource).orElse(new byte[0]), StandardCharsets.UTF_8), round, names, resource.path().endsWith(".xml"));
            }
        }
        for (String prefix : names.imports) {
            for (ResourceRef resource : index.resourcesUnder(prefix, Origin.APPLICATION)) {
                if (!resource.path().endsWith(IMPORTS_SUFFIX)) {
                    continue;
                }
                String text = new String(index.read(resource).orElse(new byte[0]), StandardCharsets.UTF_8);
                for (String line : text.split("\\R")) {
                    int comment = line.indexOf('#');
                    named((comment < 0 ? line : line.substring(0, comment)).strip(), round, names);
                }
            }
        }
    }

    /** An extension hint on a config data location: {@code classpath:extra.conf[.properties]} (Boot's {@code FileExtensionHint}). */
    private static final Pattern EXTENSION_HINT = Pattern.compile("^(.*)\\[(\\.\\w+)](?!\\[)$");

    /**
     * The config data files {@code spring.config.import} brings in from the classpath ({@code optional:} or not, with an
     * extension hint or not, and the files they import in turn): Boot binds their keys as the application's own, so a
     * class or package they name ({@code spring.main.sources=other5.Src5}) is read as in {@code application.properties}.
     * A location outside the classpath ({@code file:}, {@code configtree:}) isn't read, as the application's external
     * configuration isn't.
     */
    private static void imported(LiveCode.Round round, Names names) {
        CodeIndex index = round.index();
        java.util.Deque<String> locations = new java.util.ArrayDeque<>();
        for (Fact<Property> row : round.facts().rows(ConfigFacts.PROPERTY)) {
            String key = row.value().key().replaceAll("\\[\\d+]$", "");
            if (names.configImport.contains(key)) {
                locations.addAll(List.of(row.value().value().split(",")));
            }
        }
        Set<String> read = new HashSet<>();
        while (!locations.isEmpty()) {
            String location = locations.removeFirst().strip();
            if (location.startsWith("optional:")) {
                location = location.substring("optional:".length());
            }
            if (!location.startsWith("classpath:")) {
                continue;
            }
            String path = location.substring("classpath:".length());
            Matcher hint = EXTENSION_HINT.matcher(path);
            if (hint.matches()) {
                path = hint.group(1);
            }
            while (path.startsWith("/")) {
                path = path.substring(1);
            }
            if (!read.add(path)) {
                continue;
            }
            List<ResourceRef> resources = new ArrayList<>(index.resources(path));
            if (path.isEmpty() || path.endsWith("/")) {
                resources.addAll(index.resourcesUnder(path, Origin.APPLICATION));
            }
            for (ResourceRef resource : resources) {
                if (resource.origin() != Origin.APPLICATION) {
                    continue;
                }
                String text = new String(index.read(resource).orElse(new byte[0]), StandardCharsets.UTF_8);
                named(text, round, names);
                // A file it imports in turn ("spring.config.import=.." in a properties file, "import: .." in YAML).
                for (String line : text.split("\\R")) {
                    String stripped = line.strip();
                    for (String key : names.configImport) {
                        String rest = stripped.startsWith(key) ? stripped.substring(key.length()) : stripped.startsWith("import:") ? stripped.substring("import".length()) : null;
                        if (rest != null && (rest.startsWith("=") || rest.startsWith(":"))) {
                            locations.addAll(List.of(rest.substring(1).split(",")));
                        }
                    }
                }
            }
        }
    }

    /** The scan's spellings of what the provider reads, and the application's class names; read once per call. */
    private record Names(Map<String, TypeName> classes, Map<String, List<TypeName>> packages, Set<String> initializers,
            Set<String> nameTakers, Set<String> nameTakerOwners, Set<String> rootBeanDefinition, String groupEntry, Set<String> creators,
            Set<String> creatorOwners, Set<String> scanMethods, Set<String> scanOwners, Set<String> configurationProperties, Set<String> configurationPropertiesScan, Set<String> loadOwners,
            Set<String> loadMethods, Set<String> classLoaders, Set<String> loadClass, Set<String> selectImports, Set<String> selectors, Set<String> importSelectors, Set<String> factories,
            Set<String> imports, Map<TypeName, List<TypeName>> members, Set<String> configurationCandidates, Set<String> beanMethod,
            Set<String> controllers, Set<String> readerUtilsOwners, Set<String> readerUtilsMethods, Set<String> configImport,
            Map<TypeName, Boolean> controllerTypes, Set<String> value, Set<String> typeReferences) {
        static Names of(LiveCode.Round round) {
            FactAccess facts = round.facts();
            return facts.memo(Names.class, () -> {
                Map<String, TypeName> classes = new HashMap<>();
                Map<String, List<TypeName>> packages = new HashMap<>();
                for (TypeName name : round.index().applicationNames()) {
                    classes.put(name.binaryName(), name);
                    classes.putIfAbsent(name.binaryName().replace('$', '.'), name);
                    // Every package the class is in, and each above it: a scan of "app" finds app.plugins' classes too.
                    String pkg = name.packageName();
                    while (!pkg.isEmpty()) {
                        packages.computeIfAbsent(pkg, key -> new ArrayList<>()).add(name);
                        int dot = pkg.lastIndexOf('.');
                        pkg = dot < 0 ? "" : pkg.substring(0, dot);
                    }
                }
                Set<String> takers = new HashSet<>(names(SpringFramework.SET_BEAN_CLASS_NAME, facts));
                takers.addAll(names(SpringFramework.BUILDER_BY_NAME, facts));
                takers.addAll(names(SpringFramework.FIND_CLASS, facts));
                Set<String> takerOwners = new HashSet<>(names(SpringFramework.BEAN_DEFINITION, facts));
                takerOwners.addAll(names(SpringFramework.BEAN_DEFINITION_BUILDER, facts));
                takerOwners.addAll(names(SpringFramework.JAVA_LOOKUP, facts));
                Set<String> creators = new HashSet<>(names(SpringFramework.CLASS_NEW_INSTANCE, facts));
                creators.addAll(names(SpringFramework.CONSTRUCTOR_NEW_INSTANCE, facts));
                creators.addAll(names(SpringFramework.INSTANTIATE_CLASS, facts));
                creators.addAll(names(SpringFramework.CREATE_BEAN, facts));
                Set<String> creatorOwners = new HashSet<>(names(SpringFramework.JAVA_CLASS, facts));
                creatorOwners.addAll(names(SpringFramework.JAVA_CONSTRUCTOR, facts));
                creatorOwners.addAll(names(SpringFramework.BEAN_UTILS, facts));
                creatorOwners.addAll(names(SpringFramework.AUTOWIRE_CAPABLE_BEAN_FACTORY, facts));
                Set<String> entries = names(SpringFramework.IMPORT_GROUP_ENTRY, facts);
                Map<TypeName, List<TypeName>> members = new HashMap<>();
                for (TypeInfo type : round.index().applicationTypes()) {
                    type.nesting().outer().ifPresent(outer -> members.computeIfAbsent(outer, key -> new ArrayList<>()).add(type.name()));
                }
                Set<String> candidates = new HashSet<>();
                for (Symbol symbol : List.of(SpringFramework.COMPONENT, SpringFramework.COMPONENT_SCAN, SpringFramework.IMPORT, SpringFramework.IMPORT_RESOURCE)) {
                    candidates.addAll(names(symbol, facts));
                }
                Set<String> controllers = new HashSet<>(names(SpringFramework.CONTROLLER, facts));
                controllers.addAll(names(SpringFramework.CONTROLLER_ADVICE, facts));
                Set<String> factories = new HashSet<>(names(SpringFramework.SPRING_FACTORIES, facts));
                factories.addAll(names(SpringFramework.SPRING_HANDLERS, facts));
                Set<String> owners = new HashSet<>(names(SpringFramework.JAVA_CLASS, facts));
                owners.addAll(names(SpringFramework.CLASS_UTILS, facts));
                Set<String> methods = new HashSet<>(names(SpringFramework.CLASS_FOR_NAME, facts));
                methods.addAll(names(SpringFramework.CLASS_UTILS_FOR_NAME, facts));
                Set<String> imports = new HashSet<>(names(SpringBoot.IMPORT_CANDIDATES, facts));
                Set<String> scanners = new HashSet<>(names(SpringFramework.SCANNING_PROVIDER, facts));
                scanners.addAll(names(SpringFramework.CONFIG_REGISTRY, facts));
                Set<String> scanOwners = Set.copyOf(scanners);
                Set<String> scanMethods = new HashSet<>(names(SpringFramework.PACKAGE_SCAN, facts));
                scanMethods.addAll(names(SpringFramework.FIND_CANDIDATES, facts));
                Set<String> selectors = new HashSet<>(names(SpringFramework.IMPORT_SELECTOR, facts));
                selectors.addAll(names(SpringFramework.IMPORT_GROUP, facts));
                return new Names(Map.copyOf(classes), Map.copyOf(packages), names(SpringFramework.WEB_APPLICATION_INITIALIZER, facts), Set.copyOf(takers),
                        Set.copyOf(takerOwners), names(SpringFramework.ROOT_BEAN_DEFINITION, facts), entries.isEmpty() ? "" : entries.iterator().next(),
                        Set.copyOf(creators), Set.copyOf(creatorOwners), Set.copyOf(scanMethods), scanOwners,
                        names(SpringBoot.CONFIGURATION_PROPERTIES, facts), names(SpringBoot.CONFIGURATION_PROPERTIES_SCAN, facts), Set.copyOf(owners),
                        Set.copyOf(methods), names(SpringFramework.JAVA_CLASS_LOADER, facts), names(SpringFramework.LOAD_CLASS, facts),
                        names(SpringFramework.SELECT_IMPORTS, facts),
                        Set.copyOf(selectors), names(SpringFramework.IMPORT_SELECTOR, facts), Set.copyOf(factories), Set.copyOf(imports),
                        Map.copyOf(members), Set.copyOf(candidates), names(SpringFramework.BEAN, facts), Set.copyOf(controllers),
                        names(SpringFramework.BEAN_DEFINITION_READER_UTILS, facts), names(SpringFramework.CREATE_BEAN_DEFINITION, facts),
                        names(SpringBoot.CONFIG_IMPORT, facts), new ConcurrentHashMap<>(), names(SpringFramework.VALUE, facts),
                        names(SpringFramework.PARAMETERIZED_TYPE_REFERENCE, facts));
            });
        }

        private static Set<String> names(Symbol symbol, FactAccess facts) {
            return Set.copyOf(AnnotationFacts.names(symbol, facts.scan()));
        }

        /**
         * Whether {@code call} takes a class by its name: {@code Class.forName}, {@code ClassUtils.forName}, a class
         * loader's {@code loadClass}, {@code Lookup.findClass}, {@code setBeanClassName}, {@code BeanDefinitionBuilder}'s.
         */
        boolean takesName(MethodRef call, CodeIndex index) {
            String owner = call.owner().binaryName();
            if (loadMethods.contains(call.name()) && loadOwners.contains(owner)) {
                return true;
            }
            if (nameTakers.contains(call.name()) && call.descriptor().startsWith("(Ljava/lang/String;") && (nameTakerOwners.contains(owner)
                    || nameTakerOwners.stream().anyMatch(taker -> index.hierarchy().isSubtype(call.owner(), TypeName.of(taker)) == Tri.TRUE))) {
                return true;
            }
            return loadClass.contains(call.name()) && (classLoaders.contains(owner)
                    || classLoaders.stream().anyMatch(loader -> index.hierarchy().isSubtype(call.owner(), TypeName.of(loader)) == Tri.TRUE));
        }

        /** Whether {@code call} scans packages by name: a scanner's {@code scan(String...)} or {@code findCandidateComponents(String)}. */
        boolean scans(MethodRef call, CodeIndex index) {
            return scanMethods.contains(call.name()) && call.descriptor().startsWith("(") && call.descriptor().contains("Ljava/lang/String;")
                    && (scanOwners.contains(call.owner().binaryName())
                            || scanOwners.stream().anyMatch(owner -> index.hierarchy().isSubtype(call.owner(), TypeName.of(owner)) == Tri.TRUE));
        }

        /** Whether {@code made} is a {@code new RootBeanDefinition(String, ..)} or a group's {@code new Entry(metadata, String)}. */
        boolean takesNameNew(Expr.New made, CodeIndex index) {
            String type = made.type().binaryName();
            String descriptor = made.constructor().descriptor();
            return rootBeanDefinition.contains(type) && descriptor.startsWith("(Ljava/lang/String;") && !made.args().isEmpty()
                    || type.equals(groupEntry) && descriptor.endsWith("Ljava/lang/String;)V") && made.args().size() == 2;
        }

        /** Whether {@code call} is a creation call: {@code Class}/{@code Constructor.newInstance}, {@code instantiateClass}, {@code createBean}/{@code autowire}. */
        boolean creates(MethodRef call, CodeIndex index) {
            if (!creators.contains(call.name())) {
                return false;
            }
            if (call.name().equals("createBean") || call.name().equals("autowire")) {
                if (!call.descriptor().startsWith("(Ljava/lang/Class;")) {
                    return false;
                }
            }
            String owner = call.owner().binaryName();
            return creatorOwners.contains(owner) || creatorOwners.stream().anyMatch(creator -> index.hierarchy().isSubtype(call.owner(), TypeName.of(creator)) == Tri.TRUE);
        }

        /** Whether {@code call} is {@code BeanDefinitionReaderUtils.createBeanDefinition(parentName, className, classLoader)}. */
        boolean readerUtils(MethodRef call) {
            return readerUtilsMethods.contains(call.name()) && readerUtilsOwners.contains(call.owner().binaryName());
        }

        /** Whether {@code type} is a controller or a controller advice (by a stereotype or an annotation meta-annotated with one). */
        boolean controller(TypeName type, LiveCode.Round round) {
            return controllerTypes.computeIfAbsent(type,
                    key -> SpringAnnotations.of(round.facts()).findAny(new Annotated.OnType(key), controllers, Search.DIRECT).isPresent());
        }

        boolean isSelector(TypeName type, Set<String> of, CodeIndex index) {
            return of.stream().anyMatch(selector -> index.hierarchy().isSubtype(type, TypeName.of(selector)) != Tri.FALSE);
        }
    }
}
