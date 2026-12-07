package fixture.reach.access;

import org.springframework.stereotype.Component;

/** Spring injects the only Tariff bean, a ForeignTariff; the call runs Tariff#rate. */
@Component
public class TariffDesk {
    private final Tariff tariff;

    public TariffDesk(Tariff tariff) {
        this.tariff = tariff;
    }

    public void run() {
        tariff.rate();
    }
}
