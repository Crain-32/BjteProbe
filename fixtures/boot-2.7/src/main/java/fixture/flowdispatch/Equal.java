package fixture.flowdispatch;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;

// A qualifier no bean has, on an optional point: Spring leaves the field null.
// flow through EqualUser#go must not reach EqualReal#go (targets(c) is the dispatch).
interface EqualPort {
    void go(String s);
}

@Component
class EqualReal implements EqualPort {
    public void go(String s) {
        System.out.println(s);
    }
}

@Component
class EqualUser {
    @Autowired(required = false)
    @Qualifier("nobody")
    EqualPort p;

    void go(String s) {
        p.go(s);
    }
}
