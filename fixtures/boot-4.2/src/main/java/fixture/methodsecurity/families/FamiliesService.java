package fixture.methodsecurity.families;

import jakarta.annotation.security.DenyAll;
import jakarta.annotation.security.PermitAll;
import jakarta.annotation.security.RolesAllowed;
import java.util.List;
import org.springframework.security.access.annotation.Secured;
import org.springframework.security.access.prepost.PostAuthorize;
import org.springframework.security.access.prepost.PostFilter;
import org.springframework.security.access.prepost.PreFilter;
import org.springframework.stereotype.Service;

/** One method per method-security annotation family, with their typed attributes. */
@Service
public class FamiliesService {
    @Secured({"ROLE_ADMIN", "ROLE_OPS"})
    public String rotateKeys() {
        return "rotated";
    }

    @RolesAllowed("AUDITOR")
    public String auditLog() {
        return "log";
    }

    @PermitAll
    public String status() {
        return "up";
    }

    @DenyAll
    public String decommission() {
        return "never";
    }

    @PostAuthorize("returnObject.length() < 100")
    public String summary() {
        return "summary";
    }

    @PreFilter(value = "filterObject != authentication.name", filterTarget = "users")
    public int notify(List<String> users, String message) {
        return users.size();
    }

    @PostFilter("filterObject.startsWith('public-')")
    public List<String> documents() {
        return List.of("public-a", "private-b");
    }
}
