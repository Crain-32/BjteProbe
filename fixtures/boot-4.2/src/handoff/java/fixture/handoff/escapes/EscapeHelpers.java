package fixture.handoff.escapes;

import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.function.Consumer;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * What the dataflow's heap reads of an object or array that escapes, one shape per method. Each returns what it read; a
 * "not fixed" one must not read {@code "/a/**"}, as written.
 */
public class EscapeHelpers {
    /** A helper writes into the array it is given: the element isn't fixed. */
    public static String helperWrites() {
        String[] paths = {"/a/**"};
        fill(paths);
        return paths[0];
    }

    /** A helper that only reads the array: the element is what was written. */
    public static String helperReads() {
        String[] paths = {"/a/**"};
        count(paths);
        return paths[0];
    }

    /** {@code Arrays.asList}'s list writes through to the array: the element isn't fixed. */
    public static String asListWrites() {
        String[] paths = {"/a/**"};
        Arrays.asList(paths).set(0, "/b/**");
        return paths[0];
    }

    /** A library call that may write into the array ({@code toArray(T[])} does): the element isn't fixed. */
    public static String libraryWrites(List<String> more) {
        String[] paths = {"/a/**"};
        more.toArray(paths);
        return paths[0];
    }

    /** A holder given to code the analysis doesn't see: its field isn't fixed. */
    public static String holderGiven(Consumer<PathHolder> library) {
        PathHolder holder = new PathHolder();
        holder.path = "/a/**";
        library.accept(holder);
        return holder.path;
    }

    /** A holder kept to the method: its field is what was written. */
    public static String holderKept() {
        PathHolder holder = new PathHolder();
        holder.path = "/a/**";
        return holder.path;
    }

    /** An array a helper builds and returns, written here: it may hold either, not only the helper's. */
    public static String returnedThenWritten() {
        String[] paths = built();
        paths[0] = "/b/**";
        return paths[0];
    }

    /** {@code collect(Collectors.toList())}'s list is mutable: what is added to it is in it. */
    public static List<String> collected() {
        List<String> paths = Stream.of("/a/**").collect(Collectors.toList());
        paths.add("/b/**");
        return paths;
    }

    /** {@code Stream.toList()}'s isn't: it holds the stream's elements. */
    public static List<String> streamToList() {
        return Stream.of("/a/**").map(path -> path).collect(Collectors.toUnmodifiableList());
    }

    /** A lambda that returns the array, given to code the analysis doesn't see: not fixed. */
    public static String lambdaReturns(Consumer<Supplier<String[]>> library) {
        String[] paths = {"/a/**"};
        library.accept(() -> paths);
        return paths[0];
    }

    /** A holder reached through an unknown element of one of two arrays, given away: not fixed. */
    public static String throughAnUnknownElement(boolean which, Consumer<Object> library) {
        PathHolder holder = new PathHolder();
        holder.path = "/a/**";
        Object[] one = {holder};
        Object[] two = {holder};
        Object[] either = which ? one : two;
        library.accept(either[0]);
        return holder.path;
    }

    /** A model that applies a writing lambda keeps only its result: not fixed. */
    public static String optionalFilterWrites() {
        String[] paths = {"/a/**"};
        Optional.of(paths).filter(each -> {
            each[0] = "/b/**";
            return true;
        });
        return paths[0];
    }

    /** A helper that logs an element only reads the array: as written. */
    public static String elementLogged() {
        String[] paths = {"/a/**"};
        log(paths);
        return paths[0];
    }

    private static void log(String[] paths) {
        System.out.println(paths[0]);
    }

    private static void fill(String[] paths) {
        paths[0] = "/b/**";
    }

    private static int count(String[] paths) {
        return paths.length;
    }

    private static String[] built() {
        return new String[] {"/a/**"};
    }
}
