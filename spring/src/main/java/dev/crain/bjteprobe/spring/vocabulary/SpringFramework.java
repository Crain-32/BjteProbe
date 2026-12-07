package dev.crain.bjteprobe.spring.vocabulary;

import static dev.crain.bjteprobe.spring.platform.SpringComponents.SPRING_FRAMEWORK;
import static dev.crain.bjteprobe.spring.vocabulary.Spell.always;
import static dev.crain.bjteprobe.spring.vocabulary.Spell.bool;
import static dev.crain.bjteprobe.spring.vocabulary.Spell.enums;
import static dev.crain.bjteprobe.spring.vocabulary.Spell.integer;
import static dev.crain.bjteprobe.spring.vocabulary.Spell.method;
import static dev.crain.bjteprobe.spring.vocabulary.Spell.since;
import static dev.crain.bjteprobe.spring.vocabulary.Spell.spel;
import static dev.crain.bjteprobe.spring.vocabulary.Spell.strings;
import static dev.crain.bjteprobe.spring.vocabulary.Spell.text;
import static dev.crain.bjteprobe.spring.vocabulary.Spell.type;

import dev.crain.bjteprobe.core.Symbol;
import dev.crain.bjteprobe.core.Symbol.MethodSym;
import dev.crain.bjteprobe.core.Symbol.ResourceSym;
import dev.crain.bjteprobe.core.Symbol.TypeSym;
import dev.crain.bjteprobe.query.schema.AttrSym;
import dev.crain.bjteprobe.core.Tri;
import dev.crain.bjteprobe.spring.spel.Spel;
import java.util.ArrayList;
import java.util.List;

/** Spring Framework types: stereotypes, configuration, web mappings and HTTP clients. */
public final class SpringFramework {
    public static final TypeSym COMPONENT = stable("stereotype.Component");
    public static final TypeSym SERVICE = stable("stereotype.Service");
    public static final TypeSym REPOSITORY = stable("stereotype.Repository");
    public static final TypeSym CONTROLLER = stable("stereotype.Controller");
    public static final TypeSym CONFIGURATION = stable("context.annotation.Configuration");
    public static final TypeSym BEAN = stable("context.annotation.Bean");
    public static final TypeSym LAZY = stable("context.annotation.Lazy");
    public static final TypeSym IMPORT = stable("context.annotation.Import");
    /** Repeatable: javac writes several into {@code @PropertySources}, which the merged annotations unpack. */
    public static final TypeSym PROPERTY_SOURCE = stable("context.annotation.PropertySource");
    public static final TypeSym COMPONENT_SCAN = stable("context.annotation.ComponentScan");
    public static final TypeSym PROFILE = stable("context.annotation.Profile");
    public static final TypeSym CONDITIONAL = stable("context.annotation.Conditional");
    public static final TypeSym PRIMARY = stable("context.annotation.Primary");
    public static final TypeSym QUALIFIER = stable("beans.factory.annotation.Qualifier");
    public static final TypeSym AUTOWIRED = stable("beans.factory.annotation.Autowired");
    public static final TypeSym VALUE = stable("beans.factory.annotation.Value");

    /**
     * {@code @Value}'s typed attributes. {@code value()} is its only attribute in spring-beans 5.3.31, 6.2.19 and
     * 7.1.0 (javap): placeholders resolved, then read as a template ({@link Spel.Reading#TEMPLATE}).
     */
    public static final class Value {
        public static final AttrSym<Spel> VALUE = spel(SpringFramework.VALUE, "value", Spel.Reading.TEMPLATE, always("value", SPRING_FRAMEWORK));

        private Value() {
        }
    }
    public static final TypeSym ALIAS_FOR = stable("core.annotation.AliasFor");
    /** Where a bean definition's name is checked as it is registered ({@code beanNameCheck}). */
    public static final TypeSym DEFAULT_LISTABLE_BEAN_FACTORY = stable("beans.factory.support.DefaultListableBeanFactory");
    /** What the scanner throws for two components of one name ({@code beanNameCheck}). */
    public static final TypeSym CONFLICTING_BEAN_DEFINITION = stable("context.annotation.ConflictingBeanDefinitionException");

    // Spring's choice of injected bean: what DefaultListableBeanFactory.determineAutowireCandidate and
    // QualifierAnnotationAutowireCandidateResolver read (spring-beans and spring-context 5.3.31, 6.1.0, 6.2.0, 6.2.19,
    // 7.0.9 and 7.1.0 sources jars). The order of the steps is a version fact, the autowireRule relation
    // (beans.AutowireRules), not these symbols.
    /**
     * {@code @Fallback}: a bean that loses to any other candidate. In spring-context 6.2.19 and 7.1.0, absent from
     * 5.3.31 (javap); {@code AnnotationConfigUtils.processCommonDefinitionAnnotations} reads it from 6.2.0.
     */
    public static final TypeSym FALLBACK = type("context.annotation.Fallback", since("org.springframework.context.annotation.Fallback", SPRING_FRAMEWORK, "6.2"));

