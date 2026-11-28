package dev.crain.bjteprobe.spring.flow;

import dev.crain.bjteprobe.code.CodeIndex;
import dev.crain.bjteprobe.code.MethodRef;
import dev.crain.bjteprobe.code.TypeName;
import dev.crain.bjteprobe.codequery.LiveCode;
import dev.crain.bjteprobe.core.Assumption;
import dev.crain.bjteprobe.core.Fact;
import dev.crain.bjteprobe.core.Scan;
import dev.crain.bjteprobe.core.Tri;
import dev.crain.bjteprobe.dataflow.ChaResolver;
import dev.crain.bjteprobe.dataflow.JdkModels;
import dev.crain.bjteprobe.dataflow.MethodModel;
import dev.crain.bjteprobe.dataflow.Summaries;
import dev.crain.bjteprobe.dataflow.Summary;
import dev.crain.bjteprobe.dataflow.Val;
import dev.crain.bjteprobe.query.Queries;
import dev.crain.bjteprobe.query.schema.FactAccess;
import dev.crain.bjteprobe.spring.beans.Bean;
import dev.crain.bjteprobe.spring.beans.BeanFacts;
import dev.crain.bjteprobe.spring.beans.BeanOrder;
import dev.crain.bjteprobe.spring.beans.Enabled;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.Function;

/** Dataflow set up for a Spring application: bean-aware call resolution, and JDK and Reactor models. */
public final class SpringFlow {
    private SpringFlow() {
    }

    public static List<MethodModel> models() {
        List<MethodModel> models = new ArrayList<>(JdkModels.all());
        models.addAll(ReactorModels.all());
        return models;
    }

    /**
     * Summaries whose call resolution knows the scan's beans and JDK proxy beans. A bean counts unless what the
     * configuration files say switches it off, with no assumptions: one only the runtime could switch off still
     * receives calls.
     */
    public static Summaries summaries(Scan scan) {
        return summaries(Queries.context(scan));
    }

    /** {@link #summaries(Scan)} reading the beans through {@code facts}: a strategy's extraction or a function's context. */
    public static Summaries summaries(FactAccess facts) {
        return summaries(facts, Summaries.Options.DEFAULTS);
    }

    /** The same, within {@code options}' bounds: {@code flow} sets the depth from {@code callDepth}. */
    public static Summaries summaries(FactAccess facts, Summaries.Options options) {
        return summaries(facts, options, List.of());
    }

    /**
     * The same, a bean counting unless {@code assumptions} (a statement's profiles) switch it off, as for
     * {@code targets(c)}: for {@code flow}, whose search is kept per assumptions. Everything else that keeps summaries
     * per scan (traces, role hierarchies) reads them with none, so what it keeps doesn't depend on the statement.
     */
    public static Summaries summaries(FactAccess facts, Summaries.Options options, List<Assumption> assumptions) {
        return summaries(facts, options, assumptions, LiveCode.OFF);
    }

    /**
     * The same, under {@code ignoreDeadCode} where {@code live} isn't {@link LiveCode#OFF}: an object of a bean class
     * the application makes itself counts only where code an entry point reaches makes it.
     */
    static Summaries summaries(FactAccess facts, Summaries.Options options, List<Assumption> assumptions, LiveCode live) {
        CodeIndex index = facts.scan().require(CodeIndex.class);
        List<Bean> beans = facts.rows(BeanFacts.BEAN).stream().filter(fact -> fact.truth() != Tri.FALSE).map(fact -> fact.value()).toList();
        Function<Bean, Tri> enabled = bean -> Enabled.of(bean, facts, assumptions).value();
        ChaResolver hierarchy = new ChaResolver(index, options.maxTargets());
        // What a @Bean method returns, to see a JDK proxy bean: read with summaries of their own, built on first use.
        Summaries[] plain = new Summaries[1];
        Function<MethodRef, Optional<Val>> returned = method -> {
            if (plain[0] == null) {
                plain[0] = Summaries.of(index);
            }
            return plain[0].summary(method).flatMap(Summary::returned);
        };
        // A @Bean method declared as an interface runs its object's class, where its dataflow says.
        Function<Bean, Optional<TypeName>> objectClass = bean -> {
            if (bean.kind() != Bean.Kind.BEAN_METHOD) {
                return Optional.empty();
            }
            Fact<TypeName> made = BeanOrder.objectClass(bean, facts);
            return made.truth() == Tri.TRUE ? Optional.ofNullable(made.value()) : Optional.empty();
        };
        BeanAwareResolver resolver = new BeanAwareResolver(hierarchy, beans, enabled, index, options.maxTargets(),
                new JdkProxies(index, facts.scan()), returned, BeanFields.of(facts, live), objectClass);
        return new Summaries(index, resolver, models(), options);
    }
}
