package dev.crain.bjteprobe.spring.environment;

import dev.crain.bjteprobe.core.Assumption;
import dev.crain.bjteprobe.query.dsl.Assumed;
import dev.crain.bjteprobe.query.schema.AssumptionDef;
import dev.crain.bjteprobe.query.schema.Prim;
import dev.crain.bjteprobe.query.schema.Schema;
import dev.crain.bjteprobe.query.schema.FunctionContext;
import dev.crain.bjteprobe.spring.autoconfig.AutoConfigFacts;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

/** What a query may assume about how the application is configured when it runs. */
public final class ConfigAssumptions {
    /** {@code profiles("prod", "eu")}: exactly these profiles are active, whatever the files or the runtime say. */
    public record ActiveProfiles(List<String> profiles) implements Assumption {
        public ActiveProfiles {
            profiles = List.copyOf(profiles);
        }

        @Override
        public String render() {
            return profiles.stream().map(profile -> '"' + profile + '"').collect(Collectors.joining(", ", "profiles(", ")"));
        }
    }

    /**
     * {@code config closed}: the scanned configuration files are the whole configuration. Nothing at runtime
     * (environment variables, command-line arguments, a config server) sets or overrides a property, including
     * {@code spring.profiles.active}.
     */
    public record ConfigClosed() implements Assumption {
        @Override
        public String render() {
            return "config closed";
        }
    }

    /**
     * {@code autoconfigured("TransactionAutoConfiguration")} or {@code notAutoconfigured(..)}: Boot applies these
     * auto-configurations when the application runs, or doesn't, whatever the scanned classpath has (an application
     * may be deployed with no {@code TransactionAutoConfiguration} in its jar). Applied: in the deployment, and its
     * conditions hold, its nested configurations' included, so what it configures is in effect
     * ({@code TransactionAutoConfiguration}'s {@code EnableTransactionManagementConfiguration}, which also needs a
     * {@code TransactionManager} bean). Not applied: not in it, excluded, or its conditions fail. A name is a class's
     * simple or binary name. What reads an auto-configuration follows from it: the advice and proxies it enables, the
     * application's own auto-configurations' beans, and {@code @ConditionalOnClass} on it. With neither, what rests on
     * it is read from the scanned classpath alone.
     *
     * <p><b>The intent key is one per class</b> ({@link #key(String)}). The class's simple and binary names are one
     * key: the simple name. So the checker splits {@code autoconfigured("A", "B")} into one intent per class
     * ({@link #INTENTS}), and a nested block's or a statement's own assumption about a class replaces the one around
     * it, however it is spelt and whatever else either names. A class is named once per assumption, by either name.
     *
     * @param classes the auto-configurations named, as written
     * @param applied whether they are applied ({@code autoconfigured}) or not ({@code notAutoconfigured})
     */
    public record Autoconfigured(List<String> classes, boolean applied) implements Assumption {
        public Autoconfigured {
            classes = List.copyOf(classes);
            if (classes.stream().anyMatch(name -> name.isBlank() || name.strip().length() != name.length())) {
                throw new IllegalArgumentException("An auto-configuration is named by its class's simple or binary name, with no spaces");
            }
            if (classes.stream().map(ConfigAssumptions::key).distinct().count() != classes.size()) {
                throw new IllegalArgumentException("Each auto-configuration is named once, by its simple or its binary name");
            }
        }

        @Override
        public String render() {
            return classes.stream().map(name -> '"' + name + '"').collect(Collectors.joining(", ", (applied ? "" : "not")
                    + (applied ? "autoconfigured(" : "Autoconfigured("), ")"));
        }

        /** Whether this names a class one of whose binary names is in {@code names}: by that name, or its simple name. */
        boolean names(Set<String> names) {
            return names.stream().anyMatch(binary -> classes.contains(binary) || classes.contains(simpleName(binary)));
        }
    }

    /**
     * The intent key of an auto-configuration named {@code className}, by its simple or binary name: the simple name,
     * so both spellings, and each Boot version's package for the class, are one intent. Two auto-configurations of one
     * simple name in two packages are therefore one intent (an application's
     * {@code com.acme.DataSourceAutoConfiguration} and Boot's). Resolving a simple name against the scan's classpath to
     * its binary name would keep them apart, but needs the scan, which the checker doesn't always have
     * ({@code Queries.check} without one), and finds no class on a scan without it (Boot 4.2's fixture has no
     * {@code TransactionAutoConfiguration}).
     */
    public static String key(String className) {
        return "autoconfiguration of " + simpleName(className);
    }

