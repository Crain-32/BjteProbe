package fixture.globalsecurity;

import org.springframework.security.access.annotation.Secured;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;

/** A class-level @PreAuthorize over a method-level @Secured: pre/post is asked first, and finds the class's. */
@Service
@PreAuthorize("isAuthenticated()")
public class PreClassService {
    @Secured("ROLE_ADMIN")
    public String report() {
        return "report";
    }
}
