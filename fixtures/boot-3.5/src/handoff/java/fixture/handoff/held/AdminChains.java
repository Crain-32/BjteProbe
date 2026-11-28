package fixture.handoff.held;

import java.util.List;
import java.util.Map;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.stereotype.Component;

/** The one {@link ChainLibrary}: it sets every chain it is given to {@code /b/**}, replacing the matcher before. */
@Component
public class AdminChains implements ChainLibrary {
    @Override
    public void configureAll(List<HttpSecurity> chains) {
        chains.forEach(http -> http.securityMatcher("/b/**"));
    }

    @Override
    public void configureEach(Map<String, HttpSecurity> chains) {
        chains.values().forEach(http -> http.securityMatcher("/b/**"));
    }

    @Override
    public void apply(ChainHolder holder) {
        holder.getHttp().securityMatcher("/b/**");
    }
}
