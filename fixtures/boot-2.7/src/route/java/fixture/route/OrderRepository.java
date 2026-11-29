package fixture.route;

import org.springframework.data.repository.Repository;

/** The repository the endpoints read from. */
public interface OrderRepository extends Repository<Order, Long> {
    Order findById(Long id);

    Order findByCode(String code);
}
