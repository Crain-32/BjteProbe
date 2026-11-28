package fixture.modifiers;

/**
 * Every modifier a class, method or field can declare, for the code built-in's modifier attributes. No bean: nothing
 * here is a component.
 */
public abstract class Modifiers {
    public static final String NAME = "modifiers";
    protected volatile int count;
    transient Object cache;
    private final long id = System.nanoTime();

    public final synchronized void locked() {
        count++;
    }

    protected abstract void hook();

    static native long clock();

    private static String join(String... parts) {
        return String.join(",", parts);
    }

    /** A static member class, protected. */
    protected static class Nested {
    }

    /** An inner class, private and final; it reads its outer instance, so it has a synthetic this$0. */
    private final class Inner {
        long id() {
            return id + count;
        }
    }

    /** A member interface, implicitly static, with a default method. */
    interface Callback {
        void call();

        default void twice() {
            call();
            call();
        }
    }

    /** An enum: ON and OFF are its constants, $VALUES a synthetic field. */
    public enum Mode {
        ON, OFF
    }
}
