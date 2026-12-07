package fixture.methodadvice;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/** An application with @EnableMethodSecurity, and calls to read advice(c) on. */
@SpringBootApplication
public class MethodAdviceApplication {
    public static void main(String[] args) {
        SpringApplication.run(MethodAdviceApplication.class, args);
    }
}
