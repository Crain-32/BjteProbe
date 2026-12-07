package dev.crain.bjteprobe.spring.flow;

import dev.crain.bjteprobe.code.AnnotationValue;
import dev.crain.bjteprobe.code.CodeIndex;
import dev.crain.bjteprobe.code.JvmType;
import dev.crain.bjteprobe.code.MethodInfo;
import dev.crain.bjteprobe.code.MethodKey;
import dev.crain.bjteprobe.code.MethodRef;
import dev.crain.bjteprobe.code.TypeInfo;
import dev.crain.bjteprobe.code.TypeName;
import dev.crain.bjteprobe.code.annotations.Annotated;
import dev.crain.bjteprobe.code.annotations.Merged;
import dev.crain.bjteprobe.code.annotations.MergedAnnotations;
import dev.crain.bjteprobe.code.ir.FieldRef;
import dev.crain.bjteprobe.code.calls.CallSite;
import dev.crain.bjteprobe.codequery.CodeTypes;
import dev.crain.bjteprobe.codequery.CodeUses;
import dev.crain.bjteprobe.code.calls.Dispatch;
import dev.crain.bjteprobe.codequery.LiveCode;
import dev.crain.bjteprobe.core.Completeness;
import dev.crain.bjteprobe.core.Diagnostic;
import dev.crain.bjteprobe.core.Assumption;
import dev.crain.bjteprobe.core.Evidence;
import dev.crain.bjteprobe.core.Fact;
import dev.crain.bjteprobe.core.Location;
import dev.crain.bjteprobe.core.Symbol.TypeSym;
import dev.crain.bjteprobe.core.Tri;
import dev.crain.bjteprobe.dataflow.CallResolver;
import dev.crain.bjteprobe.dataflow.ChaResolver;
import dev.crain.bjteprobe.dataflow.FlowSearch;
import dev.crain.bjteprobe.dataflow.Invocation;
import dev.crain.bjteprobe.dataflow.Site;
import dev.crain.bjteprobe.dataflow.Summary;
import dev.crain.bjteprobe.dataflow.Val;
import dev.crain.bjteprobe.query.schema.FactAccess;
import dev.crain.bjteprobe.query.schema.MultiAttr;
import dev.crain.bjteprobe.query.schema.Rows;
import dev.crain.bjteprobe.query.schema.Fn1;
import dev.crain.bjteprobe.query.schema.FunctionContext;
import dev.crain.bjteprobe.query.schema.ListType;
import dev.crain.bjteprobe.query.schema.Prim;
import dev.crain.bjteprobe.spring.annotations.AnnotationFacts;
import dev.crain.bjteprobe.spring.annotations.SpringAnnotations;
import dev.crain.bjteprobe.spring.beans.Autowiring;
import dev.crain.bjteprobe.spring.beans.Bean;
import dev.crain.bjteprobe.spring.beans.BeanFacts;
import dev.crain.bjteprobe.spring.beans.BeanOrder;
import dev.crain.bjteprobe.spring.beans.Enabled;
import dev.crain.bjteprobe.spring.beans.StartupRefused;
import dev.crain.bjteprobe.spring.environment.ConfigAssumptions;
import dev.crain.bjteprobe.spring.environment.ConfigView;
import dev.crain.bjteprobe.spring.flow.Advice.Family;
import dev.crain.bjteprobe.spring.flow.ProxyDefaults.AdviceDefault;
import dev.crain.bjteprobe.spring.flow.ProxyDefaults.ClassLevel;
import dev.crain.bjteprobe.spring.flow.ProxyDefaults.ProxyingDefault;
import dev.crain.bjteprobe.spring.vocabulary.SpringAop;
import dev.crain.bjteprobe.spring.vocabulary.SpringSecurity;
import java.lang.reflect.AccessFlag;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;

/**
 * Calls through Spring: {@code targets(c)}, {@code proxied(c)} and {@code advice(c)}, functions of spring.dataflow over
 * the code built-in's call sites. They are the implied joins the spring domain supplies (see
 * {@code docs/query-language.md}): without {@code with domain spring} a query sees only {@code c.target}, the method
 * the instruction names.
 *
 * <ul>
 *   <li><b>{@code targets(c)}</b>: the methods the call may run. A call on a bean's injected field runs the method of each
 *       bean that could be injected there ({@code enabled(b)} not FALSE under the statement's assumptions); when several
 *       could, the list has each one's and is TRUE ("may run": an ambiguous call is read as a branch), with an
 *       {@code AMBIGUOUS} note ({@link dev.crain.bjteprobe.core.Fact#ambiguous()}). That is for a field Spring
 *       injects; how the field is set is read too ({@link BeanFields}): one assigned with {@code new X(..)} runs
 *       {@code X}'s method, never through a proxy, and one whose value isn't known runs what the class hierarchy lists,
 *       UNKNOWN, with the reason. A bean a {@code @Bean} method makes with {@code Proxy.newProxyInstance} runs its
 *       {@code InvocationHandler}'s {@code invoke}, read from the dataflow of that method; a proxy made in the calling
 *       method likewise. Anything else is what
 *       {@link FlowSearch}'s call-site index resolved through the class hierarchy and the beans; a static, special or
 *       constructor call, the method itself. Where the class hierarchy gave up (more application implementations than
 *       its bound), the method the call names, UNKNOWN: the list is incomplete.</li>
 *   <li><b>{@code proxied(c)}</b>: whether a proxy stands between caller and target: a JDK proxy, or Spring's, which
 *       exists when an advisor applies to some method of the bean's class. FALSE for a self-call (the receiver is
 *       {@code this}), a static, constructor or {@code super} call, a call on an object made with {@code new}, a call
 *       whose targets no advisor could apply to, and a method the proxy can't advise (static, private or, under CGLIB,
 *       final; under a JDK proxy, one no proxied interface declares). UNKNOWN where the receiver may or may not be a
 *       proxied bean, where an enabling configuration's conditions are undecided, or where an {@code @Aspect} bean or
 *       another post-processor ({@code @Validated}, {@code @Repository}) may proxy it, which isn't read. Where
 *       several beans could serve the call, settled when every candidate agrees, else UNKNOWN with the
 *       {@code AMBIGUOUS} note.</li>
 *   <li><b>{@code advice(c)}</b>: what the proxy runs around the call, outermost first: {@link Advice} entries, typed, with
 *       their attributes. Empty unless {@code proxied(c)} may hold. As {@code proxied(c)} where several beans could
 *       serve the call.</li>
 * </ul>
 *
 * <p>The version facts are the {@link ProxyDefaults} relations: Boot's class proxying by default, each advisor's order
 * and visibility, {@code @Async}'s place and proxy, and method security's interceptor orders. The call-site index and
 * the bean model are built once per scan, version context and assumptions, on the first call of one of these
 * functions (or a sink-only flow, which shares the index); what depends on assumptions (enabled beans, properties) is
 * kept per assumptions.
 */
public final class Proxies {
    /** {@code targets(c)}: the methods a call may run, through the class hierarchy, the beans and JDK proxies. */
    public static final Fn1<CallSite, List<MethodRef>> TARGETS = Fn1.of("targets", ListType.of(CodeTypes.METHOD), "call", CodeTypes.CALL_SITE,
            (call, context) -> resolve(call, context).targets());

    /** {@code proxied(c)}: whether a proxy (Spring's or a JDK one) stands between the caller and the target. */
    public static final Fn1<CallSite, Tri> PROXIED = Fn1.of("proxied", Prim.BOOL, "call", CodeTypes.CALL_SITE,
            (call, context) -> resolve(call, context).proxied());

    /** {@code advice(c)}: what Spring's proxy runs around the call, outermost first. */
    public static final Fn1<CallSite, List<Advice>> ADVICE = Fn1.of("advice", ListType.of(Advice.TYPE), "call", CodeTypes.CALL_SITE,
            (call, context) -> resolve(call, context).advice());

    /** How {@code targets(c)}'s reason starts where the class hierarchy gave up listing what the call may run. */
    private static final String GAVE_UP = "the class hierarchy gave up: ";

    private static final Object MODEL = new Object();

    private Proxies() {
    }

    /** What the three functions say of one call. */
    record Resolution(Fact<List<MethodRef>> targets, Fact<Tri> proxied, Fact<List<Advice>> advice) {
        static Resolution direct(List<MethodRef> targets, Tri truth, String why, Location at) {
            Evidence because = new Evidence(why, at);
            return new Resolution(Fact.of(targets).withTruth(truth).because(because), Fact.of(Tri.FALSE, because), Fact.of(List.of(), because));
        }
    }

    static Resolution resolve(CallSite call, FunctionContext context) {
        return model(context).setup(context).resolve(call);
    }

    /**
     * {@code targets(c)} as the spring domain's dispatch for the call graph ({@link SpringDispatch}): the list, or
     * nothing where it doesn't name every method the call may run (the class hierarchy gave up; or it names an
     * application method with no code, for an object whose class isn't known), so the engine's class hierarchy, which
     * lists them all, answers.
     */
    static Optional<Dispatch.Targets> dispatch(CallSite call, FunctionContext context) {
        Fact<List<MethodRef>> targets = resolve(call, context).targets();
        if (targets.evidence().stream().anyMatch(evidence -> evidence.fact().startsWith(GAVE_UP))) {
            return Optional.empty();
        }
        // An application method with no code (an interface's) never runs itself: listed, it stands for whatever
        // implements it on an object whose class isn't known, which the list doesn't name. The class hierarchy does.
        CodeIndex index = context.scan().require(CodeIndex.class);
        if (targets.value() != null && targets.value().stream().anyMatch(method -> abstractInApplication(method, index))) {
            return Optional.empty();
        }
        return Optional.of(new Dispatch.Targets(targets));
    }

