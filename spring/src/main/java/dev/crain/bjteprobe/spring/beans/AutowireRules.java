package dev.crain.bjteprobe.spring.beans;

import dev.crain.bjteprobe.core.Applicability;
import dev.crain.bjteprobe.core.Fact;
import dev.crain.bjteprobe.core.Location;
import dev.crain.bjteprobe.core.VersionRange;
import dev.crain.bjteprobe.query.schema.Extraction;
import dev.crain.bjteprobe.query.schema.FactStrategy;
import dev.crain.bjteprobe.spring.beans.AutowireRule.Step;
import dev.crain.bjteprobe.spring.platform.SpringComponents;
import java.util.List;

/**
 * The {@code autowireRule} relation's rows, by Framework version: see {@link AutowireRule} for the evidence. Apart from
 * the record, as {@link BeanOrder#DEFAULT_ORDER} is from {@link DefaultOrder}, so that {@link BeanFacts} can name the
 * record's type while its initialiser runs.
 */
public final class AutowireRules {
    private static final Location DETERMINE = Location.member("org.springframework.beans.factory.support.DefaultListableBeanFactory",
            "determineAutowireCandidate");
    private static final Location PRIMARY = Location.member("org.springframework.beans.factory.support.DefaultListableBeanFactory",
            "determinePrimaryCandidate");
    private static final Location PRIORITY_TIE = Location.member("org.springframework.beans.factory.support.DefaultListableBeanFactory",
            "determineHighestPriorityCandidate");
    private static final Location RESOLVE = Location.member("org.springframework.beans.factory.support.DefaultListableBeanFactory",
            "doResolveDependency");
    private static final Location FIND = Location.member("org.springframework.beans.factory.support.DefaultListableBeanFactory",
            "findAutowireCandidates");
    private static final Location MULTIPLE = Location.member("org.springframework.beans.factory.support.DefaultListableBeanFactory",
            "resolveMultipleBeans");
    private static final Location RESOURCE = Location.member("org.springframework.context.annotation.CommonAnnotationBeanPostProcessor",
            "autowireResource");
    private static final Location METHOD = Location.member("org.springframework.beans.factory.annotation.AutowiredAnnotationBeanPostProcessor$AutowiredMethodElement",
            "resolveMethodArguments");
    private static final Location RESOLVER = Location.member("org.springframework.beans.factory.annotation.QualifierAnnotationAutowireCandidateResolver",
            "isAutowireCandidate");

    /**
     * Framework 5.3 to 6.1.14: {@code @Primary}, {@code @Priority} (failing at the first tie it meets), then the name
     * (5.3.31, 5.3.39, 6.0.23, 6.1.0, 6.1.14). Ends at 6.1.15, whose tie rule is 6.2's.
     */
    public static final FactStrategy BEFORE_SIX_TWO = FactStrategy.body("beans.autowire-rule.5.3",
            framework(VersionRange.between("5.3", "6.1.15")), List.of(BeanFacts.AUTOWIRE_RULE), extraction -> {
                add(extraction, 1, Step.PRIMARY, "determinePrimaryCandidate: the one @Primary candidate (5.3.31, 6.1.0)", PRIMARY);
                add(extraction, 2, Step.PRIORITY_FIRST_TIE, "then determineHighestPriorityCandidate: the lowest @Priority, failing at the first "
                        + "tie it meets in registration order (\"same priority\": 5.3.31, 5.3.39, 6.0.23, 6.1.0, 6.1.14)", PRIORITY_TIE);
                add(extraction, 3, Step.DEPENDENCY_NAME, "then a candidate whose name or alias is the dependency's name "
                        + "(matchesBeanName with getDependencyName)", DETERMINE);
            });

    /**
     * Framework 6.1.15 to 6.2: as 5.3, but a tie at a {@code @Priority} a lower one beats doesn't fail ({@code javap}
     * of 6.1.15, 6.1.16 and 6.1.21: "same highest priority", the conflict reset at a lower value).
     */
    public static final FactStrategy SIX_ONE_FIFTEEN = FactStrategy.body("beans.autowire-rule.6.1.15",
            framework(VersionRange.between("6.1.15", "6.2")), List.of(BeanFacts.AUTOWIRE_RULE), extraction -> {
                add(extraction, 1, Step.PRIMARY, "determinePrimaryCandidate: the one @Primary candidate (6.1.15, 6.1.21)", PRIMARY);
                add(extraction, 2, Step.PRIORITY, "then determineHighestPriorityCandidate: the lowest @Priority, a tie only at the lowest "
                        + "failing (\"same highest priority\": 6.1.15, 6.1.16, 6.1.21)", PRIORITY_TIE);
                add(extraction, 3, Step.DEPENDENCY_NAME, "then a candidate whose name or alias is the dependency's name "
                        + "(matchesBeanName with getDependencyName)", DETERMINE);
            });

