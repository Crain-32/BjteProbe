package fixture.reach;

/** A self-recursive method and two mutually recursive ones: the walk ends through what it has reached. */
public final class Recursion {
    private Recursion() {
    }

    public static long factorial(int n) {
        return n <= 1 ? 1 : n * factorial(n - 1);
    }

    public static boolean even(int n) {
        return n == 0 || odd(n - 1);
    }

    public static boolean odd(int n) {
        return n != 0 && even(n - 1);
    }
}
