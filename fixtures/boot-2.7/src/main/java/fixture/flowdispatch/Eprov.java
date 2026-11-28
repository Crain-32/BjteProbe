package fixture.flowdispatch;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

// An ObjectProvider with no bean of its type: getIfAvailable() is null.
// flow through EprovUser#go must not reach EprovReal#go (targets(c) is the dispatch).
interface EprovPort {
    void go(String s);
}

class EprovReal implements EprovPort {
    public void go(String s) {
        System.out.println(s);
    }
}

@Component
class EprovUser {
    @Autowired
    ObjectProvider<EprovPort> p;

    void go(String s) {
        p.getIfAvailable().go(s);
    }
}