    /** One intent per class named: {@code autoconfigured("A", "B")} says {@code autoconfigured("A")} and {@code autoconfigured("B")}. */
    static final AssumptionDef.Intents INTENTS = assumption -> {
        Autoconfigured autoconfigured = (Autoconfigured) assumption;
        return autoconfigured.classes().size() == 1
                ? List.of(new AssumptionDef.Intent(key(autoconfigured.classes().getFirst()), autoconfigured))
                : autoconfigured.classes().stream().map(name -> new AssumptionDef.Intent(key(name),
                        new Autoconfigured(List.of(name), autoconfigured.applied()))).toList();
    };

    /**
     * {@code UNKNOWN_AUTOCONFIGURATION}: a class named that names no auto-configuration on the scan's classpath (no
     * registration file lists it, by its binary or simple name), with the closest one's name where one is close. A
     * warning: the assumption is about the deployment, which may add a class the scan hasn't, so it still holds. The
     * names are read once per scan, and the closest one once per name: the checker lints every statement that states
     * one, every time it is checked. The warnings are the same.
     */
    static final AssumptionDef.Lint LINT = (assumption, scan) -> {
        if (scan.facet(dev.crain.bjteprobe.code.CodeIndex.class).isEmpty()) {
            return List.of(); // nothing to read the registration files from: no warning rather than one for every name
        }
        Registered registered = Registered.of(scan);
        List<AssumptionDef.Warning> warnings = new java.util.ArrayList<>();
        for (String name : ((Autoconfigured) assumption).classes()) {
            if (registered.names(name)) {
                continue;
            }
            Optional<String> close = registered.closest(name);
            warnings.add(new AssumptionDef.Warning("UNKNOWN_AUTOCONFIGURATION", "No auto-configuration on the scan's classpath is named "
                    + name + close.map(known -> "; did you mean " + known + "?").orElse("; the assumption still stands for the deployment, "
                            + "which may add it, but check the name")));
        }
        return warnings;
    };

    /**
     * The registration files' names for one scan, as the lint reads them: by binary name, and by simple name for a name
     * written without a package; and the closest candidate per name written, computed once.
     */
    private record Registered(Set<String> binary, Set<String> simple, List<String> binaryCandidates, List<String> simpleCandidates,
            java.util.concurrent.ConcurrentHashMap<String, Optional<String>> closest) {
        /** Per scan, weakly: a scan is its own identity, and its classpath doesn't change. */
        private static final java.util.Map<dev.crain.bjteprobe.core.Scan, Registered> BY_SCAN =
                java.util.Collections.synchronizedMap(new java.util.WeakHashMap<>());

        static Registered of(dev.crain.bjteprobe.core.Scan scan) {
            Registered known = BY_SCAN.get(scan);
            if (known != null) {
                return known;
            }
            Set<String> names = AutoConfigFacts.onClasspath(scan);
            List<String> simpleNames = names.stream().map(ConfigAssumptions::simpleName).distinct().sorted().toList();
            Registered made = new Registered(names, Set.copyOf(simpleNames), names.stream().sorted().toList(), simpleNames,
                    new java.util.concurrent.ConcurrentHashMap<>());
            Registered raced = BY_SCAN.putIfAbsent(scan, made);
            return raced != null ? raced : made;
        }

        /** Whether a registration file lists the class: by its binary name, or a simple name written without a package. */
        boolean names(String name) {
            return binary.contains(name) || !name.contains(".") && simple.contains(name);
        }

        Optional<String> closest(String name) {
            return closest.computeIfAbsent(name, key -> ConfigAssumptions.closest(key, key.contains(".") ? binaryCandidates : simpleCandidates));
        }
    }

    /**
     * The candidate nearest {@code name}, ignoring case, if it is close: within 3 edits (1 for a name of up to 4
     * letters, 2 up to 11), or one that begins with the name as written, cut short ({@code TransactionAutoConfig}).
     * {@code candidates} are sorted, so a tie goes to the first in order.
     */
    private static Optional<String> closest(String name, List<String> candidates) {
        String lower = name.toLowerCase(java.util.Locale.ROOT);
        int limit = name.length() <= 4 ? 1 : name.length() <= 11 ? 2 : 3;
        String best = null;
        int bestDistance = Integer.MAX_VALUE;
        for (String candidate : candidates) {
            String other = candidate.toLowerCase(java.util.Locale.ROOT);
            int distance = name.length() >= 6 && other.startsWith(lower) ? 0 : distance(lower, other);
            if (distance < bestDistance) {
                best = candidate;
                bestDistance = distance;
            }
        }
        return bestDistance <= limit ? Optional.of(best) : Optional.empty();
    }

