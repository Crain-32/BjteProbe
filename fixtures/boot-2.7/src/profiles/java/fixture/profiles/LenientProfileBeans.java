package fixture.profiles;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;

/**
 * Profile expressions Framework 5.3 to 7.0 accept and 7.1 refuses (so only before Boot 4.2): adjacent groups are
 * or-ed, a name may hold a space, a missing operator before ! is |.
 */
@Configuration(proxyBeanMethods = false)
public class LenientProfileBeans {
    @Bean
    @Profile("(act)(missing)")
    public String adjacentGroupsBean() {
        return "act | missing";
    }

    @Bean
    @Profile("act eu")
    public String spacedNameBean() {
        return "the profile 'act eu'";
    }

    @Bean
    @Profile("missing !nothing")
    public String juxtaposedNotBean() {
        return "missing | !nothing";
    }
}
