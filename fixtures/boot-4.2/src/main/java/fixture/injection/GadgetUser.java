package fixture.injection;

import java.util.List;
import java.util.Map;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;

/**
 * Gadgets: the two FactoryBeans' products are candidates with RealGadget, by their factory beans' names; the factory
 * itself is injected by its own class.
 */
@Component
public class GadgetUser {
    @Autowired
    private List<Gadget> gadgets;

    @Autowired
    private Map<String, Gadget> gadgetsByName;

    @Autowired
    @Qualifier("gadgetFactory")
    private Gadget made;

    @Autowired
    private GadgetFactory factory;
}
