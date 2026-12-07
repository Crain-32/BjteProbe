package dev.crain.bjteprobe.spring.beans;

import dev.crain.bjteprobe.code.TypeName;
import dev.crain.bjteprobe.codequery.CodeScope;
import dev.crain.bjteprobe.codequery.CodeTypes;
import dev.crain.bjteprobe.core.Tri;
import dev.crain.bjteprobe.query.dsl.Term;
import dev.crain.bjteprobe.query.schema.Fn1;
import dev.crain.bjteprobe.query.schema.Prim;
import dev.crain.bjteprobe.query.schema.RelationDef;
import java.util.LinkedHashSet;
import java.util.stream.Collectors;

/** The bean model as facts, and the functions over them. */
public final class BeanFacts {
    /** Every bean the application defines, in name order. Library auto-configurations are registrations, not beans here. */
    public static final RelationDef<Bean> BEAN = RelationDef.of("bean", Bean.TYPE);
    public static final RelationDef<Injection> INJECTION = RelationDef.of("injection", Injection.TYPE);
    public static final RelationDef<BeanCondition> CONDITION = RelationDef.of("condition", BeanCondition.TYPE);
    public static final RelationDef<ComponentScan> COMPONENT_SCAN = RelationDef.of("componentScan", ComponentScan.TYPE);
    public static final RelationDef<LibraryImport> LIBRARY_IMPORT = RelationDef.of("libraryImport", LibraryImport.TYPE);
    /** The order Spring gives an unordered object, by Framework version ({@link BeanOrder#DEFAULT_ORDER}). */
    public static final RelationDef<DefaultOrder> DEFAULT_ORDER = RelationDef.of("defaultOrder", DefaultOrder.TYPE);
    /** The checks the scan's Framework runs on a bean's name as it registers it, by version ({@link BeanNameChecks}). */
    public static final RelationDef<BeanNameCheck> BEAN_NAME_CHECK = RelationDef.of("beanNameCheck", BeanNameCheck.TYPE);
    /**
     * The class of what a library method declared to return an interface makes, by version ({@link BuiltObjects}):
     * {@code objectClass(b)} reads it for a {@code @Bean} method that returns such a call.
     */
    public static final RelationDef<BuiltObject> BUILT_OBJECT = RelationDef.of("builtObject", BuiltObject.TYPE);
    /** How Spring chooses among several beans that fit an injection point, by Framework version ({@link AutowireRule}). */
    public static final RelationDef<AutowireRule> AUTOWIRE_RULE = RelationDef.of("autowireRule", AutowireRule.TYPE);

    /**
     * The scope {@code Beans}: the classes Spring makes beans of, as the {@code bean} relation has them, its rows'
     * {@code class}. A {@code @Bean} method contributes its declared return type, which is what the relation records;
     * the configuration class declaring it is a bean of its own. Every row counts, whatever its conditions (a scope
     * says which classes to look at, never what a fact means; {@code enabled(b)} asks about conditions), except one
     * whose truth is FALSE.
     */
    public static final CodeScope BEANS = CodeScope.define("Beans", facts -> facts.rows(BEAN).stream().filter(row -> row.truth() != Tri.FALSE)
            .map(row -> row.value().beanClass()).collect(Collectors.toCollection(LinkedHashSet::new)));

    /** {@code enabled(b)}: whether all the bean's conditions hold under the statement's assumptions; see {@link Enabled}. */
    public static final Fn1<Bean, Tri> ENABLED = Fn1.of("enabled", Prim.BOOL, "bean", Bean.TYPE,
            (bean, context) -> Enabled.of(bean, context, context.assumptions()));

    /** {@code holds(c)}: whether one condition holds under the statement's assumptions. */
    public static final Fn1<BeanCondition, Tri> HOLDS = Fn1.of("holds", Prim.BOOL, "condition", BeanCondition.TYPE,
            (condition, context) -> Enabled.holds(condition.condition(), condition.bean().source(), context, context.assumptions()));

    /** {@code getOrder(t)}: what the class's {@code Ordered.getOrder()} returns, read through dataflow; see {@link BeanOrder#getOrder}. */
    public static final Fn1<TypeName, Long> GET_ORDER = Fn1.of("getOrder", Prim.INT, "type", CodeTypes.TYPE, BeanOrder::getOrder);

    /**
     * {@code priorityOrdered(b)}: the order of a bean whose object is {@code PriorityOrdered}, which Spring sorts before
     * every other, and no value for any other bean; see {@link BeanOrder#priorityOrdered}.
     */
    public static final Fn1<Bean, Long> PRIORITY_ORDERED = Fn1.of("priorityOrdered", Prim.INT, "bean", Bean.TYPE, BeanOrder::priorityOrdered);

    /**
     * {@code order(b)}: the order Spring sorts a bean that isn't {@code PriorityOrdered} by, in an injected
     * collection, and no value for a {@code PriorityOrdered} one; see {@link BeanOrder#order}. Spring's order is
     * {@code orderedBy priorityOrdered(b) then order(b)}.
     */
    public static final Fn1<Bean, Long> ORDER = Fn1.of("order", Prim.INT, "bean", Bean.TYPE, BeanOrder::order);

    /**
     * {@code objectClass(b)}: the class of the object a bean is, which for a {@code @Bean} method may be more than its
     * declared type, {@code b.class}; undetermined, saying why, where the code doesn't say. See
     * {@link BeanOrder#objectClass}.
     */
    public static final Fn1<Bean, TypeName> OBJECT_CLASS = Fn1.of("objectClass", CodeTypes.TYPE, "bean", Bean.TYPE, BeanOrder::objectClass);

    /**
     * {@code registered(b)}: where Spring registers the bean's definition, which decides between beans of equal order.
     * As an {@code orderedBy} key after {@code order(b)}, it lists tied beans class by class, in the order each class
     * registers them, and labels UNKNOWN those tied with a bean of another class. See {@link BeanRegistration} and
     * {@link BeanOrder#registered}.
     */
    public static final Fn1<Bean, BeanRegistration> REGISTERED = Fn1.of("registered", BeanRegistration.TYPE, "bean", Bean.TYPE,
            BeanOrder::registered);

    private BeanFacts() {
    }

    public static Term<Tri> enabled(Term<Bean> bean) {
        return ENABLED.call(bean);
    }
}
