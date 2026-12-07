package fixture.startup;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * The startup application: shapes Spring refuses at startup, one per class, which startup.query reads. Each would
 * stop the application on its own; they are kept out of the other applications so that Spring starts those.
 * Compiled, never run.
 */
@SpringBootApplication
public class StartupApplication {
    public static void main(String[] args) {
        SpringApplication.run(StartupApplication.class, args);
    }
}