    // Creation paths Spring offers besides injection: an object made there isn't in the NEW index.
    // Each method is in spring-beans 5.3.31, 6.2.19 and 7.1.0 (javap).
    public static final TypeSym BEAN_FACTORY = stable("beans.factory.BeanFactory");
    public static final TypeSym AUTOWIRE_CAPABLE_BEAN_FACTORY = stable("beans.factory.config.AutowireCapableBeanFactory");
    public static final TypeSym OBJECT_PROVIDER = stable("beans.factory.ObjectProvider");
    public static final TypeSym FACTORY_BEAN = stable("beans.factory.FactoryBean");
    public static final TypeSym BEAN_UTILS = stable("beans.BeanUtils");
    /** {@code getBean(Class, Object...)}: explicit constructor arguments for a prototype, which aren't read. */
    public static final MethodSym GET_BEAN = method("BeanFactory.getBean", BEAN_FACTORY, always("getBean", SPRING_FRAMEWORK));
    /** {@code getBeanProvider(Class)}: the {@code ObjectProvider} of that class. */
    public static final MethodSym GET_BEAN_PROVIDER = method("BeanFactory.getBeanProvider", BEAN_FACTORY, always("getBeanProvider", SPRING_FRAMEWORK));
    /** {@code createBean(Class)} and {@code autowire(Class, int, boolean)}: a new object of a class that needn't be a bean. */
    public static final MethodSym CREATE_BEAN = method("AutowireCapableBeanFactory.createBean", AUTOWIRE_CAPABLE_BEAN_FACTORY,
            always("createBean", SPRING_FRAMEWORK), always("autowire", SPRING_FRAMEWORK));
    /** {@code getObject(Object...)}: as {@code getBean(Class, Object...)}, for the provider's class. */
    public static final MethodSym GET_OBJECT = method("ObjectProvider.getObject", OBJECT_PROVIDER, always("getObject", SPRING_FRAMEWORK));
    public static final MethodSym INSTANTIATE_CLASS = method("BeanUtils.instantiateClass", BEAN_UTILS, always("instantiateClass", SPRING_FRAMEWORK));
    /** JDK reflection, which Spring's own creation runs on: {@code Class.newInstance()}, {@code Constructor.newInstance(..)}. */
    public static final TypeSym JAVA_CLASS = type("java.Class", always("java.lang.Class", SPRING_FRAMEWORK));
    public static final TypeSym JAVA_CONSTRUCTOR = type("java.Constructor", always("java.lang.reflect.Constructor", SPRING_FRAMEWORK));
    public static final MethodSym CLASS_NEW_INSTANCE = method("Class.newInstance", JAVA_CLASS, always("newInstance", SPRING_FRAMEWORK));
    public static final MethodSym CONSTRUCTOR_NEW_INSTANCE = method("Constructor.newInstance", JAVA_CONSTRUCTOR, always("newInstance", SPRING_FRAMEWORK));
    // What loads a class by a name, read by ignoreDeadCode's spring provider (SpringLiveCode): where the name isn't a
    // constant, any class may be made, so nothing is dead. javap:
    // the JDK's Class.forName(String), forName(String, boolean, ClassLoader), forName(Module, String) and
    // ClassLoader.loadClass(String); spring-core 5.3.31, 6.2.19, 7.0.9, 7.0.10 and 7.1.0's ClassUtils.forName(String,
    // ClassLoader) and resolveClassName(String, ClassLoader), and SpringFactoriesLoader's "META-INF/spring.factories".
    public static final TypeSym JAVA_CLASS_LOADER = type("java.ClassLoader", always("java.lang.ClassLoader", SPRING_FRAMEWORK));
    public static final MethodSym CLASS_FOR_NAME = method("Class.forName", JAVA_CLASS, always("forName", SPRING_FRAMEWORK));
    public static final MethodSym LOAD_CLASS = method("ClassLoader.loadClass", JAVA_CLASS_LOADER, always("loadClass", SPRING_FRAMEWORK));
    public static final TypeSym CLASS_UTILS = stable("util.ClassUtils");
    public static final MethodSym CLASS_UTILS_FOR_NAME = method("ClassUtils.forName", CLASS_UTILS, always("forName", SPRING_FRAMEWORK),
            always("resolveClassName", SPRING_FRAMEWORK));
    /**
     * {@code ImportSelector.selectImports(AnnotationMetadata)}, a {@code String[]} of class names Spring loads, in
     * spring-context 5.3.31, 6.2.19, 7.0.10 and 7.1.0 (javap): where a reached one returns a name that isn't a
     * constant, nothing is dead.
     */
    public static final TypeSym IMPORT_SELECTOR = stable("context.annotation.ImportSelector");
    public static final MethodSym SELECT_IMPORTS = method("ImportSelector.selectImports", IMPORT_SELECTOR, always("selectImports", SPRING_FRAMEWORK));
    /**
     * What takes a class by its name, where a name that isn't a constant makes nothing dead (javap, spring-beans and
     * spring-context 5.3.31, 6.2.19, 7.0.10 and 7.1.0; the JDK's {@code MethodHandles.Lookup.findClass(String)}):
     * {@code BeanDefinition.setBeanClassName(String)}, {@code BeanDefinitionBuilder.genericBeanDefinition(String)} and
     * {@code rootBeanDefinition(String[, String])}, {@code new RootBeanDefinition(String[, ..])}, a
     * {@code DeferredImportSelector.Group}'s {@code new Entry(AnnotationMetadata, String)}. And
     * {@code WebApplicationInitializer}, which a servlet container makes through
     * {@code SpringServletContainerInitializer}'s {@code @HandlesTypes}.
     */
    public static final TypeSym BEAN_DEFINITION = stable("beans.factory.config.BeanDefinition");
    public static final MethodSym SET_BEAN_CLASS_NAME = method("BeanDefinition.setBeanClassName", BEAN_DEFINITION, always("setBeanClassName", SPRING_FRAMEWORK));
    public static final TypeSym BEAN_DEFINITION_BUILDER = stable("beans.factory.support.BeanDefinitionBuilder");
    public static final MethodSym BUILDER_BY_NAME = method("BeanDefinitionBuilder.genericBeanDefinition", BEAN_DEFINITION_BUILDER,
            always("genericBeanDefinition", SPRING_FRAMEWORK), always("rootBeanDefinition", SPRING_FRAMEWORK));
    public static final TypeSym ROOT_BEAN_DEFINITION = stable("beans.factory.support.RootBeanDefinition");
    public static final TypeSym IMPORT_GROUP = stable("context.annotation.DeferredImportSelector$Group");
    public static final TypeSym IMPORT_GROUP_ENTRY = stable("context.annotation.DeferredImportSelector$Group$Entry");
    /**
     * A package scan by name: {@code ClassPathBeanDefinitionScanner.scan(String...)} (and an
     * {@code AnnotationConfigRegistry}'s) and {@code ClassPathScanningCandidateComponentProvider.findCandidateComponents(String)},
     * in spring-context 5.3.31, 6.2.19, 7.0.10 and 7.1.0 (javap).
     */
    public static final TypeSym SCANNING_PROVIDER = stable("context.annotation.ClassPathScanningCandidateComponentProvider");
    public static final TypeSym CONFIG_REGISTRY = stable("context.annotation.AnnotationConfigRegistry");
    public static final TypeSym BEAN_DEFINITION_SCANNER = stable("context.annotation.ClassPathBeanDefinitionScanner");
    public static final MethodSym PACKAGE_SCAN = method("ClassPathBeanDefinitionScanner.scan", BEAN_DEFINITION_SCANNER, always("scan", SPRING_FRAMEWORK));
    public static final MethodSym FIND_CANDIDATES = method("ClassPathScanningCandidateComponentProvider.findCandidateComponents", SCANNING_PROVIDER,
            always("findCandidateComponents", SPRING_FRAMEWORK));
    public static final TypeSym WEB_APPLICATION_INITIALIZER = stable("web.WebApplicationInitializer");
    public static final TypeSym JAVA_LOOKUP = type("java.MethodHandles.Lookup", always("java.lang.invoke.MethodHandles$Lookup", SPRING_FRAMEWORK));
    public static final MethodSym FIND_CLASS = method("MethodHandles.Lookup.findClass", JAVA_LOOKUP, always("findClass", SPRING_FRAMEWORK));
    /**
     * {@code BeanDefinitionReaderUtils.createBeanDefinition(String parentName, String className, ClassLoader)}, whose
     * second argument names the class (loaded with {@code ClassUtils.forName} where a class loader is given, else set
     * as the bean class name): where it isn't a constant, nothing is dead. One signature in spring-beans 5.3.31, 6.2.x
     * and 7.0.x (javap).
     */
    public static final TypeSym BEAN_DEFINITION_READER_UTILS = stable("beans.factory.support.BeanDefinitionReaderUtils");
    public static final MethodSym CREATE_BEAN_DEFINITION = method("BeanDefinitionReaderUtils.createBeanDefinition", BEAN_DEFINITION_READER_UTILS,
            always("createBeanDefinition", SPRING_FRAMEWORK));
    /**
     * {@code DefaultNamespaceHandlerResolver.DEFAULT_HANDLER_MAPPINGS_LOCATION}, the XML namespace handlers Spring
     * makes by the names the file lists; the same location in spring-beans 5.3.31, 6.2.x and 7.0.x (javap).
     */
    public static final ResourceSym SPRING_HANDLERS = new ResourceSym("SpringHandlers", List.of(always("META-INF/spring.handlers", SPRING_FRAMEWORK)));
    /**
     * A configuration class's member classes Spring processes as configurations of their own when they are candidates
     * ({@code ConfigurationClassUtils.isConfigurationCandidate}: {@code @Component}, {@code @ComponentScan},
     * {@code @Import}, {@code @ImportResource}, or a {@code @Bean} method); and a controller advice, whose handler
     * methods' arguments and results the message converters and the data binder make and read (javap).
     */
    public static final TypeSym IMPORT_RESOURCE = stable("context.annotation.ImportResource");
    public static final TypeSym CONTROLLER_ADVICE = stable("web.bind.annotation.ControllerAdvice");
    /** A type token whose subclass's signature names what a RestTemplate or WebClient reads. */
    public static final TypeSym PARAMETERIZED_TYPE_REFERENCE = stable("core.ParameterizedTypeReference");
    /** {@code SpringFactoriesLoader.FACTORIES_RESOURCE_LOCATION}: every class a key lists, Spring may make by its name. */
    public static final ResourceSym SPRING_FACTORIES = new ResourceSym("SpringFactories", List.of(always("META-INF/spring.factories", SPRING_FRAMEWORK)));

