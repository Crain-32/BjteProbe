package fixture.reach;

/** Native code the scan can't read: what it calls isn't known, so a walk through it rules nothing out. */
public final class Checksums {
    private Checksums() {
    }

    public static long of(String text) {
        return text.isEmpty() ? 0 : sum(text.getBytes());
    }

    private static native long sum(byte[] bytes);
}
