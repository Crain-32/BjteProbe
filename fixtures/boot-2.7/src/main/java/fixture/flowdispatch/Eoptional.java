package fixture.flowdispatch;

import java.util.Optional;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

// An Optional with no bean of its element type: Spring injects Optional.empty(), so get() throws.
// flow through EoptionalUser#go must not reach EoptionalReal#go (targets(c) is the dispatch).
interface EoptionalPort {
    void go(String s);
}

class EoptionalReal implements EoptionalPort {
    public void go(String s) {
        System.out.println(s);
    }
}

@Component
class EoptionalUser {
    @Autowired
    Optional<EoptionalPort> p;

    void go(String s) {
        p.get().go(s);
    }
}