    private static boolean abstractInApplication(MethodRef method, CodeIndex index) {
        return index.origin(method.owner()) == dev.crain.bjteprobe.code.input.Origin.APPLICATION && index.type(method.owner())
                .flatMap(type -> type.method(method.key())).map(info -> !info.hasCode() && !info.is(java.lang.reflect.AccessFlag.NATIVE))
                .orElse(false);
    }

    /** What {@code targets(c)} depends on besides the scan: the setting and assumptions its model is kept under. */
    static Object dispatchKey(FunctionContext context) {
        return List.of(List.copyOf(context.assumptions()), LiveCode.of(context));
    }

    /**
     * {@code targets(c)} for the call an invocation makes: {@code flow}'s dispatch ({@link TargetsResolver}) is this
     * answer, so {@code flow} has no call resolution of its own. Read from the invocation itself, not the call-site
     * index, which this answer builds.
     */
    static Fact<List<MethodRef>> targets(Invocation invocation, FunctionContext context) {
        return model(context).setup(context).resolve(invocation).targets();
    }

    private static Model model(FunctionContext context) {
        // Under ignoreDeadCode a hand-made site counts only in code an entry point reaches (BeanFields); which code
        // that is depends on the domains in scope (LiveCode's contributors), so the memo is keyed by it.
        LiveCode live = LiveCode.of(context);
        return context.memo(List.of(MODEL, List.copyOf(context.assumptions()), live), () -> new Model(context, live));
    }

    /**
     * For {@link CallSiteIndex}: what a statement in {@code context} that reads {@code targets(c)} builds first (the
     * model, with the call-site index's search, and the setup for its assumptions), as it builds them; the search's index
     * is left for the prime to build in steps.
     */
    static FlowSearch prepare(FunctionContext context) {
        Model model = model(context);
        model.setup(context);
        return model.search;
    }

    // ---- The per-scan model ----

    /** Built once per scan and version context: the call-site index, the beans, and what proxies them by version. */
    private static final class Model {
        private final FlowSearch search;
        private final CodeIndex index;
        private final MergedAnnotations annotations;
        private final List<Bean> beans;
        private final List<ProxyingDefault> booting;
        private final List<AdviceDefault> families;
        private final JdkProxies jdk;
        private final Set<String> transactionAutoConfiguration;
        private final Set<String> transactionAutoConfigurationNames;
        private final Set<String> callbackInterfaces = new TreeSet<>();
        private final Set<String> otherProxying = new TreeSet<>();
        private final Set<String> aspects;
        private final Map<List<Assumption>, Setup> setups = new HashMap<>();
        private final Map<MethodRef, Map<Integer, FlowSearch.CallSite>> sites = new ConcurrentHashMap<>();
        /** How each bean field is set. */
        private final BeanFields fields;
        /** The class hierarchy's answer for a call, read from the invocation, which {@code targets(c)} narrows. */
        private final ChaResolver hierarchy;

        Model(FunctionContext context, LiveCode live) {
            this.search = Flows.search(context);
            this.index = context.scan().require(CodeIndex.class);
            this.annotations = SpringAnnotations.of(context);
            this.beans = context.rows(BeanFacts.BEAN).stream().filter(fact -> fact.truth() != Tri.FALSE).map(Fact::value).toList();
            this.booting = context.rows(ProxyDefaults.PROXYING_DEFAULT).stream().filter(fact -> fact.truth() != Tri.FALSE).map(Fact::value).toList();
            List<AdviceDefault> rows = new ArrayList<>();
            context.rows(ProxyDefaults.ADVICE_DEFAULT).stream().filter(fact -> fact.truth() != Tri.FALSE).forEach(fact -> rows.add(fact.value()));
            context.rows(ProxyDefaults.METHOD_SECURITY_ADVICE).stream().filter(fact -> fact.truth() != Tri.FALSE).forEach(fact -> rows.add(fact.value()));
            this.families = List.copyOf(rows);
            this.jdk = new JdkProxies(index, context.scan());
            this.transactionAutoConfiguration = context.scan().vocabulary().resolve(SpringAop.TRANSACTION_AUTO_CONFIGURATION).names();
            // Every version's names, which an assumption may name whatever the scan has.
            this.transactionAutoConfigurationNames = new java.util.HashSet<>();
            SpringAop.TRANSACTION_AUTO_CONFIGURATION.candidates().forEach(candidate -> transactionAutoConfigurationNames.add(candidate.name()));
            this.transactionAutoConfigurationNames.addAll(transactionAutoConfiguration);
            for (TypeSym callback : List.of(SpringAop.AWARE, SpringAop.INITIALIZING_BEAN, SpringAop.DISPOSABLE_BEAN, SpringAop.CLOSEABLE,
                    SpringAop.AUTO_CLOSEABLE)) {
                callbackInterfaces.addAll(AnnotationFacts.names(callback, context.scan()));
            }
            otherProxying.addAll(context.scan().vocabulary().resolve(SpringAop.VALIDATED).names());
            // Boot's PersistenceExceptionTranslationAutoConfiguration proxies @Repository classes when spring-tx is there.
            if (!context.scan().vocabulary().resolve(SpringAop.TRANSACTIONAL).names().isEmpty()) {
                otherProxying.addAll(context.scan().vocabulary().resolve(dev.crain.bjteprobe.spring.vocabulary.SpringFramework.REPOSITORY).names());
            }
            this.aspects = context.scan().vocabulary().resolve(SpringAop.ASPECT).names();
            this.fields = BeanFields.of(context, live);
            this.hierarchy = new ChaResolver(index, search.summaries().options().maxTargets());
        }

        synchronized Setup setup(FunctionContext context) {
            List<Assumption> key = List.copyOf(context.assumptions());
            Setup known = setups.get(key);
            if (known == null) {
                known = new Setup(this, context);
                setups.put(key, known);
            }
            return known;
        }

        /** The call-site index's entry for a call instruction: by its method and bytecode offset. */
        Optional<FlowSearch.CallSite> site(CallSite call) {
            if (!(call.location() instanceof Location.InCode code)) {
                return Optional.empty();
            }
            Map<Integer, FlowSearch.CallSite> byOffset = sites.computeIfAbsent(call.method(), method -> {
                Map<Integer, FlowSearch.CallSite> map = new HashMap<>();
                for (FlowSearch.CallSite site : search.calls(method)) {
                    if (site.invocation().site().method().equals(method)) {
                        map.putIfAbsent(site.invocation().site().bci(), site);
                    }
                }
                return map;
            });
            return Optional.ofNullable(byOffset.get(code.offset()));
        }

        boolean isProxyCreation(Val value) {
            return jdk.isCreation(value);
        }

        /** What a JDK proxy runs: {@code InvocationHandler#invoke} of its handler ({@link JdkProxies#handlers}). */
        List<MethodRef> handlerTargets(Val.Call creation) {
            return jdk.handlers(creation);
        }

        /** The {@code Proxy.newProxyInstance} a {@code @Bean} method returns, read from its summary. */
        Optional<Val.Call> proxyBean(Bean bean) {
            if (bean.factoryMethod().isEmpty()) {
                return Optional.empty();
            }
            Optional<Val> returned = search.summaries().summary(bean.factoryCode(index.hierarchy()).orElseThrow()).flatMap(Summary::returned);
            return returned.filter(this::isProxyCreation).map(Val.Call.class::cast);
        }

        Optional<MethodInfo> info(MethodRef method) {
            return index.type(method.owner()).flatMap(type -> type.methods().stream().filter(info -> info.ref().equals(method)).findFirst());
        }

        /** The interfaces a JDK proxy of {@code type} implements: every one, not Spring's or the JDK's callbacks, that declares a method. */
        Set<TypeName> proxiedInterfaces(TypeName type) {
            Set<TypeName> all = new LinkedHashSet<>();
            collectInterfaces(type, all, 0);
            Set<TypeName> reasonable = new LinkedHashSet<>();
            for (TypeName candidate : all) {
                boolean callback = callbackInterfaces.stream().anyMatch(name -> candidate.binaryName().equals(name)
                        || index.hierarchy().isSubtype(candidate, TypeName.of(name)) == Tri.TRUE);
                boolean declares = index.type(candidate).map(info -> !info.methods().isEmpty()).orElse(true);
                if (!callback && declares) {
                    reasonable.add(candidate);
                }
            }
            return reasonable;
        }

        private void collectInterfaces(TypeName type, Set<TypeName> into, int depth) {
            Optional<TypeInfo> info = index.type(type);
            if (info.isEmpty() || depth > 32) {
                return;
            }
            for (TypeName iface : info.get().interfaces()) {
                if (into.add(iface)) {
                    collectInterfaces(iface, into, depth + 1);
                }
            }
            info.get().superclass().ifPresent(superclass -> collectInterfaces(superclass, into, depth + 1));
        }
    }

    /** What one set of assumptions decides: which families are on, their orders, and whether classes are proxied. */
    private static final class Setup {
        private final Model model;
        private final FactAccess facts;
        private final List<Assumption> assumptions;
        /** Each family's state: whether its enabler is on, and its order and switches. */
        private final Map<AdviceDefault, Fact<Long>> enabled = new LinkedHashMap<>();
        private final Fact<Tri> classProxying;
        private final Fact<Tri> asyncClassProxying;
        private final Map<Bean, Fact<Tri>> beanEnabled = new ConcurrentHashMap<>();
        private final Map<TypeName, List<Fact<Advice>>> classAdvised = new ConcurrentHashMap<>();
        private final Map<List<Object>, List<Fact<Advice>>> advised = new ConcurrentHashMap<>();
        private final Map<CallSite, Resolution> resolved = new ConcurrentHashMap<>();
        /** Flow's calls, by invocation (not computeIfAbsent: resolving one may resolve another). */
        private final Map<Invocation, Resolution> invoked = new HashMap<>();

