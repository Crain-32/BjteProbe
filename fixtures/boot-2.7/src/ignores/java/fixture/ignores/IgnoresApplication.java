package fixture.ignores;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * The ignores application: WebSecurity customizers whose code no bean, or an unread bean, may run. An application of
 * its own, since an unread customizer bean may run any customizer's code, which would change the findings application's
 * answers. Its packages are scanned alone and together (IgnoresDeadCodeTest). Compiled, never run.
 */
@SpringBootApplication
public class IgnoresApplication {
    public static void main(String[] args) {
        SpringApplication.run(IgnoresApplication.class, args);
    }
}
