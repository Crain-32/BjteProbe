package fixture.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** {@code @Value} mixing placeholders and SpEL: Spring resolves ${...} first, then evaluates #{...}. */
@Component
public class LimitsSettings {
    @Value("#{${fixture.retry.max-attempts:1} * 2}")
    private int maxRequests;

    /** A system property only the running application has. */
    @Value("#{systemProperties['fixture.region'] ?: '${fixture.region:eu}'}")
    private String region;

    public int maxRequests() {
        return maxRequests;
    }

    public String region() {
        return region;
    }
}
