package fixture.reach.shown;

/**
 * Call sites the short form must tell apart: calls of two overloads whose parameter types share a simple name
 * ({@code m(java.util.Date)}, {@code m(java.sql.Date)}), and the same call made by two overloads declared on one line
 * ({@code go(int)}, {@code go(String)}). A {@code finally} block javac copies makes two call sites in one method at one
 * line, which print alike.
 */
public class Overloads {
    public static void m(java.util.Date date) {
    }

    public static void m(java.sql.Date date) {
    }

    // Both on one line, on purpose: their calls are at the same line.
    public static void go(int n) { run(); } public static void go(String s) { run(); }

    public static void run() {
    }

    public static void all() {
        m(new java.util.Date());
        m(new java.sql.Date(0));
        go(1);
        go("x");
    }

    public static void copied() {
        try {
            go(2);
        } finally {
            run();
        }
    }
}
