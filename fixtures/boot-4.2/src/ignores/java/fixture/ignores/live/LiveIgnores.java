package fixture.ignores.live;

import org.springframework.security.config.annotation.web.builders.WebSecurity;

/** An ignore nothing calls: dead under ignoreDeadCode. */
public final class LiveIgnores {
    private LiveIgnores() {
    }

    static void dead(WebSecurity web) {
        web.ignoring().requestMatchers("/live-dead/**");
    }
}
