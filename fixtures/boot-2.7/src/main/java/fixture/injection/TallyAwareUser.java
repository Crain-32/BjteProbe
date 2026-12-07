package fixture.injection;

import org.springframework.stereotype.Component;

/** Implements TallyAware and keeps its @Autowired default method: an injection point of this bean. */
@Component
public class TallyAwareUser implements TallyAware {
    private Tally tally;

    @Override
    public void record(Tally tally) {
        this.tally = tally;
    }
}
