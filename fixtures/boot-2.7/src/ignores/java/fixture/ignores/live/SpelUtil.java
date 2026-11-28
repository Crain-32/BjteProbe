package fixture.ignores.live;

public final class SpelUtil {
    private SpelUtil() {
    }

    public static String val() {
        Makes.spel();
        return "x";
    }
}
