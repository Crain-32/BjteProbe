package fixture.injection;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** A @Bean method returning a new TallyReport, whose @Autowired fields are injection points of the bean tallyReport. */
@Configuration
public class ReportConfig {
    @Bean
    public TallyReport tallyReport() {
        return new TallyReport();
    }
}
