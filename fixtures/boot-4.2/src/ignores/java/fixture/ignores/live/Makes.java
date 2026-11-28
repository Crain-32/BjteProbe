package fixture.ignores.live;

/** One maker per case: {@code new Target(new XPort()).run()}. */
public final class Makes {
    private Makes() {
    }

    static void cond() {
        new Target(new CondPort()).run();
    }

    static void selected() {
        new Target(new SelectedPort()).run();
    }

    static void registered() {
        new Target(new RegisteredPort()).run();
    }

    static void reflected() {
        new Target(new ReflectedPort()).run();
    }

    static void instantiated() {
        new Target(new InstantiatedPort()).run();
    }

    static void context() {
        new Target(new ContextPort()).run();
    }

    static void extra() {
        new Target(new ExtraPort()).run();
    }

    static void spel() {
        new Target(new SpelPort()).run();
    }

    static void listener() {
        new Target(new ListenerPort()).run();
    }

    static void factories() {
        new Target(new FactoriesPort()).run();
    }

    static void dead() {
        new Target(new DeadPort()).run();
    }

    // A dead helper, and one only a dead helper calls: dead under ignoreDeadCode.
    static void deadChain() {
        new Target(new DeadChainPort()).run();
    }

    static void deadCaller() {
        deadChain();
    }
}
