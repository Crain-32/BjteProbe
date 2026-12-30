package dev.crain.bjteprobe.spring.grammar;

import dev.crain.bjteprobe.code.CodeIndex;
import dev.crain.bjteprobe.code.Hierarchy;
import dev.crain.bjteprobe.codequery.CodeTypes;
import dev.crain.bjteprobe.core.Applicability;
import dev.crain.bjteprobe.core.Diagnostic;
import dev.crain.bjteprobe.core.Evidence;
import dev.crain.bjteprobe.core.Fact;
import dev.crain.bjteprobe.core.Location;
import dev.crain.bjteprobe.core.Tri;
import dev.crain.bjteprobe.core.VersionRange;
import dev.crain.bjteprobe.dataflow.Val;
import dev.crain.bjteprobe.dataflow.grammar.Effect;
import dev.crain.bjteprobe.dataflow.grammar.Grammar;
import dev.crain.bjteprobe.dataflow.grammar.Trace;
import dev.crain.bjteprobe.dataflow.grammar.Tracer;
import dev.crain.bjteprobe.dataflow.grammar.Transition;
import dev.crain.bjteprobe.dataflow.Val;
import dev.crain.bjteprobe.core.Symbol;
import java.util.function.Function;
import dev.crain.bjteprobe.query.schema.Extraction;
import dev.crain.bjteprobe.query.schema.FactStrategy;
import dev.crain.bjteprobe.query.schema.Reads;
import dev.crain.bjteprobe.query.schema.Family;
import dev.crain.bjteprobe.query.schema.RelationDef;
import dev.crain.bjteprobe.spring.beans.Bean;
import dev.crain.bjteprobe.spring.beans.BeanFacts;
import dev.crain.bjteprobe.spring.beans.Enabled;
import dev.crain.bjteprobe.spring.beans.StartupRefused;
import dev.crain.bjteprobe.spring.platform.SpringComponents;
import dev.crain.bjteprobe.spring.vocabulary.SpringSecurity;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/** Grammar traces as facts: the {@code trace} relation, one row per step, for exploring traces in text. */
public final class GrammarFacts {
    /**
     * Every step of every application method's trace, grammar by grammar, in trace order. Its completeness is kept per
     * chain ({@code root}): a chain where a value was dropped or calls were read past may be missing steps, and only
     * it, so an {@code exists} restricted to another chain ({@code s.root == r.root}) is still settled. A join reads
     * the chain of every row of the binding before it, rows the where clause drops included ({@code from trace c, trace
     * s where c.outcome == "ROOT" and s.root == c.root} reads every step's chain), and each read counts. A chain's
     * steps share its {@code grammar}, and its {@code ROOT} step is there however partial the rest is, so a read
     * narrowed to some grammars ({@code s.grammar == "httpSecurity"}) is as complete as those grammars' chains, and a
     * read of the chains' roots ({@code c.outcome == "ROOT"}) is complete. A security chain that only read past calls
     * that can't set its request matcher is partial in every kind of step but {@code SecurityMatcher} ({@link
     * ReadPast}), so a read of its {@code SecurityMatcher} steps ({@code s.root == c.root and s.kind ==
     * "SecurityMatcher"}) is complete. Each diagnostic about a chain ({@code TRACE_HANDED}, {@code TRACE_UNFIXED}, ...)
     * is about its partition, so a read narrowed to some grammars shows only those grammars' chains' problems: a
     * statement shows only the problems of the grammars it reads.
     */
    public static final RelationDef<TraceStep<?>> TRACE = RelationDef.partitioned("trace", TraceStep.TYPE, TraceStep.ROOT)
            .sharing(TraceStep.GRAMMAR).headedBy(TraceStep.OUTCOME, "ROOT").scopedBy(TraceStep.KIND);

    /** The kind of step a scoped read-past leaves complete ({@link ReadPast}): the chain's own matchers. */
    static final String SECURITY_MATCHER = SecurityEffect.SecurityMatcher.class.getSimpleName();

