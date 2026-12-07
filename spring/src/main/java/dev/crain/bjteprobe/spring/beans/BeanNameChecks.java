package dev.crain.bjteprobe.spring.beans;

import dev.crain.bjteprobe.code.TypeName;
import dev.crain.bjteprobe.core.Applicability;
import dev.crain.bjteprobe.core.Evidence;
import dev.crain.bjteprobe.core.Fact;
import dev.crain.bjteprobe.core.Location;
import dev.crain.bjteprobe.core.VersionRange;
import dev.crain.bjteprobe.query.schema.Extraction;
import dev.crain.bjteprobe.query.schema.FactStrategy;
import dev.crain.bjteprobe.spring.platform.SpringComponents;
import dev.crain.bjteprobe.spring.vocabulary.SpringFramework;
import java.util.List;

/**
 * The {@code beanNameCheck} relation's bodies: what the scan's Framework refuses in a bean's name as it registers the
 * definition. Checked by running a plain {@code AnnotationConfigApplicationContext}:
 * <ul>
 *   <li>{@code @Bean("") String svc()}: 5.3.31 and 6.2.19 throw IllegalArgumentException "Bean name must not be
 *       empty" ({@code DefaultListableBeanFactory.registerBeanDefinition}); 7.0.9 and 7.1.0 skip the empty name and
 *       register the bean under its method's name.</li>
 *   <li>A scanned {@code @Component} nested as {@code Outer$$Dollar} in a scanned {@code @Component Outer}: 5.3.31's
 *       default name is cut at {@code $$} ({@code ClassUtils.getShortName} takes it for a CGLIB separator), so it is
 *       {@code outer}, and the scanner throws ConflictingBeanDefinitionException; 6.2.19, 7.0.9 and 7.1.0 start, with
 *       both beans.</li>
 * </ul>
 * Not checked: 6.0 and 6.1, which have no body ({@code NO_BODY}); nor below 5.3.
 */
public final class BeanNameChecks {
    private static final TypeName ILLEGAL_ARGUMENT = TypeName.of("java.lang.IllegalArgumentException");

    /** Framework 5.3: an empty name is refused, and a default name is cut at {@code $$}. */
    public static final FactStrategy FIVE = FactStrategy.body("beans.bean-name-check.5.3",
            new Applicability.InRange(SpringComponents.SPRING_FRAMEWORK, VersionRange.between("5.3", "6.0")), List.of(BeanFacts.BEAN_NAME_CHECK),
            extraction -> {
                emptyName(extraction);
                cglibSeparator(extraction);
            });

    /** Framework 6.2: an empty name is refused. */
    public static final FactStrategy SIX_TWO = FactStrategy.body("beans.bean-name-check.6.2",
            new Applicability.InRange(SpringComponents.SPRING_FRAMEWORK, VersionRange.between("6.2", "7.0")), List.of(BeanFacts.BEAN_NAME_CHECK),
            BeanNameChecks::emptyName);

    /** Framework 7.0 on: an empty name is skipped, and the method's name used; nothing is refused. */
    public static final FactStrategy SEVEN = FactStrategy.body("beans.bean-name-check.7.0",
            new Applicability.InRange(SpringComponents.SPRING_FRAMEWORK, VersionRange.atLeast("7.0")), List.of(BeanFacts.BEAN_NAME_CHECK),
            extraction -> {
            });

    private BeanNameChecks() {
    }

    private static void emptyName(Extraction extraction) {
        for (String factory : extraction.scan().vocabulary().resolve(SpringFramework.DEFAULT_LISTABLE_BEAN_FACTORY).names()) {
            Location at = Location.member(factory, "registerBeanDefinition");
            extraction.add(BeanFacts.BEAN_NAME_CHECK, Fact.of(new BeanNameCheck(BeanNameCheck.EMPTY_NAME, ILLEGAL_ARGUMENT,
                    "Bean name must not be empty", at), new Evidence("DefaultListableBeanFactory.registerBeanDefinition asserts that "
                    + "the name has text (5.3.31, 6.2.19): an empty @Bean name stops the application", at)));
        }
    }

    private static void cglibSeparator(Extraction extraction) {
        for (String utils : extraction.scan().vocabulary().resolve(SpringFramework.CLASS_UTILS).names()) {
            for (String conflict : extraction.scan().vocabulary().resolve(SpringFramework.CONFLICTING_BEAN_DEFINITION).names()) {
                Location at = Location.member(utils, "getShortName");
                extraction.add(BeanFacts.BEAN_NAME_CHECK, Fact.of(new BeanNameCheck(BeanNameCheck.CGLIB_SEPARATOR_NAME, TypeName.of(conflict),
                        "Annotation-specified bean name conflicts with existing, non-compatible bean definition of same name", at),
                        new Evidence("ClassUtils.getShortName cuts a class name at $$, the CGLIB separator (5.3.31): a component named "
                                + "Outer$$Inner gets Outer's default name, which the scanner refuses", at)));
            }
        }
    }
}
