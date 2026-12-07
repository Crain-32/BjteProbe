package dev.crain.bjteprobe.query.dsl;

import dev.crain.bjteprobe.core.Rendering;
import dev.crain.bjteprobe.query.schema.Domains;
import dev.crain.bjteprobe.query.schema.Schema;
import dev.crain.bjteprobe.query.schema.SettingDef;
import dev.crain.bjteprobe.query.tree.Statement;
import java.time.Duration;
import java.util.List;
import java.util.SortedMap;
import java.util.TreeMap;
import java.util.function.Supplier;

/**
 * The settings Java DSL statements are built with: the Java side of a text {@code with} block, held in a
 * {@link ScopedValue} and overridden for a block of code.
 *
 * <pre>
 * Query&lt;FlowRow&gt; q = Settings.inheritAndOverride().with(FLOW_DEPTH, 32L).with(CodeScope.SETTING, CodeScope.ALL)
 *         .call(() -&gt; Flow.of(b.field("foo")).source(a.method("x")).query());
 * </pre>
 *
 * The domains a query's names come from are settings too ({@link #domain}), though a query built from domain handles
 * needs none: its document derives them ({@link Query#document()}).
 *
 * <p>A statement reads the settings when it is built and keeps them (its document wraps it in a {@code with} block), not
 * when it runs: a statement built inside {@link #call} may run anywhere, only {@code StructuredTaskScope} forks
 * inherit scoped values, and caches and results need to know the settings a statement was built with. Definitions
 * keep none; they run under the settings of the statement that calls them.
 */
public final class Settings {
    private static final ScopedValue<Settings> CURRENT = ScopedValue.newInstance();
    private static final Settings NONE = new Settings(new TreeMap<>(), new TreeMap<>());

    private final SortedMap<String, Statement.Setting> values;
    /** The assumption configurations {@link #assumptions} switched on, by name, which a query's document declares. */
    private final SortedMap<String, Statement.Assumptions> declared;

    private Settings(SortedMap<String, Statement.Setting> values, SortedMap<String, Statement.Assumptions> declared) {
        this.values = values;
        this.declared = declared;
    }

    /** The settings in force here: the innermost {@link #run} or {@link #call}'s, or none. */
    public static Settings current() {
        return CURRENT.orElse(NONE);
    }

    /** The settings in force, to override some of them for a block. */
    public static Settings inheritAndOverride() {
        return current();
    }

    /**
     * These settings, with {@code setting} set to {@code value}. The domains in scope ({@link Schema#DOMAIN}) add to
     * the ones these settings have, as a nested {@code with domain} block does.
     */
    public <V> Settings with(SettingDef<V> setting, V value) {
        SortedMap<String, Statement.Setting> more = new TreeMap<>(values);
        Statement.SettingValue written = setting.write(value);
        if (setting == Schema.DOMAIN && values.containsKey(setting.name())) {
            written = Domains.read(values.get(setting.name()).value()).plus((Domains) value).write();
        }
        more.put(setting.name(), new Statement.Setting(setting.name(), written));
        return new Settings(more, declared);
    }

