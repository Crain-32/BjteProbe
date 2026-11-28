package fixture.methodsecurity.families;

import org.springframework.security.access.prepost.PreAuthorize;

/** Interface-level method security: the annotations are on the interface, the implementation has none. */
@PreAuthorize("isAuthenticated()")
public interface AccountApi {
    @PreAuthorize("hasRole('ACCOUNTS') or #id == authentication.name")
    String account(String id);

    String owner(String id);
}
