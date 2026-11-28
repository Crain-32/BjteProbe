package fixture.ignores.live;

import org.springframework.beans.factory.support.BeanDefinitionRegistry;
import org.springframework.beans.factory.support.RootBeanDefinition;
import org.springframework.context.annotation.ImportBeanDefinitionRegistrar;
import org.springframework.core.type.AnnotationMetadata;

public class LiveRegistrar implements ImportBeanDefinitionRegistrar {
    @Override
    public void registerBeanDefinitions(AnnotationMetadata metadata, BeanDefinitionRegistry registry) {
        registry.registerBeanDefinition("registeredThing", new RootBeanDefinition(RegisteredThing.class));
        registry.registerBeanDefinition("registeredCustomizer", new RootBeanDefinition(RegisteredCustomizer.class));
    }
}
