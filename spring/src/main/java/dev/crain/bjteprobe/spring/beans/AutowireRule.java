package dev.crain.bjteprobe.spring.beans;

import dev.crain.bjteprobe.core.Location;
import dev.crain.bjteprobe.query.schema.Attr;
import dev.crain.bjteprobe.query.schema.Builtins;
import dev.crain.bjteprobe.query.schema.EntityType;
import dev.crain.bjteprobe.query.schema.EnumType;
import dev.crain.bjteprobe.query.schema.Prim;

/**
 * A row of the {@code autowireRule} relation: one step of how Spring chooses the bean it injects where several fit an
 * injection point, by Framework version. {@code position} orders the choosing steps; a {@link Step#isFilter() filter}
 * narrows the candidates before them. A version fact, so a scan of a Framework no strategy covers has no row, and
 * {@code candidates(i)} is then undetermined where several beans fit, saying so.
 *
 * <p>The evidence is each generation's sources jar: {@code DefaultListableBeanFactory.determineAutowireCandidate}
 * checks {@code @Primary}, then {@code @Priority}, then the dependency's name in 5.3.31 and 6.1.0; from 6.2.0
 * {@code @Primary} (and, without one, the only candidate not {@code @Fallback}), then the dependency's name, then the
 * name a qualifier suggests, then {@code @Priority}; 6.2.4 adds the only default candidate as a last step (not in
 * 6.2.3).
 *
 * <p>The rows at position 0 also say how Spring finds the candidates, by version (by {@code javap} and the sources
 * jars): generics' two passes and {@code @Resource}'s name first (every version); what {@code resolveMultipleBeans}
 * unwraps (an array and a {@code Map} with {@code String} keys always; every {@code Collection} interface to 6.0;
 * {@code Collection}, {@code Set} and {@code List} from 6.1, with a fallback for the other interfaces); and
 * {@code @Priority}'s tie rule (the first tie fails to 6.1.14; from 6.1.15, only a tie at the lowest value).
 */
public record AutowireRule(long position, Step step, String reason, Location source) {
    /** A step Spring takes to choose one bean among several candidates for an injection point. */
    public enum Step {
        /** The one {@code @Primary} candidate wins; two or more fail. */
        PRIMARY,
        /** Without a {@code @Primary} one, the only candidate that isn't {@code @Fallback} wins (6.2). */
        NON_FALLBACK,
        /** The candidate whose bean name (or alias) is the field's or parameter's name wins. */
        DEPENDENCY_NAME,
        /** The candidate whose name is the injection point's qualifier's {@code value} wins (6.2). */
        QUALIFIER_NAME,
        /**
         * The candidate with the lowest {@code @Priority} wins; a tie at the lowest fails, and a tie at a higher value is
         * reset by a lower one (6.1.15 on).
         */
        PRIORITY,
        /**
         * The candidate with the lowest {@code @Priority} wins, but Spring fails at the first tie it meets, in the order it
         * registered the candidates, even one a lower value met later would beat (5.3 to 6.1.14).
         */
        PRIORITY_FIRST_TIE,
        /** The only candidate that is a default candidate wins (6.2.4). */
        DEFAULT_CANDIDATE,
        /** A filter: a bean with {@code @Bean(defaultCandidate = false)} is a candidate only where a qualifier selects it (6.2). */
        NOT_DEFAULT_ONLY_QUALIFIED,
        /**
         * A filter: a constructor's or {@code void} method's own qualifiers count only where the parameter has none (6.2);
         * without this row both must match (5.3 to 6.1).
         */
        METHOD_QUALIFIERS_IF_UNQUALIFIED,
        /**
         * A matching rule: a bean whose type arguments Spring can't resolve (a raw type, a type variable) is a
         * candidate only where no bean matches strictly ({@code findAutowireCandidates}' fallback pass,
         * {@code forFallbackMatch}). Every version.
         */
        STRICT_GENERICS_FIRST,
        /**
         * A matching rule: {@code @Resource} looks its {@code name}, or the field's or setter's property name, up as a
         * bean name first, and only a default name no bean has falls back to the type
         * ({@code CommonAnnotationBeanPostProcessor.autowireResource}). Every version.
         */
        RESOURCE_BY_NAME,
        /** What {@code resolveMultipleBeans} unwraps: an array, every candidate of its component type. Every version. */
        MULTIPLE_ARRAY,
        /** It unwraps every interface that is a {@code Collection} (5.3 to 6.0). */
        MULTIPLE_COLLECTION_INTERFACES,
        /** It unwraps {@code Collection}, {@code Set} and {@code List} themselves (6.1 on). */
        MULTIPLE_STANDARD_COLLECTIONS,
        /** It unwraps {@code Map} itself, where its keys are {@code String}s. Every version. */
        MULTIPLE_STRING_MAP,
        /**
         * Its fallback ({@code resolveMultipleBeansFallback}, 6.1 on): any other {@code Collection} or {@code Map} interface,
         * a {@code Map}'s keys {@code String}s, only where no bean is of the point's type itself.
         */
        MULTIPLE_FALLBACK,
        /**
         * {@code doResolveDependency}'s step 3 (6.2 on): before unwrapping, a bean named as the field or parameter (or
         * its qualifier's value), of the point's own type and an autowire candidate, is injected itself, a collection
         * bean in a collection point.
         */
        NAME_SHORTCUT,
        /**
         * A matching rule: an optional injection method ({@code @Autowired(required = false)}) is still called where a
         * parameter that is itself optional ({@code @Nullable}) gets no bean, with {@code null} for it
         * ({@code AutowiredMethodElement.resolveMethodArguments}'s {@code !methodParam.isOptional()}, 6.1 on). Without
         * this row (5.3 to 6.0) any parameter that gets no bean makes Spring skip the method.
         */
        NULLABLE_ARGUMENT_KEEPS_CALL;

        /** A step that doesn't choose among candidates, but filters them, or says how they are found. */
        public boolean isFilter() {
            return switch (this) {
                case PRIMARY, NON_FALLBACK, DEPENDENCY_NAME, QUALIFIER_NAME, PRIORITY, PRIORITY_FIRST_TIE, DEFAULT_CANDIDATE -> false;
                default -> true;
            };
        }
    }

    public static final EntityType<AutowireRule> TYPE = EntityType.of("AutowireRule", AutowireRule.class,
            rule -> rule.position() + " " + rule.step().name());
    public static final Attr<AutowireRule, Long> POSITION = TYPE.attr("position", Prim.INT, AutowireRule::position);
    public static final Attr<AutowireRule, Step> STEP = TYPE.attr("step", EnumType.of(Step.class), AutowireRule::step);
    public static final Attr<AutowireRule, String> REASON = TYPE.attr("reason", Prim.STRING, AutowireRule::reason);
    public static final Attr<AutowireRule, Location> SOURCE = TYPE.attr("source", Builtins.LOCATION, AutowireRule::source);
}
