package fixture.globalsecurity;

import org.springframework.security.access.annotation.Secured;
import org.springframework.stereotype.Service;

/** The class's @Secured guards the methods it declares, not status(), which BaseOperations declares. */
@Service
@Secured("ROLE_ADMIN")
public class SecuredOperations extends BaseOperations {
    public String rotate() {
        return "rotated";
    }
}
