package fixture.flowdispatch;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;

// An optional setter whose parameter has a qualifier no bean has: Spring doesn't call it, and the field stays null.
// flow through EsetqUser#go must not reach EsetqReal#go (targets(c) is the dispatch).
interface EsetqPort {
    void go(String s);
}

@Component
class EsetqReal implements EsetqPort {
    public void go(String s) {
        System.out.println(s);
    }
}

@Component
class EsetqUser {
    EsetqPort p;

    @Autowired(required = false)
    void setP(@Qualifier("nobody") EsetqPort p) {
        this.p = p;
    }

    void go(String s) {
        p.go(s);
    }
}