    // Bean order: what Spring's OrderComparator and AnnotationAwareOrderComparator read (spring-core 5.3.31, 6.2.19,
    // 7.0.10 and 7.1.0, javap): PriorityOrdered sorts first, then Ordered.getOrder(), then @Order, then @Priority.
    /** {@code @Order}, read by {@code OrderUtils} on a class (and its supertypes) and on a {@code @Bean} method. */
    public static final TypeSym ORDER = stable("core.annotation.Order");

    /**
     * {@code @Order}'s typed attributes. {@code int value() default 2147483647} ({@code Ordered.LOWEST_PRECEDENCE})
     * is its only attribute in spring-core 5.3.31, 6.2.19 and 7.1.0 (javap), so {@code @Order} written without a
     * value reads as that.
     */
    public static final class Order {
        public static final AttrSym<Long> VALUE = integer(ORDER, "value", always("value", SPRING_FRAMEWORK));

        private Order() {
        }
    }
    public static final TypeSym ORDERED = stable("core.Ordered");
    /** Extends {@link #ORDERED}: {@code OrderComparator} puts every {@code PriorityOrdered} object before every other. */
    public static final TypeSym PRIORITY_ORDERED = stable("core.PriorityOrdered");
    /** {@code int getOrder()}, {@code Ordered}'s only method in 5.3.31, 6.2.19 and 7.1.0 (javap). */
    public static final MethodSym GET_ORDER = method("Ordered.getOrder", ORDERED, always("getOrder", SPRING_FRAMEWORK));

