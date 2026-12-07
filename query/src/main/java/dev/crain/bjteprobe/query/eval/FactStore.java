package dev.crain.bjteprobe.query.eval;

import dev.crain.bjteprobe.core.Applicability;
import dev.crain.bjteprobe.core.Assumption;
import dev.crain.bjteprobe.core.Cancellation;
import dev.crain.bjteprobe.core.Completeness;
import dev.crain.bjteprobe.core.Diagnostic;
import dev.crain.bjteprobe.core.Evidence;
import dev.crain.bjteprobe.core.Fact;
import dev.crain.bjteprobe.core.Location;
import dev.crain.bjteprobe.core.Platform;
import dev.crain.bjteprobe.core.Scan;
import dev.crain.bjteprobe.core.Tri;
import dev.crain.bjteprobe.query.schema.Extraction;
import dev.crain.bjteprobe.query.schema.FactStrategy;
import dev.crain.bjteprobe.query.schema.ReadCheck;
import dev.crain.bjteprobe.query.schema.RelationDef;
import dev.crain.bjteprobe.query.schema.Rows;
import dev.crain.bjteprobe.query.schema.Schema;
import dev.crain.bjteprobe.query.schema.SettingDef;
import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Supplier;

/**
 * The facts of one scan in one version context: the scan's platform, narrowed by the versions a statement assumes
 * ({@code version("acme-lib", "3.2.0")}). Each strategy runs at most once here for each value of the settings it
 * depends on ({@link FactStrategy#settings()}), and each relation is assembled once per value of its strategies'
 * settings.
 *
 * <p>Gating is the hybrid {@link FactStrategy} describes. On top of it:
 *
 * <ul>
 *   <li>a strategy that applies only because of an assumed version labels its facts with that assumption;</li>
 *   <li>a strategy that throws gives a {@code STRATEGY_FAILED} diagnostic and partial rows, not an exception;</li>
 *   <li>reading a relation that is being extracted is a cycle: the reader gets no rows, a
 *       {@code RELATION_CYCLE} diagnostic, and partial rows of its own;</li>
 *   <li>a relation whose strategies cover versions of a library ({@link FactStrategy#covers}) has no body on a scan
 *       with that library at a version none covers: its rows are partial, with a {@code NO_BODY} warning naming the
 *       relation, the library and the version ({@link Coverage}); and so where the scan can't tell. Without the
 *       library, no body is needed: no rows, and complete.</li>
 * </ul>
 */
public final class FactStore {
    private final WeakReference<Scan> scan;
    private final Schema schema;
    private final List<Applicability.InRange> assumed;
    private final Platform platform;
    private final Map<Keyed<RelationDef<?>>, Rows<?>> relations = new HashMap<>();
    private final Map<Keyed<FactStrategy>, Outcome> outcomes = new HashMap<>();
    private final Set<FactStrategy> running = new HashSet<>();
    private final Map<Object, Object> memo = new HashMap<>();
    /**
     * In the test build ({@link ReadCheck}): what computing each relation's rows, each strategy's outcome and each memoised
     * value read of partitioned relations, replayed into the reader that reads it again.
     */
    private final Map<Object, Set<ReadCheck.Read>> reads = new HashMap<>();
    /** The scan's evaluator's probe, if one is set: read as each strategy runs. */
    private final Supplier<ExtractionProbe> probe;

    /** A memoised value's key, among {@link #reads}' keys. */
    private record Memo(Object key) {
    }

    /** A relation or strategy with the values of the settings it depends on, in name order. */
    private record Keyed<T>(T item, List<Object> settings) {
    }

    /**
     * What one strategy produced: its facts, its completeness, the partitions it marked partial, by relation, its
     * diagnostics, and which of them are about one partition ({@code about}).
     */
    private record Outcome(Tri applicability, Map<RelationDef<?>, List<Fact<?>>> facts, Completeness completeness,
            Map<RelationDef<?>, Map<Object, Set<Object>>> partial, List<Diagnostic> diagnostics, List<About> about) {
    }

    /** Diagnostic {@code index} of a strategy's is about partition {@code key} of {@code relation}. */
    private record About(RelationDef<?> relation, Object key, int index) {
    }

