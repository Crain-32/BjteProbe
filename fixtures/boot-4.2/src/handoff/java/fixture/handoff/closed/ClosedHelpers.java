package fixture.handoff.closed;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Each method returns what it read, for the dataflow's own test ({@code EscapesTest}). Each but the controls must not
 * return only {@code "/a/**"}, where the JDK (or the override) gives {@code "/b/**"}.
 */
public final class ClosedHelpers {
    private ClosedHelpers() {
    }

    /** What {@code values()} gives, counted: on a {@link PathMap}, its override runs. */
    public static int count(Map<String, String> paths) {
        return paths.values().size();
    }

    /** Keeps {@code p} in the caller's holder, and throws it. */
    public static void keepAndThrow(PathsHolder holder) {
        String[] p = {"/a/**"};
        holder.paths = p;
        throw new KeptThrown(p);
    }

    public static String immutableValues() {
        String[] p = {"/a/**"};
        for (String[] each : Map.of("k", p).values()) {
            each[0] = "/b/**";
        }
        return p[0];
    }

    public static String overriddenValues() {
        String[] p = {"/a/**"};
        new PathMap(p).values();
        return p[0];
    }

    public static String overrideThroughParameter() {
        String[] p = {"/a/**"};
        count(new PathMap(p));
        return p[0];
    }

    public static String copiedList() {
        String[] p = {"/a/**"};
        List<String[]> source = new ArrayList<>();
        source.add(p);
        new ArrayList<>(source).get(0)[0] = "/b/**";
        return p[0];
    }

    public static String copiedForEach() {
        PathsHolder holder = new PathsHolder();
        holder.path = "/a/**";
        List<PathsHolder> source = new ArrayList<>();
        source.add(holder);
        for (PathsHolder each : new LinkedList<>(source)) {
            each.path = "/b/**";
        }
        return holder.path;
    }

    public static String copiedMap() {
        String[] p = {"/a/**"};
        Map<String, String[]> source = new HashMap<>();
        source.put("k", p);
        new HashMap<>(source).get("k")[0] = "/b/**";
        return p[0];
    }

    /** Control: a copy of strings. */
    public static String copiedStrings() {
        List<String> source = new ArrayList<>();
        source.add("/a/**");
        new ArrayList<>(source).set(0, "/b/**");
        return source.get(0);
    }

    public static String keySetDefault() {
        ConcurrentHashMap<String, String> paths = new ConcurrentHashMap<>();
        paths.put("k", "/a/**");
        paths.keySet("/b/**").add("j");
        return paths.get("j");
    }

    public static String thrownKept() {
        PathsHolder holder = new PathsHolder();
        try {
            keepAndThrow(holder);
        } catch (KeptThrown thrown) {
            thrown.paths[0] = "/b/**";
        }
        return holder.paths[0];
    }

    public static String librarySink(ClosedLibrary library) {
        String[] p = {"/a/**"};
        library.sink().accept(p);
        return p[0];
    }

    /** Control: the logger made here only reads. */
    public static String knownSink() {
        String[] p = {"/a/**"};
        new PathLogger().accept(p);
        return p[0];
    }
}