    public static final TypeSym REST_CONTROLLER = stable("web.bind.annotation.RestController");
    public static final TypeSym REQUEST_MAPPING = stable("web.bind.annotation.RequestMapping");
    public static final TypeSym GET_MAPPING = stable("web.bind.annotation.GetMapping");
    public static final TypeSym POST_MAPPING = stable("web.bind.annotation.PostMapping");
    public static final TypeSym PUT_MAPPING = stable("web.bind.annotation.PutMapping");
    public static final TypeSym DELETE_MAPPING = stable("web.bind.annotation.DeleteMapping");
    public static final TypeSym PATCH_MAPPING = stable("web.bind.annotation.PatchMapping");
    /**
     * {@code @RequestMapping}'s typed attributes, merged after {@code @AliasFor}: {@code path} and {@code value} mirror
     * each other, so both read the same list, and a composed variant ({@code @GetMapping("/a")}) gives a merged
     * {@code @RequestMapping} row whose {@code method} it fixes. In spring-web 5.3.31, 6.0.0, 6.2.19, 7.0.0 and 7.1.0
     * (javap): {@code String[] value(), path(), params(), headers(), consumes(), produces()},
     * {@code RequestMethod[] method()}, and {@code String version()} from 7.0 (in 7.0.0 and 7.1.0, not 6.0.0 or 6.2.19).
     */
    public static final class RequestMapping {
        public static final AttrSym<List<String>> PATH = strings(REQUEST_MAPPING, "path", always("path", SPRING_FRAMEWORK));
        public static final AttrSym<List<String>> VALUE = strings(REQUEST_MAPPING, "value", always("value", SPRING_FRAMEWORK));
        /** {@code RequestMethod[]}, as the constants' names; empty for any method. */
        public static final AttrSym<List<String>> METHOD = enums(REQUEST_MAPPING, "method", always("method", SPRING_FRAMEWORK));
        public static final AttrSym<List<String>> PARAMS = strings(REQUEST_MAPPING, "params", always("params", SPRING_FRAMEWORK));
        public static final AttrSym<List<String>> HEADERS = strings(REQUEST_MAPPING, "headers", always("headers", SPRING_FRAMEWORK));
        public static final AttrSym<List<String>> CONSUMES = strings(REQUEST_MAPPING, "consumes", always("consumes", SPRING_FRAMEWORK));
        public static final AttrSym<List<String>> PRODUCES = strings(REQUEST_MAPPING, "produces", always("produces", SPRING_FRAMEWORK));
        /** The API version it maps (Framework 7.0 on). */
        public static final AttrSym<String> VERSION = text(REQUEST_MAPPING, "version", since("version", SPRING_FRAMEWORK, "7.0"));

        private RequestMapping() {
        }

        static List<AttrSym<?>> all() {
            return List.of(PATH, VALUE, METHOD, PARAMS, HEADERS, CONSUMES, PRODUCES, VERSION);
        }
    }

    /**
     * The composed variants' typed attributes, as {@link RequestMapping}'s without {@code method}, which each fixes
     * (spring-web 5.3.31, 6.2.19 and 7.1.0, javap; {@code version()} from 7.0).
     */
    public static final class GetMapping {
        public static final AttrSym<List<String>> PATH = strings(GET_MAPPING, "path", always("path", SPRING_FRAMEWORK));
        public static final AttrSym<List<String>> VALUE = strings(GET_MAPPING, "value", always("value", SPRING_FRAMEWORK));
        public static final AttrSym<List<String>> PARAMS = strings(GET_MAPPING, "params", always("params", SPRING_FRAMEWORK));
        public static final AttrSym<List<String>> HEADERS = strings(GET_MAPPING, "headers", always("headers", SPRING_FRAMEWORK));
        public static final AttrSym<List<String>> CONSUMES = strings(GET_MAPPING, "consumes", always("consumes", SPRING_FRAMEWORK));
        public static final AttrSym<List<String>> PRODUCES = strings(GET_MAPPING, "produces", always("produces", SPRING_FRAMEWORK));
        /** The API version it maps (Framework 7.0 on). */
        public static final AttrSym<String> VERSION = text(GET_MAPPING, "version", since("version", SPRING_FRAMEWORK, "7.0"));

        private GetMapping() {
        }

        static List<AttrSym<?>> all() {
            return List.of(PATH, VALUE, PARAMS, HEADERS, CONSUMES, PRODUCES, VERSION);
        }
    }

    /** {@code @PostMapping}'s typed attributes, as {@link GetMapping}'s. */
    public static final class PostMapping {
        public static final AttrSym<List<String>> PATH = strings(POST_MAPPING, "path", always("path", SPRING_FRAMEWORK));
        public static final AttrSym<List<String>> VALUE = strings(POST_MAPPING, "value", always("value", SPRING_FRAMEWORK));
        public static final AttrSym<List<String>> PARAMS = strings(POST_MAPPING, "params", always("params", SPRING_FRAMEWORK));
        public static final AttrSym<List<String>> HEADERS = strings(POST_MAPPING, "headers", always("headers", SPRING_FRAMEWORK));
        public static final AttrSym<List<String>> CONSUMES = strings(POST_MAPPING, "consumes", always("consumes", SPRING_FRAMEWORK));
        public static final AttrSym<List<String>> PRODUCES = strings(POST_MAPPING, "produces", always("produces", SPRING_FRAMEWORK));
        /** The API version it maps (Framework 7.0 on). */
        public static final AttrSym<String> VERSION = text(POST_MAPPING, "version", since("version", SPRING_FRAMEWORK, "7.0"));

        private PostMapping() {
        }

        static List<AttrSym<?>> all() {
            return List.of(PATH, VALUE, PARAMS, HEADERS, CONSUMES, PRODUCES, VERSION);
        }
    }

    /** {@code @PutMapping}'s typed attributes, as {@link GetMapping}'s. */
    public static final class PutMapping {
        public static final AttrSym<List<String>> PATH = strings(PUT_MAPPING, "path", always("path", SPRING_FRAMEWORK));
        public static final AttrSym<List<String>> VALUE = strings(PUT_MAPPING, "value", always("value", SPRING_FRAMEWORK));
        public static final AttrSym<List<String>> PARAMS = strings(PUT_MAPPING, "params", always("params", SPRING_FRAMEWORK));
        public static final AttrSym<List<String>> HEADERS = strings(PUT_MAPPING, "headers", always("headers", SPRING_FRAMEWORK));
        public static final AttrSym<List<String>> CONSUMES = strings(PUT_MAPPING, "consumes", always("consumes", SPRING_FRAMEWORK));
        public static final AttrSym<List<String>> PRODUCES = strings(PUT_MAPPING, "produces", always("produces", SPRING_FRAMEWORK));
        /** The API version it maps (Framework 7.0 on). */
        public static final AttrSym<String> VERSION = text(PUT_MAPPING, "version", since("version", SPRING_FRAMEWORK, "7.0"));

