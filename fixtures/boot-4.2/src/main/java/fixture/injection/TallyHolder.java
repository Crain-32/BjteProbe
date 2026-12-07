package fixture.injection;

import org.springframework.stereotype.Component;

/** Binds Holder's T to Tally: its held field is a Tally point. */
@Component
public class TallyHolder extends Holder<Tally> {
}
