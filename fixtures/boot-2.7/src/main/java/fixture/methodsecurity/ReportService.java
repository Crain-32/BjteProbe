package fixture.methodsecurity;

import org.springframework.security.access.prepost.PostAuthorize;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;

/** Method security SpEL Spring rejects, written directly and through a composed annotation, beside a valid @PostAuthorize. */
@Service
public class ReportService {
    /** The parenthesis is never closed. */
    @PreAuthorize("hasRole('ADMIN'")
    public String export() {
        return "export";
    }

    @IsAuditor
    public String audit(String report) {
        return "audited " + report;
    }

    @PostAuthorize("returnObject == authentication.name")
    public String owner() {
        return "owner";
    }
}