        private PutMapping() {
        }

        static List<AttrSym<?>> all() {
            return List.of(PATH, VALUE, PARAMS, HEADERS, CONSUMES, PRODUCES, VERSION);
        }
    }

    /** {@code @DeleteMapping}'s typed attributes, as {@link GetMapping}'s. */
    public static final class DeleteMapping {
        public static final AttrSym<List<String>> PATH = strings(DELETE_MAPPING, "path", always("path", SPRING_FRAMEWORK));
        public static final AttrSym<List<String>> VALUE = strings(DELETE_MAPPING, "value", always("value", SPRING_FRAMEWORK));
        public static final AttrSym<List<String>> PARAMS = strings(DELETE_MAPPING, "params", always("params", SPRING_FRAMEWORK));
        public static final AttrSym<List<String>> HEADERS = strings(DELETE_MAPPING, "headers", always("headers", SPRING_FRAMEWORK));
        public static final AttrSym<List<String>> CONSUMES = strings(DELETE_MAPPING, "consumes", always("consumes", SPRING_FRAMEWORK));
        public static final AttrSym<List<String>> PRODUCES = strings(DELETE_MAPPING, "produces", always("produces", SPRING_FRAMEWORK));
        /** The API version it maps (Framework 7.0 on). */
        public static final AttrSym<String> VERSION = text(DELETE_MAPPING, "version", since("version", SPRING_FRAMEWORK, "7.0"));

        private DeleteMapping() {
        }

        static List<AttrSym<?>> all() {
            return List.of(PATH, VALUE, PARAMS, HEADERS, CONSUMES, PRODUCES, VERSION);
        }
    }

    /** {@code @PatchMapping}'s typed attributes, as {@link GetMapping}'s. */
    public static final class PatchMapping {
        public static final AttrSym<List<String>> PATH = strings(PATCH_MAPPING, "path", always("path", SPRING_FRAMEWORK));
        public static final AttrSym<List<String>> VALUE = strings(PATCH_MAPPING, "value", always("value", SPRING_FRAMEWORK));
        public static final AttrSym<List<String>> PARAMS = strings(PATCH_MAPPING, "params", always("params", SPRING_FRAMEWORK));
        public static final AttrSym<List<String>> HEADERS = strings(PATCH_MAPPING, "headers", always("headers", SPRING_FRAMEWORK));
        public static final AttrSym<List<String>> CONSUMES = strings(PATCH_MAPPING, "consumes", always("consumes", SPRING_FRAMEWORK));
        public static final AttrSym<List<String>> PRODUCES = strings(PATCH_MAPPING, "produces", always("produces", SPRING_FRAMEWORK));
        /** The API version it maps (Framework 7.0 on). */
        public static final AttrSym<String> VERSION = text(PATCH_MAPPING, "version", since("version", SPRING_FRAMEWORK, "7.0"));

        private PatchMapping() {
        }

        static List<AttrSym<?>> all() {
            return List.of(PATH, VALUE, PARAMS, HEADERS, CONSUMES, PRODUCES, VERSION);
        }
    }

    // What a handler method's parameters are bound from (binding(p)): the annotation-based argument resolvers of
    // RequestMappingHandlerAdapter (MVC) and ControllerMethodResolver (WebFlux). Each annotation, and each attribute
    // below, is in spring-web 5.3.31, 6.2.19 and 7.1.0 (javap).
    public static final TypeSym PATH_VARIABLE = stable("web.bind.annotation.PathVariable");
    public static final TypeSym REQUEST_PARAM = stable("web.bind.annotation.RequestParam");
    public static final TypeSym REQUEST_BODY = stable("web.bind.annotation.RequestBody");
    public static final TypeSym REQUEST_HEADER = stable("web.bind.annotation.RequestHeader");
    public static final TypeSym COOKIE_VALUE = stable("web.bind.annotation.CookieValue");
    public static final TypeSym MATRIX_VARIABLE = stable("web.bind.annotation.MatrixVariable");
    public static final TypeSym REQUEST_PART = stable("web.bind.annotation.RequestPart");
    public static final TypeSym MODEL_ATTRIBUTE = stable("web.bind.annotation.ModelAttribute");
    public static final TypeSym REQUEST_ATTRIBUTE = stable("web.bind.annotation.RequestAttribute");
    public static final TypeSym SESSION_ATTRIBUTE = stable("web.bind.annotation.SessionAttribute");
    public static final TypeSym RESPONSE_BODY = stable("web.bind.annotation.ResponseBody");
    public static final TypeSym RESPONSE_STATUS = stable("web.bind.annotation.ResponseStatus");

    /** {@code @PathVariable}: {@code name} and {@code value} mirror each other. */
    public static final class PathVariable {
        public static final AttrSym<String> NAME = text(PATH_VARIABLE, "name", always("name", SPRING_FRAMEWORK));
        public static final AttrSym<String> VALUE = text(PATH_VARIABLE, "value", always("value", SPRING_FRAMEWORK));
        public static final AttrSym<Tri> REQUIRED = bool(PATH_VARIABLE, "required", always("required", SPRING_FRAMEWORK));

        private PathVariable() {
        }

        static List<AttrSym<?>> all() {
            return List.of(NAME, VALUE, REQUIRED);
        }
    }

    /** {@code @RequestParam}. */
    public static final class RequestParam {
        public static final AttrSym<String> NAME = text(REQUEST_PARAM, "name", always("name", SPRING_FRAMEWORK));
        public static final AttrSym<String> VALUE = text(REQUEST_PARAM, "value", always("value", SPRING_FRAMEWORK));
        public static final AttrSym<Tri> REQUIRED = bool(REQUEST_PARAM, "required", always("required", SPRING_FRAMEWORK));

        private RequestParam() {
        }

        static List<AttrSym<?>> all() {
            return List.of(NAME, VALUE, REQUIRED);
        }
    }

