package fixture.profiles;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;

/** One bean per profile the config files may activate. */
@Configuration(proxyBeanMethods = false)
public class ProfileBeans {
    @Bean
    @Profile("act")
    public String actBean() {
        return "act";
    }

    @Bean
    @Profile("eu")
    public String euBean() {
        return "eu";
    }

    @Bean
    @Profile("inc")
    public String incBean() {
        return "inc";
    }

    @Bean
    @Profile("grp")
    public String groupBean() {
        return "grp";
    }

    @Bean
    @Profile("!grp")
    public String notGroupBean() {
        return "not grp";
    }

    @Bean
    @Profile("default")
    public String defaultBean() {
        return "default";
    }

    // Spring doesn't resolve placeholders in @Profile: this names a profile called "${fixture.stage:act}".
    @Bean
    @Profile("${fixture.stage:act}")
    public String literalBean() {
        return "literal";
    }

    // Framework 7.1 reads "act & inc"; before 7.1, the second ! takes only act, and the first negates inc alone: "!inc".
    @Bean
    @Profile("!!act & inc")
    public String notNotBean() {
        return "!!";
    }

    // A doubled operator counts once, on every Framework.
    @Bean
    @Profile("act & & eu")
    public String doubledAndBean() {
        return "& &";
    }
}
