package fixture.flowdispatch;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

// @Autowired(required = false), and no bean of the type: Spring leaves the field null.
// flow through EoptUser#go must not reach EoptReal#go (targets(c) is the dispatch).
interface EoptPort {
    void go(String s);

    String echo(String s);
}

class EoptReal implements EoptPort {
    public void go(String s) {
        System.out.println(s);
    }

    public String echo(String s) {
        return s;
    }
}

@Component
class EoptUser {
    @Autowired(required = false)
    EoptPort p;

    void go(String s) {
        p.go(s);
    }

    /** The value of a call that runs nothing: it must not be s itself (DIRECT) from EoptReal#echo's summary. */
    void echo(String s) {
        System.out.println(p.echo(s));
    }
}
