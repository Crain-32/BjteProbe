package fixture.route;

/** What the repository returns and the endpoints serve. */
public class Order {
    private final Long id;
    private final long total;

    public Order(Long id, long total) {
        this.id = id;
        this.total = total;
    }

    public Long getId() {
        return id;
    }

    public long getTotal() {
        return total;
    }
}
