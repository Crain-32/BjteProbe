package fixture.conditionaldefaults;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/** Security beans whose conditions are off: Spring builds none of them, so Boot's and Security's defaults hold. */
@SpringBootApplication
public class ConditionalDefaultsApplication {
    public static void main(String[] args) {
        SpringApplication.run(ConditionalDefaultsApplication.class, args);
    }
}
