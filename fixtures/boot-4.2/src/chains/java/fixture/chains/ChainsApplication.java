package fixture.chains;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/** Security chains built in ways the httpSecurity grammar alone doesn't see, and what they do with requests no rule matches. */
@SpringBootApplication
public class ChainsApplication {
    public static void main(String[] args) {
        SpringApplication.run(ChainsApplication.class, args);
    }
}