        Setup(Model model, FunctionContext context) {
            this.model = model;
            this.facts = context;
            this.assumptions = List.copyOf(context.assumptions());
            Fact<Tri> forced = Fact.of(Tri.FALSE);
            Fact<Tri> asyncForced = Fact.of(Tri.FALSE);
            for (AdviceDefault family : model.families) {
                enabled.put(family, enablement(family));
            }
            // Boot's AopAutoConfiguration forces class proxying unless a property says no.
            if (!model.booting.isEmpty()) {
                ProxyingDefault boot = model.booting.getFirst();
                ConfigView view = ConfigView.of(context, assumptions);
                Fact<Optional<String>> auto = view.valueOrDefault(boot.autoKey());
                Fact<Optional<String>> classes = view.valueOrDefault(boot.classKey());
                Tri on = notFalse(auto).and(notFalse(classes)).and(boot.classProxying());
                forced = Fact.of(on).because(new Evidence(boot.reason() + (on == Tri.TRUE ? "" : on == Tri.FALSE ? ", but " + boot.autoKey() + " or "
                        + boot.classKey() + " is false" : "; " + boot.autoKey() + " or " + boot.classKey() + " is undecided"), boot.source()))
                        .and(auto).and(classes).withValue(on);
            }
            // An @Enable... annotation with proxyTargetClass = true forces it for the auto-proxy creator they share.
            for (TypeSym enabler : List.of(SpringAop.ENABLE_TRANSACTION_MANAGEMENT, SpringAop.ENABLE_CACHING, SpringSecurity.ENABLE_METHOD_SECURITY,
                    SpringSecurity.ENABLE_GLOBAL_METHOD_SECURITY, SpringAop.ENABLE_ASPECTJ_AUTO_PROXY)) {
                Fact<Tri> asks = asksForClasses(enabler);
                if (asks.value() != Tri.FALSE && forced.value() != Tri.TRUE) {
                    forced = asks.value() == Tri.TRUE || forced.value() == Tri.FALSE ? asks : forced.withValue(Tri.UNKNOWN).and(asks);
                }
            }
            this.classProxying = forced;
            asyncForced = asksForClasses(SpringAop.ENABLE_ASYNC);
            this.asyncClassProxying = asyncForced;
        }

        /** TRUE over UNKNOWN over FALSE: the strongest enabler wins. */
        private static int rank(Tri truth) {
            return truth == Tri.TRUE ? 2 : truth == Tri.UNKNOWN ? 1 : 0;
        }

        private static Tri notFalse(Fact<Optional<String>> value) {
            if (value.value() == null) {
                return Tri.UNKNOWN;
            }
            // @ConditionalOnProperty(havingValue = "true", matchIfMissing = true): missing or "true" (any case) matches.
            Tri decided = value.value().map(text -> Tri.of(text.trim().equalsIgnoreCase("true"))).orElse(Tri.TRUE);
            return value.truth() == Tri.TRUE ? decided : decided == Tri.TRUE ? Tri.TRUE.and(value.truth()) : Tri.UNKNOWN;
        }

        /** Whether some enabled configuration's {@code enabler} asks for class proxying ({@code proxyTargetClass = true}). */
        private Fact<Tri> asksForClasses(TypeSym enabler) {
            Fact<Tri> result = Fact.of(Tri.FALSE);
            for (Map.Entry<Bean, Merged> on : enablers(enabler).entrySet()) {
                if (on.getValue().bool("proxyTargetClass").orElse(false)) {
                    Fact<Tri> bean = beanEnabled(on.getKey());
                    Fact<Tri> asks = bean.withValue(bean.value()).because(new Evidence("@" + on.getValue().type().simpleName()
                            + "(proxyTargetClass = true) forces the auto-proxy creator to proxy classes", on.getKey().source()));
                    result = result.value() == Tri.TRUE ? result : asks.value() == Tri.TRUE || result.value() == Tri.FALSE ? asks : result;
                }
            }
            return result;
        }

        /** The beans whose class carries {@code enabler}, each with the merged annotation. */
        private Map<Bean, Merged> enablers(TypeSym enabler) {
            return enablers(AnnotationFacts.names(enabler, facts.scan()));
        }

        private Map<Bean, Merged> enablers(TypeName enabler) {
            return enablers(Set.of(enabler.binaryName()));
        }

        private Map<Bean, Merged> enablers(Set<String> names) {
            Map<Bean, Merged> found = new LinkedHashMap<>();
            for (Bean bean : model.beans) {
                if (bean.kind() == Bean.Kind.BEAN_METHOD) {
                    continue;
                }
                model.annotations.findAny(new Annotated.OnType(bean.beanClass()), names, MergedAnnotations.Search.DIRECT)
                        .ifPresent(merged -> found.put(bean, merged));
            }
            return found;
        }

        private Tri beanEnabledTruth(Bean bean) {
            return beanEnabled(bean).value();
        }

        Fact<Tri> beanEnabled(Bean bean) {
            return beanEnabled.computeIfAbsent(bean, key -> Enabled.of(key, facts, assumptions));
        }

        /**
         * Whether a family's advisor is registered, as its order: TRUE with the order when an enabled configuration
         * carries its enabler (and the switch it needs is on, and mode is PROXY), FALSE when none does, UNKNOWN between.
         */
        private Fact<Long> enablement(AdviceDefault family) {
            Map<Bean, Merged> on = enablers(family.enabler());
            Fact<Long> result = null;
            for (Map.Entry<Bean, Merged> entry : on.entrySet()) {
                Merged merged = entry.getValue();
                if (!family.switchAttribute().isEmpty() && !merged.bool(family.switchAttribute()).orElse(false)) {
                    continue;
                }
                long order = family.order();
                if (family.orderAttribute().equals("order")) {
                    order = integer(merged, "order").orElse(family.order());
                } else if (family.orderAttribute().equals("offset")) {
                    order = family.order() + integer(merged, "offset").orElse(0L);
                }
                Fact<Tri> bean = beanEnabled(entry.getKey());
                String mode = merged.enumNames("mode").stream().findFirst().orElse("PROXY");
                Tri truth = mode.equals("PROXY") ? bean.value() : Tri.UNKNOWN;
                Fact<Long> fact = bean.withValue(order).withTruth(truth).because(new Evidence("@" + merged.type().simpleName() + " on "
                        + entry.getKey().beanClass().simpleName() + (mode.equals("PROXY") ? "" : ", mode " + mode + ": woven, not proxied, which "
                                + "isn't read") + ": " + family.reason(), family.source()));
                if (result == null || rank(fact.truth()) > rank(result.truth())) {
                    result = fact;
                }
            }
            if (result != null) {
                return result;
            }
            if (family.family() == Family.TRANSACTION) {
                // An autoconfigured(..) or notAutoconfigured(..) assumption decides what the auto-configuration does.
                Optional<ConfigAssumptions.Autoconfigured> assumed = ConfigAssumptions.autoconfiguration(assumptions, model.transactionAutoConfigurationNames);
                if (assumed.isPresent()) {
                    return Fact.of((Long) family.order()).withTruth(Tri.of(assumed.get().applied())).because(new Evidence("no "
                            + "@EnableTransactionManagement; Boot's TransactionAutoConfiguration " + (assumed.get().applied()
                                    ? "is applied, as assumed, its nested configuration's TransactionManager condition included, and enables it"
                                    : "isn't applied, as assumed"), family.source()))
                            .assuming(List.of(assumed.get()));
                }
                if (!model.transactionAutoConfiguration.isEmpty()) {
                    return Fact.of((Long) family.order()).withTruth(Tri.UNKNOWN).because(new Evidence("no @EnableTransactionManagement, but Boot's "
                            + "TransactionAutoConfiguration enables it when there is a TransactionManager bean, which isn't read", family.source()));
                }
            }
            return Fact.of((Long) family.order()).withTruth(Tri.FALSE).because(new Evidence("no enabled configuration has @"
                    + family.enabler().simpleName() + (family.switchAttribute().isEmpty() ? "" : " with " + family.switchAttribute()), family.source()));
        }

        private static Optional<Long> integer(Merged merged, String attribute) {
            return merged.value(attribute).filter(AnnotationValue.Prim.class::isInstance)
                    .map(value -> ((AnnotationValue.Prim) value).value())
                    .filter(Integer.class::isInstance).map(value -> ((Integer) value).longValue());
        }

        // ---- One call ----

        Resolution resolve(CallSite call) {
            Resolution known = resolved.get(call);
            if (known == null) {
                known = compute(call);
                resolved.put(call, known);
            }
            return known;
        }

        /** {@code targets(c)} for the call an invocation makes, as {@code flow} asks it ({@link Proxies#targets}). */
        synchronized Resolution resolve(Invocation invocation) {
            Resolution known = invoked.get(invocation);
            if (known == null) {
                known = compute(call(invocation), Optional.of(invocation));
                invoked.put(invocation, known);
            }
            return known;
        }

