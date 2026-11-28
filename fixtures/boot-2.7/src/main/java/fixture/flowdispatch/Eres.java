package fixture.flowdispatch;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;

// A qualifier naming another bean, of another type: Spring leaves the field null.
// flow through EresUser#go must not reach EresReal#go (targets(c) is the dispatch).
interface EresPort {
    void go(String s);
}

@Component
class EresReal implements EresPort {
    public void go(String s) {
        System.out.println(s);
    }
}

@Component
class EresOther {
}

@Component
class EresUser {
    @Autowired(required = false)
    @Qualifier("eresOther")
    EresPort p;

    void go(String s) {
        p.go(s);
    }
}
