package dev.crain.bjteprobe.spring.environment;

import dev.crain.bjteprobe.core.Assumption;
import dev.crain.bjteprobe.core.Evidence;
import dev.crain.bjteprobe.core.Fact;
import dev.crain.bjteprobe.core.Location;
import dev.crain.bjteprobe.core.Tri;
import dev.crain.bjteprobe.query.schema.FactAccess;
import dev.crain.bjteprobe.spring.environment.ConfigAssumptions.ActiveProfiles;
import dev.crain.bjteprobe.spring.environment.ConfigAssumptions.ConfigClosed;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * The application's configuration as a statement's assumptions let it be known. The files decide what they say;
 * what they leave unsaid is the runtime's:
 *
 * <ul>
 *   <li>Active profiles: those {@code profiles(...)} names; else those the files activate
 *       ({@code spring.profiles.active} or {@code .include}, as {@link FileProfiles} reads them); else, under
 *       {@code config closed}, {@code default}.
 *       Otherwise the runtime decides them (deployments usually do), and anything a profile-specific document sets
 *       is UNKNOWN.</li>
 *   <li>A property the files don't set is UNKNOWN, unless {@code config closed} says it is missing.</li>
 *   <li>A default written in the code decides a key the files don't set: {@code ${app.x:5}} is {@code 5}, and
 *       {@link #valueOrDefault} lets {@code matchIfMissing} decide. The runtime could set the key, as it could
 *       override any value in the files; that isn't surfaced. The evidence says the default was used.</li>
 *   <li>A property the files set is settled by them, once the profiles that could change it are settled.</li>
 *   <li>A circular placeholder is UNKNOWN: Spring refuses it, and the runtime could break the cycle.</li>
 * </ul>
 *
 * Every answer lists the assumptions it relied on: {@code profiles(...)} or {@code config closed} when they settled
 * it, nothing when the files alone did.
 *
 * <p>Placeholders are read with the scanned Framework's rules ({@code placeholderSyntax}). When the version is
 * unknown, each possible rule set is tried, and a value they disagree on is UNKNOWN with each reading as evidence.
 */
public final class ConfigView {
    private static final Object VIEWS = new Object();

    private final List<ConfigDocument> documents;
    private final Optional<ActiveProfiles> assumed;
    private final boolean closed;
    private final Environment environment;
    /** The profiles the files activate, whether or not the statement assumes others. */
    private final FileProfiles files;
    /** Each placeholder syntax the version context allows, when more than one does; the first is {@link #environment}'s. */
    private final List<Reading> readings;

    /** One way of reading placeholders, and what it requires of the platform. */
    private record Reading(Environment environment, String requires) {
    }

    /** Each profile expression reading the version context allows; the first is the one documents are applied with. */
    private final List<Fact<ProfileExpressionSyntax>> expressionReadings;

    private ConfigView(List<ConfigDocument> documents, List<Fact<PlaceholderSyntax>> syntaxes,
            List<Fact<ProfileExpressionSyntax>> expressionSyntaxes, Optional<ActiveProfiles> assumed, boolean closed) {
        this.documents = documents;
        this.assumed = assumed;
        this.closed = closed;
        List<Fact<PlaceholderSyntax>> possible = syntaxes.stream().filter(syntax -> syntax.truth() != Tri.FALSE).toList();
        Optional<Fact<PlaceholderSyntax>> decided = possible.stream().filter(syntax -> syntax.truth() == Tri.TRUE).findFirst();
        PlaceholderSyntax primary = decided.or(() -> possible.stream().findFirst()).map(Fact::value).orElse(PlaceholderSyntax.LATEST);
        List<Fact<ProfileExpressionSyntax>> readable = expressionSyntaxes.stream().filter(syntax -> syntax.truth() != Tri.FALSE).toList();
        Optional<Fact<ProfileExpressionSyntax>> expressionDecided = readable.stream().filter(syntax -> syntax.truth() == Tri.TRUE).findFirst();
        this.expressionReadings = expressionDecided.map(List::of).orElse(readable.isEmpty()
                ? List.of(Fact.of(ProfileExpressionSyntax.LATEST)) : readable);
        this.environment = Environment.of(documents, assumed.map(ActiveProfiles::profiles).orElse(List.of()), primary,
                expressionReadings.getFirst().value());
        this.files = (assumed.isEmpty() ? environment
                : Environment.of(documents, List.of(), primary, expressionReadings.getFirst().value())).fileProfiles();
        this.readings = decided.isPresent() || possible.size() < 2 ? List.of() : possible.stream()
                .map(syntax -> new Reading(environment.withSyntax(syntax.value()),
                        syntax.assumptions().stream().map(Assumption::render).collect(Collectors.joining(" and "))))
                .toList();
    }

    /** The view for {@code assumptions}, built once per scan, version context and assumptions. */
    public static ConfigView of(FactAccess facts, Collection<? extends Assumption> assumptions) {
        Optional<ActiveProfiles> assumed = assumptions.stream().filter(ActiveProfiles.class::isInstance).map(ActiveProfiles.class::cast).findFirst();
        boolean closed = assumptions.stream().anyMatch(ConfigClosed.class::isInstance);
        Map<List<Object>, ConfigView> views = facts.memo(VIEWS, HashMap::new);
        List<Object> key = List.of(assumed, closed);
        synchronized (views) {
            ConfigView known = views.get(key);
            if (known != null) {
                return known;
            }
        }
        // Read the relations outside the map: extracting them must not happen inside a map update.
        List<ConfigDocument> documents = facts.rows(ConfigFacts.CONFIG_DOCUMENT).stream().map(Fact::value).toList();
        ConfigView view = new ConfigView(documents, facts.rows(ConfigFacts.PLACEHOLDER_SYNTAX), facts.rows(ConfigFacts.PROFILE_EXPRESSION_SYNTAX),
                assumed, closed);
        synchronized (views) {
            return views.computeIfAbsent(key, ignored -> view);
        }
    }

    public Environment environment() {
        return environment;
    }

    public List<String> activeProfiles() {
        return environment.activeProfiles();
    }

    /**
     * Whether the active profiles are known: assumed, set by the files, or {@code default} under {@code config closed}.
     * A placeholder in the files' profile keys that only the runtime could fill leaves them unknown, even under
     * {@code config closed}.
     */
    public boolean profilesDecided() {
        return assumed.isPresent() || files.unresolved().isEmpty() && (files.set() || closed);
    }

    /** What deciding the profiles relied on. */
    private List<Assumption> profileBasis() {
        if (assumed.isPresent()) {
            return List.of(assumed.get());
        }
        return files.set() ? List.of() : List.of(new ConfigClosed());
    }

    /**
     * {@code key}'s value with placeholders resolved: present and TRUE when the files decide it; empty and TRUE when
     * {@code config closed} says it is missing; UNKNOWN when the runtime decides it, with the value the files give
     * under their own profiles, or {@link Fact#undetermined() none} when they give none (an unset key, a cycle).
     */
    public Fact<Optional<String>> value(String key) {
        return value(key, false);
    }

    /**
     * {@code key}'s value as {@link #value} decides it, for a reader with a default written in the code
     * ({@code @ConditionalOnProperty}'s {@code matchIfMissing}): a key the files don't set is missing (empty and
     * TRUE) without {@code config closed}, since that default decides it. A key a profile-specific document sets
     * still waits for the profiles.
     */
    public Fact<Optional<String>> valueOrDefault(String key) {
        return value(key, true);
    }

    private Fact<Optional<String>> value(String key, boolean hasDefault) {
        Optional<Environment.Resolution> resolution = environment.get(key);
        List<String> consulted = resolution.map(Environment.Resolution::consulted).orElse(List.of(PropertyKey.canonical(key)));
        boolean sensitive = profileSensitive(consulted);
        Fact<Optional<String>> result;
        if (sensitive && !profilesDecided()) {
            Fact<Optional<String>> files = Fact.of(resolution.map(Environment.Resolution::value));
            result = (resolution.isEmpty() || resolution.get().complete() ? files.withTruth(Tri.UNKNOWN) : files.<Optional<String>>undetermined())
                    .because(new Evidence(profileDependence(key, consulted), at(key)));
        } else if (propertySourceDependence(key, consulted).isPresent()) {
            Fact<Optional<String>> files = Fact.of(resolution.map(Environment.Resolution::value));
            result = (resolution.isEmpty() || resolution.get().complete() ? files.withTruth(Tri.UNKNOWN) : files.<Optional<String>>undetermined())
                    .because(new Evidence(propertySourceDependence(key, consulted).get(), at(key)));
        } else if (platformDependence(key, consulted).isPresent()) {
            Fact<Optional<String>> files = Fact.of(resolution.map(Environment.Resolution::value));
            result = (resolution.isEmpty() || resolution.get().complete() ? files.withTruth(Tri.UNKNOWN) : files.<Optional<String>>undetermined())
                    .because(new Evidence(platformDependence(key, consulted).get(), at(key)));
        } else {
            List<Assumption> basis = new ArrayList<>(sensitive ? profileBasis() : List.of());
            basis.addAll(platformBasis(consulted));
            if (resolution.isEmpty()) {
                if (closed || hasDefault) {
                    List<Assumption> relied = new ArrayList<>(basis);
                    if (!hasDefault) {
                        relied.add(new ConfigClosed());
                    }
                    return Fact.<Optional<String>>of(Optional.empty()).assuming(relied);
                }
                return Fact.<Optional<String>>of(Optional.empty()).<Optional<String>>undetermined()
                        .because(new Evidence(key + " is not set in the config files, so the runtime decides it", Location.NOWHERE)).assuming(basis);
            }
            Environment.Resolution resolved = resolution.get();
            if (!resolved.cycles().isEmpty()) {
                result = Fact.of(resolution.map(Environment.Resolution::value)).<Optional<String>>undetermined()
                        .because(new Evidence(circular(key, resolved), at(key))).assuming(basis);
            } else if (!resolved.complete()) {
                result = Fact.of(resolution.map(Environment.Resolution::value)).<Optional<String>>undetermined()
                        .because(new Evidence(key + " depends on " + resolved.unresolved(), at(key))).assuming(basis);
            } else {
                result = defaulted(Fact.of(resolution.map(Environment.Resolution::value)).assuming(basis), key, resolved, at(key));
            }
        }
        return byVersion(result, key, at(key), reading -> reading.get(key).map(Environment.Resolution::value).orElse(null));
    }

    /** {@code fact}, saying which keys the files don't set, so that the default written in the code settled them. */
    private static <T> Fact<T> defaulted(Fact<T> fact, String subject, Environment.Resolution resolution, Location at) {
        List<String> keys = resolution.defaulted();
        if (keys.isEmpty()) {
            return fact;
        }
        return fact.because(new Evidence(subject + " uses the default for " + String.join(", ", keys) + ", which the config files don't set",
                at));
    }

    /**
     * {@code text} with its {@code ${...}} placeholders resolved: TRUE when the files decide every one of them. When
     * a placeholder is left that nothing resolves, or a cycle, there is {@link Fact#undetermined() no value}.
     */
    public Fact<String> resolve(String text) {
        return resolve(text, Location.NOWHERE);
    }

    /**
     * {@link #resolve(String)} for text written at {@code at} (an {@code @Value}, a condition), which the evidence
     * cites.
     */
    public Fact<String> resolve(String text, Location at) {
        Environment.Resolution resolution = environment.resolve(text);
        boolean sensitive = profileSensitive(resolution.consulted());
        Fact<String> result;
        if (sensitive && !profilesDecided()) {
            Fact<String> files = Fact.of(resolution.value());
            result = (resolution.complete() ? files.withTruth(Tri.UNKNOWN) : files.<String>undetermined())
                    .because(new Evidence(profileDependence(text, resolution.consulted()), at));
        } else if (propertySourceDependence(text, resolution.consulted()).isPresent()) {
            Fact<String> files = Fact.of(resolution.value());
            result = (resolution.complete() ? files.withTruth(Tri.UNKNOWN) : files.<String>undetermined())
                    .because(new Evidence(propertySourceDependence(text, resolution.consulted()).get(), at));
        } else if (platformDependence(text, resolution.consulted()).isPresent()) {
            Fact<String> files = Fact.of(resolution.value());
            result = (resolution.complete() ? files.withTruth(Tri.UNKNOWN) : files.<String>undetermined())
                    .because(new Evidence(platformDependence(text, resolution.consulted()).get(), at));
        } else {
            List<Assumption> basis = new ArrayList<>(sensitive ? profileBasis() : List.of());
            basis.addAll(platformBasis(resolution.consulted()));
            if (!resolution.cycles().isEmpty()) {
                result = Fact.of(resolution.value()).<String>undetermined().because(new Evidence(circular(text, resolution), at))
                        .assuming(basis);
            } else if (!resolution.complete()) {
                result = Fact.of(resolution.value()).<String>undetermined()
                        .because(new Evidence(text + " depends on " + resolution.unresolved() + ", which the config files don't set", at))
                        .assuming(basis);
            } else {
                result = defaulted(Fact.of(resolution.value()).assuming(basis), text, resolution, at);
            }
        }
        return byVersion(result, text, at, reading -> reading.resolve(text).value());
    }

    /** Why {@code subject} is UNKNOWN when its placeholders refer to themselves. */
    private static String circular(String subject, Environment.Resolution resolution) {
        return subject + " has a circular placeholder reference (" + String.join("; ", resolution.cycles())
                + "), which Spring refuses, so the runtime would have to set one of those keys";
    }

    /**
     * {@code fact}, or UNKNOWN when the version context allows several placeholder syntaxes and they read
     * {@code subject} differently; the evidence gives each reading and the versions it needs.
     */
    private <T> Fact<T> byVersion(Fact<T> fact, String subject, Location at, Function<Environment, String> read) {
        if (readings.size() < 2) {
            return fact;
        }
        List<String> values = readings.stream().map(reading -> read.apply(reading.environment())).toList();
        if (values.stream().distinct().count() < 2) {
            return fact;
        }
        List<String> each = new ArrayList<>();
        for (int i = 0; i < readings.size(); i++) {
            each.add((values.get(i) == null ? "unset" : '"' + values.get(i) + '"') + " under " + readings.get(i).requires());
        }
        return fact.withTruth(Tri.UNKNOWN).because(new Evidence(subject + " reads differently with each version's placeholder rules: "
                + String.join("; ", each), at));
    }

    /** Whether any of {@code expressions} matches the active profiles: {@code @Profile}'s question. */
    public Fact<Tri> profilesMatch(List<String> expressions, String written, Location at) {
        if (!profilesDecided()) {
            if (!files.unresolved().isEmpty()) {
                Fact<Tri> unknown = Fact.of(Tri.UNKNOWN, new Evidence(written + ": the active profiles depend on a placeholder", at));
                for (Evidence why : files.unresolved()) {
                    unknown = unknown.because(why);
                }
                return unknown;
            }
            return Fact.of(Tri.UNKNOWN, new Evidence(written + ": the config files activate no profiles, so the runtime decides which are active", at));
        }
        // Each reading the version context allows; where they disagree, the answer is the version's to decide.
        List<String> outcomes = new ArrayList<>();
        for (Fact<ProfileExpressionSyntax> reading : expressionReadings) {
            try {
                outcomes.add(ProfileExpression.anyMatches(expressions, Set.copyOf(activeProfiles()), reading.value()) ? "matches" : "doesn't match");
            } catch (IllegalArgumentException malformed) {
                outcomes.add(malformed.getMessage());
            }
        }
        if (outcomes.stream().distinct().count() > 1) {
            Fact<Tri> unknown = Fact.of(Tri.UNKNOWN, new Evidence(written + " reads differently with each version's profile expression rules",
                    at));
            for (int i = 0; i < outcomes.size(); i++) {
                String requires = expressionReadings.get(i).assumptions().stream().map(Assumption::render).collect(Collectors.joining(" and "));
                unknown = unknown.because(new Evidence(expressionReadings.get(i).value() + " (" + requires + "): " + outcomes.get(i), at));
            }
            return unknown;
        }
        String outcome = outcomes.getFirst();
        if (!outcome.equals("matches") && !outcome.equals("doesn't match")) {
            return Fact.of(Tri.UNKNOWN, new Evidence(written + ": " + outcome, at));
        }
        boolean matches = outcome.equals("matches");
        Fact<Tri> result = Fact.of(Tri.of(matches), new Evidence(written + (matches ? " matches" : " doesn't match") + " active profiles "
                + activeProfiles(), at)).assuming(profileBasis());
        if (assumed.isEmpty()) {
            for (Evidence why : files.defaulted()) {
                result = result.because(why);
            }
        }
        return result;
    }

    /** Whether {@code property} is the entry that wins for its key under the active profiles. */
    public Fact<Tri> effective(Property property) {
        boolean sensitive = profileSensitive(List.of(property.canonicalKey()));
        if (sensitive && !profilesDecided()) {
            return Fact.of(Tri.UNKNOWN, new Evidence("Which value of " + property.key() + " wins depends on the active profiles, which the runtime decides",
                    property.source()));
        }
        if (property.document().propertySource().isPresent()) {
            PropertyEntry winner = environment.all().get(property.canonicalKey());
            if (winner != null && winner.at().equals(property.source())) {
                return Fact.of(Tri.UNKNOWN, new Evidence("This value of " + property.key() + " wins if Spring processes "
                        + property.document().propertySource().get() + ", whose @PropertySource names " + property.document().file(),
                        property.source()));
            }
        }
        Optional<String> platform = platformDependence(property.key(), List.of(property.canonicalKey()));
        if (platform.isPresent()) {
            return Fact.of(Tri.UNKNOWN, new Evidence("Which value of " + property.key() + " wins depends on the cloud platform the application"
                    + " runs on", property.source()));
        }
        PropertyEntry winner = environment.all().get(property.canonicalKey());
        boolean wins = winner != null && winner.at().equals(property.source());
        List<Assumption> basis = new ArrayList<>(sensitive ? profileBasis() : List.of());
        basis.addAll(platformBasis(List.of(property.canonicalKey())));
        return Fact.of(Tri.of(wins)).assuming(basis);
    }

    /**
     * Why {@code subject} is UNKNOWN when a key it reads takes its value from a {@code @PropertySource} file: Spring
     * reads that file only once it processes the class that names it, which the config files don't decide. Empty
     * when no key does.
     */
    private Optional<String> propertySourceDependence(String subject, Collection<String> consulted) {
        List<String> owners = new ArrayList<>();
        for (String canonical : consulted) {
            PropertyEntry winner = environment.all().get(canonical);
            if (winner == null) {
                continue;
            }
            environment.applied().stream()
                    .filter(document -> document.propertySource().isPresent() && document.entries().get(canonical) == winner)
                    .findFirst()
                    .ifPresent(document -> owners.add(winner.key() + " from " + document.file() + " (@PropertySource on "
                            + document.propertySource().get() + ")"));
        }
        if (owners.isEmpty()) {
            return Optional.empty();
        }
        return Optional.of(subject + " reads " + String.join(", ", owners) + ", which Spring adds only once it processes that class;"
                + " the config files don't set it");
    }

    /** Whether the cloud platform is known: the files name it, or under {@code config closed} none is active. */
    private boolean platformDecided() {
        return closed || environment.cloudPlatform().isPresent();
    }

    /** What deciding the platform relied on. */
    private List<Assumption> platformBasis() {
        return environment.cloudPlatform().isPresent() ? List.of() : List.of(new ConfigClosed());
    }

    /** The keys among {@code canonicalKeys} that a document activated on a cloud platform sets, with that platform. */
    private List<String> platformKeys(Collection<String> canonicalKeys) {
        List<String> keys = new ArrayList<>();
        for (String canonical : canonicalKeys) {
            documents.stream()
                    .filter(document -> document.cloudPlatform().isPresent() && document.rejected() != Tri.TRUE)
                    .filter(document -> document.entries().containsKey(canonical))
                    .findFirst()
                    .ifPresent(document -> keys.add(document.entries().get(canonical).key()));
        }
        return keys;
    }

    /** Why {@code subject} is UNKNOWN while the cloud platform is the runtime's: empty when it isn't. */
    private Optional<String> platformDependence(String subject, Collection<String> consulted) {
        List<String> keys = platformKeys(consulted);
        if (keys.isEmpty() || platformDecided()) {
            return Optional.empty();
        }
        String which = keys.size() == 1 && PropertyKey.canonical(keys.getFirst()).equals(PropertyKey.canonical(subject))
                ? subject + " is set"
                : subject + " reads " + String.join(", ", keys) + ", which " + (keys.size() == 1 ? "is" : "are") + " set";
        return Optional.of(which + " by a document activated on a cloud platform (spring.config.activate.on-cloud-platform), and the"
                + " platform the application runs on decides whether it applies");
    }

    /** The assumptions deciding the platform relied on, where {@code consulted} reads a key a platform's document sets. */
    private List<Assumption> platformBasis(Collection<String> consulted) {
        return platformKeys(consulted).isEmpty() ? List.of() : platformBasis();
    }

    /** Whether a document that applies only under some profiles sets any of these keys, so profiles could change them. */
    private boolean profileSensitive(Collection<String> canonicalKeys) {
        return !sensitiveKeys(canonicalKeys).isEmpty();
    }

    /** The keys among {@code canonicalKeys} that a profile-specific document sets, as that document writes them. */
    private List<String> sensitiveKeys(Collection<String> canonicalKeys) {
        List<String> keys = new ArrayList<>();
        for (String canonical : canonicalKeys) {
            documents.stream()
                    .filter(document -> document.profileSpecific() && document.rejected() != Tri.TRUE)
                    .map(document -> document.entries().get(canonical))
                    .filter(Objects::nonNull)
                    .findFirst()
                    .ifPresent(entry -> keys.add(entry.key()));
        }
        return keys;
    }

    /** Why {@code subject} is UNKNOWN while the runtime chooses the profiles. */
    private String profileDependence(String subject, Collection<String> consulted) {
        List<String> keys = sensitiveKeys(consulted);
        String which = keys.size() == 1 && PropertyKey.canonical(keys.getFirst()).equals(PropertyKey.canonical(subject))
                ? subject + " is set"
                : subject + " reads " + String.join(", ", keys) + ", which " + (keys.size() == 1 ? "is" : "are") + " set";
        return which + " by a profile-specific document, and the runtime decides which profiles are active";
    }

    private Location at(String key) {
        return environment.entry(key).map(PropertyEntry::at).orElse(Location.NOWHERE);
    }
}