        /** The call site an invocation is, as the code built-in would list it (its place among the calls aside). */
        private static CallSite call(Invocation invocation) {
            Site site = invocation.site();
            CallSite.CallKind kind = switch (invocation.kind()) {
                case VIRTUAL -> CallSite.CallKind.VIRTUAL;
                case INTERFACE -> CallSite.CallKind.INTERFACE;
                case SPECIAL -> CallSite.CallKind.SPECIAL;
                case STATIC -> CallSite.CallKind.STATIC;
            };
            Val receiver = invocation.receiver().orElse(null);
            CallSite.Receiver on = switch (receiver) {
                case null -> CallSite.Receiver.STATIC;
                case Val.This ignored -> CallSite.Receiver.THIS;
                case Val.Field ignored -> CallSite.Receiver.FIELD;
                case Val.Static ignored -> CallSite.Receiver.FIELD;
                case Val.Param ignored -> CallSite.Receiver.PARAM;
                case Val.Obj ignored -> CallSite.Receiver.NEW;
                case Val.Call ignored -> CallSite.Receiver.RESULT;
                default -> CallSite.Receiver.LOCAL;
            };
            Optional<FieldRef> field = receiver instanceof Val.Field read ? Optional.of(read.field())
                    : receiver instanceof Val.Static read ? Optional.of(read.field()) : Optional.empty();
            int param = receiver instanceof Val.Param read ? read.index() : -1;
            return new CallSite(site.method(), site.bci(), kind, invocation.method(), on, field, param,
                    Location.code(site.method().owner().binaryName(), site.method().key().render(), site.line(), site.bci()));
        }

        private Resolution compute(CallSite call) {
            return compute(call, model.site(call).map(FlowSearch.CallSite::invocation));
        }

        /**
         * {@code targets(c)}, {@code proxied(c)} and {@code advice(c)} of a call, from the invocation the dataflow reads
         * there (its receiver), where there is one. The class hierarchy's list is read from the invocation
         * ({@link Model#hierarchy}), not from the call-site index, which {@code flow}'s dispatch builds from this answer.
         */
        private Resolution compute(CallSite call, Optional<Invocation> invocation) {
            Location at = call.location();
            Optional<CallResolver.Dispatch> hierarchy = invocation.map(model.hierarchy::dispatch);
            List<MethodRef> resolved = hierarchy.map(CallResolver.Dispatch::targets).filter(targets -> !targets.isEmpty()).orElse(List.of(call.target()));
            // The class hierarchy lists no targets (past its bound, or no implementation with code) where the method has
            // application overrides: what gaveUp reads.
            boolean unresolved = (call.kind() == CallSite.CallKind.VIRTUAL || call.kind() == CallSite.CallKind.INTERFACE)
                    && hierarchy.isPresent() && hierarchy.get().targets().isEmpty()
                    && !model.index.hierarchy().applicationSubtypes(call.target().owner()).isEmpty();
            // The hierarchy's own mark, where it counted more implementations than its bound (a concrete class and four
            // overriding subclasses: five implementations, four subtypes).
            Optional<CallResolver.GaveUp> hierarchyGaveUp = hierarchy.flatMap(CallResolver.Dispatch::gaveUp);
            switch (call.kind()) {
                case LAMBDA, REFERENCE -> {
                    return Resolution.direct(List.of(call.target()), Tri.TRUE, "a lambda or method reference: the function object is made here, and "
                            + "its body runs where it is called", at);
                }
                case NEW -> {
                    return Resolution.direct(List.of(call.target()), Tri.TRUE, "a constructor: never through a proxy", at);
                }
                case STATIC -> {
                    return Resolution.direct(resolved, Tri.TRUE, "a static call: never through a proxy", at);
                }
                case SPECIAL -> {
                    return Resolution.direct(resolved, Tri.TRUE, "invokespecial (super, or a private method in old class files) runs the method "
                            + "itself, never through a proxy", at);
                }
                default -> {
                }
            }
            Optional<Val> receiver = invocation.flatMap(Invocation::receiver);
            if (receiver.isEmpty() && call.receiver() == CallSite.Receiver.THIS || receiver.orElse(null) instanceof Val.This) {
                return gaveUp(call, Resolution.direct(resolved, Tri.TRUE, "a self-call: the receiver is this, the target object itself, not its proxy", at), false,
                        unresolved, hierarchyGaveUp, at);
            }
            if (receiver.orElse(null) instanceof Val.Obj object && object.view()) {
                // A view a JDK model made (map.values(), list.iterator()) isn't made with new.
                return Resolution.direct(resolved, Tri.TRUE, "a call on " + object.render() + ", a view the JDK makes of what it is called on: "
                        + "not a bean", at);
            }
            if (receiver.orElse(null) instanceof Val.Obj object) {
                return Resolution.direct(resolved, Tri.TRUE, "a call on a " + object.type().simpleName() + " made here with new: not a bean", at);
            }
            if (receiver.isPresent() && model.isProxyCreation(receiver.get())) {
                List<MethodRef> handlers = model.handlerTargets((Val.Call) receiver.get());
                Evidence why = new Evidence("a JDK proxy made here with Proxy.newProxyInstance: every call runs its InvocationHandler's invoke", at);
                return new Resolution(Fact.of(handlers.isEmpty() ? resolved : handlers).withTruth(handlers.isEmpty() ? Tri.UNKNOWN : Tri.TRUE)
                        .because(why), Fact.of(Tri.TRUE, why), Fact.of(List.<Advice>of(), why));
            }
            Optional<BeanFields.Chosen> through = receiver.flatMap(value -> model.fields.through(value, bean -> beanEnabled(bean).value() != Tri.FALSE,
                    this::beanEnabledTruth));
            if (through.isPresent()) {
                // A call through the value of a field Spring injects no bean into (an empty Optional's get(), an
                // element of a null list or array, a provider's getIfAvailable()): no target, UNKNOWN, as on the field.
                return injectsNothing(through.get(), at);
            }
            if (receiver.orElse(null) instanceof Val.Field field && field.field().type() instanceof JvmType.Reference declared
                    && model.fields.holds(field.field().owner())) {
                // The field as it is set. Injected: the beans that fit the injection point; assigned with new: exactly
                // that class; anything else, or written again outside the constructor: UNKNOWN.
                Optional<BeanFields.Setting> setting = model.fields.setting(field.field().owner(), field.field(),
                        bean -> beanEnabled(bean).value() != Tri.FALSE);
                if (setting.orElse(null) instanceof BeanFields.Unknown unknown) {
                    // A final class's field holds that class or null, whatever sets it: the hierarchy's answer.
                    boolean exact = model.index.type(declared.name()).filter(type -> type.is(AccessFlag.FINAL)).isPresent();
                    return exact ? gaveUp(call, unknownReceiver(call, resolved, at), true, unresolved, hierarchyGaveUp, at) : notKnown(call, resolved, unknown.why(), at);
                }
                Optional<BeanFields.Known> known = setting.map(BeanFields.Known.class::cast);
                // Spring's choice at each injection point the field is given from (Autowiring).
                Set<Autowiring.Point> injected = known.map(BeanFields.Known::injected)
                        .orElse(Set.of(model.fields.typeOnly(field.field().owner(), field.field(), declared.name())));
                BeanFields.Chosen chosen = model.fields.chosen(injected, this::beanEnabledTruth);
                List<Resolution> parts = new ArrayList<>();
                if (!chosen.beans().isEmpty()) {
                    parts.add(throughBeans(call, chosen, field, at));
                }
                for (TypeName type : known.map(BeanFields.Known::made).orElse(Set.of()).stream().sorted(Comparator.comparing(TypeName::binaryName)).toList()) {
                    parts.add(made(call, type, known.get(), at));
                }
                if (!parts.isEmpty()) {
                    return merge(parts);
                }
                if (chosen.none().isPresent()) {
                    // Spring's choice is empty, so the field is null (or Spring fails to start) and the call reaches
                    // nothing: no target, UNKNOWN, saying so, not the class hierarchy's list.
                    return injectsNothing(chosen, at);
                }
                if (chosen.undecided().isPresent()) {
                    // Spring's choice isn't known and names no bean: the class hierarchy's list, UNKNOWN, with its
                    // reason.
                    return notKnown(call, resolved, chosen.undecided().get(), at);
                }
            }
            return gaveUp(call, unknownReceiver(call, resolved, at), true, unresolved, hierarchyGaveUp, at);
        }

        /** A call on a field Spring injects nothing into: no target, UNKNOWN, with the reason and what settled it. */
        private Resolution injectsNothing(BeanFields.Chosen chosen, Location at) {
            List<Evidence> because = new ArrayList<>();
            chosen.how().forEach(line -> because.add(new Evidence(line, at)));
            because.add(new Evidence(chosen.none().get(), at));
            Fact<List<MethodRef>> targets = Fact.<List<MethodRef>>of(List.of()).withTruth(Tri.UNKNOWN);
            Fact<Tri> proxied = Fact.of(Tri.UNKNOWN);
            Fact<List<Advice>> advice = Fact.<List<Advice>>of(List.of()).withTruth(Tri.UNKNOWN);
            for (Evidence why : because) {
                targets = targets.because(why);
                proxied = proxied.because(why);
                advice = advice.because(why);
            }
            return new Resolution(targets, proxied, advice);
        }

        /**
         * A call on a bean's field whose value isn't known (assigned from a call or a static, written again outside the
         * constructor, ...): what the class hierarchy lists, UNKNOWN, with the reason, as the field may hold any object
         * of its type, a proxied bean among them.
         */
        private Resolution notKnown(CallSite call, List<MethodRef> resolved, String why, Location at) {
            Resolution base = unknownReceiver(call, resolved, at);
            Evidence because = new Evidence(why, at);
            Fact<Tri> proxied = base.proxied();
            Fact<List<Advice>> advice = base.advice();
            if (proxied.value() == Tri.FALSE) {
                proxied = proxied.withValue(Tri.UNKNOWN).because(because);
                advice = advice.withTruth(Tri.UNKNOWN).because(because);
            }
            return new Resolution(base.targets().withTruth(Tri.UNKNOWN).because(because), proxied, advice);
        }

