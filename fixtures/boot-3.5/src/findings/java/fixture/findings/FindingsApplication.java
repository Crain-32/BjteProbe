package fixture.findings;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * The findings application: the chain configurations security-findings.query reports, kept out of the main
 * application so that Spring starts it. Compiled, never run.
 */
@SpringBootApplication
public class FindingsApplication {
    public static void main(String[] args) {
        SpringApplication.run(FindingsApplication.class, args);
    }
}