    /** {@code @RequestHeader}. */
    public static final class RequestHeader {
        public static final AttrSym<String> NAME = text(REQUEST_HEADER, "name", always("name", SPRING_FRAMEWORK));
        public static final AttrSym<String> VALUE = text(REQUEST_HEADER, "value", always("value", SPRING_FRAMEWORK));
        public static final AttrSym<Tri> REQUIRED = bool(REQUEST_HEADER, "required", always("required", SPRING_FRAMEWORK));

        private RequestHeader() {
        }

        static List<AttrSym<?>> all() {
            return List.of(NAME, VALUE, REQUIRED);
        }
    }

    /** {@code @CookieValue}. */
    public static final class CookieValue {
        public static final AttrSym<String> NAME = text(COOKIE_VALUE, "name", always("name", SPRING_FRAMEWORK));
        public static final AttrSym<String> VALUE = text(COOKIE_VALUE, "value", always("value", SPRING_FRAMEWORK));
        public static final AttrSym<Tri> REQUIRED = bool(COOKIE_VALUE, "required", always("required", SPRING_FRAMEWORK));

        private CookieValue() {
        }

        static List<AttrSym<?>> all() {
            return List.of(NAME, VALUE, REQUIRED);
        }
    }

    /** {@code @MatrixVariable}: {@code pathVar} names the path variable it is in. */
    public static final class MatrixVariable {
        public static final AttrSym<String> NAME = text(MATRIX_VARIABLE, "name", always("name", SPRING_FRAMEWORK));
        public static final AttrSym<String> VALUE = text(MATRIX_VARIABLE, "value", always("value", SPRING_FRAMEWORK));
        public static final AttrSym<Tri> REQUIRED = bool(MATRIX_VARIABLE, "required", always("required", SPRING_FRAMEWORK));
        public static final AttrSym<String> PATH_VAR = text(MATRIX_VARIABLE, "pathVar", always("pathVar", SPRING_FRAMEWORK));

        private MatrixVariable() {
        }

        static List<AttrSym<?>> all() {
            return List.of(NAME, VALUE, REQUIRED, PATH_VAR);
        }
    }

    /** {@code @RequestPart}. */
    public static final class RequestPart {
        public static final AttrSym<String> NAME = text(REQUEST_PART, "name", always("name", SPRING_FRAMEWORK));
        public static final AttrSym<String> VALUE = text(REQUEST_PART, "value", always("value", SPRING_FRAMEWORK));
        public static final AttrSym<Tri> REQUIRED = bool(REQUEST_PART, "required", always("required", SPRING_FRAMEWORK));

        private RequestPart() {
        }

        static List<AttrSym<?>> all() {
            return List.of(NAME, VALUE, REQUIRED);
        }
    }

    /** {@code @ModelAttribute}: {@code binding} false reads the attribute without binding request parameters to it. */
    public static final class ModelAttribute {
        public static final AttrSym<String> NAME = text(MODEL_ATTRIBUTE, "name", always("name", SPRING_FRAMEWORK));
        public static final AttrSym<String> VALUE = text(MODEL_ATTRIBUTE, "value", always("value", SPRING_FRAMEWORK));
        public static final AttrSym<Tri> BINDING = bool(MODEL_ATTRIBUTE, "binding", always("binding", SPRING_FRAMEWORK));

        private ModelAttribute() {
        }

        static List<AttrSym<?>> all() {
            return List.of(NAME, VALUE, BINDING);
        }
    }

    /** {@code @RequestAttribute}. */
    public static final class RequestAttribute {
        public static final AttrSym<String> NAME = text(REQUEST_ATTRIBUTE, "name", always("name", SPRING_FRAMEWORK));
        public static final AttrSym<String> VALUE = text(REQUEST_ATTRIBUTE, "value", always("value", SPRING_FRAMEWORK));
        public static final AttrSym<Tri> REQUIRED = bool(REQUEST_ATTRIBUTE, "required", always("required", SPRING_FRAMEWORK));

        private RequestAttribute() {
        }

        static List<AttrSym<?>> all() {
            return List.of(NAME, VALUE, REQUIRED);
        }
    }

    /** {@code @SessionAttribute}. */
    public static final class SessionAttribute {
        public static final AttrSym<String> NAME = text(SESSION_ATTRIBUTE, "name", always("name", SPRING_FRAMEWORK));
        public static final AttrSym<String> VALUE = text(SESSION_ATTRIBUTE, "value", always("value", SPRING_FRAMEWORK));
        public static final AttrSym<Tri> REQUIRED = bool(SESSION_ATTRIBUTE, "required", always("required", SPRING_FRAMEWORK));

        private SessionAttribute() {
        }

        static List<AttrSym<?>> all() {
            return List.of(NAME, VALUE, REQUIRED);
        }
    }

    /** {@code @RequestBody}. */
    public static final class RequestBody {
        public static final AttrSym<Tri> REQUIRED = bool(REQUEST_BODY, "required", always("required", SPRING_FRAMEWORK));

        private RequestBody() {
        }

