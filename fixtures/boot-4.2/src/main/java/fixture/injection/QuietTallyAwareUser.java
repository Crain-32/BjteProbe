package fixture.injection;

import org.springframework.stereotype.Component;

/** Overrides TallyAware's @Autowired default method without @Autowired: Spring calls neither. */
@Component
public class QuietTallyAwareUser implements TallyAware {
    @Override
    public void useTally(Tally tally) {
    }

    @Override
    public void record(Tally tally) {
    }
}
