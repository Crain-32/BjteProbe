package dev.crain.bjteprobe.spring.grammar;

import dev.crain.bjteprobe.code.JvmType;
import dev.crain.bjteprobe.code.TypeName;
import dev.crain.bjteprobe.core.Symbol.TypeSym;
import dev.crain.bjteprobe.dataflow.Val;
import dev.crain.bjteprobe.dataflow.grammar.Call;
import dev.crain.bjteprobe.spring.grammar.WebSecurityEffect.ManagerTree;
import dev.crain.bjteprobe.spring.vocabulary.SpringSecurity;
import dev.crain.bjteprobe.spring.vocabulary.SpringSecurityReactive;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;

/**
 * An {@code access(AuthorizationManager)} argument read as a tree: a factory of Security's
 * ({@code AuthorizationManagers.allOf(..)}, {@code AuthorityAuthorizationManager.hasRole("OPS")},
 * {@code new WebExpressionAuthorizationManager("..")}) is a node, named by its method (or class, for a constructor),
 * with the managers among its arguments as its children; anything else (a bean, a parameter, the application's own
 * manager) is an opaque leaf, {@code ?}. What each operator means is the query's to say. The reactive
 * {@code access(ReactiveAuthorizationManager)} is read the same way, through the reactive factories
 * ({@code AuthorityReactiveAuthorizationManager.hasRole("AUDITOR")}); they have no combinators, so its trees are a node.
 */
final class ManagerReading {
    private static final ManagerReading SERVLET = new ManagerReading(SpringSecurity.AUTHORIZATION_MANAGER_FACTORIES,
            SpringSecurity.AUTHORIZATION_MANAGER);
    private static final ManagerReading REACTIVE = new ManagerReading(SpringSecurityReactive.AUTHORIZATION_MANAGER_FACTORIES,
            SpringSecurityReactive.REACTIVE_AUTHORIZATION_MANAGER);

    private final List<TypeSym> factories;
    private final TypeSym manager;

    private ManagerReading(List<TypeSym> factories, TypeSym manager) {
        this.factories = factories;
        this.manager = manager;
    }

    /** An {@code AuthorizationManager} as a tree. */
    static ManagerTree servlet(Val manager) {
        return SERVLET.read(manager);
    }

    /** A {@code ReactiveAuthorizationManager} as a tree. */
    static ManagerTree reactive(Val manager) {
        return REACTIVE.read(manager);
    }

    private ManagerTree read(Val value) {
        List<String> ops = new ArrayList<>();
        String rendered = node(value, ops);
        return new ManagerTree(rendered, ops);
    }

    private String node(Val value, List<String> ops) {
        String op;
        List<Val> args;
        String descriptor;
        switch (value) {
            case Val.Call call when call.receiver().isEmpty() && factory(call.method().owner()) -> {
                op = call.method().name();
                args = call.args();
                descriptor = call.method().descriptor();
            }
            case Val.Obj obj when factory(obj.type()) -> {
                op = obj.type().simpleName();
                args = obj.args();
                descriptor = obj.constructor().descriptor();
            }
            default -> {
                ops.add("?");
                return "?(" + value.render() + ")";
            }
        }
        ops.add(op);
        List<JvmType> parameters = JvmType.parameters(descriptor);
        List<String> parts = new ArrayList<>();
        for (int i = 0; i < args.size(); i++) {
            JvmType parameter = i < parameters.size() ? parameters.get(i) : null;
            boolean spread = parameter instanceof JvmType.Array;
            JvmType element = parameter instanceof JvmType.Array array ? array.component() : parameter;
            boolean child = element instanceof JvmType.Reference reference && Readings.is(reference.name(), manager);
            for (Val arg : spread ? Call.elements(args.get(i)) : List.of(args.get(i))) {
                parts.add(child ? node(arg, ops) : arg.render());
            }
        }
        return op + parts.stream().collect(Collectors.joining(", ", "(", ")"));
    }

    private boolean factory(TypeName type) {
        for (TypeSym factory : factories) {
            if (Readings.is(type, factory)) {
                return true;
            }
        }
        return false;
    }
}