        static List<AttrSym<?>> all() {
            return List.of(REQUIRED);
        }
    }
    /** An enum through 5.3, a class with constants from 6.0: compare by constant name, never by enum ordinal. */
    public static final TypeSym HTTP_METHOD = stable("http.HttpMethod");
    public static final TypeSym ONCE_PER_REQUEST_FILTER = stable("web.filter.OncePerRequestFilter");
    /**
     * Spring MVC's servlet: Security 5.8 to 6.x checks whether it is on the classpath to pick a matcher, and Boot to
     * deduce the web application type (see {@code SpringBoot.WEB_APPLICATION_TYPE}).
     */
    public static final TypeSym DISPATCHER_SERVLET = stable("web.servlet.DispatcherServlet");
    /** WebFlux's handler (spring-webflux): Boot deduces a REACTIVE application from it (see {@code SpringBoot.WEB_APPLICATION_TYPE}). */
    public static final TypeSym DISPATCHER_HANDLER = stable("web.reactive.DispatcherHandler");
    /** spring-web's web application context: Boot's servlet indicator, with the Servlet API (see {@code SpringBoot.WEB_APPLICATION_TYPE}). */
    public static final TypeSym CONFIGURABLE_WEB_APPLICATION_CONTEXT = stable("web.context.ConfigurableWebApplicationContext");
    public static final TypeSym SERVLET_ROUTER_FUNCTIONS = stable("web.servlet.function.RouterFunctions");
    /** WebMvc.fn's handler mapping: a {@code MatchableHandlerMapping} only in some lines ({@code routerFunctionsMatchable}). */
    public static final TypeSym ROUTER_FUNCTION_MAPPING = stable("web.servlet.function.support.RouterFunctionMapping");
    public static final TypeSym REACTIVE_ROUTER_FUNCTIONS = stable("web.reactive.function.server.RouterFunctions");
    /** Added in 6.2; replaces the trailing-slash matching that 6.0 turned off and 7.0 removed. */
    public static final TypeSym URL_HANDLER_FILTER = type("web.filter.UrlHandlerFilter",
            since("org.springframework.web.filter.UrlHandlerFilter", SPRING_FRAMEWORK, "6.2"));

    /** Deprecated for removal in 7.1, still used everywhere. */
    public static final TypeSym REST_TEMPLATE = stable("web.client.RestTemplate");
    public static final TypeSym REST_CLIENT = type("web.client.RestClient",
            since("org.springframework.web.client.RestClient", SPRING_FRAMEWORK, "6.1"));
    public static final TypeSym WEB_CLIENT = stable("web.reactive.function.client.WebClient");
    public static final TypeSym HTTP_EXCHANGE = type("web.service.annotation.HttpExchange",
            since("org.springframework.web.service.annotation.HttpExchange", SPRING_FRAMEWORK, "6.0"));
    public static final TypeSym IMPORT_HTTP_SERVICES = type("web.service.registry.ImportHttpServices",
            since("org.springframework.web.service.registry.ImportHttpServices", SPRING_FRAMEWORK, "7.0"));

    // HTTP clients, for the URI-building grammar. RestClient's fluent API mirrors WebClient's, so their spec types pair up.
    public static final TypeSym WEB_CLIENT_BUILDER = stable("web.reactive.function.client.WebClient$Builder");
    public static final TypeSym REST_CLIENT_BUILDER = type("web.client.RestClient$Builder",
            since("org.springframework.web.client.RestClient$Builder", SPRING_FRAMEWORK, "6.1"));
    public static final TypeSym HTTP_CLIENTS = type("HttpClients",
            always("org.springframework.web.reactive.function.client.WebClient", SPRING_FRAMEWORK),
            since("org.springframework.web.client.RestClient", SPRING_FRAMEWORK, "6.1"));
    public static final TypeSym URI_SPEC = type("UriSpec",
            always("org.springframework.web.reactive.function.client.WebClient$UriSpec", SPRING_FRAMEWORK),
            since("org.springframework.web.client.RestClient$UriSpec", SPRING_FRAMEWORK, "6.1"));
    public static final TypeSym REQUEST_HEADERS_SPEC = type("RequestHeadersSpec",
            always("org.springframework.web.reactive.function.client.WebClient$RequestHeadersSpec", SPRING_FRAMEWORK),
            since("org.springframework.web.client.RestClient$RequestHeadersSpec", SPRING_FRAMEWORK, "6.1"));
    public static final TypeSym RESPONSE_SPEC = type("ResponseSpec",
            always("org.springframework.web.reactive.function.client.WebClient$ResponseSpec", SPRING_FRAMEWORK),
            since("org.springframework.web.client.RestClient$ResponseSpec", SPRING_FRAMEWORK, "6.1"));
    public static final TypeSym CLIENT_BUILDERS = type("HttpClientBuilders",
            always("org.springframework.web.reactive.function.client.WebClient$Builder", SPRING_FRAMEWORK),
            since("org.springframework.web.client.RestClient$Builder", SPRING_FRAMEWORK, "6.1"));
    public static final MethodSym REST_TEMPLATE_EXCHANGES = method("RestTemplate.exchanges", REST_TEMPLATE,
            always("getForObject", SPRING_FRAMEWORK), always("getForEntity", SPRING_FRAMEWORK), always("postForObject", SPRING_FRAMEWORK),
            always("postForEntity", SPRING_FRAMEWORK), always("postForLocation", SPRING_FRAMEWORK), always("put", SPRING_FRAMEWORK),
            always("delete", SPRING_FRAMEWORK), always("patchForObject", SPRING_FRAMEWORK), always("headForHeaders", SPRING_FRAMEWORK),
            always("optionsForAllow", SPRING_FRAMEWORK), always("exchange", SPRING_FRAMEWORK), always("execute", SPRING_FRAMEWORK));
    public static final MethodSym CLIENT_HTTP_METHODS = method("HttpClient.methods", HTTP_CLIENTS,
            always("get", SPRING_FRAMEWORK), always("post", SPRING_FRAMEWORK), always("put", SPRING_FRAMEWORK),
            always("patch", SPRING_FRAMEWORK), always("delete", SPRING_FRAMEWORK), always("head", SPRING_FRAMEWORK),
            always("options", SPRING_FRAMEWORK), always("method", SPRING_FRAMEWORK));
    public static final MethodSym CLIENT_CREATE = method("HttpClient.create", HTTP_CLIENTS, always("create", SPRING_FRAMEWORK));
    public static final MethodSym CLIENT_NEW_BUILDER = method("HttpClient.builder", HTTP_CLIENTS, always("builder", SPRING_FRAMEWORK));
    public static final MethodSym CLIENT_BASE_URL = method("HttpClient.Builder.baseUrl", CLIENT_BUILDERS, always("baseUrl", SPRING_FRAMEWORK));
    public static final MethodSym CLIENT_BUILD = method("HttpClient.Builder.build", CLIENT_BUILDERS, always("build", SPRING_FRAMEWORK));
    public static final MethodSym URI = method("UriSpec.uri", URI_SPEC, always("uri", SPRING_FRAMEWORK));
    public static final MethodSym RETRIEVE = method("RequestHeadersSpec.retrieve", REQUEST_HEADERS_SPEC, always("retrieve", SPRING_FRAMEWORK));
    public static final MethodSym RESPONSE_BODIES = method("ResponseSpec.body", RESPONSE_SPEC,
            always("bodyToMono", SPRING_FRAMEWORK), always("bodyToFlux", SPRING_FRAMEWORK), always("toEntity", SPRING_FRAMEWORK),
            always("toEntityList", SPRING_FRAMEWORK), always("toBodilessEntity", SPRING_FRAMEWORK), always("body", SPRING_FRAMEWORK));

