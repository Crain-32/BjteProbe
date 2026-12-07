import static dev.crain.bjteprobe.query.dsl.Dsl.from;
import static dev.crain.bjteprobe.spring.environment.ConfigAssumptions.profiles;

import dev.crain.bjteprobe.code.MethodRef;
import dev.crain.bjteprobe.code.calls.CallSite;
import dev.crain.bjteprobe.codequery.CodeFacts;
import dev.crain.bjteprobe.codequery.CodeTypes;
import dev.crain.bjteprobe.query.dsl.Assumptions;
import dev.crain.bjteprobe.query.dsl.Query;
import dev.crain.bjteprobe.query.dsl.Settings;
import dev.crain.bjteprobe.query.dsl.TypeRef;
import dev.crain.bjteprobe.query.dsl.Var;
import dev.crain.bjteprobe.spring.flow.Proxies;

public class AssumptionQuery {
    static final Assumptions MAIL = Assumptions.named("mail", profiles("mail"));

    public static Query<?> query() {
        Var<MethodRef> m = CodeFacts.METHOD.as("m");
        Var<CallSite> c = m.get(CodeTypes.CALLS).as("c");
        return Settings.inheritAndOverride().assumptions(MAIL).call(() -> from(m, c)
                .where(m.subtypeOf(TypeRef.named("fixture.proxies.OrderService").method("announce")))
                .select(c.get(CodeTypes.CALL_TARGET), Proxies.TARGETS.call(c), Proxies.PROXIED.call(c)));
    }
}
