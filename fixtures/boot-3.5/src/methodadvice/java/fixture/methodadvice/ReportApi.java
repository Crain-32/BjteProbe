package fixture.methodadvice;

import org.springframework.security.access.prepost.PreAuthorize;

public interface ReportApi {
    @PreAuthorize("hasRole('ADMIN')")
    String export();
}
