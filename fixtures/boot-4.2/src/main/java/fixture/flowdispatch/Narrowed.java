package fixture.flowdispatch;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

// A concrete bean class with four overriding subclasses (not beans): five implementations, past the bound. Spring
// injects NbBase into NbUser.b, so b.draw(s) runs NbBase#draw only (TRUE); on a parameter, any of the five may run: the
// class hierarchy gave up, UNKNOWN.
@Component
class NbBase {
    void draw(String s) {
        System.out.println("base " + s);
    }
}

class NbOne extends NbBase {
    void draw(String s) {
        System.out.println("one " + s);
    }
}

class NbTwo extends NbBase {
    void draw(String s) {
        System.out.println("two " + s);
    }
}

class NbThree extends NbBase {
    void draw(String s) {
        System.out.println("three " + s);
    }
}

class NbFour extends NbBase {
    void draw(String s) {
        System.out.println("four " + s);
    }
}

@Component
class NbUser {
    @Autowired
    NbBase b;

    void go(String s) {
        b.draw(s);
    }

    void any(NbBase x, String s) {
        x.draw(s);
    }
}
