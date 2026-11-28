package fixture.flowdispatch;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;

// A qualifier no bean has, on a required point: Spring fails to start (NoSuchBeanDefinitionException), unless a library's bean fits.
// flow through EreqqUser#go must not reach EreqqReal#go (targets(c) is the dispatch).
interface EreqqPort {
    void go(String s);
}

@Component
class EreqqReal implements EreqqPort {
    public void go(String s) {
        System.out.println(s);
    }
}

@Component
class EreqqUser {
    @Autowired
    @Qualifier("nobody")
    EreqqPort p;

    void go(String s) {
        p.go(s);
    }
}