    /** Framework 6.2.0 to 6.2.3: {@code @Primary} or the only non-fallback, the names, then {@code @Priority}. */
    public static final FactStrategy SIX_TWO = FactStrategy.body("beans.autowire-rule.6.2",
            framework(VersionRange.between("6.2", "6.2.4")), List.of(BeanFacts.AUTOWIRE_RULE), extraction -> sixTwo(extraction, false));

    /** Framework 6.2.4 on: as 6.2.0, then the only default candidate (6.2.4, 6.2.19, 7.0.9, 7.1.0). */
    public static final FactStrategy SIX_TWO_FOUR = FactStrategy.body("beans.autowire-rule.6.2.4",
            framework(VersionRange.atLeast("6.2.4")), List.of(BeanFacts.AUTOWIRE_RULE), extraction -> sixTwo(extraction, true));

    /**
     * Every version from 5.3: how Spring finds the candidates, beside the steps that choose among them. Generics' two
     * passes ({@code findAutowireCandidates}: the fallback pass only where the first found nothing, with
     * {@code forFallbackMatch}, which {@code GenericTypeAwareAutowireCandidateResolver.checkGenericTypeMatch} reads),
     * and {@code @Resource}'s name first ({@code CommonAnnotationBeanPostProcessor.autowireResource}), alike in 5.3.31,
     * 6.1.0, 6.2.0, 6.2.19, 7.0.9 and 7.1.0; and what {@code resolveMultipleBeans} unwraps in all of them: an array,
     * and a {@code Map} itself with {@code String} keys.
     */
    public static final FactStrategy MATCHING = FactStrategy.of("beans.autowire-rule.matching",
            new Applicability(List.of(framework(VersionRange.atLeast("5.3")))), List.of(BeanFacts.AUTOWIRE_RULE), extraction -> {
                add(extraction, 0, Step.STRICT_GENERICS_FIRST, "findAutowireCandidates: a bean whose type arguments Spring can't resolve (a raw "
                        + "type, a type variable) is a candidate only in the fallback pass, where the first, strict, pass found none", FIND);
                add(extraction, 0, Step.RESOURCE_BY_NAME, "CommonAnnotationBeanPostProcessor.autowireResource: @Resource's name (or the field's, "
                        + "or the setter's property's) is looked up as a bean name first; only a default name no bean has falls back to the type", RESOURCE);
                add(extraction, 0, Step.MULTIPLE_ARRAY, "resolveMultipleBeans: an array is every candidate of its component type", MULTIPLE);
                add(extraction, 0, Step.MULTIPLE_STRING_MAP, "resolveMultipleBeans: a Map itself (Map.class == type) with String keys is every "
                        + "candidate of its value type, by name", MULTIPLE);
            });

    /** Framework 5.3 to 6.0: {@code resolveMultipleBeans} unwraps any {@code Collection} interface (5.3.31, 5.3.39, 6.0.0, 6.0.23). */
    public static final FactStrategy COLLECTIONS_BEFORE_SIX_ONE = FactStrategy.of("beans.autowire-rule.multiple.5.3",
            new Applicability(List.of(framework(VersionRange.between("5.3", "6.1")))), List.of(BeanFacts.AUTOWIRE_RULE), extraction ->
                    add(extraction, 0, Step.MULTIPLE_COLLECTION_INTERFACES, "resolveMultipleBeans: any interface that is a Collection "
                            + "(Collection.class.isAssignableFrom(type) && type.isInterface()) is every candidate of its element type", MULTIPLE));

