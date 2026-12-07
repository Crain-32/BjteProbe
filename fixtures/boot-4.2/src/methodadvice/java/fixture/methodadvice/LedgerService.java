package fixture.methodadvice;

import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;

/**
 * The implementation and the interface method each carry a @PreAuthorize: Security 6.4 on reads the closest, the
 * implementation's; before, both count, and every call fails.
 */
@Service
public class LedgerService implements LedgerApi {
    @Override
    @PreAuthorize("hasRole('OTHER')")
    public String post() {
        return "posted";
    }
}
