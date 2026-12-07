package fixture.startup;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Two {@code @Bean} methods of one name: Framework 6.0 on refuses them while {@code @Configuration}'s
 * {@code enforceUniqueMethods} is true, its default ({@code BeanDefinitionParsingException: ... contains overloaded @Bean
 * methods with name 'ledger'}), whatever {@code proxyBeanMethods} is. Framework 5.3 starts with one bean {@code ledger}.
 */
@Configuration(proxyBeanMethods = false)
public class OverloadedBeanConfig {
    @Bean
    Ledger ledger() {
        return new Ledger("plain");
    }

    @Bean
    Ledger ledger(LedgerClock clock) {
        return new Ledger("clocked");
    }

    @Bean
    LedgerClock ledgerClock() {
        return new LedgerClock();
    }

    /** What the overloads build. */
    public record Ledger(String kind) {
    }

    /** What one overload takes. */
    public static class LedgerClock {
    }
}