    FactStore(Scan scan, Schema schema, List<Applicability.InRange> assumed, Supplier<ExtractionProbe> probe) {
        this.scan = new WeakReference<>(scan);
        this.probe = probe;
        this.schema = schema;
        this.assumed = List.copyOf(assumed);
        Platform narrowed = scan.platform();
        for (Applicability.InRange version : assumed) {
            narrowed = narrowed.assuming(version.component(), version.range());
        }
        this.platform = narrowed;
    }

    Scan scan() {
        return Objects.requireNonNull(scan.get(), "The scan is gone");
    }

    Platform platform() {
        return platform;
    }

    /** Assumed versions the scan contradicts: results under them are hypothetical. */
    List<Diagnostic> hypothetical() {
        List<Diagnostic> diagnostics = new ArrayList<>();
        for (Applicability.InRange version : assumed) {
            if (scan().platform().contradicts(version.component(), version.range())) {
                diagnostics.add(Diagnostic.warning("HYPOTHETICAL_VERSION", "The scan has " + scan().platform().detected(version.component())
                        .map(dev.crain.bjteprobe.core.Detected::render).orElse(version.component().id()) + ", but the statement assumes "
                        + version.render() + ": strategies are chosen for the assumed version, and the classes are still the scanned ones",
                        Location.NOWHERE));
            }
        }
        return diagnostics;
    }

    /** The value of {@code setting} in {@code settings}, by name, or its default. */
    static <V> V value(SettingDef<V> setting, Map<String, Object> settings) {
        Object value = settings.get(setting.name());
        return value == null ? setting.defaultValue() : setting.valueClass().cast(value);
    }

    private static List<Object> values(List<SettingDef<?>> depends, Map<String, Object> settings) {
        List<Object> values = new ArrayList<>(depends.size());
        depends.forEach(setting -> values.add(value(setting, settings)));
        return values;
    }