    /**
     * The grammars the {@code trace} relation runs, in the order its rows come. Listing one here also declares its
     * steps' attributes before any query is checked, and registers its steps, with their attributes and types, in the
     * {@code spring.grammar} domain.
     */
    public static final List<TraceGrammar<?, ?>> GRAMMARS = List.of(HttpSecurityGrammar.GRAMMAR, HttpClientGrammar.GRAMMAR,
            ServerHttpSecurityGrammar.GRAMMAR, AuthorityGrammar.GRAMMAR, RouterGrammar.WEBMVC, RouterGrammar.WEBFLUX);

    /**
     * The families of the parent effect types whose attributes their grammars share ({@link WebSecurityEffect}),
     * declared, with their attributes, before any query is checked, and registered in the {@code spring.grammar}
     * domain.
     */
    public static final List<Family<?>> FAMILIES = List.of(WebSecurityEffect.family(), RouterEffect.family());

    /**
     * The versions the grammars were checked in, with javap of their vocabulary symbols: {@code httpSecurity} and
     * {@code serverHttpSecurity} from Security 5.7 (5.7.11, every 5.8 to 6.4 minor, 6.5.11, 7.0.0 to 7.2.0),
     * {@code authority} from Security 5.7 (each minor's .0 and latest patch, 5.7.11 to 7.2.0), {@code httpClient} from
     * Framework 5.3 (the oldest fixtures'), {@code webMvcFn} and {@code webFluxFn} from Framework 5.3 (5.3.0, 5.3.31,
     * 6.0.0, 6.1.0, 6.2.0, 6.2.19, 7.0.0, 7.1.0). A scan with either library at an older version has rows, but no body vouches
     * for them: the relation is incomplete there, with a {@code NO_BODY} warning.
     */
    static final List<Applicability.InRange> COVERS = List.of(
            new Applicability.InRange(SpringComponents.SPRING_SECURITY, VersionRange.atLeast("5.7")),
            new Applicability.InRange(SpringComponents.SPRING_FRAMEWORK, VersionRange.atLeast("5.3")));

    /**
     * The same in every version: what differs lives in the grammars' vocabulary symbols. Where a trace stops following
     * a value ({@code DROPPED}, {@code CUT}), what came after it may be missing; where a step reads past calls the
     * grammar doesn't recognise, what they configured may be. Either makes that chain partial, and says where. It runs
     * whatever the versions, and is the body of {@code trace} for {@link #COVERS}': outside them it gives rows,
     * labelled incomplete, rather than none; one coverage holds for every grammar's steps, rather than one per grammar.
     */
    public static final FactStrategy TRACES = new FactStrategy() {
        @Override
        public String id() {
            return "grammar.traces";
        }

        @Override
        public Applicability applicability() {
            return Applicability.ALWAYS;
        }

        @Override
        public List<RelationDef<?>> produces() {
            return List.of(TRACE);
        }

        @Override
        public List<Applicability.InRange> covers() {
            return COVERS;
        }

        @Override
        public void extract(Extraction extraction) {
            for (TraceGrammar<?, ?> grammar : GRAMMARS) {
                emit(extraction, grammar);
            }
        }
    };

    private GrammarFacts() {
    }

    /**
     * A declaration that a relation, function or attribute reads the chains of {@code grammars} besides a statement's
     * own reads of {@code trace} ({@link Reads}):
     * {@code security.function(Roles.ROLE).reads(grammars(AuthorityGrammar.GRAMMAR))}. A statement that uses it shows
     * those chains' problems. A relation or function declares the grammars it reads at schema registration.
     */
    public static Reads grammars(TraceGrammar<?, ?>... grammars) {
        return Reads.of(TRACE, TraceStep.GRAMMAR, java.util.Arrays.stream(grammars).map(TraceGrammar::name).toList());
    }

    /** A declaration that an attribute of a step reads only the chains of the step's own grammar ({@link Reads#receivers}). */
    public static Reads ownGrammar() {
        return Reads.receivers(TRACE, TraceStep.GRAMMAR);
    }

