package fixture.ignores.domains;

/** One maker per case: {@code new Target(new XPort()).run()}. */
public final class Makes {
    private Makes() {
    }

    public static void jsonSetter() {
        new Target(new JsonSetterPort()).run();
    }

    public static void jsonGetter() {
        new Target(new JsonGetterPort()).run();
    }

    public static void recordAccessor() {
        new Target(new RecordAccessorPort()).run();
    }

    public static void formSetter() {
        new Target(new FormSetterPort()).run();
    }

    public static void listBody() {
        new Target(new ListBodyPort()).run();
    }

    public static void jsonNested() {
        new Target(new JsonNestedPort()).run();
    }

    public static void jsonComponent() {
        new Target(new JsonComponentPort()).run();
    }

    public static void jsonCreator() {
        new Target(new JsonCreatorPort()).run();
    }

    public static void propsNested() {
        new Target(new PropsNestedPort()).run();
    }

    public static void propsScan() {
        new Target(new PropsScanPort()).run();
    }

    public static void lambdaDefault() {
        new Target(new LambdaDefaultPort()).run();
    }

    public static void nestedConfig() {
        new Target(new NestedConfigPort()).run();
    }

    public static void configImport() {
        new Target(new ConfigImportPort()).run();
    }

    public static void springHandlers() {
        new Target(new SpringHandlersPort()).run();
    }

    public static void dead() {
        new Target(new DeadPort()).run();
    }

    // A dead helper, and one only a dead helper calls.
    static void deadChain() {
        new Target(new DeadChainPort()).run();
    }

    static void deadCaller() {
        deadChain();
    }
}
