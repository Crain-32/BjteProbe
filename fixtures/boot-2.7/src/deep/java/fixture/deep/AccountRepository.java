package fixture.deep;

import org.springframework.data.repository.Repository;

/** The repository the chains end in. */
public interface AccountRepository extends Repository<Account, Long> {
    Account findById(Long id);
}
