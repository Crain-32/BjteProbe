package fixture.proxies;

import java.util.List;
import java.util.Map;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/** Orders read with JdbcTemplate. A plain component, not a @Repository: no exception-translation proxy. */
@Component
public class OrderRepository {
    private final JdbcTemplate jdbc;

    public OrderRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public List<Order> findAll() {
        return jdbc.query("select id, total from orders", (row, index) -> new Order(row.getString("id"), row.getLong("total")));
    }

    /** A request parameter concatenated into SQL: the request-data flow example's sink. */
    public List<Map<String, Object>> search(String name) {
        return jdbc.queryForList("select id, total from orders where name = '" + name + "'");
    }

    /** The same, bound as an argument: the parameter reaches queryForList's second parameter, not the SQL. */
    public List<Map<String, Object>> searchBound(String name) {
        return jdbc.queryForList("select id, total from orders where name = ?", name);
    }
}
