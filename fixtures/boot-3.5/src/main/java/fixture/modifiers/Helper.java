package fixture.modifiers;

/** A top-level class with no access modifier: package-private and final. */
final class Helper {
    static final int LIMIT = 3;

    /**
     * A switch on another class's enum: javac writes a synthetic class, Helper$1, whose synthetic field holds the
     * switch map.
     */
    static int weight(Modifiers.Mode mode, int base) {
        switch (mode) {
            case ON:
                return base;
            default:
                return 0;
        }
    }
}
