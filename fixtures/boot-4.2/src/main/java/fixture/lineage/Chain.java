package fixture.lineage;

import java.math.BigDecimal;

/**
 * Lineage depth cut: a chain of calls deeper than the summary depth. Where the analysis stops, the value must keep its
 * sources and say where it was cut, not look like a root or like nothing.
 */
public class Chain {
    public Leaf start(PayEntry entry) {
        return hop1(entry);
    }

    static Leaf hop1(PayEntry entry) {
        return hop2(entry);
    }

    static Leaf hop2(PayEntry entry) {
        return hop3(entry);
    }

    static Leaf hop3(PayEntry entry) {
        return hop4(entry);
    }

    static Leaf hop4(PayEntry entry) {
        return hop5(entry);
    }

    static Leaf hop5(PayEntry entry) {
        return hop6(entry);
    }

    static Leaf hop6(PayEntry entry) {
        return hop7(entry);
    }

    static Leaf hop7(PayEntry entry) {
        return hop8(entry);
    }

    static Leaf hop8(PayEntry entry) {
        return hop9(entry);
    }

    static Leaf hop9(PayEntry entry) {
        return hop10(entry);
    }

    static Leaf hop10(PayEntry entry) {
        return hop11(entry);
    }

    static Leaf hop11(PayEntry entry) {
        return hop12(entry);
    }

    static Leaf hop12(PayEntry entry) {
        return new Leaf(entry.salary());
    }
}

record Leaf(BigDecimal salary) {
}
