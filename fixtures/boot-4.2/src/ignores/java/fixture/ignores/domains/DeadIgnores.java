package fixture.ignores.domains;

import org.springframework.security.config.annotation.web.builders.WebSecurity;

/** Nothing calls it: dead under ignoreDeadCode. */
final class DeadIgnores {
    private DeadIgnores() {
    }

    static void dead(WebSecurity web) {
        web.ignoring().requestMatchers("/domains-dead/**");
    }
}
