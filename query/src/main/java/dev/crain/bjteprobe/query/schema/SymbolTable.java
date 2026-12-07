package dev.crain.bjteprobe.query.schema;

import dev.crain.bjteprobe.core.Candidate;
import dev.crain.bjteprobe.core.Component;
import dev.crain.bjteprobe.core.Symbol.TypeSym;
import dev.crain.bjteprobe.core.VersionRange;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;

/**
 * How text names type symbols ({@code @RestController}):
 *
 * <ul>
 *   <li>by simple name, when one symbol has it, or when an import picks one;</li>
 *   <li>by symbol id ({@code web.bind.annotation.RestController}), always;</li>
 *   <li>a dotted name that is no symbol id is a literal binary class name, for the application's own types. It is
 *       matched as written, with no version awareness.</li>
 * </ul>
 *
 * A simple name two symbols share is ambiguous, and an error, until an import settles it.
 */
public final class SymbolTable {
    /** The component a literal name's one spelling belongs to: the scanned application, at any version. */
    public static final Component LITERAL = new Component("application");

    private final Map<String, TypeSym> byId = new TreeMap<>();
    private final Map<String, List<TypeSym>> bySimpleName = new TreeMap<>();

    SymbolTable(Collection<TypeSym> symbols) {
        for (TypeSym symbol : symbols) {
            TypeSym previous = byId.putIfAbsent(symbol.id(), symbol);
            if (previous != null && !previous.equals(symbol)) {
                throw new IllegalStateException("Two type symbols have the id " + symbol.id());
            }
            if (previous == null) {
                bySimpleName.computeIfAbsent(simpleName(symbol.id()), name -> new ArrayList<>()).add(symbol);
            }
        }
        bySimpleName.values().forEach(list -> list.sort(Comparator.comparing(TypeSym::id)));
    }

    /** The result of looking up a name. */
    public sealed interface Lookup permits Found, Ambiguous, Missing {
    }

    /**
     * The name names one symbol.
     *
     * @param literal true for a literal binary name, which no symbol of the vocabulary has
     */
    public record Found(TypeSym symbol, boolean literal) implements Lookup {
    }

    /** A simple name that names several symbols, {@code candidates}, where the lookup sees it. */
    public record Ambiguous(List<TypeSym> candidates) implements Lookup {
    }

    /** A simple name no symbol has. */
    public record Missing() implements Lookup {
    }

    /**
     * Looks {@code written} up: by simple name ({@code imported} first, then every symbol), by id, or as a literal
     * binary name.
     *
     * @param imported simple name to the symbols imports made visible by it
     */
    public Lookup lookup(String written, Map<String, List<TypeSym>> imported) {
        if (written.indexOf('.') < 0) {
            List<TypeSym> candidates = imported.getOrDefault(written, bySimpleName.getOrDefault(written, List.of()));
            return switch (candidates.size()) {
                case 0 -> new Missing();
                case 1 -> new Found(candidates.getFirst(), false);
                default -> new Ambiguous(candidates);
            };
        }
        TypeSym symbol = byId.get(written);
        return symbol != null ? new Found(symbol, false) : new Found(literal(written), true);
    }

    public Optional<TypeSym> byId(String id) {
        return Optional.ofNullable(byId.get(id));
    }

    /** Symbols directly in {@code prefix} (ids {@code prefix.Name}), for {@code import prefix.*}. */
    public List<TypeSym> inPackage(String prefix) {
        return byId.values().stream()
                .filter(symbol -> symbol.id().startsWith(prefix + ".") && symbol.id().indexOf('.', prefix.length() + 1) < 0)
                .toList();
    }

    /** Every symbol with this simple name, by id. */
    public List<TypeSym> withSimpleName(String simpleName) {
        return bySimpleName.getOrDefault(simpleName, List.of());
    }

    /**
     * The shortest text that names {@code symbol} with no imports: its simple name when no other symbol shares it,
     * else its id. A literal is written as its binary name.
     */
    public String shortestName(TypeSym symbol) {
        if (!symbol.equals(byId.get(symbol.id()))) {
            return symbol.id();
        }
        String simple = simpleName(symbol.id());
        return withSimpleName(simple).size() == 1 ? simple : symbol.id();
    }

    /** A symbol for a class the vocabulary doesn't know, with its binary name as both id and only spelling. */
    public static TypeSym literal(String binaryName) {
        return new TypeSym(binaryName, List.of(new Candidate(binaryName, LITERAL, VersionRange.ALL)));
    }

    /** The last segment of a symbol id, after any {@code $}: {@code WebClient$Builder} → {@code Builder}. */
    public static String simpleName(String id) {
        String last = id.substring(id.lastIndexOf('.') + 1);
        return last.substring(last.lastIndexOf('$') + 1);
    }
}
