package fixture.proxies;

import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;

/**
 * Proxied only for @Async, by AsyncAnnotationBeanPostProcessor's own proxy. Through Framework 7.0.1 that proxy follows
 * {@code @EnableAsync}'s proxyTargetClass (false): a JDK proxy of Mailer, which calls the final method through the
 * interface, advised. From 7.0.2 it follows Boot's class proxying: a CGLIB proxy, which can't override a final method.
 */
@Component
public class AsyncMailer implements Mailer {
    @Async
    @Override
    public final void mail(String to) {
        System.out.println(to);
    }
}
