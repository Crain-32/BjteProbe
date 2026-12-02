package fixture.route;

import org.springframework.data.repository.CrudRepository;

/**
 * A repository whose read is Spring Data's: {@code findById} is inherited from {@link CrudRepository}, so a call of it
 * names {@code OrderStore#findById} and runs {@code CrudRepository#findById}.
 */
public interface OrderStore extends CrudRepository<Order, Long> {
}
