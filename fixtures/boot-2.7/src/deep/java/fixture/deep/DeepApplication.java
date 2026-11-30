package fixture.deep;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/** The deep application: a call chain longer than summaries nest on one Java stack (Chain, generated). */
@SpringBootApplication
public class DeepApplication {
    public static void main(String[] args) {
        SpringApplication.run(DeepApplication.class, args);
    }
}