    /** {@code relation}'s rows under {@code settings} (a statement's, by name; unset ones take their defaults). */
    @SuppressWarnings("unchecked")
    synchronized <T> Rows<T> rows(RelationDef<T> relation, Map<String, Object> settings) {
        Keyed<RelationDef<?>> key = new Keyed<>(relation, values(schema.settings(relation), settings));
        Rows<?> known = relations.get(key);
        if (known != null) {
            if (ReadCheck.ON) {
                ReadCheck.replay(reads.getOrDefault(key, Set.of()));
            }
            return (Rows<T>) known;
        }
        List<FactStrategy> strategies = schema.strategies(relation);
        if (strategies.stream().anyMatch(running::contains)) {
            return new Rows<>(List.of(), Completeness.PARTIAL, List.of(Diagnostic.error("RELATION_CYCLE", relation.name()
                    + " is read while it is being extracted, so the reader saw none of its rows", Location.NOWHERE)), List.of());
        }
        List<Fact<T>> facts = new ArrayList<>();
        Completeness completeness = Completeness.COMPLETE;
        // Each partition a strategy marked partial, with the scope values whose rows it has all of (none: any row).
        Map<Object, Set<Object>> partial = new HashMap<>();
        List<Diagnostic> diagnostics = new ArrayList<>();
        // The partitions each diagnostic is about, and the diagnostics given about no partition, which every read shows.
        Map<Diagnostic, Set<Object>> about = new HashMap<>();
        Set<Diagnostic> anywhere = new HashSet<>();
        List<Rows.Ran> ran = new ArrayList<>();
        for (FactStrategy strategy : strategies) {
            Outcome outcome = run(strategy, settings);
            if (outcome.applicability() == Tri.FALSE) {
                continue;
            }
            outcome.facts().getOrDefault(relation, List.of()).forEach(fact -> facts.add((Fact<T>) fact));
            completeness = completeness.and(outcome.completeness());
            outcome.partial().getOrDefault(relation, Map.of()).forEach((chain, complete) -> Run.mark(partial, chain, complete));
            List<Object> keys = new ArrayList<>(java.util.Collections.nCopies(outcome.diagnostics().size(), null));
            outcome.about().stream().filter(each -> each.relation() == relation).forEach(each -> keys.set(each.index(), each.key()));
            for (int at = 0; at < keys.size(); at++) {
                Diagnostic diagnostic = outcome.diagnostics().get(at);
                if (keys.get(at) == null) {
                    anywhere.add(diagnostic);
                } else {
                    about.computeIfAbsent(diagnostic, ignored -> new HashSet<>()).add(keys.get(at));
                }
            }
            diagnostics.addAll(outcome.diagnostics());
            ran.add(new Rows.Ran(strategy.id(), outcome.applicability()));
        }
        // A library the strategies are bodies for, at a version none covers (or maybe): rows they would give are missing.
        for (Coverage.Library library : Coverage.of(platform, strategies.stream().flatMap(strategy -> strategy.covers().stream()).toList())) {
            Optional<String> noBody = library.noBody(qualified(relation));
            if (noBody.isPresent()) {
                diagnostics.add(Diagnostic.warning("NO_BODY", noBody.get(), Location.NOWHERE));
                completeness = Completeness.PARTIAL;
            }
        }
        List<String> unsure = ran.stream().filter(item -> item.applicability() == Tri.UNKNOWN).map(Rows.Ran::strategy).toList();
        if (!unsure.isEmpty()) {
            diagnostics.add(Diagnostic.info("UNVERIFIED_VERSION", "The scan can't tell whether " + unsure + " apply to " + relation.name()
                    + ", so their rows are UNKNOWN and say what they assume", Location.NOWHERE));
        }
        // A partitioned relation is partial as a whole when any partition is, and says which.
        Map<Object, Set<Object>> scoped = new HashMap<>();
        partial.forEach((chain, complete) -> {
            if (!complete.isEmpty()) {
                scoped.put(chain, Set.copyOf(complete));
            }
        });
        Optional<Rows.Partitions> partitions = relation.partition().isPresent()
                ? Optional.of(new Rows.Partitions(completeness, partial.keySet(), scoped, about.keySet().stream().filter(diagnostic -> !anywhere.contains(diagnostic))
                        .collect(java.util.stream.Collectors.toMap(diagnostic -> diagnostic, about::get))))
                : Optional.empty();
        Rows<T> rows = new Rows<>(facts, partial.isEmpty() ? completeness : Completeness.PARTIAL, diagnostics, ran, partitions);
        relations.put(key, rows);
        if (ReadCheck.ON) {
            // What its strategies read of other relations, the reader reads through its rows. Of its own partitions, it
            // reads what it records itself: every one (a raw read), or the ones it narrows to.
            Set<ReadCheck.Read> read = new HashSet<>();
            for (FactStrategy strategy : strategies) {
                reads.getOrDefault(new Keyed<>(strategy, values(strategy.settings(), settings)), Set.of()).stream()
                        .filter(each -> each.relation() != relation).forEach(read::add);
            }
            reads.put(key, Set.copyOf(read));
            ReadCheck.replay(read);
        }
        return rows;
    }

    /**
     * A relation or function as diagnostics name it: qualified by the domain that registers it,
     * {@code acme.items.defaultOrder}.
     */
    String qualified(Object handle) {
        String name = switch (handle) {
            case RelationDef<?> relation -> relation.name();
            case dev.crain.bjteprobe.query.schema.FunctionDef function -> function.name();
            default -> throw new IllegalArgumentException("Not a relation or function: " + handle);
        };
        return schema.domainOf(handle).map(domain -> domain.path() + "." + name).orElse(name);
    }

    synchronized <T> T memo(Object key, Supplier<T> compute) {
        // Not computeIfAbsent: computing one value may memoise another.
        Object known = memo.get(key);
        if (known == null) {
            // A cancellation check site: a cancelled compute throws out of here, and nothing is stored for the key.
            Cancellation.check();
            known = Objects.requireNonNull(ReadCheck.recording(compute, read -> reads.put(new Memo(key), read)), "memo value");
            memo.put(key, known);
        } else if (ReadCheck.ON) {
            ReadCheck.replay(reads.getOrDefault(new Memo(key), Set.of()));
        }
        @SuppressWarnings("unchecked")
        T value = (T) known;
        return value;
    }

