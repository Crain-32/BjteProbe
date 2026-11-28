package fixture.handoff.held;

import org.springframework.security.config.annotation.web.builders.HttpSecurity;

/** A mutable application object that holds a chain's HttpSecurity: set with a setter, or its field written. */
public class ChainHolder {
    HttpSecurity http;

    public HttpSecurity getHttp() {
        return http;
    }

    public void setHttp(HttpSecurity http) {
        this.http = http;
    }
}