        /** A call on a bean's field assigned a new {@code type}: that class's method, never proxied. */
        private Resolution made(CallSite call, TypeName type, BeanFields.Known how, Location at) {
            Optional<MethodInfo> target = model.index.hierarchy().dispatch(type, call.target());
            String set = how.how().stream().filter(line -> line.contains(" a new " + type.simpleName() + " ")).findFirst()
                    .orElse("it is assigned a new " + type.simpleName());
            if (target.isEmpty() || !target.get().hasCode()) {
                Evidence why = new Evidence(set + ", whose class has no code for " + call.target().name() + " the scan can read", at);
                return new Resolution(Fact.of(List.of(call.target())).withTruth(Tri.UNKNOWN).because(why), Fact.of(Tri.UNKNOWN, why),
                        Fact.of(List.<Advice>of()).withTruth(Tri.UNKNOWN).because(why));
            }
            return Resolution.direct(List.of(target.get().ref()), Tri.TRUE, set + ": an object made with new, not a bean, so never proxied", at);
        }

        /**
         * The union of a field's parts (beans that may be injected, classes made with new): each is an object a call may
         * run on, so the targets are each part's; a single value ({@code proxied(c)}, {@code advice(c)}) is settled where
         * every part agrees, else UNKNOWN.
         */
        private static Resolution merge(List<Resolution> parts) {
            if (parts.size() == 1) {
                return parts.getFirst();
            }
            TreeSet<MethodRef> targets = new TreeSet<>();
            parts.forEach(part -> targets.addAll(part.targets().value()));
            Fact<List<MethodRef>> listed = Fact.<List<MethodRef>>of(List.copyOf(targets));
            Set<Tri> proxied = new java.util.HashSet<>();
            Set<List<Advice>> advice = new java.util.HashSet<>();
            for (Resolution part : parts) {
                listed = listed.and(part.targets().withValue(listed.value()));
                proxied.add(part.proxied().value());
                advice.add(part.advice().value());
            }
            Tri value = proxied.size() == 1 ? proxied.iterator().next() : Tri.UNKNOWN;
            Fact<Tri> proxy = Fact.of(value);
            for (Resolution part : parts) {
                proxy = proxy.and(part.proxied().withValue(value));
            }
            Fact<List<Advice>> runs = advice.size() == 1 ? Fact.of(advice.iterator().next()) : Fact.of(parts.getFirst().advice().value()).withTruth(Tri.UNKNOWN);
            for (Resolution part : parts) {
                runs = runs.and(part.advice().withValue(runs.value()));
            }
            return new Resolution(listed, proxy, runs);
        }

        /**
         * Where the class hierarchy gave up (the method the call names has more application overrides than the call
         * resolution lists), {@code targets(c)} is UNKNOWN, with the reason: the list, the named method alone,
         * is incomplete, unlike an ambiguous call's, whose candidates are known. On a receiver that isn't a known bean
         * ({@code proxiedToo}), what {@code proxied(c)} and {@code advice(c)} read of the named method doesn't cover the
         * implementations it didn't list, so a FALSE becomes UNKNOWN too; a self-call is never through a proxy.
         */
        private Resolution gaveUp(CallSite call, Resolution resolution, boolean proxiedToo, boolean unresolved,
                Optional<CallResolver.GaveUp> hierarchyGaveUp, Location at) {
            int overrides = model.index.hierarchy().applicationSubtypes(call.target().owner()).size();
            int bound = model.search.summaries().options().maxTargets();
            if (!unresolved || overrides <= bound && hierarchyGaveUp.isEmpty()) {
                return resolution;
            }
            Evidence why = new Evidence(GAVE_UP + call.target().owner().simpleName() + " has " + (overrides > bound
                    ? overrides + " application subtypes" : hierarchyGaveUp.get().unlisted().size() + " implementations")
                    + ", and the call resolution lists at most " + bound
                    + " implementations of " + CodeTypes.render(call.target()) + ", so the call may run one this list doesn't name", at);
            Fact<Tri> proxied = resolution.proxied();
            Fact<List<Advice>> advice = resolution.advice();
            if (proxiedToo && proxied.value() == Tri.FALSE) {
                proxied = proxied.withValue(Tri.UNKNOWN).because(why);
                advice = advice.withTruth(Tri.UNKNOWN).because(why);
            }
            return new Resolution(resolution.targets().withTruth(Tri.UNKNOWN).because(why), proxied, advice);
        }

        /**
         * A call on an injected field: each bean Spring may inject there ({@link Autowiring}), what it runs and what
         * proxies it.
         */
        private Resolution throughBeans(CallSite call, BeanFields.Chosen chosen, Val.Field field, Location at) {
            List<Bean> candidates = chosen.beans();
            List<Resolution> each = new ArrayList<>();
            for (Bean bean : candidates) {
                each.add(throughBean(call, bean, at));
            }
            List<Evidence> how = chosen.how().stream().map(line -> new Evidence(line, at)).toList();
            if (each.size() == 1) {
                Fact<Tri> enabled = beanEnabled(candidates.getFirst());
                Resolution one = each.getFirst();
                if (chosen.undecided().isPresent()) {
                    Evidence why = new Evidence(chosen.undecided().get(), at);
                    one = new Resolution(one.targets().withTruth(Tri.UNKNOWN).because(why), one.proxied().withTruth(Tri.UNKNOWN).because(why),
                            one.advice().withTruth(Tri.UNKNOWN).because(why));
                }
                one = new Resolution(with(one.targets(), how), with(one.proxied(), how), with(one.advice(), how));
                return enabled.value() == Tri.TRUE ? one : new Resolution(one.targets().and(enabled), one.proxied().and(enabled), one.advice().and(enabled));
            }
            if (chosen.undecided().isEmpty() && !chosen.branch()) {
                // Several points (several beans of the owner's class), each settled: both objects exist.
                Resolution merged = merge(each);
                return new Resolution(with(merged.targets(), how), with(merged.proxied(), how), with(merged.advice(), how));
            }
            // An ambiguous call is a branch, and Spring's choice is read (Autowiring). Where each candidate is the one
            // injected in some configuration, targets(c) lists what each runs, TRUE ("may run"), with the AMBIGUOUS
            // note. A candidate's unreadable code still makes it UNKNOWN. Where Spring's choice isn't known
            // (it fails to start where a candidate always registered meets another, or something isn't read), it stays
            // UNKNOWN, with the note saying why.
            TreeSet<MethodRef> targets = new TreeSet<>();
            each.forEach(resolution -> targets.addAll(resolution.targets().value()));
            Optional<String> undecided = chosen.undecided();
            Evidence ambiguous = new Evidence(Autowiring.ambiguous(candidates, field.field().owner().simpleName() + "." + field.field().name(),
                    undecided.map(why -> "what isn't read: " + why)), at);
            Fact<List<MethodRef>> listed = with(Fact.<List<MethodRef>>of(List.copyOf(targets)), how);
            if (undecided.isPresent()) {
                listed = listed.withTruth(Tri.UNKNOWN).because(ambiguous);
            } else if (targets.size() > 1) {
                // Candidates that all run one method leave no doubt about what runs, as for flow (BeanAwareResolver).
                listed = listed.because(ambiguous);
            }
            for (Resolution resolution : each) {
                listed = listed.and(resolution.targets().withValue(listed.value()));
            }
            // proxied(c) and advice(c) are single values: settled where every candidate agrees (with each one's
            // evidence, and no note: the value doesn't depend on the branch), UNKNOWN with the note where they differ.
            Set<Tri> proxied = each.stream().map(resolution -> resolution.proxied().value()).collect(Collectors.toSet());
            Fact<Tri> proxy;
            if (proxied.size() == 1) {
                proxy = Fact.of(proxied.iterator().next());
                for (Resolution resolution : each) {
                    proxy = proxy.and(resolution.proxied().withValue(proxy.value()));
                }
            } else {
                proxy = Fact.of(Tri.UNKNOWN).because(ambiguous);
                for (Resolution resolution : each) {
                    proxy = proxy.and(resolution.proxied().withValue(Tri.UNKNOWN));
                }
            }
            Set<List<Advice>> advice = each.stream().map(resolution -> resolution.advice().value()).collect(Collectors.toSet());
            Fact<List<Advice>> runs;
            if (advice.size() == 1) {
                runs = Fact.of(advice.iterator().next());
                for (Resolution resolution : each) {
                    runs = runs.and(resolution.advice().withValue(runs.value()));
                }
            } else {
                runs = Fact.of(each.getFirst().advice().value()).withTruth(Tri.UNKNOWN).because(ambiguous);
            }
            return new Resolution(listed, proxy, runs);
        }

        private static <T> Fact<T> with(Fact<T> fact, List<Evidence> how) {
            for (Evidence line : how) {
                fact = fact.because(line);
            }
            return fact;
        }