    private static <S extends Enum<S>, E extends Effect> void emit(Extraction extraction, Grammar<S, E> grammar) {
        List<Trace<S, E>> traces = Traces.all(extraction, grammar);
        // The security grammars' chains are partial only where an unread call could reach: read the library fact once,
        // and only where there are chains to read it for.
        boolean security = grammar == HttpSecurityGrammar.GRAMMAR || grammar == ServerHttpSecurityGrammar.GRAMMAR;
        ReadPast readPast = security && !traces.isEmpty() ? new ReadPast(grammar.name(), extraction.scan().require(CodeIndex.class),
                // A writer that may apply counts; a callback counts only where it surely applies.
                extraction.rows(MatcherWriters.MATCHER_WRITER).stream().filter(row -> row.truth() != Tri.FALSE).map(Fact::value).toList(),
                extraction.rows(MatcherWriters.CHAINLESS_CALLBACK).stream().filter(row -> row.truth() == Tri.TRUE).map(Fact::value).toList())
                : null;
        Function<Symbol.MethodSym, Set<String>> names = method -> extraction.scan().vocabulary().resolve(method).names();
        for (Trace<S, E> trace : traces) {
            if (grammar == HttpSecurityGrammar.GRAMMAR) {
                refusedChains(extraction, trace);
            }
            List<TraceStep<E>> rows = TraceStep.rows(extraction.scan(), grammar, trace);
            for (int at = 0; at < rows.size(); at++) {
                Trace.Step<S, E> step = trace.steps().get(at);
                Fact<TraceStep<?>> row = Fact.of(rows.get(at));
                // An argument the code doesn't fix: the step says why, and its chain is partial (below).
                for (String why : step.unfixed()) {
                    row = row.because(new Evidence(why, TraceStep.location(step.site())));
                }
                extraction.add(TRACE, row);
            }
            java.util.SortedMap<Integer, List<Trace.Step<S, E>>> partial = new java.util.TreeMap<>(trace.partialChains());
            // A searched function's RETURNED that nothing uses loses nothing after it, but the calls it read past are
            // judged as any read-past's: where one may set the matcher (an application method, an unchecked library's),
            // the chain is partial as a read-past makes it, else it stays as it was.
            for (Trace.Step<S, E> step : trace.unusedReturns()) {
                if (readPast == null || readPast.unscoped(List.of(step)).isPresent()) {
                    partial.computeIfAbsent(step.root(), root -> new ArrayList<>()).add(step);
                }
            }
            // A call the grammar kept or left opaque that may set the chain's matcher: the chain's matchers aren't known.
            java.util.SortedMap<Integer, List<Trace.Step<S, E>>> unread = new java.util.TreeMap<>();
            if (readPast != null) {
                for (Trace.Step<S, E> step : trace.steps()) {
                    if (readPast.unreadWriter(step)) {
                        unread.computeIfAbsent(step.root(), root -> new ArrayList<>()).add(step);
                        partial.computeIfAbsent(step.root(), root -> new ArrayList<>());
                    }
                }
            }
            partial.forEach((root, why) -> {
                Location at = TraceStep.location(trace.steps().get(root).site());
                Optional<String> unscoped = readPast == null ? Optional.of("") : unread.containsKey(root)
                        ? Optional.of("it calls a method that may set the chain's request matcher, which the grammar doesn't read") : readPast.unscoped(why);
                if (unscoped.isEmpty()) {
                    extraction.partial(TRACE, at, Set.of(SECURITY_MATCHER));
                } else {
                    extraction.partial(TRACE, at);
                }
                // Each says why this chain may be missing steps: it is about the chain, so a statement shows it only where it
                // reads the chain's grammar.
                for (Trace.Step<S, E> lost : why) {
                    diagnostics(grammar, lost, readPast == null ? Optional.empty() : Optional.of(unscoped), names).forEach(diagnostic -> extraction.diagnose(TRACE, at,
                            diagnostic));
                }
                for (Trace.Step<S, E> writer : unread.getOrDefault(root, List.of())) {
                    extraction.diagnose(TRACE, at, Diagnostic.warning("TRACE_UNREAD_MATCHER", grammar.name() + ": " + writer.state() + "." + writer.method()
                            + " is not recognised, and may set the chain's request matcher (matcherWriter); the chain's matchers aren't known",
                            TraceStep.location(writer.site())));
                }
            });
        }
    }

