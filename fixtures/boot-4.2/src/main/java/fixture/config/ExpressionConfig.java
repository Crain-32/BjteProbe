package fixture.config;

import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Beans switched by SpEL over properties: Spring resolves the placeholders first, then evaluates the expression. */
@Configuration(proxyBeanMethods = false)
public class ExpressionConfig {
    /** The config files set fixture.retry.max-attempts, so they decide this one. */
    @Bean
    @ConditionalOnExpression("${fixture.retry.max-attempts} > 3")
    public String retryingClient() {
        return "retrying";
    }

    /** No file sets fixture.reports.*: the runtime decides, unless the files are the whole configuration. */
    @Bean
    @ConditionalOnExpression("${fixture.reports.enabled:false} and '${fixture.reports.format:csv}' == 'pdf'")
    public String pdfReports() {
        return "pdf";
    }
}