    /** Levenshtein distance. */
    private static int distance(String a, String b) {
        int[] previous = new int[b.length() + 1];
        int[] current = new int[b.length() + 1];
        for (int j = 0; j <= b.length(); j++) {
            previous[j] = j;
        }
        for (int i = 1; i <= a.length(); i++) {
            current[0] = i;
            for (int j = 1; j <= b.length(); j++) {
                current[j] = Math.min(Math.min(current[j - 1], previous[j]) + 1, previous[j - 1] + (a.charAt(i - 1) == b.charAt(j - 1) ? 0 : 1));
            }
            int[] swap = previous;
            previous = current;
            current = swap;
        }
        return previous[b.length()];
    }

    private static String simpleName(String binary) {
        return binary.substring(Math.max(binary.lastIndexOf('.'), binary.lastIndexOf('$')) + 1);
    }

    /**
     * What a statement assumes about the auto-configuration whose binary names (one per version) are {@code names}: an
     * {@code autoconfigured} or {@code notAutoconfigured} assumption that names it, if one does. With one key per class
     * the checker leaves at most one in force per class; a list built otherwise (a Java caller's own) that names it on
     * both sides is read as naming it on neither.
     */
    public static Optional<Autoconfigured> autoconfiguration(FunctionContext context, Set<String> names) {
        return autoconfiguration(context.assumptions(), names);
    }

    /** As {@link #autoconfiguration(FunctionContext, Set)}, from a statement's {@code assumptions}. */
    public static Optional<Autoconfigured> autoconfiguration(java.util.Collection<? extends Assumption> assumptions, Set<String> names) {
        List<Autoconfigured> naming = assumptions.stream().filter(Autoconfigured.class::isInstance).map(Autoconfigured.class::cast)
                .filter(assumed -> assumed.names(names)).toList();
        return naming.stream().map(Autoconfigured::applied).distinct().count() == 1 ? Optional.of(naming.getFirst()) : Optional.empty();
    }

    /** Intent key {@code profiles}: one set of active profiles per statement. */
    public static final AssumptionDef PROFILES = AssumptionDef.variadic("profiles", Prim.STRING, ActiveProfiles::new,
            AssumptionDef.Intents.key("profiles"));
    /** Intent key per class named ({@link #key(String)}), shared with {@link #NOT_AUTOCONFIGURED}. */
    public static final AssumptionDef AUTOCONFIGURED = AssumptionDef.variadic("autoconfigured", Prim.STRING,
            classes -> new Autoconfigured(classes, true), INTENTS).linted(LINT);
    /** Intent key per class named ({@link #key(String)}), shared with {@link #AUTOCONFIGURED}. */
    public static final AssumptionDef NOT_AUTOCONFIGURED = AssumptionDef.variadic("notAutoconfigured", Prim.STRING,
            classes -> new Autoconfigured(classes, false), INTENTS).linted(LINT);
    /** Intent key {@code config closed}. */
    public static final AssumptionDef CONFIG_CLOSED = AssumptionDef.of(Schema.CONFIG_CLOSED, ConfigClosed::new,
            AssumptionDef.Intents.key(Schema.CONFIG_CLOSED));

    private ConfigAssumptions() {
    }

    /** For the Java DSL: {@code query.assuming(profiles("prod"), configClosed())}. */
    public static Assumed profiles(String... profiles) {
        return Assumed.call("profiles", (Object[]) profiles);
    }

    public static Assumed configClosed() {
        return Assumed.configClosed();
    }

    /** {@code autoconfigured("TransactionAutoConfiguration")}: these auto-configurations are applied when the application runs. */
    public static Assumed autoconfigured(String... classes) {
        return Assumed.call("autoconfigured", (Object[]) classes);
    }

    /** {@code notAutoconfigured("TransactionAutoConfiguration")}: these auto-configurations aren't applied when it runs. */
    public static Assumed notAutoconfigured(String... classes) {
        return Assumed.call("notAutoconfigured", (Object[]) classes);
    }
}