        private Resolution throughBean(CallSite call, Bean bean, Location at) {
            Optional<Val.Call> jdk = model.proxyBean(bean);
            if (jdk.isPresent()) {
                List<MethodRef> handlers = model.handlerTargets(jdk.get());
                Evidence why = new Evidence("bean " + bean.name() + " is a JDK proxy: " + CodeTypes.render(bean.factoryMethod().orElseThrow())
                        + " returns Proxy.newProxyInstance, so every call runs its InvocationHandler's invoke", bean.source());
                return new Resolution(Fact.of(handlers.isEmpty() ? List.of(call.target()) : handlers).withTruth(handlers.isEmpty() ? Tri.UNKNOWN : Tri.TRUE)
                        .because(why), Fact.of(Tri.TRUE, why), Fact.of(List.<Advice>of(), why));
            }
            // A @Bean method declared as an interface: the class of the object it returns, where its dataflow says.
            Fact<TypeName> made = bean.kind() == Bean.Kind.BEAN_METHOD ? BeanOrder.objectClass(bean, facts) : Fact.of(bean.beanClass());
            TypeName type = made.value() != null && made.truth() == Tri.TRUE ? made.value() : bean.beanClass();
            Optional<MethodInfo> target = model.index.hierarchy().dispatch(type, call.target());
            if (target.isEmpty() || !target.get().hasCode()) {
                Evidence why = new Evidence("bean " + bean.name() + "'s class " + type.simpleName() + " has no code for " + call.target().name()
                        + " the scan can read", bean.source());
                return new Resolution(Fact.of(List.of(call.target())).withTruth(Tri.UNKNOWN).because(why), Fact.of(Tri.UNKNOWN, why),
                        Fact.of(List.<Advice>of()).withTruth(Tri.UNKNOWN).because(why));
            }
            MethodInfo method = target.get();
            Fact<List<MethodRef>> targets = Fact.of(List.of(method.ref()));
            return proxiedBean(type, method, bean.name(), targets, at);
        }

        /**
         * A call that reaches {@code method} on an object of {@code type} the container made (bean {@code name}, or null
         * when it may or may not be a bean): whether Spring proxies it, whether the proxy can advise the method, and
         * the advice.
         */
        private Resolution proxiedBean(TypeName type, MethodInfo method, String name, Fact<List<MethodRef>> targets, Location at) {
            String what = name == null ? type.simpleName() : "bean " + name + " (" + type.simpleName() + ")";
            // Does any advisor apply to some method of the class? Then Spring proxies it.
            List<Fact<Advice>> onClass = classAdvice(type);
            Tri anyAdvisor = onClass.stream().map(Fact::truth).reduce(Tri.FALSE, Tri::or);
            Optional<String> other = otherProxying(type);
            if (anyAdvisor == Tri.FALSE) {
                if (other.isPresent()) {
                    Evidence why = new Evidence(what + " may be proxied by " + other.get() + ", which the scan doesn't read", at);
                    return new Resolution(targets, Fact.of(Tri.UNKNOWN, why), Fact.of(List.<Advice>of()).withTruth(Tri.UNKNOWN).because(why));
                }
                Evidence why = new Evidence("no advisor applies to any method of " + type.simpleName() + ", so Spring doesn't proxy "
                        + (name == null ? "it" : what), at);
                return new Resolution(targets, Fact.of(Tri.FALSE, why), Fact.of(List.<Advice>of(), why));
            }
            // Which proxy: the auto-proxy creator's, or (for @Async alone) the async post-processor's own.
            boolean apc = onClass.stream().anyMatch(fact -> fact.truth() != Tri.FALSE && fact.value().family() != Family.ASYNC);
            Fact<Tri> classes = apc ? classProxying : asyncClasses();
            Set<TypeName> interfaces = model.proxiedInterfaces(type);
            Tri cglib = interfaces.isEmpty() ? Tri.TRUE : classes.value();
            String kind = cglib == Tri.TRUE ? "a CGLIB proxy" : cglib == Tri.FALSE ? "a JDK proxy of " + interfaces.stream().map(TypeName::simpleName)
                    .collect(Collectors.joining(", ")) : "a CGLIB or JDK proxy";
            Optional<String> unadvisable = unadvisable(method, cglib, interfaces);
            Evidence proxy = new Evidence(what + " is proxied (" + onClass.stream().filter(fact -> fact.truth() != Tri.FALSE).map(fact -> fact.value()
                    .render()).distinct().collect(Collectors.joining(", ")) + " on its methods), " + kind, at);
            Optional<Evidence> refused = refusedFinal(type, cglib);
            if (unadvisable.isPresent()) {
                Evidence why = new Evidence(CodeTypes.render(method.ref()) + " " + unadvisable.get() + ": the call doesn't go through the proxy's "
                        + "advice", at);
                return refused(new Resolution(targets, Fact.of(Tri.FALSE, why).because(proxy), Fact.of(List.<Advice>of(), why)), refused);
            }
            Tri sure = anyAdvisor;
            if (cglib == Tri.UNKNOWN && (method.is(AccessFlag.FINAL) || !declaredByInterface(method, interfaces))) {
                sure = Tri.UNKNOWN;
            }
            Fact<Tri> proxied = Fact.of(sure).because(proxy).and(classes.withValue(sure)).withValue(sure);
            List<Fact<Advice>> runs = methodAdvice(type, method, apc);
            Fact<List<Advice>> advice = ordered(runs, at);
            advice = advice.and(proxied.withValue(null)).withValue(advice.value());
            for (AdviceDefault family : enabled.keySet()) {
                if (family.publicOnly() == Tri.TRUE && !method.is(AccessFlag.PUBLIC) && model.annotations.findAny(new Annotated.OnMethod(method.ref()),
                        Set.of(family.annotation().binaryName()), MergedAnnotations.Search.TYPE_HIERARCHY).isPresent()) {
                    advice = advice.because(new Evidence("@" + family.annotation().simpleName() + " on " + CodeTypes.render(method.ref())
                            + " isn't read: it isn't public, and " + family.reason(), family.source()));
                }
            }
            return refused(new Resolution(targets, proxied.withTruth(sure), advice), refused);
        }

        /**
         * Where Spring makes a CGLIB proxy of a final class (or may, where it isn't known whether it proxies classes):
         * CGLIB can't subclass it, so creating the bean fails and the application doesn't start
         * ({@code IllegalArgumentException: Cannot subclass final class}). A function has no diagnostic of its own, so
         * the answers say so as evidence ({@code STARTUP_REFUSED}) and are partial.
         */
        private Optional<Evidence> refusedFinal(TypeName type, Tri cglib) {
            boolean finalClass = model.index.type(type).map(info -> info.is(AccessFlag.FINAL)).orElse(false);
            if (!finalClass || cglib == Tri.FALSE) {
                return Optional.empty();
            }
            return Optional.of(new Evidence(StartupRefused.CODE + ": " + type.simpleName() + " is final, so Spring can't make "
                    + (cglib == Tri.TRUE ? "its CGLIB proxy" : "a CGLIB proxy of it, if it proxies classes") + ", and the application doesn't "
                    + "start (IllegalArgumentException: Cannot subclass final class " + type.binaryName() + ")", Location.type(type.binaryName())));
        }

        private static Resolution refused(Resolution resolution, Optional<Evidence> refused) {
            if (refused.isEmpty()) {
                return resolution;
            }
            return new Resolution(resolution.targets(), resolution.proxied().because(refused.get()).partial(),
                    resolution.advice().because(refused.get()).partial());
        }

        private Fact<Tri> asyncClasses() {
            Optional<AdviceDefault> async = model.families.stream().filter(row -> row.family() == Family.ASYNC).findFirst();
            if (asyncClassProxying.value() == Tri.TRUE || async.isEmpty()) {
                return asyncClassProxying;
            }
            if (async.get().classProxying() == Tri.TRUE) {
                return asyncClassProxying.value() == Tri.FALSE ? classProxying : classProxying.withValue(classProxying.value().or(asyncClassProxying.value()));
            }
            return asyncClassProxying;
        }

        /** Why a proxy can't advise {@code method}, if it can't. */
        private Optional<String> unadvisable(MethodInfo method, Tri cglib, Set<TypeName> interfaces) {
            if (method.isStatic()) {
                return Optional.of("is static");
            }
            if (method.is(AccessFlag.PRIVATE)) {
                return Optional.of("is private: no proxy can override it");
            }
            if (cglib == Tri.TRUE && method.is(AccessFlag.FINAL)) {
                return Optional.of("is final: the CGLIB proxy can't override it, so the call runs on the proxy instance itself");
            }
            if (cglib == Tri.FALSE && !declaredByInterface(method, interfaces)) {
                return Optional.of("is declared by no interface the JDK proxy implements");
            }
            return Optional.empty();
        }

        private boolean declaredByInterface(MethodInfo method, Set<TypeName> interfaces) {
            for (TypeName iface : interfaces) {
                Optional<MethodInfo> declared = model.index.hierarchy().resolve(iface, method.ref().key());
                if (declared.isPresent()) {
                    return true;
                }
            }
            return false;
        }

        private Optional<String> otherProxying(TypeName type) {
            if (model.families.isEmpty()) {
                return Optional.of("advisors of a version no adviceDefault or methodSecurityAdvice row covers");
            }
            if (!model.aspects.isEmpty() && model.beans.stream().anyMatch(bean -> model.annotations.findAny(new Annotated.OnType(bean.beanClass()),
                    model.aspects, MergedAnnotations.Search.DIRECT).isPresent())) {
                return Optional.of("an @Aspect bean's pointcuts");
            }
            if (!model.otherProxying.isEmpty() && model.annotations.findAny(new Annotated.OnType(type), model.otherProxying,
                    MergedAnnotations.Search.TYPE_HIERARCHY).isPresent()) {
                return Optional.of("MethodValidationPostProcessor (@Validated) or PersistenceExceptionTranslationPostProcessor (@Repository)");
            }
            return Optional.empty();
        }

