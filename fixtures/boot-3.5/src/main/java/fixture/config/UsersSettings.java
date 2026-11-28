package fixture.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
public class UsersSettings {
    @Value("${fixture.users-endpoint}")
    private String endpoint;

    @Value("${fixture.retry.max-attempts:1}")
    private int maxAttempts;

    public String endpoint() {
        return endpoint;
    }

    public int maxAttempts() {
        return maxAttempts;
    }
}
