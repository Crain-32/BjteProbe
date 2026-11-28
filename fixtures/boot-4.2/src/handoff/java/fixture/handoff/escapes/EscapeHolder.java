package fixture.handoff.escapes;

import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.stereotype.Component;

/** A mutable holder of a chain's HttpSecurity, set with a setter; a bean, so a chain can be given one. */
@Component
public class EscapeHolder {
    HttpSecurity http;

    public HttpSecurity getHttp() {
        return http;
    }

    public void setHttp(HttpSecurity http) {
        this.http = http;
    }
}
