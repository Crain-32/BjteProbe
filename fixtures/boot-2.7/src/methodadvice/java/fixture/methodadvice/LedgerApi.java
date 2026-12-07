package fixture.methodadvice;

import org.springframework.security.access.prepost.PreAuthorize;

public interface LedgerApi {
    @PreAuthorize("hasRole('ADMIN')")
    String post();
}
