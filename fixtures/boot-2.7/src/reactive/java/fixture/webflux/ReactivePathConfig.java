package fixture.webflux;

import org.springframework.context.annotation.Configuration;
import org.springframework.web.method.HandlerTypePredicate;
import org.springframework.web.reactive.config.PathMatchConfigurer;
import org.springframework.web.reactive.config.WebFluxConfigurer;

/** WebFlux's path prefix: controllers marked @ReactiveApi are mapped under /rx-api. */
@Configuration
public class ReactivePathConfig implements WebFluxConfigurer {
    @Override
    public void configurePathMatching(PathMatchConfigurer configurer) {
        configurer.addPathPrefix("/rx-api", HandlerTypePredicate.forAnnotation(ReactiveApi.class));
    }
}
