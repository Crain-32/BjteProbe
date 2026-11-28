package fixture.proxies;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Proxied for its @Transactional method: every call on the bean goes through the proxy, advised or not. */
@Service
public class PaymentService {
    @Transactional
    public long charge(Order order) {
        return order.getTotal();
    }

    /** Package-private: Framework 5.3 reads public methods only, so it is transactional from 6.0. */
    @Transactional
    void settle(Order order) {
        System.out.println(order.getTotal());
    }

    public void refund(Order order) {
        System.out.println(order.getId());
    }
}
