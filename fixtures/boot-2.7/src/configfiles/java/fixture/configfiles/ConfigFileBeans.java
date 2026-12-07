package fixture.configfiles;

import org.springframework.boot.autoconfigure.condition.ConditionalOnNotWebApplication;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Beans whose conditions read what the config files set. */
@Configuration(proxyBeanMethods = false)
public class ConfigFileBeans {
    // application.properties is read as ISO-8859-1: the UTF-8 bytes of "caf\u00e9" there aren't this value.
    @Bean
    @ConditionalOnProperty(name = "fixture.word", havingValue = "caf\u00e9")
    public String wordBean() {
        return "word";
    }

    // A \\u escape in the file is the same character whatever the encoding.
    @Bean
    @ConditionalOnProperty(name = "fixture.escaped", havingValue = "caf\u00e9")
    public String escapedBean() {
        return "escaped";
    }

    // YAML loads 3.10 as the number 3.1.
    @Bean
    @ConditionalOnProperty(name = "fixture.scalars.ver", havingValue = "3.10")
    public String asWrittenBean() {
        return "3.10";
    }

    @Bean
    @ConditionalOnProperty(name = "fixture.scalars.ver", havingValue = "3.1")
    public String asLoadedBean() {
        return "3.1";
    }

    // An empty YAML sequence sets the key, to an empty value.
    @Bean
    @ConditionalOnProperty("fixture.empty")
    public String emptyListBean() {
        return "empty";
    }

    // This application has no web server on its classpath, so Boot deduces NONE.
    @Bean
    @ConditionalOnNotWebApplication
    public String notWebBean() {
        return "not web";
    }
}
