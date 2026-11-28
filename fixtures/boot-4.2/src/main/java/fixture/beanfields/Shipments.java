package fixture.beanfields;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

/** A bean whose Courier fields are each set a different way: how a call on each one resolves follows how it is set. */
@Service
public class Shipments {
    /** A constructor parameter Spring injects: the Courier beans, expressCourier. */
    private final Courier injected;
    /** Assigned with new by its initialiser: exactly LocalCourier. */
    private final Courier local = new LocalCourier();
    /** Assigned from a static field: not known. */
    private final Courier shared;
    /** Assigned with new by the constructor, and again by use(..): not known. */
    private Courier current;
    /** Field injection: the Courier beans. */
    @Autowired
    private Courier wired;

    public Shipments(Courier injected) {
        this.injected = injected;
        this.shared = Couriers.fallback;
        this.current = new LocalCourier();
    }

    public void viaInjected(String message) {
        injected.deliver(message);
    }

    public void viaLocal(String message) {
        local.deliver(message);
    }

    public void viaShared(String message) {
        shared.deliver(message);
    }

    public void viaCurrent(String message) {
        current.deliver(message);
    }

    public void viaWired(String message) {
        wired.deliver(message);
    }

    public void use(Courier courier) {
        this.current = courier;
    }
}
