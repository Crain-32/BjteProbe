package fixture.flowdispatch;

import org.springframework.stereotype.Component;

// Two named sources in one value: a.get() + b.get() gives a row for each, not TwA#get's row only.
@Component
class TwA {
    String get() {
        return "a";
    }
}

@Component
class TwB {
    String get() {
        return "b";
    }
}

@Component
class TwOut {
    void take(String s) {
        System.out.println(s);
    }
}

@Component
class TwMixer {
    private final TwA a;
    private final TwB b;
    private final TwOut out;

    TwMixer(TwA a, TwB b, TwOut out) {
        this.a = a;
        this.b = b;
        this.out = out;
    }

    void mix() {
        out.take(a.get() + b.get());
    }

    void either(boolean first) {
        out.take(first ? a.get() : b.get());
    }
}
