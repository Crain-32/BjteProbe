package fixture.notify;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;

/** Injects the interface-typed bean: the call goes to VendorPager.page. */
@Component
public class Escalation {
    private final Pager pager;

    public Escalation(@Qualifier("vendorPager") Pager pager) {
        this.pager = pager;
    }

    public String escalate(String message) {
        return pager.page(message);
    }
}
