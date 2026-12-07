package fixture.reach.access;

import org.springframework.stereotype.Component;

/**
 * A private method its nestmate Poster calls (invokevirtual Ledger.post): the JVM runs this one, never the subclass's
 * post of the same signature (AuditedLedger, the only Ledger bean), which doesn't override it.
 */
public class Ledger {
    private void post() {
        Stamp.ledger();
    }

    /** Spring injects the only Ledger bean, an AuditedLedger; the call still runs Ledger#post. */
    @Component
    public static class Poster {
        private final Ledger ledger;

        public Poster(Ledger ledger) {
            this.ledger = ledger;
        }

        public void run() {
            ledger.post();
        }
    }
}
