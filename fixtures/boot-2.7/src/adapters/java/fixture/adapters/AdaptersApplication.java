package fixture.adapters;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/** Security 5 adapters, one of which inherits the adapter's own configure(HttpSecurity). */
@SpringBootApplication
public class AdaptersApplication {
    public static void main(String[] args) {
        SpringApplication.run(AdaptersApplication.class, args);
    }
}
