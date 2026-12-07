package fixture.reach.access;

import org.springframework.stereotype.Component;

/** The only Ledger bean: its post has Ledger's private post's signature, and overrides nothing. */
@Component
public class AuditedLedger extends Ledger {
    public void post() {
        Stamp.auditedLedger();
    }
}