        /** A call whose receiver isn't a known bean: FALSE where no advisor applies to any class its targets are in. */
        private Resolution unknownReceiver(CallSite call, List<MethodRef> resolved, Location at) {
            Fact<List<MethodRef>> targets = Fact.of(resolved);
            Tri proxied = Tri.FALSE;
            List<Evidence> because = new ArrayList<>();
            List<Fact<Advice>> runs = new ArrayList<>();
            for (MethodRef target : resolved) {
                Optional<MethodInfo> info = model.info(target);
                TypeName owner = target.owner();
                boolean readable = info.isPresent() && info.get().hasCode() && model.index.origin(owner) == dev.crain.bjteprobe.code.input.Origin.APPLICATION;
                if (!readable) {
                    proxied = proxied == Tri.TRUE ? Tri.TRUE : Tri.UNKNOWN;
                    because.add(new Evidence(CodeTypes.render(target) + " has no application code the scan reads (an interface, a library's or "
                            + "a generated implementation, such as a Spring Data repository's): what proxies it isn't known", at));
                    continue;
                }
                List<Fact<Advice>> onClass = classAdvice(owner);
                Tri any = onClass.stream().map(Fact::truth).reduce(Tri.FALSE, Tri::or);
                if (any == Tri.FALSE && otherProxying(owner).isEmpty()) {
                    because.add(new Evidence("no advisor applies to " + owner.simpleName() + ", so no Spring proxy is in the way", at));
                    continue;
                }
                proxied = Tri.UNKNOWN;
                because.add(new Evidence("the receiver may be a proxied " + owner.simpleName() + " bean, or not a bean at all", at));
                info.ifPresent(method -> runs.addAll(methodAdvice(owner, method, true)));
            }
            Fact<Tri> proxy = Fact.of(proxied);
            for (Evidence item : because) {
                proxy = proxy.because(item);
            }
            Fact<List<Advice>> advice = proxied == Tri.FALSE ? Fact.of(List.<Advice>of()) : ordered(runs, at).withTruth(Tri.UNKNOWN);
            return new Resolution(targets, proxy, advice);
        }

        // ---- Which advice applies ----

        /** Every advice any method of {@code type} (its own and inherited) or the class itself carries: does an advisor apply? */
        private List<Fact<Advice>> classAdvice(TypeName type) {
            List<Fact<Advice>> known = classAdvised.get(type);
            if (known != null) {
                return known;
            }
            List<Fact<Advice>> computed = computeClassAdvice(type);
            classAdvised.put(type, computed);
            return computed;
        }

        private List<Fact<Advice>> computeClassAdvice(TypeName type) {
            {
                List<Fact<Advice>> all = new ArrayList<>();
                Set<MethodKey> seen = new java.util.HashSet<>();
                Optional<TypeName> current = Optional.of(type);
                int guard = 0;
                while (current.isPresent() && guard++ < 32) {
                    Optional<TypeInfo> info = model.index.type(current.get());
                    if (info.isEmpty() || current.get().equals(TypeName.OBJECT)) {
                        break;
                    }
                    for (MethodInfo method : info.get().methods()) {
                        if (method.isStatic() || method.ref().name().equals("<init>") || method.ref().name().equals("<clinit>") || !seen.add(method.ref().key())) {
                            continue;
                        }
                        all.addAll(pointcutAdvice(type, method));
                    }
                    current = info.get().superclass();
                }
                return all;
            }
        }

        /**
         * The advice each enabled family reads on {@code method} of an object of {@code type}: the method's annotation (on
         * it or a method it overrides), else its class's, as the attribute sources look them up; each entry's truth is
         * its family's enablement. {@code apc}: whether the auto-proxy creator's proxy is there, so {@code @Async} goes
         * first.
         */
        private List<Fact<Advice>> methodAdvice(TypeName type, MethodInfo method, boolean apc) {
            return advice(type, method, false);
        }

        /**
         * What advises {@code method} as far as whether Spring proxies an object of {@code type} goes: the advice, and an
         * annotation on the object's class where the advisor's pointcut matches that alone ({@code classPointcut}), as
         * {@code @EnableMethodSecurity}'s and {@code @Async}'s do, though their interceptor may find nothing to check.
         */
        private List<Fact<Advice>> pointcutAdvice(TypeName type, MethodInfo method) {
            return advice(type, method, true);
        }

        private List<Fact<Advice>> advice(TypeName type, MethodInfo method, boolean pointcut) {
            List<Object> memo = List.of(type, method.ref(), pointcut);
            List<Fact<Advice>> known = advised.get(memo);
            if (known != null) {
                return known;
            }
            List<Fact<Advice>> computed = computeMethodAdvice(type, method, pointcut);
            advised.put(memo, computed);
            return computed;
        }

        private List<Fact<Advice>> computeMethodAdvice(TypeName type, MethodInfo method, boolean pointcut) {
            // What each source (a family's rows of one rank) finds, the method's annotation first.
            Map<Source, List<Fact<Advice>>> found = new LinkedHashMap<>();
            Set<Source> onMethod = new java.util.HashSet<>();
            List<AdviceDefault> classLevel = new ArrayList<>();
            for (Map.Entry<AdviceDefault, Fact<Long>> entry : enabled.entrySet()) {
                AdviceDefault family = entry.getKey();
                if (entry.getValue().truth() == Tri.FALSE || family.publicOnly() == Tri.TRUE && !method.is(AccessFlag.PUBLIC)) {
                    continue;
                }
                List<Merged> merged = onMethod(family, method);
                if (!merged.isEmpty()) {
                    onMethod.add(source(family));
                    found.computeIfAbsent(source(family), key -> new ArrayList<>()).addAll(entries(family, entry.getValue(), merged, method,
                            CodeTypes.render(method.ref())));
                } else {
                    classLevel.add(family);
                }
            }
            // A source that found its annotation on the method isn't read again on the class: the method's annotation
            // decides (the attribute sources' fallback order), on the class the family reads (classLevel): the method's
            // declaring class, so an inherited method reads its superclass's, or the object's. Whether the bean is proxied
            // at all reads the object's class where the advisor's pointcut matches its annotation (classPointcut).
            for (AdviceDefault family : classLevel) {
                if (onMethod.contains(source(family))) {
                    continue;
                }
                TypeName on = family.classLevel() == ClassLevel.OBJECT_CLASS || pointcut && family.classPointcut() == Tri.TRUE ? type
                        : method.ref().owner();
                List<Merged> merged = onClass(family, on);
                if (!merged.isEmpty()) {
                    found.computeIfAbsent(source(family), key -> new ArrayList<>()).addAll(entries(family, enabled.get(family), merged, method,
                            on.simpleName()));
                }
            }
            return firstSources(found, method);
        }

        /**
         * The family's annotations on the method, as its lookup reads them: the first found where the first wins, else
         * every one that counts towards its duplicates rule (none, one, or the several that fail the call).
         */
        private List<Merged> onMethod(AdviceDefault family, MethodInfo method) {
            Set<String> names = Set.of(family.annotation().binaryName());
            return switch (family.duplicates()) {
                case FIRST_WINS -> model.annotations.findAny(new Annotated.OnMethod(method.ref()), names, MergedAnnotations.Search.TYPE_HIERARCHY)
                        .map(List::of).orElse(List.of());
                case FAIL_ANY, FAIL_DISTINCT -> model.annotations.all(new Annotated.OnMethod(method.ref()), MergedAnnotations.Search.TYPE_HIERARCHY).stream()
                        .filter(merged -> names.contains(merged.type().binaryName())).toList();
                case FAIL_CLOSEST -> closestOnMethod(method.ref().key(), method.ref().owner(), names, new java.util.HashSet<>());
            };
        }

        /** The family's annotations on the class {@code on}, as its lookup reads them ({@link #onMethod}). */
        private List<Merged> onClass(AdviceDefault family, TypeName on) {
            Set<String> names = Set.of(family.annotation().binaryName());
            return switch (family.duplicates()) {
                case FIRST_WINS -> model.annotations.findAny(new Annotated.OnType(on), names, MergedAnnotations.Search.TYPE_HIERARCHY)
                        .map(List::of).orElse(List.of());
                case FAIL_ANY, FAIL_DISTINCT -> model.annotations.all(new Annotated.OnType(on), MergedAnnotations.Search.TYPE_HIERARCHY).stream()
                        .filter(merged -> names.contains(merged.type().binaryName())).toList();
                case FAIL_CLOSEST -> closestOnClass(on, names, new java.util.HashSet<>());
            };
        }

        /**
         * Security 6.4's closest method annotations: those on the method as {@code type} declares it, else, summed, those
         * of its superclass and of each interface, each read the same way ({@code UniqueSecurityAnnotationScanner}).
         */
        private List<Merged> closestOnMethod(MethodKey key, TypeName type, Set<String> names, Set<TypeName> visited) {
            if (type.equals(TypeName.OBJECT) || !visited.add(type)) {
                return List.of();
            }
            Optional<TypeInfo> info = model.index.type(type);
            if (info.isEmpty()) {
                return List.of();
            }
            Optional<MethodInfo> declared = info.get().method(key);
            if (declared.isPresent()) {
                List<Merged> direct = model.annotations.all(new Annotated.OnMethod(declared.get().ref()), MergedAnnotations.Search.DIRECT).stream()
                        .filter(merged -> names.contains(merged.type().binaryName())).toList();
                if (!direct.isEmpty()) {
                    return direct;
                }
            }
            List<Merged> all = new ArrayList<>();
            info.get().superclass().ifPresent(superclass -> all.addAll(closestOnMethod(key, superclass, names, visited)));
            for (TypeName iface : info.get().interfaces()) {
                all.addAll(closestOnMethod(key, iface, names, visited));
            }
            return all;
        }

