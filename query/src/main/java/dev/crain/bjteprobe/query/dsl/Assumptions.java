package dev.crain.bjteprobe.query.dsl;

import dev.crain.bjteprobe.query.tree.Statement;
import java.util.Arrays;
import java.util.List;

/**
 * An assumption configuration, declared once and named, which {@link Settings#assumptions} switches on for the
 * statements built in a block: the Java side of text's {@code assumptions noTx = notAutoconfigured("X")} and
 * {@code with assumptions noTx { ... }}.
 *
 * <pre>
 * static final Assumptions NO_TX = Assumptions.named("noTx", ConfigAssumptions.notAutoconfigured("TransactionAutoConfiguration"));
 * Query&lt;...&gt; q = Settings.inheritAndOverride().assumptions(NO_TX).call(() -&gt; from(m, c).select(Proxies.ADVICE.call(c)));
 * </pre>
 */
public record Assumptions(String name, List<Assumed> assumed) {
    public Assumptions {
        Def1.checkName(name);
        if (assumed.isEmpty()) {
            throw new IllegalArgumentException("An assumption configuration states at least one assumption");
        }
        assumed = List.copyOf(assumed);
    }

    public static Assumptions named(String name, Assumed... assumed) {
        return new Assumptions(name, Arrays.asList(assumed));
    }

    /** {@code assumptions name = a(...), b(...)}. */
    public Statement.Assumptions node() {
        return new Statement.Assumptions(name, assumed.stream().map(Assumed::node).toList());
    }
}
