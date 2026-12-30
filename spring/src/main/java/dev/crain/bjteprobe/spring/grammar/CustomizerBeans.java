package dev.crain.bjteprobe.spring.grammar;

import dev.crain.bjteprobe.code.CodeIndex;
import dev.crain.bjteprobe.code.GenericType;
import dev.crain.bjteprobe.code.Hierarchy;
import dev.crain.bjteprobe.code.MethodRef;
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
import dev.crain.bjteprobe.spring.beans.BeanOrder;
import dev.crain.bjteprobe.spring.beans.Enabled;
import dev.crain.bjteprobe.spring.flow.SpringFlow;
import dev.crain.bjteprobe.spring.platform.SpringComponents;
import dev.crain.bjteprobe.spring.vocabulary.SpringSecurity;
import dev.crain.bjteprobe.spring.vocabulary.SpringSecurityReactive;
import dev.crain.bjteprobe.core.Symbol;
import dev.crain.bjteprobe.dataflow.grammar.Effect;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Security 7's {@code Customizer<HttpSecurity>} and {@code Customizer<ServerHttpSecurity>} beans, in the chains they
 * customize. From 7.0.0 {@code HttpSecurityConfiguration.httpSecurity()}, the prototype {@code HttpSecurity} every chain
 * {@code @Bean} method is given, applies each such bean ({@code applyHttpSecurityCustomizers}, in bean order:
 * {@code orderedStream()}) before the method's own code runs, and {@code ServerHttpSecurityConfiguration} likewise
 * ({@code applyServerHttpSecurityCustomizers}); 6.5.11 has neither (javap of spring-security-config 6.5.11, 7.0.0,
 * 7.1.1, 7.2.0).
 *
 * <p>A customizer's steps are a chain of their own in {@code trace} (its lambda's root); this strategy adds a copy of
 * them to each chain whose {@code HttpSecurity} is a {@code @Bean} method's parameter, ahead of the chain's own steps:
 * their {@code index} counts down from the chain's root, so every rule of theirs comes before the chain's, as Spring
 * registers them. A customizer the trace can't read, one whose conditions the config files don't decide, and
 * customizers whose order isn't known make those chains partial instead ({@code CUSTOMIZER_UNREAD}). Security 7's
 * top-level DSL customizer beans ({@code Customizer<X>} for a DSL method's parameter type) aren't read.
 */
public final class CustomizerBeans {
    /** Security 7.0 on. */
    public static final FactStrategy HTTP_SECURITY_CUSTOMIZERS = FactStrategy.of("grammar.http-security-customizers",
            Applicability.inRange(SpringComponents.SPRING_SECURITY, VersionRange.atLeast("7.0")), List.of(GrammarFacts.TRACE),
            extraction -> {
                customize(extraction, HttpSecurityGrammar.GRAMMAR, SpringSecurity.HTTP_SECURITY, SecurityState.HTTP, Traces.security(extraction));
                customize(extraction, ServerHttpSecurityGrammar.GRAMMAR, SpringSecurityReactive.SERVER_HTTP_SECURITY, ReactiveSecurityState.HTTP,
                        Traces.reactiveSecurity(extraction));
            });


    private CustomizerBeans() {
    }

    /** A customizer bean, read: its lambda's chain rows (no root), or why they can't be had. */
    private record Read(Bean bean, List<TraceStep<?>> steps, boolean partial, String unread) {
    }

    private static <S extends Enum<S>, E extends Effect> void customize(Extraction extraction, TraceGrammar<S, E> grammar, Symbol.TypeSym builder,
            S entered, List<Trace<S, E>> traces) {
        Vocabulary vocabulary = extraction.scan().vocabulary();
        Set<String> customizer = vocabulary.resolve(SpringSecurity.CUSTOMIZER).names();
        Set<String> http = vocabulary.resolve(builder).names();
        String type = http.stream().findFirst().map(name -> name.substring(name.lastIndexOf('.') + 1)).orElse("");
        List<Bean> beans = extraction.rows(BeanFacts.BEAN).stream().filter(row -> row.truth() != Tri.FALSE).map(Fact::value)
                .filter(bean -> customizes(bean, customizer, http)).toList();
        if (beans.isEmpty()) {
            return;
        }
        Map<MethodRef, Trace<S, E>> byMethod = new HashMap<>();
        traces.forEach(trace -> byMethod.put(trace.method(), trace));
        List<Read> reads = new ArrayList<>();
        List<String> doubts = new ArrayList<>();
        for (Bean bean : beans) {
            Tri enabled = Enabled.of(bean, extraction, List.of()).value();
            if (enabled == Tri.FALSE) {
                continue;
            }
            if (enabled == Tri.UNKNOWN) {
                doubts.add("the Customizer<" + type + "> bean " + bean.name() + " is built only where its conditions hold, which the config files "
                        + "don't decide");
            }
            reads.add(read(extraction, grammar, entered, type, bean, byMethod));
        }
        if (reads.isEmpty()) {
            return;
        }
        // Spring applies them in bean order; where that order isn't known, neither is the order of their rules.
        Map<Bean, Fact<Long>> orders = new HashMap<>();
        reads.forEach(read -> orders.put(read.bean(), BeanOrder.order(read.bean(), extraction)));
        if (reads.size() > 1) {
            Set<Long> distinct = new HashSet<>();
            boolean known = orders.values().stream().allMatch(order -> order.truth() == Tri.TRUE && order.value() != null && distinct.add(order.value()));
            if (!known) {
                doubts.add("the order Spring applies the Customizer<" + type + "> beans " + reads.stream().map(read -> read.bean().name())
                        .collect(Collectors.joining(", ")) + " in isn't known (equal or unread orders)");
            }
        }
        List<Read> ordered = reads.stream().sorted(Comparator.comparing(read -> Optional.ofNullable(orders.get(read.bean()).value())
                .orElse(Long.MAX_VALUE))).toList();
        reads.stream().filter(read -> !read.unread().isEmpty()).forEach(read -> doubts.add(read.unread()));
        Set<MethodRef> lambdas = new HashSet<>();
        ordered.forEach(read -> read.steps().forEach(step -> lambdas.add(step.method())));
        Hierarchy hierarchy = extraction.scan().require(CodeIndex.class).hierarchy();
        // The methods Spring runs to make the beans: an override of a @Bean method where the configuration class has one.
        Set<MethodRef> beanMethods = extraction.rows(BeanFacts.BEAN).stream().map(Fact::value).flatMap(bean -> bean.factoryCode(hierarchy).stream())
                .collect(Collectors.toSet());
        for (Trace<S, E> trace : traces) {
            if (!beanMethods.contains(trace.method()) || lambdas.contains(trace.method())) {
                continue;
            }
            for (Trace.Step<S, E> root : trace.steps()) {
                if (root.outcome() != Trace.Outcome.ROOT || !root.states().contains(entered) || root.args().isEmpty()
                        || !(root.args().getFirst() instanceof Val.Param)) {
                    continue;
                }
                splice(extraction, grammar.name(), type, trace.method(), root, ordered, doubts);
            }
        }
    }

    /** Whether a bean is a {@code Customizer<HttpSecurity>} (or {@code ServerHttpSecurity}), by its declared type. */
    private static boolean customizes(Bean bean, Set<String> customizer, Set<String> http) {
        return bean.type().orElse(null) instanceof GenericType.Declared declared && customizer.contains(declared.name().binaryName())
                && declared.arguments().size() == 1 && declared.arguments().getFirst() instanceof GenericType.Declared argument
                && http.contains(argument.name().binaryName());
    }

    /** The rows of the chain a customizer bean's lambda traces, without its root; or why there are none. */
    private static <S extends Enum<S>, E extends Effect> Read read(Extraction extraction, TraceGrammar<S, E> grammar, S entered, String type, Bean bean,
            Map<MethodRef, Trace<S, E>> byMethod) {
        Optional<Val> returned = bean.factoryCode(extraction.scan().require(CodeIndex.class).hierarchy()).flatMap(method -> SpringFlow.summaries(extraction).summary(method))
                .flatMap(Summary::returned);
        if (!(returned.orElse(null) instanceof Val.Fn fn) || !byMethod.containsKey(fn.impl())) {
            return new Read(bean, List.of(), true, "the Customizer<" + type + "> bean " + bean.name() + " isn't a lambda or method reference the trace "
                    + "reads" + returned.map(value -> " (it is " + value.render() + ")").orElse(""));
        }
        Trace<S, E> trace = byMethod.get(fn.impl());
        List<TraceStep<E>> rows = TraceStep.rows(extraction.scan(), grammar, trace);
        Optional<Trace.Step<S, E>> root = trace.steps().stream()
                .filter(step -> step.outcome() == Trace.Outcome.ROOT && step.states().contains(entered)).findFirst();
        if (root.isEmpty()) {
            return new Read(bean, List.of(), true, "the Customizer<" + type + "> bean " + bean.name() + "'s lambda has no chain the trace reads");
        }
        int at = root.get().index();
        List<TraceStep<?>> steps = rows.stream().filter(row -> row.root().equals(rows.get(at).root()) && row.index() != at)
                .<TraceStep<?>>map(row -> row).toList();
        boolean partial = trace.partialChains().containsKey(at);
        return new Read(bean, steps, partial, partial ? "the Customizer<" + type + "> bean " + bean.name() + "'s chain is partial (see its own "
                + "diagnostics)" : "");
    }

    /** The customizers' steps, as the chain at {@code root}'s first ones. */
    private static void splice(Extraction extraction, String grammar, String type, MethodRef method, Trace.Step<?, ?> root, List<Read> customizers,
            List<String> doubts) {
        Location chain = TraceStep.location(root.site());
        int total = customizers.stream().mapToInt(read -> read.steps().size()).sum();
        int next = root.index() - total;
        for (Read read : customizers) {
            Map<Integer, Integer> indices = new HashMap<>();
            for (TraceStep<?> step : read.steps()) {
                indices.put(step.index(), next++);
            }
            for (TraceStep<?> step : read.steps()) {
                extraction.add(GrammarFacts.TRACE, Fact.of(copy(extraction, grammar, method, chain, step, indices, root.index(), read.bean())));
            }
        }
        if (!doubts.isEmpty()) {
            extraction.partial(GrammarFacts.TRACE, chain);
            for (String doubt : doubts) {
                extraction.diagnose(GrammarFacts.TRACE, chain, Diagnostic.warning("CUSTOMIZER_UNREAD", grammar + ": Security applies the "
                        + "Customizer<" + type + "> beans to this chain's " + type + " before its own code, but " + doubt, chain));
            }
        }
    }

    /** A customizer's step as a step of the chain at {@code chain}: re-rooted and re-indexed, its own root the chain's. */
    @SuppressWarnings({"unchecked", "rawtypes"})
    private static TraceStep<?> copy(Extraction extraction, String grammar, MethodRef method, Location chain, TraceStep<?> step,
            Map<Integer, Integer> indices, int rootIndex, Bean bean) {
        TraceStep raw = step;
        int receiver = indices.getOrDefault(step.receiver(), rootIndex);
        Optional<Object> subject = raw.subject().map(of -> {
            TraceStep.Subject was = (TraceStep.Subject) of;
            return new TraceStep.Subject(indices.getOrDefault(was.index(), rootIndex), was.effect());
        });
        List<Object> followers = ((List<Object>) raw.followers()).stream().map(of -> {
            TraceStep.Follower was = (TraceStep.Follower) of;
            return (Object) new TraceStep.Follower(indices.getOrDefault(was.index(), was.index()), was.effect(), was.skipped(), was.location());
        }).toList();
        return new TraceStep(StableId.of(extraction.scan(), "trace", grammar, method.render(), "customizer", bean.name(), Integer.toString(step.index())),
                grammar, step.method(), chain, indices.get(step.index()), receiver, step.depth(), step.outcome(), step.state(), step.call(), step.args(),
                step.effect(), step.skipped(), step.location(), step.text(), subject, followers);
    }
}
