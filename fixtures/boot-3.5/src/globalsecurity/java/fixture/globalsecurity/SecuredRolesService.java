package fixture.globalsecurity;

import jakarta.annotation.security.RolesAllowed;
import org.springframework.security.access.annotation.Secured;
import org.springframework.stereotype.Service;

/** @Secured and @RolesAllowed on one method: @Secured is asked before JSR-250, so @RolesAllowed is never read. */
@Service
public class SecuredRolesService {
    @Secured("ROLE_ADMIN")
    @RolesAllowed("OTHER")
    public String purge() {
        return "purged";
    }
}
