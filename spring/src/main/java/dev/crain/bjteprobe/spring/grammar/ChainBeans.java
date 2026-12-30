package dev.crain.bjteprobe.spring.grammar;

import dev.crain.bjteprobe.code.CodeIndex;
import dev.crain.bjteprobe.code.MethodKey;
import dev.crain.bjteprobe.code.MethodRef;
import dev.crain.bjteprobe.code.TypeInfo;
import dev.crain.bjteprobe.code.TypeName;
import dev.crain.bjteprobe.core.Applicability;
import dev.crain.bjteprobe.core.Diagnostic;
import dev.crain.bjteprobe.core.Fact;
import dev.crain.bjteprobe.core.Location;
import dev.crain.bjteprobe.core.StableId;
import dev.crain.bjteprobe.core.Tri;
import dev.crain.bjteprobe.core.VersionRange;
import dev.crain.bjteprobe.core.Vocabulary;
import dev.crain.bjteprobe.dataflow.Summary;
import dev.crain.bjteprobe.dataflow.Val;
import dev.crain.bjteprobe.dataflow.grammar.Trace;
import dev.crain.bjteprobe.query.schema.Extraction;
import dev.crain.bjteprobe.query.schema.FactStrategy;
import dev.crain.bjteprobe.spring.beans.Bean;
import dev.crain.bjteprobe.spring.beans.BeanFacts;
import dev.crain.bjteprobe.spring.flow.SpringFlow;
import dev.crain.bjteprobe.spring.grammar.SecurityEffect.AnyRequest;
import dev.crain.bjteprobe.spring.grammar.SecurityEffect.Access;
import dev.crain.bjteprobe.spring.grammar.SecurityEffect.Api;
import dev.crain.bjteprobe.spring.grammar.SecurityEffect.Authentication;
import dev.crain.bjteprobe.spring.grammar.SecurityEffect.Authorize;
import dev.crain.bjteprobe.spring.grammar.WebSecurityEffect.Mechanism;
import dev.crain.bjteprobe.spring.platform.SpringComponents;
import dev.crain.bjteprobe.spring.vocabulary.SpringSecurity;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * Servlet security chains no application method builds through {@code HttpSecurity}, as rows of {@code trace}'s
 * {@code httpSecurity} grammar, so that every statement over the chains (a {@code ROOT} step in state {@code HTTP},
 * owned by its bean) sees them:
 *
 * <ul>
 *   <li>A {@code SecurityFilterChain} {@code @Bean} method that returns {@code new DefaultSecurityFilterChain(matcher,
 *       filters...)}: a chain whose one step is its matcher, a {@code SecurityMatcher} read as {@code securityMatcher(..)}'s
 *       {@code RequestMatcher} argument is. With no filters, no rule decides its requests and none is missing; with
 *       filters, what they do isn't read, and the chain is partial ({@code CHAIN_FILTERS_UNREAD}).</li>
 *   <li>Any other {@code SecurityFilterChain} {@code @Bean} method that never receives an {@code HttpSecurity}: a chain
 *       with its root only, partial ({@code CHAIN_UNREAD}), since which requests it handles isn't read.</li>
 *   <li>Security 5.x: a {@code WebSecurityConfigurerAdapter} whose classes don't override {@code configure(HttpSecurity)}
 *       gets the adapter's own, which every 5.7 and 5.8 release ships with the same body (javap of
 *       spring-security-config 5.7.11 and 5.8.16): {@code authorizeRequests(r -> r.anyRequest().authenticated())},
 *       {@code formLogin()}, {@code httpBasic()}. Its steps are the trace of that method as the adapter's class inherits
 *       it, so {@code chainOf} owns it as it owns an overriding {@code configure}.</li>
 * </ul>
 */
public final class ChainBeans {
    /** The chain beans built without {@code HttpSecurity}: {@code DefaultSecurityFilterChain} is in 5.7.11 to 7.2.0. */
    public static final FactStrategy RAW_CHAINS = FactStrategy.of("grammar.raw-chains", Applicability.ALWAYS, List.of(GrammarFacts.TRACE),
            ChainBeans::rawChains);

    /** Security 5.x's adapter default chain: the adapter is gone from 6.0. */
    public static final FactStrategy ADAPTER_DEFAULTS = FactStrategy.of("grammar.adapter-defaults",
            Applicability.inRange(SpringComponents.SPRING_SECURITY, VersionRange.between("5.7", "6.0")), List.of(GrammarFacts.TRACE),
            ChainBeans::adapterDefaults);

    private static final String GRAMMAR = HttpSecurityGrammar.GRAMMAR.name();

    private ChainBeans() {
    }