    private Outcome run(FactStrategy strategy, Map<String, Object> settings) {
        Keyed<FactStrategy> key = new Keyed<>(strategy, values(strategy.settings(), settings));
        Outcome known = outcomes.get(key);
        if (known != null) {
            return known;
        }
        Scan scan = scan();
        Tri applicability = strategy.applicability().test(platform, scan.vocabulary());
        if (applicability == Tri.FALSE) {
            Outcome skipped = new Outcome(Tri.FALSE, Map.of(), Completeness.COMPLETE, Map.of(), List.of(), List.of());
            outcomes.put(key, skipped);
            return skipped;
        }
        // A cancellation check site: a strategy cancelled before or during its extraction leaves no outcome.
        Cancellation.check();
        Map<String, Object> own = new HashMap<>();
        strategy.settings().forEach(setting -> own.put(setting.name(), value(setting, settings)));
        Run run = new Run(strategy, own);
        running.add(strategy);
        ExtractionProbe probe = this.probe.get();
        if (probe != null) {
            probe.started(strategy.id());
        }
        try {
            ReadCheck.recording(() -> {
                strategy.extract(run);
                return run;
            }, read -> {
                reads.put(key, read);
                // A strategy reads the relations it produces as it likes; any other partitions it declares, for each.
                strategy.produces().forEach(relation -> ReadCheck.check("Strategy " + strategy.id() + " of " + qualified(relation), read,
                        schema.reads(relation), strategy.produces(), null));
            });
        } catch (RuntimeException failure) {
            // A cancellation isn't the strategy failing: it unwinds, and the strategy runs again when next read.
            Cancellation.rethrowIfCancelled(failure);
            run.diagnose(Diagnostic.error("STRATEGY_FAILED", strategy.id() + " failed: " + failure, Location.NOWHERE));
            run.partial();
        } finally {
            running.remove(strategy);
            if (probe != null) {
                probe.finished(strategy.id());
            }
        }
        Outcome outcome = label(strategy, applicability, run);
        outcomes.put(key, outcome);
        return outcome;
    }

    /** Labels a strategy's facts with what its applicability rests on, beyond what the scan itself shows. */
    private Outcome label(FactStrategy strategy, Tri applicability, Run run) {
        Scan scan = scan();
        List<Assumption> assuming = new ArrayList<>();
        Tri truth = Tri.TRUE;
        String condition = "";
        if (applicability == Tri.UNKNOWN) {
            assuming.addAll(strategy.applicability().undecided(platform, scan.vocabulary()));
            truth = Tri.UNKNOWN;
            condition = " if " + strategy.applicability().render();
        } else if (strategy.applicability().test(scan.platform(), scan.vocabulary()) != Tri.TRUE) {
            for (Applicability.Requirement requirement : strategy.applicability().requirements()) {
                if (requirement instanceof Applicability.InRange range) {
                    assumed.stream().filter(version -> version.component().equals(range.component())).forEach(assuming::add);
                }
            }
        }
        if (assuming.isEmpty()) {
            return new Outcome(applicability, run.facts, run.completeness, run.partial, run.diagnostics, run.about);
        }
        Evidence why = new Evidence(strategy.id() + " applies only" + (truth == Tri.UNKNOWN ? condition : " under the assumed version"),
                Location.NOWHERE);
        Map<RelationDef<?>, List<Fact<?>>> labelled = new LinkedHashMap<>();
        Tri factTruth = truth;
        run.facts.forEach((relation, facts) -> labelled.put(relation, facts.stream()
                .<Fact<?>>map(fact -> fact.withTruth(fact.truth().and(factTruth)).assuming(assuming).because(why))
                .toList()));
        String suffix = condition;
        List<Diagnostic> diagnostics = run.diagnostics.stream()
                .map(diagnostic -> suffix.isEmpty() ? diagnostic
                        : new Diagnostic(diagnostic.code(), diagnostic.severity(), diagnostic.message() + " (" + suffix.strip() + ")", diagnostic.at()))
                .toList();
        // The same diagnostics, in the same order, so each keeps the partition it is about.
        return new Outcome(applicability, labelled, run.completeness, run.partial, diagnostics, run.about);
    }