    /**
     * These settings, with {@code configurations} switched on as well: the Java side of
     * {@code with assumptions strict { ... }}. Each statement built here assumes what they state, after the
     * configurations already on, in turn, one with the same intent key overriding (one key per intent:
     * {@link dev.crain.bjteprobe.query.schema.AssumptionDef#intents}) (the block lists them all,
     * {@code with assumptions [a, b]}, which reads them in that order); its own {@link Query#assuming} overrides them.
     * Its document declares each ({@code assumptions strict = ...}) before the block.
     */
    public Settings assumptions(Assumptions... configurations) {
        SortedMap<String, Statement.Assumptions> more = new TreeMap<>(declared);
        java.util.LinkedHashSet<String> names = new java.util.LinkedHashSet<>();
        if (values.containsKey(Schema.ASSUMPTIONS)) {
            Statement.SettingValue on = values.get(Schema.ASSUMPTIONS).value();
            (on instanceof Statement.Items items ? items.items() : List.of(on)).forEach(word -> names.add(((Statement.Word) word).word()));
        }
        for (Assumptions configuration : configurations) {
            Statement.Assumptions node = configuration.node();
            if (more.containsKey(node.name()) && !more.get(node.name()).equals(node)) {
                throw new IllegalArgumentException("Two assumption configurations are named " + node.name());
            }
            more.put(node.name(), node);
            names.remove(node.name());
            names.add(node.name());
        }
        SortedMap<String, Statement.Setting> values = new TreeMap<>(this.values);
        Statement.SettingValue written = names.size() == 1 ? new Statement.Word(names.getFirst())
                : new Statement.Items(names.stream().<Statement.SettingValue>map(Statement.Word::new).toList());
        values.put(Schema.ASSUMPTIONS, new Statement.Setting(Schema.ASSUMPTIONS, written));
        return new Settings(values, more);
    }

    /**
     * These settings, with {@code ignoreDeadCode} set ({@link Schema#IGNORE_DEAD_CODE}): the Java side of
     * {@code with ignoreDeadCode { ... }} ({@code true}) and of {@code with ignoreDeadCode false { ... }} inside it.
     * The same as {@code with(Schema.IGNORE_DEAD_CODE, on)}.
     */
    public Settings ignoreDeadCode(boolean on) {
        return with(Schema.IGNORE_DEAD_CODE, on);
    }

    /**
     * {@link #ignoreDeadCode(boolean) ignoreDeadCode(true)}, as text's bare {@code with ignoreDeadCode { ... }}
     * switches it on.
     */
    public Settings ignoreDeadCode() {
        return ignoreDeadCode(true);
    }

    /**
     * These settings, with {@code timeout} set ({@link Schema#TIMEOUT}): the Java side of
     * {@code with timeout 600 { ... }}, how long each statement built here may run ({@link Duration#ZERO}: no limit).
     * Text counts whole seconds, so {@code timeout(Duration.ofMinutes(10))} prints {@code with timeout 600}; the same as
     * {@code with(Schema.TIMEOUT, 600L)}.
     *
     * @throws IllegalArgumentException if {@code timeout} is negative or not a whole number of seconds, which text
     *                                  can't write
     */
    public Settings timeout(Duration timeout) {
        if (timeout.isNegative() || timeout.getNano() != 0) {
            throw new IllegalArgumentException("a timeout is a whole number of seconds, 0 or more: " + timeout);
        }
        return with(Schema.TIMEOUT, timeout.toSeconds());
    }

    /**
     * These settings, with {@code verbosity} set ({@link Schema#VERBOSITY}): the Java side of
     * {@code with verbosity full { ... }}, how results of statements built here show call sites and places. The same
     * as {@code with(Schema.VERBOSITY, verbosity)}.
     */
    public Settings verbosity(Rendering.Verbosity verbosity) {
        return with(Schema.VERBOSITY, verbosity);
    }

    /** These settings, with {@code domains} in scope as well: {@code Settings.inheritAndOverride().domain("acme")}. */
    public Settings domain(String... domains) {
        return with(Schema.DOMAIN, Domains.of(domains));
    }

    public void run(Runnable block) {
        ScopedValue.where(CURRENT, this).run(block);
    }

    public <T> T call(Supplier<T> block) {
        return ScopedValue.where(CURRENT, this).call(block::get);
    }

    /** The settings as a {@code with} block writes them, by name. */
    public List<Statement.Setting> nodes() {
        return List.copyOf(values.values());
    }

    /** The assumption configurations these settings switch on, as text declares them, by name. */
    public List<Statement.Assumptions> declarations() {
        return List.copyOf(declared.values());
    }

    @Override
    public String toString() {
        return values.values().stream().map(dev.crain.bjteprobe.query.text.Printer::print)
                .collect(java.util.stream.Collectors.joining(", ", "with ", ""));
    }
}
