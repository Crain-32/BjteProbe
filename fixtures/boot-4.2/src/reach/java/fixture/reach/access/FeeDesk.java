package fixture.reach.access;

import org.springframework.stereotype.Component;

/** Spring injects the only Fee bean, a LocalFee; the call runs LocalFee#charge. */
@Component
public class FeeDesk {
    private final Fee fee;

    public FeeDesk(Fee fee) {
        this.fee = fee;
    }

    public void run() {
        fee.charge();
    }
}