    /**
     * The customizer a handed step's call was given, where the call is one the grammar follows into its customizer
     * (a transition from the step's state that customizes an argument) and that argument isn't a function the tracer
     * reads: {@code authorizeHttpRequests(RULES)}, with the customizer in a field.
     */
    private static <S extends Enum<S>, E extends Effect> Optional<Val> customizer(Grammar<S, E> grammar, Trace.Step<S, E> lost,
            Function<Symbol.MethodSym, Set<String>> names) {
        if (lost.called().isEmpty()) {
            return Optional.empty();
        }
        String called = lost.called().get().name();
        for (Transition<S, E> transition : grammar.transitions()) {
            if (transition.from().isEmpty() || !lost.states().contains(transition.from().get()) || transition.customize().isEmpty()) {
                continue;
            }
            int argument = transition.customize().getAsInt();
            boolean named = names.apply(transition.method()).stream().anyMatch(name -> name.equals(called) || name.startsWith(called + "("));
            if (named && argument < lost.args().size() && !(lost.args().get(argument) instanceof Val.Fn)) {
                return Optional.of(lost.args().get(argument));
            }
        }
        return Optional.empty();
    }

    /** What kind of value a customizer the tracer can't follow is, by how the method got it. */
    private static String kind(Val given) {
        return switch (given) {
            case Val.Static ignored -> "a static field's value";
            case Val.Field ignored -> "a field's value";
            case Val.Param ignored -> "a parameter";
            case Val.Call ignored -> "a method's result";
            default -> "an object";
        };
    }

    /**
     * Chains the HttpSecurity configurers refuse while the bean method builds them, in every version with the methods
     * ({@code STARTUP_REFUSED} on the chain): a rule after {@code anyRequest()} ({@code AbstractRequestMatcherRegistry},
     * "Can't configure requestMatchers after anyRequest"); {@code authorizeRequests} and {@code authorizeHttpRequests}
     * in one chain ("authorizeHttpRequests cannot be used in conjunction with authorizeRequests"); and a role given to
     * {@code hasRole} or {@code hasAnyRole} that starts with {@code ROLE_} ("should not start with ROLE_"), which the
     * SpEL {@code hasRole} accepts. An error where Spring builds the chain for sure (its bean is defined and enabled), and,
     * for the role, no {@code GrantedAuthorityDefaults} bean may set another prefix; a warning otherwise.
     */
    private static <S extends Enum<S>, E extends Effect> void refusedChains(Extraction extraction, Trace<S, E> trace) {
        java.util.SortedMap<Integer, List<Trace.Step<S, E>>> chains = new java.util.TreeMap<>();
        trace.steps().forEach(step -> chains.computeIfAbsent(step.root(), root -> new ArrayList<>()).add(step));
        chains.forEach((root, steps) -> {
            Location at = TraceStep.location(trace.steps().get(root).site());
            // Each API has a registry of its own: a rule is after anyRequest() only in the same one.
            SecurityEffect.Api api = null;
            Set<SecurityEffect.Api> anyRequest = new java.util.TreeSet<>();
            Set<SecurityEffect.Api> apis = new java.util.TreeSet<>();
            for (Trace.Step<S, E> step : steps) {
                Effect effect = step.effect().orElse(null);
                if (effect instanceof SecurityEffect.Authorize authorize) {
                    api = authorize.api();
                    apis.add(api);
                } else if (effect instanceof SecurityEffect.AnyRequest && api != null) {
                    anyRequest.add(api);
                } else if (effect instanceof SecurityEffect.Match && api != null && anyRequest.remove(api)) {
                    refused(extraction, trace, at, Tri.TRUE, step.method() + " after anyRequest() in " + CodeTypes.render(trace.method()),
                            "Security refuses a rule after anyRequest() (IllegalStateException: Can't configure " + step.method()
                                    + " after anyRequest)", TraceStep.location(step.site()));
                } else if (effect instanceof SecurityEffect.Access access && (access.rule().equals("hasRole") || access.rule().equals("hasAnyRole"))) {
                    for (Val arg : access.args()) {
                        if (arg instanceof Val.Const constant && constant.value() instanceof String role && role.startsWith("ROLE_")) {
                            refused(extraction, trace, at, rolePrefixSure(extraction), access.rule() + "(\"" + role + "\") in "
                                    + CodeTypes.render(trace.method()), "Security refuses a role that starts with ROLE_ there, since it prepends "
                                    + "the prefix itself (IllegalArgumentException: " + role + " should not start with ROLE_)", TraceStep.location(step.site()));
                        }
                    }
                }
            }
            if (apis.size() > 1) {
                refused(extraction, trace, at, Tri.TRUE, "authorizeRequests and authorizeHttpRequests in one chain in " + CodeTypes.render(trace.method()),
                        "Security refuses the two together (IllegalStateException: authorizeHttpRequests cannot be used in conjunction with "
                                + "authorizeRequests)", at);
            }
        });
    }

