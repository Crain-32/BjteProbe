package fixture.handoff.escapes;

import java.util.List;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.stereotype.Component;

/** The one {@link EscapeLibrary}: it sets every chain it is given to {@code /b/**}. */
@Component
public class EscapeChains implements EscapeLibrary {
    @Override
    public void apply(EscapeHolder holder) {
        try {
            holder.getHttp().securityMatcher("/b/**");
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    @Override
    public void all(List<?> chains) {
        for (Object chain : chains) {
            apply(holderOf((HttpSecurity) chain));
        }
    }

    private static EscapeHolder holderOf(HttpSecurity http) {
        EscapeHolder holder = new EscapeHolder();
        holder.setHttp(http);
        return holder;
    }
}
