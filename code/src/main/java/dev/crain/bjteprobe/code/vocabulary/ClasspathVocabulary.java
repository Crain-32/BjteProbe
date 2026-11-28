package dev.crain.bjteprobe.code.vocabulary;

import dev.crain.bjteprobe.code.CodeIndex;
import dev.crain.bjteprobe.code.JvmType;
import dev.crain.bjteprobe.code.MethodInfo;
import dev.crain.bjteprobe.code.TypeInfo;
import dev.crain.bjteprobe.code.TypeName;
import dev.crain.bjteprobe.core.Candidate;
import dev.crain.bjteprobe.core.Diagnostic;
import dev.crain.bjteprobe.core.Location;
import dev.crain.bjteprobe.core.Platform;
import dev.crain.bjteprobe.core.Resolved;
import dev.crain.bjteprobe.core.Symbol;
import dev.crain.bjteprobe.core.Tri;
import dev.crain.bjteprobe.core.Vocabulary;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeSet;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Resolves symbols against a scanned classpath.
 *
 * <ul>
 *   <li>Types and methods: the candidates that are there. When the classpath is incomplete and none is known to be
 *       there, the candidates whose expected range contains the detected version are predicted.</li>
 *   <li>Properties and resources: by version alone, since what a service may write isn't on its classpath.</li>
 * </ul>
 */
public final class ClasspathVocabulary implements Vocabulary {
    private final Platform platform;
    private final CodeIndex index;
    private final Map<Symbol, Resolved> cache = new ConcurrentHashMap<>();

    public ClasspathVocabulary(Platform platform, CodeIndex index) {
        this.platform = platform;
        this.index = index;
    }

    @Override
    public Resolved resolve(Symbol symbol) {
        // Not computeIfAbsent: resolving a method resolves its owner, which would update the map recursively.
        Resolved cached = cache.get(symbol);
        if (cached != null) {
            return cached;
        }
        Resolved computed = compute(symbol);
        Resolved raced = cache.putIfAbsent(symbol, computed);
        return raced != null ? raced : computed;
    }

    private Resolved compute(Symbol symbol) {
        return switch (symbol) {
            case Symbol.TypeSym type -> byPresence(type, candidate -> typePresent(candidate.name()));
            case Symbol.MethodSym method -> {
                Resolved owner = resolve(method.owner());
                if (owner.how() == Resolved.How.ABSENT) {
                    yield new Resolved(symbol, new TreeSet<>(), Resolved.How.ABSENT, List.of());
                }
                yield byPresence(method, candidate -> methodPresent(owner, candidate.name()));
            }
            case Symbol.PropertySym property -> byVersion(property);
            case Symbol.ResourceSym resource -> byVersion(resource);
        };
    }

    private interface Presence {
        Tri of(Candidate candidate);
    }

    private Resolved byPresence(Symbol symbol, Presence presence) {
        TreeSet<String> present = new TreeSet<>();
        List<Candidate> unknown = new ArrayList<>();
        for (Candidate candidate : symbol.candidates()) {
            switch (presence.of(candidate)) {
                case TRUE -> present.add(candidate.name());
                case UNKNOWN -> unknown.add(candidate);
                case FALSE -> {
                }
            }
        }
        if (!present.isEmpty()) {
            return new Resolved(symbol, present, Resolved.How.PRESENT, List.of());
        }
        if (unknown.isEmpty()) {
            return new Resolved(symbol, present, Resolved.How.ABSENT, List.of());
        }
        return predict(symbol, unknown);
    }

    private Resolved byVersion(Symbol symbol) {
        return predict(symbol, symbol.candidates());
    }

    private Resolved predict(Symbol symbol, List<Candidate> candidates) {
        TreeSet<String> predicted = new TreeSet<>();
        TreeSet<String> possible = new TreeSet<>();
        for (Candidate candidate : candidates) {
            Tri in = platform.in(candidate.component(), candidate.expected());
            if (in.isTrue()) {
                predicted.add(candidate.name());
            } else if (in == Tri.UNKNOWN) {
                possible.add(candidate.name());
            }
        }
        if (!predicted.isEmpty()) {
            return new Resolved(symbol, predicted, Resolved.How.PREDICTED, List.of());
        }
        if (!possible.isEmpty()) {
            return new Resolved(symbol, possible, Resolved.How.ALL_CANDIDATES, List.of(Diagnostic.info("UNVERIFIED_VERSION",
                    "Can't tell which of " + possible + " applies to " + symbol.id() + ": the versions involved are unknown",
                    Location.NOWHERE)));
        }
        return new Resolved(symbol, predicted, Resolved.How.ABSENT, List.of());
    }

    private Tri typePresent(String binaryName) {
        if (index.type(TypeName.of(binaryName)).isPresent()) {
            return Tri.TRUE;
        }
        return platform.classPresent(binaryName);
    }

    /** A method with the candidate's name (and parameters, if given) on a resolved owner or one of its supertypes. */
    private Tri methodPresent(Resolved owner, String candidate) {
        int paren = candidate.indexOf('(');
        String name = paren < 0 ? candidate : candidate.substring(0, paren);
        Optional<List<String>> parameters = paren < 0
                ? Optional.empty()
                : Optional.of(parameterList(candidate.substring(paren + 1, candidate.length() - 1)));
        boolean ownerMissing = false;
        for (String ownerName : owner.names()) {
            TypeName ownerType = TypeName.of(ownerName);
            if (index.type(ownerType).isEmpty()) {
                ownerMissing = true;
                continue;
            }
            List<TypeName> types = new ArrayList<>();
            types.add(ownerType);
            types.addAll(index.hierarchy().supertypes(ownerType));
            for (TypeName type : types) {
                Optional<TypeInfo> info = index.type(type);
                if (info.isPresent() && info.get().methods(name).stream().anyMatch(method -> parametersMatch(method, parameters))) {
                    return Tri.TRUE;
                }
            }
        }
        if (ownerMissing || !platform.librariesComplete()) {
            return Tri.UNKNOWN;
        }
        return Tri.FALSE;
    }

    private static List<String> parameterList(String text) {
        if (text.isBlank()) {
            return List.of();
        }
        return List.of(text.split("\\s*,\\s*"));
    }

    private static boolean parametersMatch(MethodInfo method, Optional<List<String>> parameters) {
        if (parameters.isEmpty()) {
            return true;
        }
        List<String> actual = method.params().stream().map(param -> param.type()).map(JvmType::render).toList();
        return actual.equals(parameters.get());
    }
}
