package fixture.flowdispatch;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.stereotype.Component;

// The one bean is @Bean(defaultCandidate = false) (6.2 on): Spring leaves the field null.
// flow through EdefcUser#go must not reach EdefcReal#go (targets(c) is the dispatch).
interface EdefcPort {
    void go(String s);
}

class EdefcReal implements EdefcPort {
    public void go(String s) {
        System.out.println(s);
    }
}

@Configuration(proxyBeanMethods = false)
class EdefcConfig {
    @Bean(defaultCandidate = false)
    EdefcReal edefcReal() {
        return new EdefcReal();
    }
}

@Component
class EdefcUser {
    @Autowired(required = false)
    EdefcPort p;

    void go(String s) {
        p.go(s);
    }
}
