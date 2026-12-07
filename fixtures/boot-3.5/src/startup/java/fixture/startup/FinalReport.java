package fixture.startup;

import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Component;

/**
 * Method security on a final class: Boot proxies classes (spring.aop.proxy-target-class defaults to true), so Spring
 * makes a CGLIB subclass for the advice, and a final class can't be subclassed
 * ({@code IllegalArgumentException: Cannot subclass final class fixture.startup.FinalReport}), on every generation.
 * Implementing an interface doesn't help: Boot still proxies the class.
 */
@Component
public final class FinalReport implements Report {
    @Override
    @PreAuthorize("hasRole('ADMIN')")
    public String export() {
        return "report";
    }
}