    private SpringFramework() {
    }

    public static List<Symbol> symbols() {
        List<Symbol> symbols = new ArrayList<>(List.of(COMPONENT, SERVICE, REPOSITORY, CONTROLLER, CONFIGURATION, BEAN, IMPORT, PROPERTY_SOURCE, COMPONENT_SCAN, PROFILE, CONDITIONAL, PRIMARY,
                QUALIFIER, AUTOWIRED, VALUE, ALIAS_FOR, REST_CONTROLLER, REQUEST_MAPPING, GET_MAPPING, POST_MAPPING, PUT_MAPPING,
                DELETE_MAPPING, PATCH_MAPPING, PATH_VARIABLE, REQUEST_PARAM, REQUEST_BODY, REQUEST_HEADER, COOKIE_VALUE, MATRIX_VARIABLE,
                REQUEST_PART, MODEL_ATTRIBUTE, REQUEST_ATTRIBUTE, SESSION_ATTRIBUTE, RESPONSE_BODY, RESPONSE_STATUS, HTTP_METHOD,
                ONCE_PER_REQUEST_FILTER, DISPATCHER_SERVLET, DISPATCHER_HANDLER, CONFIGURABLE_WEB_APPLICATION_CONTEXT, SERVLET_ROUTER_FUNCTIONS, REACTIVE_ROUTER_FUNCTIONS, URL_HANDLER_FILTER, REST_TEMPLATE,
                REST_CLIENT, WEB_CLIENT, HTTP_EXCHANGE, IMPORT_HTTP_SERVICES, WEB_CLIENT_BUILDER, REST_CLIENT_BUILDER, HTTP_CLIENTS,
                URI_SPEC, REQUEST_HEADERS_SPEC, RESPONSE_SPEC, CLIENT_BUILDERS, REST_TEMPLATE_EXCHANGES, CLIENT_HTTP_METHODS,
                CLIENT_CREATE, CLIENT_NEW_BUILDER, CLIENT_BASE_URL, CLIENT_BUILD, URI, RETRIEVE, RESPONSE_BODIES, Value.VALUE.spellings(),
                ORDER, Order.VALUE.spellings(), ORDERED, PRIORITY_ORDERED, GET_ORDER, FALLBACK, BEAN_FACTORY,
                AUTOWIRE_CAPABLE_BEAN_FACTORY, OBJECT_PROVIDER, FACTORY_BEAN, LAZY, BEAN_UTILS, GET_BEAN, GET_BEAN_PROVIDER, CREATE_BEAN, GET_OBJECT, INSTANTIATE_CLASS, JAVA_CLASS,
                JAVA_CONSTRUCTOR, CLASS_NEW_INSTANCE, CONSTRUCTOR_NEW_INSTANCE));
        symbols.add(ROUTER_FUNCTION_MAPPING);
        symbols.addAll(List.of(JAVA_CLASS_LOADER, CLASS_FOR_NAME, LOAD_CLASS, CLASS_UTILS, CLASS_UTILS_FOR_NAME, SPRING_FACTORIES, IMPORT_SELECTOR,
                SELECT_IMPORTS, BEAN_DEFINITION, SET_BEAN_CLASS_NAME, BEAN_DEFINITION_BUILDER, BUILDER_BY_NAME, ROOT_BEAN_DEFINITION, IMPORT_GROUP,
                IMPORT_GROUP_ENTRY, WEB_APPLICATION_INITIALIZER, JAVA_LOOKUP, FIND_CLASS, SCANNING_PROVIDER, CONFIG_REGISTRY,
                BEAN_DEFINITION_SCANNER, PACKAGE_SCAN, FIND_CANDIDATES, BEAN_DEFINITION_READER_UTILS, CREATE_BEAN_DEFINITION, SPRING_HANDLERS,
                IMPORT_RESOURCE, CONTROLLER_ADVICE, PARAMETERIZED_TYPE_REFERENCE, DEFAULT_LISTABLE_BEAN_FACTORY,
                CONFLICTING_BEAN_DEFINITION));
        handlerAttributes().forEach(attribute -> symbols.add(attribute.spellings()));
        return List.copyOf(symbols);
    }

    /** The typed attributes of Framework's annotations. */
    public static List<AttrSym<?>> attributes() {
        List<AttrSym<?>> attributes = new ArrayList<>(List.of(Value.VALUE, Order.VALUE));
        attributes.addAll(handlerAttributes());
        return List.copyOf(attributes);
    }

    /** The mapping annotations' and the binding annotations' typed attributes. */
    private static List<AttrSym<?>> handlerAttributes() {
        List<AttrSym<?>> attributes = new ArrayList<>();
        List.of(RequestMapping.all(), GetMapping.all(), PostMapping.all(), PutMapping.all(), DeleteMapping.all(), PatchMapping.all(),
                PathVariable.all(), RequestParam.all(), RequestHeader.all(), CookieValue.all(), MatrixVariable.all(), RequestPart.all(),
                ModelAttribute.all(), RequestAttribute.all(), SessionAttribute.all(), RequestBody.all()).forEach(attributes::addAll);
        return attributes;
    }

    private static TypeSym stable(String suffix) {
        return type(suffix, always("org.springframework." + suffix, SPRING_FRAMEWORK));
    }
}
