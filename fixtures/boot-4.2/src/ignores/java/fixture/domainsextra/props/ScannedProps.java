package fixture.domainsextra.props;

import fixture.ignores.domains.Makes;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** Found by DomainsConfig's @ConfigurationPropertiesScan; the Boot binder calls its setter: ps.name=a (case propsScan). */
@ConfigurationProperties("ps")
public class ScannedProps {
    private String name;

    public String getName() {
        return name;
    }

    public void setName(String name) {
        Makes.propsScan();
        this.name = name;
    }
}