    /** A running strategy's view of the store, under the values of the settings it depends on. */
    private final class Run implements Extraction {
        private final FactStrategy strategy;
        private final Map<String, Object> settings;
        private final Map<RelationDef<?>, List<Fact<?>>> facts = new LinkedHashMap<>();
        private final Map<RelationDef<?>, Map<Object, Set<Object>>> partial = new LinkedHashMap<>();
        private final List<Diagnostic> diagnostics = new ArrayList<>();
        private final List<About> about = new ArrayList<>();
        private Completeness completeness = Completeness.COMPLETE;

        Run(FactStrategy strategy, Map<String, Object> settings) {
            this.strategy = strategy;
            this.settings = settings;
            strategy.produces().forEach(relation -> facts.put(relation, new ArrayList<>()));
        }

        @Override
        public Scan scan() {
            return FactStore.this.scan();
        }

        @Override
        public Platform platform() {
            return platform;
        }

        @Override
        public <T> List<Fact<T>> rows(RelationDef<T> relation) {
            ReadCheck.raw(relation);
            Rows<T> rows = FactStore.this.rows(relation, settings);
            if (rows.completeness() == Completeness.PARTIAL) {
                completeness = Completeness.PARTIAL;
            }
            if (rows.diagnostics().stream().anyMatch(diagnostic -> diagnostic.code().equals("RELATION_CYCLE"))) {
                diagnostics.addAll(rows.diagnostics());
            }
            return rows.facts();
        }

        @Override
        public <T> void add(RelationDef<T> relation, Fact<T> fact) {
            List<Fact<?>> list = facts.get(relation);
            if (list == null) {
                throw new IllegalArgumentException(strategy.id() + " doesn't produce " + relation);
            }
            list.add(fact);
        }

        @Override
        public void diagnose(Diagnostic diagnostic) {
            diagnostics.add(diagnostic);
        }

        @Override
        public <T> void diagnose(RelationDef<T> relation, Object key, Diagnostic diagnostic) {
            if (!facts.containsKey(relation)) {
                throw new IllegalArgumentException(strategy.id() + " doesn't produce " + relation);
            }
            if (relation.partition().isEmpty()) {
                throw new IllegalArgumentException(relation + " has no partitions; give the diagnostic with diagnose(diagnostic)");
            }
            about.add(new About(relation, java.util.Objects.requireNonNull(key), diagnostics.size()));
            diagnostics.add(diagnostic);
        }

        @Override
        public void partial() {
            completeness = Completeness.PARTIAL;
        }

        @Override
        public <T> void partial(RelationDef<T> relation, Object key) {
            if (!facts.containsKey(relation)) {
                throw new IllegalArgumentException(strategy.id() + " doesn't produce " + relation);
            }
            if (relation.partition().isEmpty()) {
                throw new IllegalArgumentException(relation + " has no partitions; mark the strategy's rows partial with partial()");
            }
            mark(partial.computeIfAbsent(relation, ignored -> new HashMap<>()), java.util.Objects.requireNonNull(key), Set.of());
        }

        @Override
        public <T> void partial(RelationDef<T> relation, Object key, Set<?> complete) {
            if (!facts.containsKey(relation)) {
                throw new IllegalArgumentException(strategy.id() + " doesn't produce " + relation);
            }
            if (relation.scope().isEmpty()) {
                throw new IllegalArgumentException(relation + " has no scope attribute; mark the partition partial with partial(relation, key)");
            }
            mark(partial.computeIfAbsent(relation, ignored -> new HashMap<>()), java.util.Objects.requireNonNull(key), Set.copyOf(complete));
        }

        /**
         * Marks partition {@code key} partial, but in rows with one of {@code complete}'s scope values: partial where any
         * mark says so, so the values complete are those every mark has (none, for a mark in every row).
         */
        static void mark(Map<Object, Set<Object>> partial, Object key, Set<?> complete) {
            Set<Object> known = partial.get(key);
            Set<Object> now = new HashSet<>(complete);
            if (known != null) {
                now.retainAll(known);
            }
            partial.put(key, now);
        }

        @Override
        public <T> T memo(Object key, Supplier<T> compute) {
            return FactStore.this.memo(key, compute);
        }

        @Override
        public <V> V setting(SettingDef<V> setting) {
            if (!strategy.settings().contains(setting)) {
                throw new IllegalStateException(strategy.id() + " reads " + setting.name() + " without declaring it in settings()");
            }
            return value(setting, settings);
        }
    }
}
