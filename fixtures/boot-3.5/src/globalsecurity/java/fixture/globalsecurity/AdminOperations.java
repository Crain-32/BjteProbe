package fixture.globalsecurity;

import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;

/** The class's @PreAuthorize guards the methods it declares, not status(), which BaseOperations declares. */
@Service
@PreAuthorize("hasRole('ADMIN')")
public class AdminOperations extends BaseOperations {
    public String restart() {
        return "restarted";
    }
}
