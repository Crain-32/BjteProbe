package dev.crain.bjteprobe.spring.beans;

import dev.crain.bjteprobe.code.CodeIndex;
import dev.crain.bjteprobe.code.GenericType;
import dev.crain.bjteprobe.code.Hierarchy;
import dev.crain.bjteprobe.code.MethodInfo;
import dev.crain.bjteprobe.code.MethodRef;
import dev.crain.bjteprobe.code.TypeName;
import dev.crain.bjteprobe.codequery.CodeTypes;
import dev.crain.bjteprobe.core.Location;
import dev.crain.bjteprobe.core.StableId;
import dev.crain.bjteprobe.query.schema.Attr;
import dev.crain.bjteprobe.query.schema.Builtins;
import dev.crain.bjteprobe.query.schema.EntityType;
import dev.crain.bjteprobe.query.schema.MultiAttr;
import dev.crain.bjteprobe.query.schema.Prim;
import dev.crain.bjteprobe.query.schema.Rows;
import dev.crain.bjteprobe.core.Completeness;
import dev.crain.bjteprobe.core.Fact;
import java.util.List;
import java.util.Optional;

/**
 * A row of the {@code bean} relation: a bean the application defines, whether or not its conditions hold (the
 * {@code enabled} function's question).
 *
 * @param id            stable for the same definition in the same scan: its kind, class, and method for a {@code @Bean} method
 * @param beanClass     the class Spring instantiates, or a {@code @Bean} method's declared return type
 * @param type          the generic type, when known (a {@code @Bean} method's generic return type)
 * @param factoryMethod the {@code @Bean} method, for {@link Kind#BEAN_METHOD}
 * @param declaredBy    the class that defines it: itself, or the configuration declaring the {@code @Bean} method
 * @param mode          how Spring treats it as a configuration source
 * @param conditions    its own conditions and, for a {@code @Bean} method, its configuration class's; not an
 *                      attribute (the {@code condition} relation has them), but what {@code enabled} evaluates
 */
public record Bean(StableId id, String name, Kind kind, TypeName beanClass, Optional<GenericType> type, Optional<MethodRef> factoryMethod,
        TypeName declaredBy, ConfigMode mode, List<Condition> conditions, Location source) {

    /**
     * How the bean is defined: a scanned component, a {@code @Bean} method, a registered auto-configuration class,
     * or an application class brought in by {@code @Import}.
     */
    public enum Kind { COMPONENT, BEAN_METHOD, AUTO_CONFIGURATION, IMPORTED }

    /**
     * The method whose code makes a {@code @Bean} method's object: Spring invokes the factory method on the
     * configuration class's instance, so where that class (or one between) overrides an inherited {@code @Bean} method
     * without repeating {@code @Bean}, the override runs, selected as the JVM selects it ({@link Hierarchy#dispatch}).
     * {@code factoryMethod} itself otherwise (a static one, or where the selection needs a class the scan doesn't have);
     * empty for a bean no method makes. {@code factoryMethod} stays the method whose annotations define the bean.
     */
    public Optional<MethodRef> factoryCode(Hierarchy hierarchy) {
        return factoryMethod.map(method -> hierarchy.dispatch(declaredBy, method).map(MethodInfo::ref).orElse(method));
    }

    /**
     * {@code FULL}: {@code @Configuration} with proxied {@code @Bean} methods. {@code LITE}: {@code @Bean} methods
     * without proxying. {@code NONE}: not a configuration source.
     */
    public enum ConfigMode { FULL, LITE, NONE }

    public static final EntityType<Bean> TYPE = EntityType.of("Bean", Bean.class, Bean::name);
    public static final Attr<Bean, String> ID = TYPE.attr("id", Prim.STRING, bean -> bean.id().value());
    public static final Attr<Bean, String> NAME = TYPE.attr("name", Prim.STRING, Bean::name);
    public static final Attr<Bean, String> KIND = TYPE.attr("kind", Prim.STRING, bean -> bean.kind().name());
    public static final Attr<Bean, TypeName> CLASS = TYPE.attr("class", CodeTypes.TYPE, Bean::beanClass);
    public static final Attr<Bean, String> GENERIC_TYPE = TYPE.attr("type", Prim.STRING,
            bean -> bean.type().map(GenericType::render).orElse(bean.beanClass().binaryName()));
    public static final Attr<Bean, String> FACTORY_METHOD = TYPE.attr("factoryMethod", Prim.STRING,
            bean -> bean.factoryMethod().map(MethodRef::render).orElse(""));
    public static final Attr<Bean, TypeName> DECLARED_BY = TYPE.attr("declaredBy", CodeTypes.TYPE, Bean::declaredBy);
    public static final Attr<Bean, String> MODE = TYPE.attr("mode", Prim.STRING, bean -> bean.mode().name());
    public static final Attr<Bean, Location> SOURCE = TYPE.attr("source", Builtins.LOCATION, Bean::source);
    /**
     * {@code b.beanMethod}: the {@code @Bean} method that defines it, one row for a {@link Kind#BEAN_METHOD} bean and
     * none for any other, so its annotations are reachable ({@code from bean b, b.beanMethod m, m.annotation a}).
     * Rows rather than a value, so a bean without one is no row rather than an undetermined value (which would make
     * navigation partial). {@code factoryMethod} is the same method as text.
     */
    public static final MultiAttr<Bean, MethodRef> BEAN_METHOD = TYPE.many("beanMethod", CodeTypes.METHOD,
            (bean, facts) -> new Rows<>(bean.factoryMethod().map(Fact::of).stream().toList(), Completeness.COMPLETE, List.of(), List.of()));
    /**
     * {@code b.factoryCode}: the method whose code makes a {@link Kind#BEAN_METHOD} bean's object, one row ({@link
     * #factoryCode}); none for any other bean. It is {@code b.beanMethod} unless the configuration class overrides that
     * method without repeating {@code @Bean}, where it is the override Spring runs. A trace of the bean's code has this
     * method ({@code from bean b, b.factoryCode m, trace s where s.method == m}).
     */
    public static final MultiAttr<Bean, MethodRef> FACTORY_CODE = TYPE.many("factoryCode", CodeTypes.METHOD,
            (bean, facts) -> new Rows<>(bean.factoryCode(facts.scan().require(CodeIndex.class).hierarchy()).map(Fact::of).stream().toList(),
                    Completeness.COMPLETE, List.of(), List.of()));

    public Bean {
        conditions = List.copyOf(conditions);
    }
}
