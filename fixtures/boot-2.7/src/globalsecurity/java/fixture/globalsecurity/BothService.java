package fixture.globalsecurity;

import org.springframework.security.access.annotation.Secured;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;

/** @PreAuthorize and @Secured on one method: only the pre/post check runs. */
@Service
public class BothService {
    @PreAuthorize("isAuthenticated()")
    @Secured("ROLE_ADMIN")
    public String archive() {
        return "archived";
    }
}
