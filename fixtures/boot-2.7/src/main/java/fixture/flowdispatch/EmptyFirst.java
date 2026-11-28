package fixture.flowdispatch;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;

// A value read through an empty point beside the same named source read surely: the sure row stays TRUE, whichever
// comes first.
interface EfPort {
    String get();
}

@Component
class EfA implements EfPort {
    public String get() {
        return "a";
    }
}

@Component
class EfUser {
    @Autowired(required = false)
    @Qualifier("nobody")
    EfPort empty;

    @Autowired
    EfPort q;

    void emptyFirst() {
        System.out.println(empty.get() + q.get());
    }
}
