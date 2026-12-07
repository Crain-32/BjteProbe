package dev.crain.bjteprobe.spring.flow;

import dev.crain.bjteprobe.code.CodeIndex;
import dev.crain.bjteprobe.code.JvmType;
import dev.crain.bjteprobe.code.MethodInfo;
import dev.crain.bjteprobe.code.MethodRef;
import dev.crain.bjteprobe.code.TypeInfo;
import dev.crain.bjteprobe.code.TypeName;
import dev.crain.bjteprobe.code.ir.Expr;
import dev.crain.bjteprobe.core.Tri;
import dev.crain.bjteprobe.dataflow.CallResolver;
import dev.crain.bjteprobe.dataflow.Invocation;
import dev.crain.bjteprobe.dataflow.Val;
import dev.crain.bjteprobe.spring.beans.Autowiring;
import dev.crain.bjteprobe.spring.beans.Bean;
import java.lang.reflect.AccessFlag;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Function;
import java.util.function.Predicate;

/**
 * Narrows calls on a bean's fields to the beans that can be injected there. Class hierarchy analysis sees every
 * implementation of an interface; the bean model knows which ones are registered (and not switched off by a
 * condition). It narrows only when it knows what every candidate runs: each one's class is concrete and has the method
 * with code, or the candidate is a JDK proxy (a {@code @Bean} method returning {@code Proxy.newProxyInstance}), whose
 * calls run its {@code InvocationHandler#invoke} ({@link CallResolver.Dispatch#handlers}). A {@code @Bean} method
 * declared as an interface runs the class of the object it returns, where its dataflow says ({@code objectClass(b)}, as
 * {@code targets(c)} reads it); where it doesn't, the call goes to {@code fallback}, which keeps every implementation.
 * Anything else falls back too. A call on a proxy made in the calling method reaches its handler as well.
 *
 * <p>A field is narrowed as it is set ({@link BeanFields}): injected, to the beans that fit the injection point;
 * assigned with {@code new X(..)}, to {@code X}'s method; otherwise to what {@code fallback} lists, with the reason as
 * the dispatch's note, not a branch, so a flow through it is UNKNOWN, as {@code targets(c)} is.
 *
 * <p>Where several beans could be injected, the call reaches each one's method, and the dispatch says it is
 * {@code AMBIGUOUS} when they run different methods, as {@code targets(c)} does. The call is a branch: a flow through
 * it to one candidate may happen, so it is TRUE with the note.
 *
 * <p>{@code flow} doesn't use this resolver: its dispatch is {@code targets(c)}'s answer ({@link TargetsResolver}).
 * This is the call resolution of the summaries read outside a statement ({@link SpringFlow}: the grammar traces,
 * functional handlers, security defaults), where Spring's empty choice falls back to the class hierarchy.
 */
public final class BeanAwareResolver implements CallResolver {
    private final CallResolver fallback;
    private final List<Bean> beans;
    private final Predicate<Bean> mayBeEnabled;
    private final Function<Bean, Tri> enabled;
    private final CodeIndex index;
    private final int maxTargets;
    private final JdkProxies proxies;
    private final Function<MethodRef, Optional<Val>> returned;
    private final Map<Bean, Optional<Val.Call>> proxyBeans = new HashMap<>();
    /** How a bean's field is set; null reads every field as injected. */
    private final BeanFields fields;
    /** The class of a {@code @Bean} method's object where its dataflow says ({@code objectClass(b)} TRUE). */
    private final Function<Bean, Optional<TypeName>> objectClass;

