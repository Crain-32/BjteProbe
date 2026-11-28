package fixture.flowdispatch;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

// A wildcard the one bean's type argument doesn't fit: Spring leaves the field null.
// flow through EwildUser#go must not reach EwildReal#go (targets(c) is the dispatch).
class EwildApple {
}

class EwildPear {
}

interface EwildPort<T> {
    void go(String s);
}

@Component
class EwildReal implements EwildPort<EwildApple> {
    public void go(String s) {
        System.out.println(s);
    }
}

@Component
class EwildUser {
    @Autowired(required = false)
    EwildPort<? extends EwildPear> p;

    void go(String s) {
        p.go(s);
    }
}
