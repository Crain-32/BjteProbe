package fixture.handoff.shapes;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Four shapes of escape (collections of arrays, collectors' functions, exceptions that carry a value) and a map's
 * views, as the dataflow reads them, one per method. Each returns what it read; a "not fixed" one must not read {@code
 * "/a/**"}, as written.
 */
public class ShapeHelpers {
    /** {@code List.of(p, q)} is {@code of(E, E)}: a list of the two arrays, given away; {@code p[0]} isn't fixed. */
    public static String listOfArraysGiven(ShapesLibrary library) {
        String[] p = {"/a/**"};
        String[] q = {"/c/**"};
        library.any(List.of(p, q));
        return p[0];
    }

    /** {@code List.of(p)} with {@code p} a {@code String[]} is {@code of(E...)}: the list holds {@code p}'s strings. */
    public static String listOfVarargs() {
        String[] p = {"/a/**"};
        List<String> list = List.of(p);
        return list.get(0);
    }

    /** {@code toMap}'s value mapper writes each element: the holder's path isn't fixed. */
    public static String toMapWrites() {
        ShapeHolder holder = new ShapeHolder();
        holder.path = "/a/**";
        Stream.of(holder).collect(Collectors.toMap(each -> "k", each -> {
            each.path = "/b/**";
            return each;
        }));
        return holder.path;
    }

    /** A collector whose functions only read: the holder's path is what was written. */
    public static String toMapReads() {
        ShapeHolder holder = new ShapeHolder();
        holder.path = "/a/**";
        Stream.of(holder).collect(Collectors.toMap(each -> "k", each -> each));
        return holder.path;
    }

    /** A helper throws an exception holding the array, and this method's handler writes into it: not fixed. */
    public static String thrownByHelper() {
        String[] p = {"/a/**"};
        try {
            thrower(p);
        } catch (PathsThrown thrown) {
            thrown.paths[0] = "/b/**";
        }
        return p[0];
    }

    static void thrower(String[] paths) {
        throw new PathsThrown(paths);
    }

    /** {@code e.setValue(..)} writes into the map: either pattern. */
    public static String entrySetValue() {
        Map<String, String> map = new HashMap<>();
        map.put("k", "/a/**");
        for (Map.Entry<String, String> entry : map.entrySet()) {
            entry.setValue("/b/**");
        }
        return map.get("k");
    }

    /** An iterator of {@code values()} removes the entry: the map's value isn't fixed. */
    public static String valuesIteratorRemove() {
        Map<String, String> map = new HashMap<>();
        map.put("k", "/a/**");
        Iterator<String> values = map.values().iterator();
        values.next();
        values.remove();
        return map.get("k");
    }

    /** {@code keySet()} given away: whoever gets it may remove the entry, so the map's value isn't fixed. */
    public static String keySetGiven(ShapesLibrary library) {
        Map<String, String> map = new HashMap<>();
        map.put("k", "/a/**");
        library.any(map.keySet());
        return map.get("k");
    }

    /** {@code values()} only read: the map's value is what was put. */
    public static String valuesRead() {
        Map<String, String> map = new HashMap<>();
        map.put("k", "/a/**");
        for (String value : map.values()) {
            System.out.println(value.length());
        }
        return map.get("k");
    }

    /** {@code toArray()} of a list of arrays is a shallow copy, so its elements are the arrays. */
    public static String listOfToArrayGiven(ShapesLibrary library) {
        String[] p = {"/a/**"};
        String[] q = {"/c/**"};
        library.any(List.of(p, q).toArray());
        return p[0];
    }

    /** A helper throws an exception made from an element of its parameter, the caller writes it. */
    public static String thrownRowOfParameter() {
        String[] row = {"/a/**"};
        String[][] rows = {row};
        try {
            throwFirstRow(rows);
        } catch (PathsThrown thrown) {
            thrown.paths[0] = "/b/**";
        }
        return row[0];
    }

    static void throwFirstRow(String[][] rows) {
        throw new PathsThrown(rows[0]);
    }

    /** {@code toCollection}'s supplier returns a list the method keeps, which is then given away. */
    public static String toCollectionCaptured(ShapesLibrary library) {
        ShapeHolder holder = new ShapeHolder();
        holder.path = "/a/**";
        List<ShapeHolder> out = new ArrayList<>();
        Stream.of(holder).collect(Collectors.toCollection(() -> out));
        library.any(out);
        return holder.path;
    }
}
