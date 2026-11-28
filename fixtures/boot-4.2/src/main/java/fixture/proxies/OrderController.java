package fixture.proxies;

import fixture.methodsecurity.AdminService;
import java.util.List;
import java.util.Map;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** A handler whose calls are SELF (on itself), PROXIED (through Spring's or a JDK proxy) and DIRECT. */
@RestController
@RequestMapping("/proxies/orders")
public class OrderController {
    private final OrderService orders;
    private final PriceService prices;
    private final ReceiptService receipts;
    private final AdminService admin;

    public OrderController(OrderService orders, PriceService prices, ReceiptService receipts, AdminService admin) {
        this.orders = orders;
        this.prices = prices;
        this.receipts = receipts;
        this.admin = admin;
    }

    @GetMapping
    public List<Order> list() {
        return orders.list();
    }

    @GetMapping("/search")
    public List<Map<String, Object>> search(@RequestParam String name) {
        return orders.search(name);
    }

    @PostMapping
    public String place(@RequestBody Order order) {
        check(order);
        orders.place(order);
        orders.placeFinal(order);
        receipts.send(order);
        return OrderService.describe(order);
    }

    @GetMapping("/quote")
    public long quote(@RequestParam String sku) {
        return prices.price(sku) + prices.quote(sku);
    }

    @DeleteMapping("/cache")
    public void reset() {
        prices.reset();
        admin.resetAll();
        orders.announce("reset");
    }

    private void check(Order order) {
        if (order.getId() == null) {
            throw new IllegalArgumentException("no id");
        }
    }
}