        /** Security 6.4's closest class annotations: those on the class, else, summed, its superclass's and interfaces'. */
        private List<Merged> closestOnClass(TypeName type, Set<String> names, Set<TypeName> visited) {
            if (type.equals(TypeName.OBJECT) || !visited.add(type)) {
                return List.of();
            }
            Optional<TypeInfo> info = model.index.type(type);
            if (info.isEmpty()) {
                return List.of();
            }
            List<Merged> direct = model.annotations.all(new Annotated.OnType(type), MergedAnnotations.Search.DIRECT).stream()
                    .filter(merged -> names.contains(merged.type().binaryName())).toList();
            if (!direct.isEmpty()) {
                return direct;
            }
            List<Merged> all = new ArrayList<>();
            info.get().superclass().ifPresent(superclass -> all.addAll(closestOnClass(superclass, names, visited)));
            for (TypeName iface : info.get().interfaces()) {
                all.addAll(closestOnClass(iface, names, visited));
            }
            return all;
        }

        /**
         * The advice entries for what a lookup found {@code where}: one entry; or, where the family's duplicates rule fails
         * the call, one entry per annotation found, UNKNOWN, saying that Security throws on every call.
         */
        private static List<Fact<Advice>> entries(AdviceDefault family, Fact<Long> on, List<Merged> merged, MethodInfo method, String where) {
            List<Merged> distinct = new ArrayList<>();
            merged.forEach(one -> {
                if (distinct.stream().noneMatch(other -> other.type().equals(one.type()) && other.values().equals(one.values()))) {
                    distinct.add(one);
                }
            });
            boolean fails = switch (family.duplicates()) {
                case FIRST_WINS -> false;
                case FAIL_ANY, FAIL_CLOSEST -> merged.size() > 1;
                case FAIL_DISTINCT -> distinct.size() > 1;
            };
            if (!fails) {
                return List.of(entry(family, on, merged.getFirst(), method));
            }
            Evidence why = new Evidence("Security throws AnnotationConfigurationException on every call of " + CodeTypes.render(method.ref()) + ": "
                    + "it finds " + merged.size() + " @" + family.annotation().simpleName() + " on " + where + " ("
                    + merged.stream().map(one -> attributes(family.family(), one) + " on " + declaredOn(one)).collect(Collectors.joining(", "))
                    + ") where it allows one (" + family.duplicates() + ")", at(method));
            return distinct.stream().map(one -> {
                Fact<Advice> entry = entry(family, on, one, method);
                Advice advice = entry.value();
                return entry.withValue(new Advice(advice.family(), advice.annotation(), advice.attributes(), advice.order(), advice.method(), true))
                        .because(why);
            }).toList();
        }

        /** Where a merged annotation is written: a method or a type, by its simple name. */
        private static String declaredOn(Merged merged) {
            String on = switch (merged.declaredOn()) {
                case Annotated.OnMethod method -> method.method().owner().simpleName() + "#" + method.method().name();
                case Annotated.OnType type -> type.type().simpleName();
                default -> merged.declaredOn().toString();
            };
            return merged.metaPath().size() > 1 ? on + " through @" + merged.metaPath().getFirst().simpleName() : on;
        }

        private static Location at(MethodInfo method) {
            return Location.member(method.ref().owner().binaryName(), method.ref().key().render());
        }

        /** The attribute source a row is read by: its family's rows of one rank. */
        private record Source(Family family, long rank, TypeName enabler) {
        }

        private static Source source(AdviceDefault family) {
            return new Source(family.family(), family.rank(), family.enabler());
        }

        /**
         * Per family, the sources in rank order: an interceptor that asks several in turn applies the first that found an
         * annotation ({@code @EnableGlobalMethodSecurity}: pre/post, then {@code @Secured}, then JSR-250), so a later
         * source's annotations apply only where every earlier one's may be off, and then only maybe.
         */
        private static List<Fact<Advice>> firstSources(Map<Source, List<Fact<Advice>>> found, MethodInfo method) {
            List<Fact<Advice>> all = new ArrayList<>();
            Map<Family, List<Source>> byFamily = new LinkedHashMap<>();
            found.keySet().stream().sorted(Comparator.comparingLong(Source::rank))
                    .forEach(key -> byFamily.computeIfAbsent(key.family(), family -> new ArrayList<>()).add(key));
            for (List<Source> sources : byFamily.values()) {
                Tri earlier = Tri.FALSE;
                List<Fact<Advice>> taken = List.of();
                for (Source key : sources) {
                    List<Fact<Advice>> entries = found.get(key);
                    if (earlier == Tri.TRUE) {
                        Evidence why = new Evidence("@" + key.enabler().simpleName() + "'s interceptor asks its sources in turn and applies the first that finds "
                                + "an annotation: " + entries.stream().map(fact -> fact.value().render()).collect(Collectors.joining(", "))
                                + " on " + CodeTypes.render(method.ref()) + " isn't read, as " + taken.stream().map(fact -> fact.value().render())
                                .collect(Collectors.joining(", ")) + " is", at(method));
                        List<Fact<Advice>> kept = taken;
                        all.replaceAll(fact -> kept.contains(fact) ? fact.because(why) : fact);
                        continue;
                    }
                    Tri applies = earlier == Tri.FALSE ? Tri.TRUE : Tri.UNKNOWN;
                    for (Fact<Advice> entry : entries) {
                        all.add(applies == Tri.TRUE ? entry : entry.withTruth(entry.truth().and(Tri.UNKNOWN)).because(new Evidence(
                                entry.value().render() + " applies only where an earlier source's annotation, which may be off, isn't", at(method))));
                    }
                    Tri any = entries.stream().map(Fact::truth).reduce(Tri.FALSE, Tri::or);
                    earlier = earlier.or(any);
                    taken = entries;
                }
            }
            return all;
        }

        private static Fact<Advice> entry(AdviceDefault family, Fact<Long> on, Merged merged, MethodInfo method) {
            Advice advice = new Advice(family.family(), merged.type(), attributes(family.family(), merged), on.value(), method.ref(), false);
            return on.withValue(advice);
        }

        /** The attributes that say what an advice does, as text. */
        private static String attributes(Family family, Merged merged) {
            return switch (family) {
                case TRANSACTION -> {
                    List<String> parts = new ArrayList<>();
                    List<String> propagation = merged.enumNames("propagation");
                    List<String> value = merged.enumNames("value");
                    parts.add(!propagation.isEmpty() ? propagation.getFirst() : !value.isEmpty() ? value.getFirst() : "REQUIRED");
                    if (merged.bool("readOnly").orElse(false)) {
                        parts.add("readOnly");
                    }
                    merged.enumNames("isolation").stream().filter(isolation -> !isolation.equals("DEFAULT")).findFirst()
                            .ifPresent(isolation -> parts.add("isolation " + isolation));
                    yield String.join(" ", parts);
                }
                case CACHE -> {
                    List<String> names = merged.strings("cacheNames");
                    yield String.join(",", names) + (merged.bool("allEntries").orElse(false) ? " allEntries" : "");
                }
                case ASYNC -> merged.string("value").orElse("");
                case SECURED, JSR250 -> merged.strings("value").isEmpty() ? "" : "[" + String.join(", ", merged.strings("value")) + "]";
                case GLOBAL_METHOD_SECURITY -> merged.strings("value").isEmpty() ? "" : merged.value("value").map(v -> v instanceof
                        AnnotationValue.Arr ? "[" + String.join(", ", merged.strings("value")) + "]"
                        : merged.string("value").orElse("")).orElse("");
                default -> merged.string("value").orElse("");
            };
        }

        /**
         * The entries in the order the proxy runs them: {@code @Async} first (it goes before the advisors already there),
         * then by order. Entries of different families at the same order are in an order Spring takes from the advisors'
         * registration, which isn't read: the list is then UNKNOWN, and says so.
         */
        private Fact<List<Advice>> ordered(List<Fact<Advice>> entries, Location at) {
            List<Fact<Advice>> sorted = new ArrayList<>(entries);
            sorted.sort(Comparator.comparing((Fact<Advice> fact) -> fact.value().family() == Family.ASYNC ? 0 : 1)
                    .thenComparingLong(fact -> fact.value().order()).thenComparing(fact -> fact.value().family()));
            Fact<List<Advice>> result = Fact.of(sorted.stream().map(Fact::value).toList());
            Tri truth = Tri.TRUE;
            for (Fact<Advice> entry : sorted) {
                result = result.and(entry.withValue(null));
                truth = truth.and(entry.truth() == Tri.FALSE ? Tri.UNKNOWN : entry.truth());
                // A call the advisor fails runs none of the list: what runs around it isn't a list of checks.
                truth = entry.value().fails() ? truth.and(Tri.UNKNOWN) : truth;
            }
            Map<Long, Set<Family>> byOrder = new HashMap<>();
            sorted.stream().filter(fact -> fact.value().family() != Family.ASYNC)
                    .forEach(fact -> byOrder.computeIfAbsent(fact.value().order(), order -> new TreeSet<>()).add(fact.value().family()));
            for (Map.Entry<Long, Set<Family>> tie : byOrder.entrySet()) {
                if (tie.getValue().size() > 1) {
                    truth = truth.and(Tri.UNKNOWN);
                    result = result.because(new Evidence(tie.getValue() + " share order " + tie.getKey() + ": Spring keeps their advisors' "
                            + "registration order, which isn't read", at));
                }
            }
            return result.withTruth(truth);
        }
    }
}
