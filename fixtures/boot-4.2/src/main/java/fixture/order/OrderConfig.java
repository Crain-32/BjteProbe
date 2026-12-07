package fixture.order;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;

/** {@code @Bean} methods: @Order on the method; a new Ordered object; and an unordered lambda. */
@Configuration
public class OrderConfig {
    @Bean
    @Order(1)
    Runnable firstTask() {
        return () -> { };
    }

    @Bean
    Runnable orderedTask() {
        return new OrderedTask();
    }

    @Bean
    Runnable lambdaTask() {
        return () -> { };
    }
}
