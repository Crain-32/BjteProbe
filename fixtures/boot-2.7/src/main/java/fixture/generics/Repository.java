package fixture.generics;

import java.util.List;
import java.util.Optional;

/** A Spring Data-like repository: the entity and id types are only known through generic supertypes. */
public interface Repository<T, ID> {
    Optional<T> findById(ID id);

    List<T> findAll();

    default long count() {
        return findAll().size();
    }
}
