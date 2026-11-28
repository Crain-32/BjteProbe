package fixture.methodsecurity.templates;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import org.springframework.security.access.prepost.PreAuthorize;

/**
 * A templated meta-annotation (Security 6.3 on): {role} is replaced by the attribute of the same name when an
 * AnnotationTemplateExpressionDefaults bean is declared.
 */
@Target({ElementType.METHOD, ElementType.TYPE})
@Retention(RetentionPolicy.RUNTIME)
@PreAuthorize("hasRole('{role}')")
public @interface HasRole {
    String role();
}
