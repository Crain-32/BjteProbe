package fixture.qualified;

import org.springframework.stereotype.Component;

/** Two Ledger beans fit; @Primary decides: MainLedger, in every version. */
@Component
public class Auditor {
    private final Ledger ledger;

    public Auditor(Ledger ledger) {
        this.ledger = ledger;
    }

    public void audit(String entry) {
        ledger.record(entry);
    }
}
