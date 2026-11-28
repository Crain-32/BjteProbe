package fixture.beanfields;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/** Two constructors: Spring calls the @Autowired one, so the field is injected; the other one's LocalCourier never is. */
@Component
public class Forwarder {
    private final Courier courier;

    public Forwarder() {
        this(new LocalCourier());
    }

    @Autowired
    public Forwarder(Courier courier) {
        this.courier = courier;
    }

    public void forward(String message) {
        courier.deliver(message);
    }
}
