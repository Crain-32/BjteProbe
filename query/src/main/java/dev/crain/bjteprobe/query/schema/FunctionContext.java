package dev.crain.bjteprobe.query.schema;

import dev.crain.bjteprobe.core.Assumption;
import java.util.List;
import java.util.Optional;

/** What a Java function sees while a statement runs. */
public interface FunctionContext extends FactAccess {
    /**
     * The domains the running statement has in scope ({@code with domain spring}, or those a Java query's handles
     * name), not recorded as a setting it read: for the {@code ignoreDeadCode} contributors, which run only for the
     * domains in scope. None by default, and outside a statement.
     */
    default Domains domains() {
        return Domains.NONE;
    }

    /**
     * The statement's assumptions in force, one per intent: its own {@code assuming} and those of every {@code with}
     * configuration in force.
     */
    @Override
    List<Assumption> assumptions();

    default <A extends Assumption> Optional<A> assumption(Class<A> type) {
        return assumptions().stream().filter(type::isInstance).map(type::cast).findFirst();
    }

    default boolean assumes(Assumption assumption) {
        return assumptions().contains(assumption);
    }

}
