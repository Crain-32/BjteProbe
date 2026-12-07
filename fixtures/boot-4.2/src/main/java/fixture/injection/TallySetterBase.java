package fixture.injection;

import org.springframework.beans.factory.annotation.Autowired;

/** An @Autowired setter that subclasses inherit, or override. */
public abstract class TallySetterBase {
    protected Tally tally;

    @Autowired
    public void setTally(Tally tally) {
        this.tally = tally;
    }
}
