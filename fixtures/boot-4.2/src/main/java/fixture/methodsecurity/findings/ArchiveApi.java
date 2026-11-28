package fixture.methodsecurity.findings;

import jakarta.annotation.security.RolesAllowed;

/**
 * A positive example for security-findings.query's method-security findings at the interface and supertype levels:
 * JSR-250 annotations on an interface and on one of its methods, which no fixture's enabling annotation turns on
 * (jsr250Enabled is off in every generation), so they guard nothing. Compiled, never run.
 */
@RolesAllowed("ARCHIVIST")
public interface ArchiveApi {
    @RolesAllowed("ADMIN")
    String purge(String archive);

    String list();
}
