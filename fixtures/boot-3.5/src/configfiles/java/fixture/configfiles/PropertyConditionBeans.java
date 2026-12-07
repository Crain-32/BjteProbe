package fixture.configfiles;

import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Boot 3.5's repeated @ConditionalOnProperty and @ConditionalOnBooleanProperty: every one must hold. */
@Configuration(proxyBeanMethods = false)
public class PropertyConditionBeans {
    @Bean
    @ConditionalOnProperty("fixture.flags.enabled")
    @ConditionalOnProperty("fixture.flags.disabled")
    public String bothFlagsBean() {
        return "both";
    }

    @Bean
    @ConditionalOnProperty("fixture.flags.enabled")
    @ConditionalOnProperty("fixture.flags.word")
    public String enabledAndWordBean() {
        return "enabled and word";
    }

    @Bean
    @ConditionalOnBooleanProperty("fixture.flags.enabled")
    public String booleanBean() {
        return "true";
    }

    // "no" isn't true: the boolean condition compares the text with "true", ignoring case.
    @Bean
    @ConditionalOnBooleanProperty("fixture.flags.word")
    public String booleanWordBean() {
        return "no";
    }

    @Bean
    @ConditionalOnBooleanProperty(name = "fixture.flags.disabled", havingValue = false)
    public String booleanFalseBean() {
        return "false";
    }
}
