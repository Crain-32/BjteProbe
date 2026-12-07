package fixture.globalsecurity;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/** An application with @EnableGlobalMethodSecurity's three sources on, and calls to read advice(c) on. */
@SpringBootApplication
public class GlobalSecurityApplication {
    public static void main(String[] args) {
        SpringApplication.run(GlobalSecurityApplication.class, args);
    }
}
