package fixture.qualified;

import org.springframework.stereotype.Component;

@Component
public class BackupLedger implements Ledger {
    @Override
    public void record(String entry) {
        System.out.println("backup " + entry);
    }
}
