package fixture.flowdispatch;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

// @Autowired(required = false) on a setter, and no bean of the type: Spring doesn't call it, and the field stays null.
// flow through EsetterUser#go must not reach EsetterReal#go (targets(c) is the dispatch).
interface EsetterPort {
    void go(String s);
}

class EsetterReal implements EsetterPort {
    public void go(String s) {
        System.out.println(s);
    }
}

@Component
class EsetterUser {
    EsetterPort p;

    @Autowired(required = false)
    void setP(EsetterPort p) {
        this.p = p;
    }

    void go(String s) {
        p.go(s);
    }
}
