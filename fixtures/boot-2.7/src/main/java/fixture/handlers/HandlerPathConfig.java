package fixture.handlers;

import org.springframework.context.annotation.Configuration;
import org.springframework.web.method.HandlerTypePredicate;
import org.springframework.web.servlet.config.annotation.PathMatchConfigurer;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/** Path prefixes: by annotation, and by base package. Spring takes the first whose predicate accepts the controller. */
@Configuration
public class HandlerPathConfig implements WebMvcConfigurer {
    @Override
    public void configurePathMatch(PathMatchConfigurer configurer) {
        configurer.addPathPrefix("/v1", HandlerTypePredicate.forAnnotation(VersionOne.class));
        configurer.addPathPrefix("/internal", HandlerTypePredicate.forBasePackage("fixture.handlers.internal"));
    }
}