    /**
     * @param mayBeEnabled false for a bean a condition is known to switch off, which never receives calls
     * @param enabled      whether a bean is registered, which Spring's choice among several reads ({@link Autowiring})
     * @param returned     what a {@code @Bean} method returns, from its summary: read only for a candidate whose class
     *                     is an interface or abstract, to see whether it is a JDK proxy
     */
    BeanAwareResolver(CallResolver fallback, List<Bean> beans, Function<Bean, Tri> enabled, CodeIndex index, int maxTargets,
            JdkProxies proxies, Function<MethodRef, Optional<Val>> returned, BeanFields fields, Function<Bean, Optional<TypeName>> objectClass) {
        this.fields = fields;
        this.objectClass = objectClass;
        this.fallback = fallback;
        this.beans = List.copyOf(beans);
        this.enabled = enabled;
        this.mayBeEnabled = bean -> enabled.apply(bean) != Tri.FALSE;
        this.index = index;
        this.maxTargets = maxTargets;
        this.proxies = proxies;
        this.returned = returned;
    }

    /** @param mayBeEnabled false for a bean a condition is known to switch off, which never receives calls */
    public BeanAwareResolver(CallResolver fallback, List<Bean> beans, Predicate<Bean> mayBeEnabled, CodeIndex index, int maxTargets) {
        this(fallback, beans, bean -> mayBeEnabled.test(bean) ? Tri.UNKNOWN : Tri.FALSE, index, maxTargets, null, method -> Optional.empty(),
                null, bean -> Optional.empty());
    }

    @Override
    public List<MethodRef> targets(Invocation invocation) {
        return dispatch(invocation).targets();
    }

    @Override
    public Dispatch dispatch(Invocation invocation) {
        boolean dynamic = invocation.kind() == Expr.InvokeKind.VIRTUAL || invocation.kind() == Expr.InvokeKind.INTERFACE;
        if (!dynamic) {
            return fallback.dispatch(invocation);
        }
        Val receiver = invocation.receiver().orElse(null);
        if (proxies != null && receiver != null && proxies.isCreation(receiver)) {
            List<MethodRef> handlers = proxies.handlers((Val.Call) receiver);
            if (!handlers.isEmpty()) {
                return new Dispatch(List.of(), handlers, Optional.empty());
            }
        }
        if (receiver instanceof Val.Field field && field.field().type() instanceof JvmType.Reference declared && isBean(field.field().owner())) {
            // The field as it is set, as targets(c) reads it. Injected: the beans that fit the
            // injection point; assigned with new: exactly that class; anything else: what the class hierarchy lists,
            // each reached UNKNOWN, with the reason.
            Optional<BeanFields.Setting> setting = fields == null ? Optional.empty()
                    : fields.setting(field.field().owner(), field.field(), mayBeEnabled);
            if (setting.orElse(null) instanceof BeanFields.Unknown unknown) {
                Dispatch hierarchy = fallback.dispatch(invocation);
                if (index.type(declared.name()).filter(type -> type.is(AccessFlag.FINAL)).isPresent()) {
                    // A final class's field holds that class or null, whatever sets it.
                    return hierarchy;
                }
                return new Dispatch(hierarchy.targets(), hierarchy.handlers(), Optional.of(unknown.why()), false);
            }
            Optional<BeanFields.Known> known = setting.map(BeanFields.Known.class::cast);
            // Spring's choice at each injection point the field is given from (Autowiring), as targets(c).
            List<Bean> candidates;
            Optional<String> undecided;
            boolean branch;
            if (fields != null) {
                Set<Autowiring.Point> injected = known.map(BeanFields.Known::injected)
                        .orElse(Set.of(fields.typeOnly(field.field().owner(), field.field(), declared.name())));
                BeanFields.Chosen chosen = fields.chosen(injected, enabled);
                candidates = chosen.beans();
                undecided = chosen.undecided();
                branch = chosen.branch();
            } else {
                // Without the bean model's fields (a resolver of beans alone): every bean of the type, a branch where each is conditional.
                candidates = beans.stream().filter(bean -> index.hierarchy().isSubtype(bean.beanClass(), declared.name()).isTrue())
                        .filter(mayBeEnabled).toList();
                List<String> always = candidates.stream().filter(bean -> enabled.apply(bean) == Tri.TRUE).map(Bean::name).toList();
                undecided = candidates.size() > 1 && !always.isEmpty() ? Optional.of(String.join(", ", always) + " being always registered, "
                        + "Spring's choice among them isn't read") : Optional.empty();
                branch = candidates.size() > 1 && undecided.isEmpty();
            }
            TreeSet<MethodRef> targets = new TreeSet<>();
            TreeSet<MethodRef> handlers = new TreeSet<>();
            for (Bean bean : candidates) {
                if (index.hierarchy().isSubtype(bean.beanClass(), declared.name()) != Tri.TRUE
                        && objectClass.apply(bean).filter(type -> index.hierarchy().isSubtype(type, declared.name()) == Tri.TRUE).isEmpty()) {
                    // A bean injected as something its class isn't (a FactoryBean's product): its object's class isn't read.
                    return fallback.dispatch(invocation);
                }
                Optional<MethodRef> target = concreteTarget(bean.beanClass(), invocation.method())
                        .or(() -> objectClass.apply(bean).flatMap(type -> concreteTarget(type, invocation.method())));
                if (target.isPresent()) {
                    targets.add(target.get());
                    continue;
                }
                List<MethodRef> handled = proxyBean(bean).map(proxies::handlers).orElse(List.of());
                if (handled.isEmpty()) {
                    return fallback.dispatch(invocation);
                }
                handlers.addAll(handled);
            }
            int fromBeans = targets.size() + handlers.size();
            for (TypeName type : known.map(BeanFields.Known::made).orElse(Set.of())) {
                Optional<MethodRef> target = concreteTarget(type, invocation.method());
                if (target.isEmpty()) {
                    return fallback.dispatch(invocation);
                }
                targets.add(target.get());
            }
            if (!targets.isEmpty() && targets.size() <= maxTargets || targets.isEmpty() && !handlers.isEmpty()) {
                // Several beans that run one method leave no doubt about what runs.
                if (undecided.isPresent() && candidates.size() <= 1) {
                    // One candidate, but Spring's choice of it isn't known for sure: reached, UNKNOWN, with the reason.
                    return new Dispatch(List.copyOf(targets), List.copyOf(handlers), undecided, false);
                }
                if (candidates.size() <= 1 || fromBeans <= 1 || undecided.isEmpty() && !branch) {
                    return new Dispatch(List.copyOf(targets), List.copyOf(handlers), Optional.empty());
                }
                return new Dispatch(List.copyOf(targets), List.copyOf(handlers), Optional.of(Autowiring.ambiguous(candidates,
                        field.field().owner().simpleName() + "." + field.field().name(), undecided.map(why -> "what isn't read: " + why))),
                        undecided.isEmpty());
            }
        }
        return fallback.dispatch(invocation);
    }

