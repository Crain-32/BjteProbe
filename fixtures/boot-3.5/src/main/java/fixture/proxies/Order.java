package fixture.proxies;

/** An order: the subject of the flow examples ({@code Order#total}). */
public class Order {
    private final String id;
    private final long total;

    public Order(String id, long total) {
        this.id = id;
        this.total = total;
    }

    public String getId() {
        return id;
    }

    public long getTotal() {
        return total;
    }
}