    /** TRUE where no {@code GrantedAuthorityDefaults} bean may set another role prefix than {@code ROLE_}, else UNKNOWN. */
    private static Tri rolePrefixSure(Extraction extraction) {
        Set<String> defaults = extraction.scan().vocabulary().resolve(SpringSecurity.GRANTED_AUTHORITY_DEFAULTS).names();
        boolean may = extraction.rows(BeanFacts.BEAN).stream()
                .anyMatch(row -> row.truth() != Tri.FALSE && defaults.contains(row.value().beanClass().binaryName()));
        return may ? Tri.UNKNOWN : Tri.TRUE;
    }

    /** One refusal of a chain, an error or a warning by whether Spring builds the chain, and {@code shape}'s own certainty. */
    private static <S extends Enum<S>, E extends Effect> void refused(Extraction extraction, Trace<S, E> trace, Location chain, Tri shape,
            String what, String why, Location at) {
        // The bean whose code the trace is: the @Bean method's, or the override of it Spring runs. Only where none is, an
        // adapter's configure method, the bean of the method's own class: a @Bean method's configuration class is a
        // bean too, but its conditions aren't the @Bean method's.
        Hierarchy hierarchy = extraction.scan().require(CodeIndex.class).hierarchy();
        List<Fact<Bean>> beans = extraction.rows(BeanFacts.BEAN);
        Tri built = beans.stream().filter(row -> row.value().factoryCode(hierarchy).filter(trace.method()::equals).isPresent()).findFirst()
                .or(() -> beans.stream().filter(row -> row.value().kind() != Bean.Kind.BEAN_METHOD
                        && row.value().beanClass().equals(trace.method().owner())).findFirst())
                .map(row -> row.truth().and(Enabled.of(row.value(), extraction, List.of()).value()))
                .orElse(Tri.UNKNOWN);
        StartupRefused.of(built.and(shape), what, why, "if Spring builds the chain" + (shape == Tri.TRUE ? "" : " and no GrantedAuthorityDefaults "
                + "bean sets another role prefix"), at).ifPresent(diagnostic -> extraction.diagnose(TRACE, chain, diagnostic));
    }

