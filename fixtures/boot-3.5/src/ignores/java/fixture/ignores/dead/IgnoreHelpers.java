package fixture.ignores.dead;

import org.springframework.security.config.annotation.web.builders.WebSecurity;

/**
 * Two helpers that ignore, read with and without the ignoreDeadCode switch. LiveHelperConfig's customizer calls live;
 * nothing calls dead, so no customizer bean is known to run it. By default dead's ignore may run (the upper reading
 * only): whether ignoring() takes /dead-helper/status is UNKNOWN. Under ignoreDeadCode it contributes nothing: FALSE.
 * live's is sure either way: TRUE.
 */
public final class IgnoreHelpers {
    private IgnoreHelpers() {
    }

    public static void live(WebSecurity web) {
        web.ignoring().requestMatchers("/live-helper/**");
    }

    public static void dead(WebSecurity web) {
        web.ignoring().requestMatchers("/dead-helper/**");
    }
}