    public static List<FactStrategy> strategies() {
        return List.of(RAW_CHAINS, ADAPTER_DEFAULTS);
    }

    private static void rawChains(Extraction extraction) {
        Vocabulary vocabulary = extraction.scan().vocabulary();
        Set<String> chainTypes = vocabulary.resolve(SpringSecurity.SECURITY_FILTER_CHAIN).names();
        Optional<CodeIndex> code = extraction.scan().facet(CodeIndex.class);
        if (chainTypes.isEmpty() || code.isEmpty()) {
            return;
        }
        Set<String> defaults = vocabulary.resolve(SpringSecurity.DEFAULT_SECURITY_FILTER_CHAIN).names();
        // The methods whose trace has a chain of the HttpSecurity the container gives them.
        Set<MethodRef> rooted = new HashSet<>();
        for (Trace<SecurityState, SecurityEffect> trace : Traces.security(extraction)) {
            if (trace.steps().stream().anyMatch(step -> step.outcome() == Trace.Outcome.ROOT && step.states().contains(SecurityState.HTTP))) {
                rooted.add(trace.method());
            }
        }
        for (Bean bean : beansOf(extraction, code.get(), chainTypes)) {
            // The code Spring runs to make the chain: an override of the @Bean method, where the configuration class has one.
            MethodRef method = bean.factoryCode(code.get().hierarchy()).orElse(null);
            if (method == null || bean.kind() != Bean.Kind.BEAN_METHOD || rooted.contains(method)) {
                continue;
            }
            Optional<Val> returned = SpringFlow.summaries(extraction).summary(method).flatMap(Summary::returned);
            if (returned.orElse(null) instanceof Val.Obj made && defaults.contains(made.type().binaryName()) && !made.args().isEmpty()) {
                Location root = TraceStep.location(made.site());
                List<TraceStep<?>> rows = new ArrayList<>();
                rows.add(step(extraction, method, root, 0, -1, "ROOT", "HTTP", "", made.render(), Optional.empty(), root,
                        "HTTP <- " + made.render(), Optional.empty(), List.of()));
                RequestMatcherReading.Read read = RequestMatcherReading.all(List.of(made.args().getFirst()), made.site());
                SecurityEffect matcher = new SecurityEffect.SecurityMatcher(read.kind(), read.httpMethod(), read.patterns(), read.type(),
                        List.of(made.args().getFirst()));
                rows.add(step(extraction, method, root, 1, 0, "RECOGNISED", "HTTP", "<init>", made.args().getFirst().render(), Optional.of(matcher),
                        root, "HTTP: new " + made.type().simpleName() + "(" + made.args().getFirst().render() + ")", Optional.empty(), List.of()));
                rows.forEach(row -> extraction.add(GrammarFacts.TRACE, Fact.of(row)));
                List<Val> filters = made.args().subList(1, made.args().size());
                if (!filters.stream().allMatch(ChainBeans::noFilters)) {
                    extraction.partial(GrammarFacts.TRACE, root);
                    extraction.diagnose(GrammarFacts.TRACE, root, Diagnostic.warning("CHAIN_FILTERS_UNREAD", GRAMMAR + ": the chain bean " + bean.name()
                            + " is new " + made.type().simpleName() + "(..) with filters (" + filters.stream().map(Val::render)
                            .reduce((a, b) -> a + ", " + b).orElse("") + ") the trace doesn't read; what they authorize isn't known", root));
                }
            } else {
                Location root = bean.source();
                extraction.add(GrammarFacts.TRACE, Fact.of(step(extraction, method, root, 0, -1, "ROOT", "HTTP", "",
                        returned.map(Val::render).orElse(""), Optional.empty(), root, "HTTP <- " + returned.map(Val::render).orElse(method.name()),
                        Optional.empty(), List.of())));
                extraction.partial(GrammarFacts.TRACE, root);
                extraction.diagnose(GrammarFacts.TRACE, root, Diagnostic.warning("CHAIN_UNREAD", GRAMMAR + ": the chain bean " + bean.name()
                        + " isn't built through HttpSecurity or new DefaultSecurityFilterChain(..)" + returned.map(value -> " (it is "
                        + value.render() + ")").orElse("") + ": which requests it handles and what it authorizes aren't read", root));
            }
        }
    }

    /** No filter: an empty varargs array, or none. */
    private static boolean noFilters(Val filters) {
        return filters instanceof Val.ArrayOf array && array.elements().isEmpty() && array.anyIndex().isEmpty();
    }

