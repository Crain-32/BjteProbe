package fixture.configfiles;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/** An application whose config files Boot reads in ways that are easy to get wrong. */
@SpringBootApplication
public class ConfigFilesApplication {
    public static void main(String[] args) {
        SpringApplication.run(ConfigFilesApplication.class, args);
    }
}
