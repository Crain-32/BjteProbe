package fixture.proxies;

import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** {@code @Async}, enabled by ProxyConfig's @EnableAsync: the async advisor goes before the transaction's. */
@Service
public class ReceiptService {
    @Async
    @Transactional
    public void send(Order order) {
        System.out.println(order.getId());
    }
}
