package fixture.qualified;

import java.util.List;
import java.util.Optional;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/** candidates(i) of an injected collection (every Ledger), an Optional (the choice), and an ObjectProvider (UNKNOWN). */
@Component
public class Registry {
    private final List<Ledger> ledgers;
    private final Optional<Ledger> ledger;
    private final ObjectProvider<Gauge> gauges;

    public Registry(List<Ledger> ledgers, Optional<Ledger> ledger, ObjectProvider<Gauge> gauges) {
        this.ledgers = ledgers;
        this.ledger = ledger;
        this.gauges = gauges;
    }

    public int size() {
        return ledgers.size() + (ledger.isPresent() ? 1 : 0) + (gauges.getIfAvailable() == null ? 0 : 1);
    }
}
