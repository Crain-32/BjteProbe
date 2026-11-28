package fixture.proxies;

import java.lang.reflect.Proxy;
import org.springframework.cache.annotation.EnableCaching;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableAsync;
import org.springframework.transaction.annotation.EnableTransactionManagement;

/** Switches on transactions, caching and @Async, and makes the AuditPort bean a JDK proxy. */
@Configuration
@EnableTransactionManagement
@EnableCaching
@EnableAsync
public class ProxyConfig {
    @Bean
    public AuditPort auditPort() {
        return (AuditPort) Proxy.newProxyInstance(AuditPort.class.getClassLoader(), new Class<?>[] {AuditPort.class}, new AuditHandler());
    }
}