    /**
     * Why {@code lost}'s chain may be missing something: it was cut or dropped, it read past calls the grammar doesn't
     * recognise, or it is given a value the code doesn't fix.
     */
    private static <S extends Enum<S>, E extends Effect> List<Diagnostic> diagnostics(Grammar<S, E> grammar, Trace.Step<S, E> lost,
            Optional<Optional<String>> scope, Function<Symbol.MethodSym, Set<String>> names) {
        String step = grammar.name() + ": " + lost.state() + "." + lost.method();
        List<Diagnostic> all = new ArrayList<>();
        if (lost.outcome() == Trace.Outcome.HANDED && lost.called().isEmpty() && lost.method().equals(Tracer.THROW)) {
            // A value of the chain thrown (Tracer#THROW).
            all.add(Diagnostic.warning("TRACE_HANDED", grammar.name() + ": " + lost.state() + " is thrown, in " + lost.args().getFirst().render()
                    + "; the code that catches it isn't traced, so what it does with the chain is not", TraceStep.location(lost.site())));
        } else if (lost.outcome() == Trace.Outcome.HANDED && lost.called().isEmpty()) {
            // A value of the chain written into an object the method didn't allocate (Tracer#writes).
            String into = lost.args().size() < 2 ? lost.method() : lost.method().equals("[]") ? "an element of " + lost.args().getFirst().render()
                    : lost.method() + " of " + lost.args().getFirst().render();
            all.add(Diagnostic.warning("TRACE_HANDED", grammar.name() + ": " + lost.state() + " is written into " + into + " ("
                    + lost.args().getLast().render() + "), an object the method didn't allocate; the code that reads it there isn't traced, so what it"
                    + " does with the chain is not", TraceStep.location(lost.site())));
        } else if (lost.outcome() == Trace.Outcome.HANDED && lost.holder().isPresent()) {
            // The chain is in the call's receiver (a map given it, whose entrySet() is called): name it.
            all.add(Diagnostic.warning("TRACE_HANDED", grammar.name() + ": " + lost.state() + " is held by " + lost.holder().get().render() + ", and "
                    + lost.holder().get().render() + "." + lost.method() + "(" + lost.renderArgs() + ") hands it to "
                    + lost.called().map(called -> called.owner().binaryName() + "#" + called.name()).orElse(lost.method())
                    + ", which the tracer doesn't follow; what it does with the chain is not traced", TraceStep.location(lost.site())));
        } else if (lost.outcome() == Trace.Outcome.HANDED && customizer(grammar, lost, names).isPresent()) {
            // The grammar follows the call into its customizer, but the customizer given isn't a lambda or method reference
            // the tracer can read: the library calls it with the chain, so name it, not the call.
            Val given = customizer(grammar, lost, names).get();
            all.add(Diagnostic.warning("TRACE_HANDED", step + "(" + lost.renderArgs() + ") hands the chain to the customizer it is given, "
                    + given.render() + ", " + kind(given) + ", which the tracer doesn't follow (it follows a lambda or method reference written "
                    + "there); what the customizer does with the chain is not traced", TraceStep.location(lost.site())));
        } else if (lost.outcome() == Trace.Outcome.HANDED) {
            // A value of the chain given to code the tracer doesn't follow, partial in every kind.
            all.add(Diagnostic.warning("TRACE_HANDED", step + "(" + lost.renderArgs() + ") hands a value of the chain to "
                    + lost.called().map(called -> called.owner().binaryName() + "#" + called.name()).orElse(lost.method())
                    + ", which the tracer doesn't follow; what it does with the chain is not traced", TraceStep.location(lost.site())));
        }
        if (lost.outcome() == Trace.Outcome.CUT || lost.outcome() == Trace.Outcome.DROPPED) {
            all.add(Diagnostic.warning("TRACE_" + lost.outcome().name(), step + " " + (lost.outcome() == Trace.Outcome.CUT
                    ? "is nested too deeply to follow" : "is not recognised, and its result is dropped") + "; what follows it there is not traced",
                    TraceStep.location(lost.site())));
        }
        if (!lost.skipped().isEmpty()) {
            // A security chain says what the read-past leaves complete, or why it doesn't.
            String scoped = scope.map(why -> why.isEmpty()
                    ? ", but none of them can set the chain's request matcher (matcherWriter), so its SecurityMatcher steps are complete"
                    : why.get().isEmpty() ? "" : ", and the chain's matchers aren't known either: " + why.get()).orElse("");
            all.add(Diagnostic.info("TRACE_READ_PAST", step + " reads past " + lost.renderSkipped() + ", which the grammar doesn't recognise; "
                    + "what they configured is not traced" + scoped, TraceStep.location(lost.site())));
        }
        // A warning, as TRACE_DROPPED and TRACE_CUT are: what the step configures isn't known.
        if (!lost.unfixed().isEmpty()) {
            all.add(Diagnostic.warning("TRACE_UNFIXED", step + " is given a value the code doesn't fix (" + String.join("; ", lost.unfixed())
                    + "), so what it configures isn't known", TraceStep.location(lost.site())));
        }
        return all;
    }
}
