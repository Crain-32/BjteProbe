package fixture.reach;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/** The reachability application: call paths for reaches(a, b), with and without the spring domain's dispatch. */
@SpringBootApplication
public class ReachApplication {
    public static void main(String[] args) {
        SpringApplication.run(ReachApplication.class, args);
    }
}
