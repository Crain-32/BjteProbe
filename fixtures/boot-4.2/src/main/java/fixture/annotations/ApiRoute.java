package fixture.annotations;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import org.springframework.web.bind.annotation.RequestMapping;

/**
 * A composed annotation that relies on a convention-based override: path has no @AliasFor, but has the same name as
 * RequestMapping.path. Spring 5.3 and 6.x apply it (6.x with a deprecation warning); Spring 7 ignores it.
 */
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
@RequestMapping
public @interface ApiRoute {
    String[] path() default {};
}
