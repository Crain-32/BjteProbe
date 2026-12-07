package dev.crain.bjteprobe.query.schema;

import dev.crain.bjteprobe.core.Assumption;
import dev.crain.bjteprobe.core.Scan;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * An assumption a query may state: {@code flags("prod", "eu")} (literal arguments of one type, any number of
 * them) or {@code config closed} (none). Arguments are literals, so assumptions are known before anything runs.
 * {@link #make} throws {@link IllegalArgumentException} for arguments it can't accept, and the type checker reports
 * the message.
 *
 * <p>Each kind declares its <b>intents</b> ({@link Intents}): what one stated assumption says, one key per thing it
 * says something about. Two in force with one key are one intent stated twice: the nearest (a nested block's, or the
 * statement's own {@code assuming}) replaces the other, and two in one statement or one configuration are
 * {@code DUPLICATE_ASSUMPTION}.
 */
public final class AssumptionDef {
    private final String name;
    private final Optional<QType<?>> argumentType;
    private final Function<List<Object>, Assumption> make;
    private final Intents intents;
    private final Lint lint;

    /** One thing an assumption says, under its key: the part of the assumption that says it. */
    public record Intent(String key, Assumption assumption) {
        public Intent {
            Objects.requireNonNull(key);
            Objects.requireNonNull(assumption);
        }
    }

    /**
     * What an assumption of a kind says, one {@link Intent} per key: {@code flags(..)} one, under {@code flags};
     * {@code version("acme-lib", ..)} one per component; {@code present("A", "B")} one per class.
     */
    @FunctionalInterface
    public interface Intents {
        List<Intent> of(Assumption assumption);

        /**
         * The whole assumption, under one fixed key: a kind stated once per statement ({@code flags},
         * {@code config closed}).
         */
        static Intents key(String key) {
            return assumption -> List.of(new Intent(key, assumption));
        }

        /** The whole assumption, under a key read from it: {@code version} per component. */
        static Intents keyedBy(Function<Assumption, String> key) {
            return assumption -> List.of(new Intent(key.apply(assumption), assumption));
        }
    }

    /** A checker warning about a stated assumption, given the scan: its code and message. */
    public record Warning(String code, String message) {
    }

    /** What the checker may warn about an assumption, given the scan it will run on. */
    @FunctionalInterface
    public interface Lint {
        Lint NONE = (assumption, scan) -> List.of();

        List<Warning> check(Assumption assumption, Scan scan);
    }

    private AssumptionDef(String name, Optional<QType<?>> argumentType, Function<List<Object>, Assumption> make, Intents intents, Lint lint) {
        this.name = name;
        this.argumentType = argumentType;
        this.make = make;
        this.intents = Objects.requireNonNull(intents);
        this.lint = Objects.requireNonNull(lint);
    }

    /** {@code name} with no arguments, saying what {@code intents} declares; {@link Schema#CONFIG_CLOSED} is written {@code config closed}. */
    public static AssumptionDef of(String name, Supplier<Assumption> make, Intents intents) {
        return new AssumptionDef(name, Optional.empty(), args -> make.get(), intents, Lint.NONE);
    }

    /**
     * {@code name(a, b, ...)}: one or more literal arguments of {@code type}, saying what {@code intents} declares:
     * {@code version("acme-lib", ...)} and {@code version("acme-runtime", ...)} may appear together.
     */
    public static <V> AssumptionDef variadic(String name, QType<V> type, Function<List<V>, Assumption> make, Intents intents) {
        return new AssumptionDef(name, Optional.of(type), args -> make.apply(args.stream().map(type.javaType()::cast).toList()), intents,
                Lint.NONE);
    }

    /** This, with {@code lint} run by the checker on each one stated, when it has the scan. */
    public AssumptionDef linted(Lint lint) {
        return new AssumptionDef(name, argumentType, make, intents, lint);
    }

    public String name() {
        return name;
    }

    /** The type of every argument, or empty when the assumption takes none. */
    public Optional<QType<?>> argumentType() {
        return argumentType;
    }

    public Assumption make(List<Object> args) {
        return make.apply(args);
    }

    /** What {@code assumption}, one of this kind's, says: one intent per key, in order. */
    public List<Intent> intents(Assumption assumption) {
        return List.copyOf(intents.of(assumption));
    }

    /** What the checker warns about {@code assumption} on {@code scan}. */
    public List<Warning> lint(Assumption assumption, Scan scan) {
        return List.copyOf(lint.check(assumption, scan));
    }
}
