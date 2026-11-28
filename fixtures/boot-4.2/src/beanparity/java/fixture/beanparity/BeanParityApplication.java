package fixture.beanparity;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * Spring's choice of injected bean in shapes that are easy to get wrong: raw type arguments, points in a superclass,
 * constructors, collections inside an Optional, required and optional points with nothing to inject, setters, sorted
 * collections, and calls through an empty point. An application of its own (BeanParityTest reads it): several shapes
 * make Spring fail to start, as each class's comment says, each checked one by one in real Spring.
 */
@SpringBootApplication
public class BeanParityApplication {
    public static void main(String[] args) {
        SpringApplication.run(BeanParityApplication.class, args);
    }
}
