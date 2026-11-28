package fixture.flowdispatch;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

// A required point no application bean is of the type of: Spring fails to start unless a library's bean fits; targets(c) keeps the class hierarchy's list, and flow follows it.
// flow through EreqUser#go must not reach EreqReal#go (targets(c) is the dispatch).
interface EreqPort {
    void go(String s);
}

class EreqReal implements EreqPort {
    public void go(String s) {
        System.out.println(s);
    }
}

@Component
class EreqUser {
    @Autowired
    EreqPort p;

    void go(String s) {
        p.go(s);
    }
}
