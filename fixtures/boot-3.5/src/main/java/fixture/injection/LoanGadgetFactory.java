package fixture.injection;

import org.springframework.beans.factory.FactoryBean;

/** A FactoryBean no scan finds: GadgetConfig's @Bean method returns one. */
public class LoanGadgetFactory implements FactoryBean<Gadget> {
    @Override
    public Gadget getObject() {
        return new Gadget();
    }

    @Override
    public Class<?> getObjectType() {
        return Gadget.class;
    }
}