    private static void adapterDefaults(Extraction extraction) {
        Vocabulary vocabulary = extraction.scan().vocabulary();
        Set<String> adapters = vocabulary.resolve(SpringSecurity.WEB_SECURITY_CONFIGURER_ADAPTER).names();
        Set<String> http = vocabulary.resolve(SpringSecurity.HTTP_SECURITY).names();
        Optional<CodeIndex> code = extraction.scan().facet(CodeIndex.class);
        if (adapters.isEmpty() || http.isEmpty() || code.isEmpty()) {
            return;
        }
        MethodKey configure = new MethodKey("configure", "(L" + http.iterator().next().replace('.', '/') + ";)V");
        for (Bean bean : beansOf(extraction, code.get(), adapters)) {
            if (bean.kind() == Bean.Kind.BEAN_METHOD || overrides(code.get(), bean.beanClass(), configure, adapters)) {
                continue;
            }
            MethodRef method = new MethodRef(bean.beanClass(), configure);
            Location root = Location.member(bean.beanClass().binaryName(), configure.render());
            List<SecurityEffect> effects = List.of(new Authorize(Api.EXPRESSIONS), new AnyRequest(), new Access("authenticated", List.of()),
                    new Authentication(Mechanism.FORM_LOGIN), new Authentication(Mechanism.HTTP_BASIC));
            String[] calls = {"authorizeRequests", "anyRequest", "authenticated", "formLogin", "httpBasic"};
            String[] states = {"HTTP", "URLS", "RULE", "HTTP", "HTTP"};
            int[] receivers = {0, 1, 2, 0, 0};
            List<TraceStep<?>> rows = new ArrayList<>();
            rows.add(step(extraction, method, root, 0, -1, "ROOT", "HTTP", "", "p0(http)", Optional.empty(), root, "HTTP <- p0(http)",
                    Optional.empty(), List.of()));
            for (int i = 0; i < effects.size(); i++) {
                int index = i + 1;
                // The rule's subject is the matcher before it (anyRequest), whose follower it is.
                Optional<TraceStep.Subject<SecurityEffect>> subject = index == 3 ? Optional.of(new TraceStep.Subject<>(2, effects.get(1)))
                        : Optional.empty();
                List<TraceStep.Follower<SecurityEffect>> followers = index == 2 ? List.of(new TraceStep.Follower<>(3, Optional.of(effects.get(2)), "",
                        root)) : List.of();
                rows.add(step(extraction, method, root, index, receivers[i], "RECOGNISED", states[i], calls[i], "", Optional.of(effects.get(i)), root,
                        "  " + states[i] + "." + calls[i] + "() " + effects.get(i).render() + " (WebSecurityConfigurerAdapter's own)", subject, followers));
            }
            rows.forEach(row -> extraction.add(GrammarFacts.TRACE, Fact.of(row)));
        }
    }

    /** Whether {@code type} or a superclass below the adapter declares {@code configure(HttpSecurity)}. */
    private static boolean overrides(CodeIndex code, TypeName type, MethodKey configure, Set<String> adapters) {
        Optional<TypeName> current = Optional.of(type);
        for (int guard = 0; current.isPresent() && guard < 32; guard++) {
            if (adapters.contains(current.get().binaryName()) || current.get().equals(TypeName.OBJECT)) {
                return false;
            }
            Optional<TypeInfo> info = code.type(current.get());
            if (info.isEmpty()) {
                // A class the scan can't read: whether it overrides isn't known, so don't claim the adapter's default.
                return true;
            }
            if (info.get().method(configure).isPresent()) {
                return true;
            }
            current = info.get().superclass();
        }
        return true;
    }

    /** The application's beans of one of {@code types}, or a subtype, that may be there. */
    private static List<Bean> beansOf(Extraction extraction, CodeIndex code, Set<String> types) {
        return extraction.rows(BeanFacts.BEAN).stream().filter(row -> row.truth() != Tri.FALSE).map(Fact::value)
                .filter(bean -> types.stream().anyMatch(name -> bean.beanClass().binaryName().equals(name)
                        || code.hierarchy().isSubtype(bean.beanClass(), TypeName.of(name)) == Tri.TRUE)).toList();
    }

    private static TraceStep<SecurityEffect> step(Extraction extraction, MethodRef method, Location root, int index, int receiver, String outcome,
            String state, String call, String args, Optional<SecurityEffect> effect, Location location, String text,
            Optional<TraceStep.Subject<SecurityEffect>> subject, List<TraceStep.Follower<SecurityEffect>> followers) {
        return new TraceStep<>(StableId.of(extraction.scan(), "trace", GRAMMAR, method.render(), "chain", Integer.toString(index)), GRAMMAR, method,
                root, index, receiver, 0, outcome, state, call, args, effect, "", location, text, subject, followers);
    }
}
