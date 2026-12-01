package dev.crain.bjteprobe.core;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * How a result is shown to a reader: in full, every class by its binary name and every place by its JVM descriptor
 * ({@code fixture.route.OrderService#cached(Ljava/lang/Long;)Lfixture/route/Order;:18@5}), or short
 * ({@code f.r.OrderService#cached:18}). Display only: what a value is, how it compares and what {@code render()} gives
 * (memo keys, ordering, JSON) never depend on it.
 *
 * <p>Short names abbreviate every package segment to its first letter; where two classes of one result would then
 * print alike, the segment closest to the class name is written out, then the next, until they don't. A method is
 * shown with its parameter types' simple names ({@code m(Date)}) and a place by its member's name and line
 * ({@code Util#go:4}); where two different methods, or two places in different members, of one result would then
 * print alike, their parameter types are written as classes are ({@code m(j.u.Date)}, {@code m(j.s.Date)}), and a
 * place names its member's parameters too ({@code Util#go(int):4}). Two places in one member at one line (a
 * {@code finally} block javac copies) still print alike. A short rendering is made for one result, from what it
 * shows: {@link #collecting()} records it on a first pass, {@link #resolved()} gives the rendering that tells it apart.
 */
public final class Rendering {
    /** The value of the {@code verbosity} setting. */
    public enum Verbosity {
        /** Abbreviated packages, a place as {@code Class#method:line}: the default. */
        SHORT,
        /** Binary names and JVM descriptors, as {@code render()} gives them. */
        FULL;

        /** As text writes it: {@code short}, {@code full}. */
        public String word() {
            return name().toLowerCase(Locale.ROOT);
        }
    }

    /** Everything in full. */
    public static final Rendering FULL = new Rendering(Verbosity.FULL, Map.of(), null, Set.of(), Set.of(), Set.of());

    private final Verbosity verbosity;
    private final Map<String, String> names;
    /** What was asked about, while collecting; null otherwise. */
    private final Seen seen;
    /** The short texts of methods that two different methods share: these write their parameter types out. */
    private final Set<String> qualifiedMethods;
    /** The short texts of places that places in two different members share: these name their members' parameters. */
    private final Set<String> qualifiedPlaces;
    /**
     * Of those, each place's text and member ({@code text + "\n" + member}) whose parameters' simple names another
     * member there shares: its parameter types are written as classes are.
     */
    private final Set<String> qualifiedPlaceTypes;

    /** What a collecting pass was asked about: class names, and each method's and place's short text with what it is. */
    private record Seen(Set<String> classes, Map<String, Set<List<String>>> methods, Map<String, Set<String>> places) {
    }

    private Rendering(Verbosity verbosity, Map<String, String> names, Seen seen, Set<String> qualifiedMethods, Set<String> qualifiedPlaces,
            Set<String> qualifiedPlaceTypes) {
        this.verbosity = verbosity;
        this.names = names;
        this.seen = seen;
        this.qualifiedMethods = qualifiedMethods;
        this.qualifiedPlaces = qualifiedPlaces;
        this.qualifiedPlaceTypes = qualifiedPlaceTypes;
    }

    /** A first pass of a short rendering: names print in full and are recorded for {@link #resolved()}. */
    public static Rendering collecting() {
        return new Rendering(Verbosity.SHORT, Map.of(), new Seen(new LinkedHashSet<>(), new HashMap<>(), new HashMap<>()), Set.of(), Set.of(),
                Set.of());
    }

    /** A short rendering of exactly these classes. */
    public static Rendering of(Collection<String> classNames) {
        return new Rendering(Verbosity.SHORT, abbreviate(classNames), null, Set.of(), Set.of(), Set.of());
    }

    /**
     * The short rendering of what a {@link #collecting()} pass asked about: the methods and places that would print
     * alike are qualified, and the classes their parameter types name join the classes told apart.
     */
    public Rendering resolved() {
        if (seen == null) {
            return this;
        }
        // Loops rather than streams and lambdas: a result's first render in a fresh JVM pays for each call site linked.
        Set<String> classes = new LinkedHashSet<>(seen.classes());
        Set<String> methods = new java.util.HashSet<>();
        for (Map.Entry<String, Set<List<String>>> entry : seen.methods().entrySet()) {
            if (entry.getValue().size() > 1) {
                methods.add(entry.getKey());
                for (List<String> parameters : entry.getValue()) {
                    addClasses(parameters, classes);
                }
            }
        }
        Set<String> places = new java.util.HashSet<>();
        Set<String> placeTypes = new java.util.HashSet<>();
        for (Map.Entry<String, Set<String>> entry : seen.places().entrySet()) {
            if (entry.getValue().size() < 2) {
                continue;
            }
            places.add(entry.getKey());
            Map<String, List<String>> bySimple = new HashMap<>();
            for (String member : entry.getValue()) {
                String simple = appendParameters(new StringBuilder(), parameters(member), false).toString();
                List<String> alike = bySimple.get(simple);
                if (alike == null) {
                    alike = new ArrayList<>();
                    bySimple.put(simple, alike);
                }
                alike.add(member);
            }
            for (List<String> alike : bySimple.values()) {
                if (alike.size() > 1) {
                    for (String member : alike) {
                        placeTypes.add(entry.getKey() + '\n' + member);
                        addClasses(parameters(member), classes);
                    }
                }
            }
        }
        return new Rendering(Verbosity.SHORT, abbreviate(classes), null, methods, places, placeTypes);
    }

    private static void addClasses(List<String> types, Set<String> classes) {
        for (String type : types) {
            String klass = classOf(type);
            if (klass != null) {
                classes.add(klass);
            }
        }
    }

    public Verbosity verbosity() {
        return verbosity;
    }

    public boolean full() {
        return verbosity == Verbosity.FULL;
    }

    /** {@code binaryName} ({@code fixture.route.OrderService}, nested classes with {@code $}) as this rendering shows it. */
    public String className(String binaryName) {
        if (full()) {
            return binaryName;
        }
        if (seen != null) {
            seen.classes().add(binaryName);
            return binaryName;
        }
        String known = names.get(binaryName);
        return known != null ? known : abbreviate(List.of(binaryName)).get(binaryName);
    }

    /**
     * A method, short: {@code f.r.Orders#find(String)}, its class as this rendering names it and its parameter types
     * ({@code java.lang.String[]}, {@code int}) by their simple names, or as classes are named where another method
     * of the result would print alike ({@code a.b.Util#m(j.u.Date)}). Not for {@link #full()}: the caller writes that.
     */
    public String method(String binaryClass, String name, List<String> parameterTypes) {
        if (seen != null) {
            seen.classes().add(binaryClass);
            String text = appendParameters(new StringBuilder(binaryClass).append('#').append(name), parameterTypes, false).toString();
            Set<List<String>> alike = seen.methods().get(text);
            if (alike == null) {
                alike = new LinkedHashSet<>();
                seen.methods().put(text, alike);
            }
            alike.add(List.copyOf(parameterTypes));
            return text;
        }
        boolean qualify = !qualifiedMethods.isEmpty() && qualifiedMethods.contains(
                appendParameters(new StringBuilder(binaryClass).append('#').append(name), parameterTypes, false).toString());
        return appendParameters(new StringBuilder(className(binaryClass)).append('#').append(name), parameterTypes, qualify).toString();
    }

    /**
     * A place in code, short: {@code f.r.OrderService#cached:18}, its class as this rendering names it, the member's
     * name ({@code new} for a constructor), and the line, or the offset where the line isn't known. {@code member} is
     * {@code name(descriptor)} for a method, a field's name, or empty for the class. Where a place in another member
     * of the result would print alike, the member's parameter types follow its name ({@code a.b.Util#go(int):4}).
     */
    public String place(String binaryClass, String member, int line, int offset) {
        int paren = member.indexOf('(');
        String name = paren < 0 ? member : member.substring(0, paren);
        String shown = name.equals("<init>") ? "new" : name;
        if (seen != null) {
            seen.classes().add(binaryClass);
            String text = placeText(binaryClass, member, shown, line, offset);
            Set<String> members = seen.places().get(text);
            if (members == null) {
                members = new LinkedHashSet<>();
                seen.places().put(text, members);
            }
            members.add(member);
            return text;
        }
        StringBuilder out = new StringBuilder(className(binaryClass));
        if (!member.isEmpty()) {
            out.append('#').append(shown);
            if (paren >= 0 && !qualifiedPlaces.isEmpty()) {
                String text = placeText(binaryClass, member, shown, line, offset);
                if (qualifiedPlaces.contains(text)) {
                    appendParameters(out, parameters(member), qualifiedPlaceTypes.contains(text + '\n' + member));
                }
            }
        }
        return appendAt(out, line, offset).toString();
    }

    /** A place's text as the collecting pass keys it: {@code a.b.Util#go:4}, its class by its binary name. */
    private static String placeText(String binaryClass, String member, String shown, int line, int offset) {
        StringBuilder out = new StringBuilder(binaryClass);
        if (!member.isEmpty()) {
            out.append('#').append(shown);
        }
        return appendAt(out, line, offset).toString();
    }

    /** {@code :line}, or {@code @offset} where the line isn't known. */
    private static StringBuilder appendAt(StringBuilder out, int line, int offset) {
        if (line > 0) {
            out.append(':').append(line);
        } else if (offset >= 0) {
            out.append('@').append(offset);
        }
        return out;
    }

    /**
     * {@code (String, int[])}, each type by its simple name; {@code qualified}, {@code (j.u.Date, int[])}, each class as
     * this rendering names it.
     */
    private StringBuilder appendParameters(StringBuilder out, List<String> types, boolean qualified) {
        out.append('(');
        for (int i = 0; i < types.size(); i++) {
            String type = types.get(i);
            if (i > 0) {
                out.append(", ");
            }
            String klass = qualified ? classOf(type) : null;
            if (klass != null) {
                out.append(className(klass)).append(type, klass.length(), type.length());
            } else {
                out.append(type, type.lastIndexOf('.') + 1, type.length());
            }
        }
        return out.append(')');
    }

    private static final Set<String> PRIMITIVES = Set.of("boolean", "byte", "char", "short", "int", "long", "float", "double", "void");

    /** The class a Java type names ({@code java.util.Date} for {@code java.util.Date[][]}); null for a primitive. */
    private static String classOf(String type) {
        int bracket = type.indexOf('[');
        String element = bracket < 0 ? type : type.substring(0, bracket);
        return PRIMITIVES.contains(element) ? null : element;
    }

    /** The parameter types of {@code name(descriptor)}, as Java writes them ({@code java.lang.String[]}, {@code int}). */
    static List<String> parameters(String member) {
        int open = member.indexOf('(');
        int close = member.indexOf(')');
        List<String> types = new ArrayList<>();
        if (open < 0 || close < open) {
            return types;
        }
        int i = open + 1;
        while (i < close) {
            int dimensions = 0;
            while (member.charAt(i) == '[') {
                dimensions++;
                i++;
            }
            String type;
            char kind = member.charAt(i);
            if (kind == 'L') {
                int end = member.indexOf(';', i);
                type = member.substring(i + 1, end).replace('/', '.');
                i = end + 1;
            } else {
                type = switch (kind) {
                    case 'Z' -> "boolean";
                    case 'B' -> "byte";
                    case 'C' -> "char";
                    case 'S' -> "short";
                    case 'I' -> "int";
                    case 'J' -> "long";
                    case 'F' -> "float";
                    case 'D' -> "double";
                    default -> throw new IllegalArgumentException("Not a field descriptor in " + member);
                };
                i++;
            }
            types.add(type + "[]".repeat(dimensions));
        }
        return types;
    }

    /**
     * Each name with its package segments abbreviated to their first letter, written out from the one closest to the
     * class name wherever two names would otherwise print alike.
     */
    static Map<String, String> abbreviate(Collection<String> classNames) {
        Set<String> all = new TreeSet<>(classNames);
        Map<String, Integer> expanded = new HashMap<>();
        all.forEach(name -> expanded.put(name, 0));
        boolean changed = true;
        while (changed) {
            changed = false;
            Map<String, List<String>> byShort = new HashMap<>();
            for (String name : all) {
                byShort.computeIfAbsent(shortName(name, expanded.get(name)), key -> new ArrayList<>()).add(name);
            }
            for (List<String> alike : byShort.values()) {
                if (alike.size() < 2) {
                    continue;
                }
                for (String name : alike) {
                    int segments = name.split("\\.", -1).length - 1;
                    if (expanded.get(name) < segments) {
                        expanded.merge(name, 1, Integer::sum);
                        changed = true;
                    }
                }
            }
        }
        Map<String, String> out = new HashMap<>();
        all.forEach(name -> out.put(name, shortName(name, expanded.get(name))));
        return out;
    }

    /** {@code name} with all but its last {@code expanded} package segments abbreviated. */
    private static String shortName(String name, int expanded) {
        String[] parts = name.split("\\.", -1);
        int packages = parts.length - 1;
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < packages; i++) {
            String segment = parts[i];
            out.append(i >= packages - expanded || segment.isEmpty() ? segment : segment.substring(0, 1)).append('.');
        }
        return out.append(parts[packages]).toString();
    }
}
