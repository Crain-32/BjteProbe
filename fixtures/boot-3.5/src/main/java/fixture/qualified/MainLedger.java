package fixture.qualified;

import org.springframework.context.annotation.Primary;
import org.springframework.stereotype.Component;

@Primary
@Component
public class MainLedger implements Ledger {
    @Override
    public void record(String entry) {
        System.out.println("main " + entry);
    }
}
