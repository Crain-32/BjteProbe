package fixture.configfiles;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Property names in the code: Spring looks a name in canonical form (lower case, dashes) up relaxed, so it finds
 * fixture.relaxed.under_key from under-key; any other name only as a file writes it.
 */
@Configuration(proxyBeanMethods = false)
public class RelaxedNames {
    @Value("${fixture.relaxed.dash-key:MISSING}")
    String canonical;

    @Value("${fixture.relaxed.under-key:MISSING}")
    String canonicalUnder;

    @Value("${fixture.relaxed.dashKey:MISSING}")
    String camel;

    @Value("${fixture.relaxed.dash_key:MISSING}")
    String underscore;

    @Value("${FIXTURE.RELAXED.DASH-KEY:MISSING}")
    String upper;

    @Value("${fixture.relaxed.camelKey:MISSING}")
    String asWritten;

    @Bean
    @ConditionalOnProperty(prefix = "fixture.relaxed", name = "under-key")
    public String relaxedBean() {
        return "relaxed";
    }

    @Bean
    @ConditionalOnProperty(prefix = "fixture.relaxed", name = "dashKey")
    public String camelNameBean() {
        return "camel";
    }

    @Bean
    @ConditionalOnProperty(name = "fixture.relaxed.dash-key ")
    public String trailingSpaceBean() {
        return "space";
    }
}
