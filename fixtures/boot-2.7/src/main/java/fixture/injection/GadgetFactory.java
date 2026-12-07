package fixture.injection;

import org.springframework.beans.factory.FactoryBean;
import org.springframework.stereotype.Component;

/** A FactoryBean component: the bean gadgetFactory is a Gadget (its product) and, by its class, a GadgetFactory. */
@Component
public class GadgetFactory implements FactoryBean<Gadget> {
    @Override
    public Gadget getObject() {
        return new Gadget();
    }

    @Override
    public Class<?> getObjectType() {
        return Gadget.class;
    }
}
