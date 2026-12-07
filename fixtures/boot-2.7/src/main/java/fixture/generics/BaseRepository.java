package fixture.generics;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/** Fixes the id type and passes the entity type through: {@code BaseRepository<T> implements Repository<T, Long>}. */
public abstract class BaseRepository<T> implements Repository<T, Long> {
    protected final List<T> items = new ArrayList<>();

    @Override
    public Optional<T> findById(Long id) {
        return id < items.size() ? Optional.of(items.get(id.intValue())) : Optional.empty();
    }

    @Override
    public List<T> findAll() {
        return items;
    }
}