    /** The {@code Proxy.newProxyInstance} a {@code @Bean} method returns, if it returns one. */
    private Optional<Val.Call> proxyBean(Bean bean) {
        if (proxies == null || bean.kind() != Bean.Kind.BEAN_METHOD || bean.factoryMethod().isEmpty()) {
            return Optional.empty();
        }
        Optional<Val.Call> known = proxyBeans.get(bean);
        if (known == null) {
            known = returned.apply(bean.factoryCode(index.hierarchy()).orElseThrow()).filter(proxies::isCreation).map(Val.Call.class::cast);
            proxyBeans.put(bean, known);
        }
        return known;
    }
    /** The method a call runs on an instance of {@code type}, if it is a concrete class with that method's code. */
    private Optional<MethodRef> concreteTarget(TypeName type, MethodRef method) {
        Optional<TypeInfo> info = index.type(type);
        if (info.isEmpty() || info.get().isInterface() || info.get().is(AccessFlag.ABSTRACT)) {
            return Optional.empty();
        }
        return index.hierarchy().dispatch(type, method).filter(MethodInfo::hasCode).map(MethodInfo::ref);
    }

    /** Fields of a bean are what Spring injects; fields of other objects are not narrowed. */
    private boolean isBean(TypeName type) {
        return beans.stream().anyMatch(bean -> bean.beanClass().equals(type));
    }
}
