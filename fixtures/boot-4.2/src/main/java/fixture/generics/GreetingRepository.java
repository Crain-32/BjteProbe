package fixture.generics;

import fixture.web.Greeting;
import org.springframework.stereotype.Repository;

/** {@code Repository<Greeting, Long>}, but only through {@code BaseRepository<Greeting>}. */
@Repository
public class GreetingRepository extends BaseRepository<Greeting> {
}
