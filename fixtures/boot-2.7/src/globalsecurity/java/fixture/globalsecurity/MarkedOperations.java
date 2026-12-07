package fixture.globalsecurity;

import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;

/**
 * A class-level @PreAuthorize and no method of its own: nothing is checked. @EnableMethodSecurity's pointcut matches the
 * class's annotation, so the bean is proxied; @EnableGlobalMethodSecurity's matches only methods with attributes, so it isn't.
 */
@Service
@PreAuthorize("hasRole('ADMIN')")
public class MarkedOperations extends BaseOperations {
}
