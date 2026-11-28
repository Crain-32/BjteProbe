package fixture.beanfields;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** The only Courier bean, declared as the interface: its object class, ExpressCourier, is read from the method's dataflow. */
@Configuration
public class CourierConfig {
    @Bean
    public Courier expressCourier() {
        return new ExpressCourier();
    }
}
