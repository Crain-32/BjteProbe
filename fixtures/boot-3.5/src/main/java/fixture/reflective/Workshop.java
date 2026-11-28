package fixture.reflective;

import org.springframework.beans.BeanUtils;
import org.springframework.beans.factory.BeanFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.config.AutowireCapableBeanFactory;
import org.springframework.stereotype.Component;

/** Makes each worker where code-query's NEW index doesn't look: by reflection, or through the bean factory. */
@Component
public class Workshop {
    private final AutowireCapableBeanFactory factory;
    private final BeanFactory beans;
    private final ObjectProvider<ProvidedWorker> provider;

    public Workshop(AutowireCapableBeanFactory factory, BeanFactory beans, ObjectProvider<ProvidedWorker> provider) {
        this.factory = factory;
        this.beans = beans;
        this.provider = provider;
    }

    public ReflectWorker reflect() throws ReflectiveOperationException {
        return ReflectWorker.class.getDeclaredConstructor(Tool.class).newInstance(new Wrench());
    }

    public CreatedWorker create() {
        return factory.createBean(CreatedWorker.class);
    }

    public ArgsWorker withArgs() {
        return beans.getBean(ArgsWorker.class, new Wrench());
    }

    public ProvidedWorker provided() {
        return provider.getObject(new Wrench());
    }

    public UtilWorker util() throws ReflectiveOperationException {
        return BeanUtils.instantiateClass(UtilWorker.class.getDeclaredConstructor(Tool.class), new Wrench());
    }
}