    /**
     * Framework 6.1 on: {@code Collection}, {@code Set} and {@code List} themselves first, then, where no bean is of the
     * point's type, any other {@code Collection} or {@code Map} interface ({@code resolveMultipleBeansFallback}: 6.1.0,
     * 6.1.21, 6.2.0, 6.2.19, 7.0.9, 7.1.0).
     */
    public static final FactStrategy COLLECTIONS_SIX_ONE = FactStrategy.of("beans.autowire-rule.multiple.6.1",
            new Applicability(List.of(framework(VersionRange.atLeast("6.1")))), List.of(BeanFacts.AUTOWIRE_RULE), extraction -> {
                add(extraction, 0, Step.MULTIPLE_STANDARD_COLLECTIONS, "resolveMultipleBeans: Collection, Set and List themselves are every "
                        + "candidate of their element type", MULTIPLE);
                add(extraction, 0, Step.MULTIPLE_FALLBACK, "resolveMultipleBeansFallback: where no bean is of the point's type itself, any other "
                        + "Collection or Map interface is every candidate (a Map's keys String)", MULTIPLE);
            });

    /**
     * Framework 6.1 on: an optional injection method is still called where a {@code @Nullable} parameter gets no bean
     * ({@code arg == null && !this.required && !methodParam.isOptional()}: 6.1.0, 6.2.0, 6.2.19, 7.1.0; 5.3.31 and
     * 6.0.23 have {@code arg == null && !this.required}; the sources jars).
     */
    public static final FactStrategy METHODS_SIX_ONE = FactStrategy.of("beans.autowire-rule.method.6.1",
            new Applicability(List.of(framework(VersionRange.atLeast("6.1")))), List.of(BeanFacts.AUTOWIRE_RULE), extraction ->
                    add(extraction, 0, Step.NULLABLE_ARGUMENT_KEEPS_CALL, "AutowiredMethodElement.resolveMethodArguments: an "
                            + "@Autowired(required = false) method is still called where a @Nullable parameter gets no bean (6.1.0 on)", METHOD));

    public static List<FactStrategy> strategies() {
        return List.of(BEFORE_SIX_TWO, SIX_ONE_FIFTEEN, SIX_TWO, SIX_TWO_FOUR, MATCHING, COLLECTIONS_BEFORE_SIX_ONE, COLLECTIONS_SIX_ONE,
                METHODS_SIX_ONE);
    }

    private static void sixTwo(Extraction extraction, boolean defaultStep) {
        add(extraction, 0, Step.NOT_DEFAULT_ONLY_QUALIFIED, "QualifierAnnotationAutowireCandidateResolver.isAutowireCandidate: with no qualifier "
                + "on the injection point, a bean that isn't a default candidate (@Bean(defaultCandidate = false)) isn't one (6.2.0 on)", RESOLVER);
        add(extraction, 0, Step.METHOD_QUALIFIERS_IF_UNQUALIFIED, "QualifierAnnotationAutowireCandidateResolver.isAutowireCandidate: a "
                + "constructor's or void method's own qualifiers count only where the parameter has none (methodChecked, checked == null: "
                + "6.2.0 on; 5.3.31 and 6.1.0 require both)", RESOLVER);
        add(extraction, 0, Step.NAME_SHORTCUT, "doResolveDependency Step 3: a bean named as the dependency (or its qualifier's value), of its "
                + "own type and an autowire candidate, is injected before resolveMultipleBeans unwraps a collection (6.2.0, 6.2.19, 7.0.9, 7.1.0)", RESOLVE);
        add(extraction, 1, Step.PRIMARY, "determinePrimaryCandidate: the one @Primary candidate (6.2.0 on)", PRIMARY);
        add(extraction, 2, Step.NON_FALLBACK, "determinePrimaryCandidate's second pass: without one, the only candidate that isn't @Fallback", PRIMARY);
        add(extraction, 3, Step.DEPENDENCY_NAME, "Step 2a: a candidate whose name or alias is the dependency's name", DETERMINE);
        add(extraction, 4, Step.QUALIFIER_NAME, "Step 2b: a candidate whose name or alias is the qualifier's suggested name (getSuggestedName)", DETERMINE);
        add(extraction, 5, Step.PRIORITY, "Step 3: determineHighestPriorityCandidate, the lowest @Priority", DETERMINE);
        if (defaultStep) {
            add(extraction, 6, Step.DEFAULT_CANDIDATE, "Step 4: determineDefaultCandidate, the only default candidate (6.2.4 on, not in 6.2.3)", DETERMINE);
        }
    }

    private static void add(Extraction extraction, long position, Step step, String reason, Location source) {
        extraction.add(BeanFacts.AUTOWIRE_RULE, Fact.of(new AutowireRule(position, step, reason, source)));
    }

    private static Applicability.InRange framework(VersionRange range) {
        return new Applicability.InRange(SpringComponents.SPRING_FRAMEWORK, range);
    }

    private AutowireRules() {
    }
}
