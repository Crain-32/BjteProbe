package fixture.injection;

import org.springframework.beans.factory.FactoryBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** A @Bean method declared to return {@code FactoryBean<Gadget>}: the bean loanGadget is a Gadget. */
@Configuration
public class GadgetConfig {
    @Bean
    public FactoryBean<Gadget> loanGadget() {
        return new LoanGadgetFactory();
    }
}
