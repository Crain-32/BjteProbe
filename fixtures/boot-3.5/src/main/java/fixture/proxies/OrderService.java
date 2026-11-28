package fixture.proxies;

import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * place calls a JDK proxy bean, a proxied bean's @Transactional method, and its own @Transactional method (a self-call,
 * so that one's @Transactional never applies).
 */
@Service
public class OrderService {
    private final AuditPort audit;
    private final PaymentService payments;
    private final OrderRepository repository;
    private final Channel channel;
    private final Mailer mailer;

    public OrderService(AuditPort audit, PaymentService payments, OrderRepository repository, Channel channel, Mailer mailer) {
        this.audit = audit;
        this.payments = payments;
        this.repository = repository;
        this.channel = channel;
        this.mailer = mailer;
    }

    @Transactional
    public void place(Order order) {
        audit.record("placed");
        payments.charge(order);
        validate(order);
    }

    @Transactional
    public void validate(Order order) {
        if (order.getTotal() < 0) {
            throw new IllegalArgumentException("negative");
        }
    }

    /** CGLIB can't override a final method: a call through the bean runs it on the proxy, unadvised. */
    @Transactional
    public final void placeFinal(Order order) {
        System.out.println(order.getId());
    }

    /** CGLIB can't override a private method either; Reconciler calls it on the bean, as a nestmate. */
    @Transactional
    private void reconcile() {
        System.out.println("reconcile");
    }

    public List<Order> list() {
        return repository.findAll();
    }

    public List<Map<String, Object>> search(String name) {
        return repository.search(name);
    }

    public void announce(String message) {
        channel.send(message);
    }

    /** A package-private @Transactional method, and an @Async-only bean behind an interface. */
    public void settle(Order order) {
        payments.settle(order);
        mailer.mail(order.getId());
    }

    public static String describe(Order order) {
        return order.getId() + " " + order.getTotal();
    }

    /** A nestmate calling the bean's private method. */
    @Component
    public static class Reconciler {
        private final OrderService orders;

        public Reconciler(OrderService orders) {
            this.orders = orders;
        }

        public void run() {
            orders.reconcile();
        }
    }
}
