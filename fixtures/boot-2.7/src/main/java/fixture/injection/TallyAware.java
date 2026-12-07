package fixture.injection;

import org.springframework.beans.factory.annotation.Autowired;

/** An @Autowired default method: Spring calls it on a bean that implements the interface and doesn't override it. */
public interface TallyAware {
    @Autowired
    default void useTally(Tally tally) {
        record(tally);
    }

    void record(Tally tally);
}
