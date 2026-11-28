package fixture.methodsecurity.families;

import org.springframework.security.access.annotation.Secured;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;

/** Class-level method security: every method has the class's @Secured unless it declares its own. */
@Service
@Secured("ROLE_ACCOUNTANT")
public class LedgerService {
    public String balance() {
        return "0";
    }

    @PreAuthorize("hasRole('ADMIN')")
    public String close() {
        return "closed";
    }
}
