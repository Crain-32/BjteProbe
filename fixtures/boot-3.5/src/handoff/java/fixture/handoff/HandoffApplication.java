package fixture.handoff;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/** The handoff application: chains handed to code the tracer doesn't follow. Compiled, never run. */
@SpringBootApplication
public class HandoffApplication {
    public static void main(String[] args) {
        SpringApplication.run(HandoffApplication.class, args);
    }
}
