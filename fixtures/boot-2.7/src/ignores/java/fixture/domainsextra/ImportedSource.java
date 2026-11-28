package fixture.domainsextra;

import fixture.ignores.domains.Makes;
import org.springframework.beans.factory.InitializingBean;
import org.springframework.context.annotation.Configuration;

/** A primary source named only in domains-extra.conf, which application.properties imports (case configImport). */
@Configuration
public class ImportedSource implements InitializingBean {
    @Override
    public void afterPropertiesSet() {
        Makes.configImport();
    }
}
