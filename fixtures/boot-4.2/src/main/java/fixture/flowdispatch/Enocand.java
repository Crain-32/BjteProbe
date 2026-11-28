package fixture.flowdispatch;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.stereotype.Component;

// The one bean is @Bean(autowireCandidate = false): Spring leaves the field null.
// flow through EnocandUser#go must not reach EnocandReal#go (targets(c) is the dispatch).
interface EnocandPort {
    void go(String s);
}

class EnocandReal implements EnocandPort {
    public void go(String s) {
        System.out.println(s);
    }
}

@Configuration(proxyBeanMethods = false)
class EnocandConfig {
    @Bean(autowireCandidate = false)
    EnocandReal enocandReal() {
        return new EnocandReal();
    }
}

@Component
class EnocandUser {
    @Autowired(required = false)
    EnocandPort p;

    void go(String s) {
        p.go(s);
    }
}
