package fixture.generics;

import fixture.web.Greeting;
import org.springframework.stereotype.Repository;

/** Repository<Greeting, Long>, but only through BaseRepository<Greeting>. */
@Repository
public class GreetingRepository extends BaseRepository<Greeting> {
}
