package dev.crain.bjteprobe.testkit;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import org.junit.jupiter.params.provider.ArgumentsSource;

/**
 * Runs a {@code @ParameterizedTest} once per fixture: {@code @FixtureSource void test(Fixture fixture)}.
 * {@code value} limits it to the named fixtures.
 */
@Target({ElementType.METHOD, ElementType.ANNOTATION_TYPE})
@Retention(RetentionPolicy.RUNTIME)
@ArgumentsSource(FixtureArgumentsProvider.class)
public @interface FixtureSource {
    /** The fixtures to run on, by name; empty for every fixture. */
    String[] value() default {};
}
