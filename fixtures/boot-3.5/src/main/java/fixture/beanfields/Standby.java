package fixture.beanfields;

import org.springframework.stereotype.Component;

/** Two constructors, neither @Autowired: Spring calls the no-argument one, so the field is a LocalCourier. */
@Component
public class Standby {
    private final Courier courier;

    public Standby() {
        this.courier = new LocalCourier();
    }

    public Standby(Courier courier) {
        this.courier = courier;
    }

    public void cover(String message) {
        courier.deliver(message);
    }
}
