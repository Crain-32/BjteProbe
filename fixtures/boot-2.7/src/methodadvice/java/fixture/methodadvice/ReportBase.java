package fixture.methodadvice;

import org.springframework.security.access.prepost.PreAuthorize;

public abstract class ReportBase {
    @PreAuthorize("hasRole('OTHER')")
    public abstract String export();
}
