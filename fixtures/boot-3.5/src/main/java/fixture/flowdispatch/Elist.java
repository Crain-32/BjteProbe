package fixture.flowdispatch;

import java.util.List;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

// An optional List with no bean of its element type: Spring leaves the field null.
// flow through ElistUser#go must not reach ElistReal#go (targets(c) is the dispatch).
interface ElistPort {
    void go(String s);
}

class ElistReal implements ElistPort {
    public void go(String s) {
        System.out.println(s);
    }
}

@Component
class ElistUser {
    @Autowired(required = false)
    List<ElistPort> ps;

    void go(String s) {
        ps.get(0).go(s);
    }
}
