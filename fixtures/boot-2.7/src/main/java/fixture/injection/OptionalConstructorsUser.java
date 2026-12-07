package fixture.injection;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * Two @Autowired(required = false) constructors: Spring tries the one with more parameters first, can't satisfy its
 * Absent, and uses the one-parameter constructor.
 */
@Component
public class OptionalConstructorsUser {
    private final Tally tally;
    private final Absent absent;

    @Autowired(required = false)
    public OptionalConstructorsUser(Absent absent, Tally tally) {
        this.absent = absent;
        this.tally = tally;
    }

    @Autowired(required = false)
    public OptionalConstructorsUser(Tally tally) {
        this.absent = null;
        this.tally = tally;
    }
}
