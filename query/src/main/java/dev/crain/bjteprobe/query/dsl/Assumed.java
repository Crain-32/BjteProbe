package dev.crain.bjteprobe.query.dsl;

import dev.crain.bjteprobe.query.tree.Expr;
import dev.crain.bjteprobe.query.tree.QueryNode;
import java.util.Arrays;

/** An assumption as a Java DSL query writes it; areas offer typed shortcuts such as {@code profiles("prod")}. */
public record Assumed(QueryNode.Assume node) {
    /** {@code name(literal, ...)}. */
    public static Assumed call(String name, Object... literals) {
        return new Assumed(new QueryNode.AssumeCall(name, Arrays.stream(literals).map(Term::literalNode).toList()));
    }

    /**
     * {@code version("spring-boot", "3.2.0")} or {@code version("spring-boot", "[3.0,4.0)")}: narrows the platform
     * before strategies are chosen.
     */
    public static Assumed version(dev.crain.bjteprobe.core.Component component, String versionOrRange) {
        return call("version", component.id(), versionOrRange);
    }

    /** {@code config closed}: nothing outside the scanned configuration files sets or overrides a property. */
    public static Assumed configClosed() {
        return new Assumed(new QueryNode.ConfigClosed());
    }

    @Override
    public String toString() {
        return switch (node) {
            case QueryNode.AssumeCall call -> call.name() + call.args().stream().map(Expr.class::cast)
                    .map(dev.crain.bjteprobe.query.text.Printer::print).collect(java.util.stream.Collectors.joining(", ", "(", ")"));
            case QueryNode.ConfigClosed ignored -> "config closed";
        };
    }
}
