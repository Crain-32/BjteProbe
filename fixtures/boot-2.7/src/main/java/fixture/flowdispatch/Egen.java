package fixture.flowdispatch;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

// The one bean's type arguments don't match the point's: Spring leaves the field null.
// flow through EgenUser#go must not reach EgenReal#go (targets(c) is the dispatch).
class EgenApple {
}

class EgenPear {
}

interface EgenPort<T> {
    void go(String s);
}

@Component
class EgenReal implements EgenPort<EgenApple> {
    public void go(String s) {
        System.out.println(s);
    }
}

@Component
class EgenUser {
    @Autowired(required = false)
    EgenPort<EgenPear> p;

    void go(String s) {
        p.go(s);
    }
}
