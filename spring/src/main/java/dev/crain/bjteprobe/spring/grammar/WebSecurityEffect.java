package dev.crain.bjteprobe.spring.grammar;

import dev.crain.bjteprobe.code.TypeName;
import dev.crain.bjteprobe.codequery.CodeTypes;
import dev.crain.bjteprobe.core.Location;
import dev.crain.bjteprobe.dataflow.Val;
import dev.crain.bjteprobe.dataflow.grammar.Effect;
import dev.crain.bjteprobe.query.schema.Attr;
import dev.crain.bjteprobe.query.schema.Builtins;
import dev.crain.bjteprobe.query.schema.EnumType;
import dev.crain.bjteprobe.query.schema.Family;
import dev.crain.bjteprobe.query.schema.ListType;
import dev.crain.bjteprobe.query.schema.Prim;
import dev.crain.bjteprobe.query.schema.Variants;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * What web security configures, servlet or reactive: the parent of the security grammars' effect types, the servlet
 * {@link SecurityEffect} ({@code httpSecurity}) and the reactive {@link ReactiveSecurityEffect}
 * ({@code serverHttpSecurity}).
 *
 * <p>The parent is how the spring domain implements a union of the two stacks; it doesn't replace the union. A query
 * over both is still a union of grammars: text writes
 * {@code where s.grammar == "httpSecurity" or s.grammar == "serverHttpSecurity"}, and Java
 * {@code TRACE.of(WebSecurityEffect.union(HttpSecurityGrammar.GRAMMAR, ServerHttpSecurityGrammar.GRAMMAR))}, a
 * {@code Var<TraceStep<? extends WebSecurityEffect>>}, so javac lets it read only {@link TraceStep}'s attributes and the
 * ones declared here, and rejects a grammar whose effects aren't web security's. What the parent adds is the attributes
 * both stacks share, declared once here: they read on every row of the union without a qualifier, and on a variable of
 * either grammar. An attribute only one stack has is its grammar's ({@code api}, {@code anchorType}, {@code dslType}
 * and {@code servletPath} the servlet's, {@code anchorOrder} the reactive's): on the union it needs narrowing, or the
 * grammar qualifier ({@code s.*serverHttpSecurity.anchorOrder}).
 *
 * <p>Each shared attribute reads one of the views below ({@link MatcherEffect}, {@link RuleEffect}, ...), which an
 * effect of either stack implements: the servlet {@code Match} and the reactive one are different records, and both are
 * a {@link MatcherEffect}. The records the stacks share in meaning have the same name, so {@code kind} narrows the union
 * too ({@code s.kind == "Match"}; the reactive {@code anyExchange()} is an {@code AnyRequest}). A reading has no value on
 * a step whose effect doesn't have its view, so queries narrow by {@code kind} first. Each stack keeps its own records
 * rather than sharing records under the parent.
 */
public sealed interface WebSecurityEffect extends Effect permits SecurityEffect, ReactiveSecurityEffect {
    /**
     * Which matcher type a matcher is: the method family that built it ({@code antMatchers}), or, for a matcher the
     * application built, what the code shows it was built as. A link from a rule to the endpoints it protects reads this
     * with the patterns.
     */
    enum MatcherKind {
        /** {@code antMatchers}, {@code antMatcher} (gone in 6.0), or an {@code AntPathRequestMatcher} (gone in 7.0). */
        ANT,
        /** {@code mvcMatchers}, {@code mvcMatcher} (gone in 6.0), or an {@code MvcRequestMatcher} (gone in 7.0). */
        MVC,
        /** {@code regexMatchers}, {@code regexMatcher} (gone in 6.0), or a {@code RegexRequestMatcher}. */
        REGEX,
        /**
         * A {@code PathPatternRequestMatcher} the application built (6.5 on); reactive: {@code pathMatchers(..)}, which
         * always builds a {@code PathPatternParserServerWebExchangeMatcher}, or one the application built, with
         * {@code new} or {@code ServerWebExchangeMatchers.pathMatchers(..)}.
         */
        PATH_PATTERN,
        /** {@code dispatcherTypeMatchers}, or a {@code DispatcherTypeRequestMatcher}: its patterns are dispatcher types. */
        DISPATCHER_TYPE,
        /**
         * {@code requestMatchers}, {@code securityMatcher} given patterns (Strings): Security builds the matcher, and
         * which type depends on the version and the application; the {@code requestMatcherDefault} relation says which,
         * and what it assumed.
         */
        REQUEST,
        /**
         * {@code anyRequest()} on a chain's matcher configurer ({@code securityMatchers(m -> m.anyRequest())}; 5.x's
         * {@code requestMatchers()} on HttpSecurity): Security's {@code AnyRequestMatcher}, every request. It has no
         * patterns.
         */
        ANY_REQUEST,
        /** A matcher of another type the code shows (a Boot {@code PathRequest}, a lambda, the application's own class). */
        CUSTOM,
        /** A matcher whose type the trace can't see (a parameter, a field), or several of different kinds. */
        UNDETERMINED
    }

    /**
     * An authentication mechanism: the configurer (servlet) or spec (reactive) that sets it up. Reactive security has
     * no SAML2_LOGIN, REMEMBER_ME or WEB_AUTHN.
     */
    enum Mechanism {
        FORM_LOGIN, HTTP_BASIC, OAUTH2_RESOURCE_SERVER, OAUTH2_LOGIN, SAML2_LOGIN, X509, REMEMBER_ME, ONE_TIME_TOKEN_LOGIN, WEB_AUTHN
    }

    /**
     * Where a filter is put in the chain: before, after or at another filter (servlet) or a
     * {@code SecurityWebFiltersOrder} position (reactive), or ({@code OWN_ORDER}, the servlet {@code addFilter(filter)})
     * where Security orders its type.
     */
    enum FilterPosition {
        BEFORE, AFTER, AT, OWN_ORDER
    }

    /** The bearer tokens a resource server accepts: {@code jwt(..)} or {@code opaqueToken(..)}. */
    enum TokenFormat {
        JWT, OPAQUE
    }

    /**
     * An {@code access(..)} argument read as a tree: {@code rendered} as
     * {@code allOf(hasRole("OPS"), not(hasIpAddress("10.0.0.0/8")))}, a node per factory of Security's (by its method, or
     * class for a constructor), with the managers among its arguments as children, and anything else an opaque leaf,
     * {@code ?(value)}; {@code ops} the operators in pre-order, {@code ?} for an opaque leaf. Servlet trees are read
     * through the {@code AuthorizationManager} factories, reactive ones through the {@code ReactiveAuthorizationManager}
     * factories.
     */
    record ManagerTree(String rendered, List<String> ops) {
        public ManagerTree {
            ops = List.copyOf(ops);
        }
    }

    /** A matcher: the kind of matcher, the HTTP method it is limited to, and its patterns. */
    interface MatcherEffect {
        MatcherKind matcher();

        /** The HTTP method it is limited to, if any. */
        Optional<Val> httpMethod();

        /** Its patterns, or the matcher values when their patterns can't be read. */
        List<Val> patterns();

        /**
         * For a {@link MatcherKind#CUSTOM} or {@link MatcherKind#UNDETERMINED} matcher, the class its value shows: what
         * was constructed, a factory's declared result, a parameter's declared type. Empty otherwise.
         */
        Optional<TypeName> matcherType();

        /**
         * The matcher objects passed ({@code requestMatchers(RequestMatcher...)}, {@code securityMatcher(matcher)},
         * reactive {@code matchers(..)}), spread, as dataflow has them; empty where the patterns were given as strings. Its
         * {@code request} reads each for what it was built with beyond its patterns (a builder's base path, a case flag,
         * an {@code MvcRequestMatcher}'s servlet path), and matchers of different kinds each in their own dialect. Not an
         * attribute, and not rendered: the effect shows what {@code patterns} holds.
         */
        List<Val> matchers();
    }

    /** An access rule: its method ({@code hasRole}) and its arguments. */
    interface RuleEffect {
        String rule();

        List<Val> args();

        /** An {@code access(..)} argument read as a tree; empty for other rules, and where the argument isn't a manager. */
        default Optional<ManagerTree> manager() {
            return Optional.empty();
        }
    }

    /** A negated access rule: the rule it negates. A negated rule is never a {@link RuleEffect} itself. */
    interface NegatedRuleEffect {
        RuleEffect access();
    }

    /** A configurer or spec ({@code csrf}), by the method that configures it. */
    interface ConfigurerEffect {
        String configurer();
    }

    /** An authentication mechanism's configurer. */
    interface AuthenticationEffect {
        Mechanism mechanism();
    }

    /** The bearer tokens a resource server accepts. */
    interface TokenEffect {
        TokenFormat format();
    }

    /** A setting of the authentication configurer or spec it is called on, with its arguments as dataflow has them. */
    interface SettingEffect {
        String name();

        List<Val> args();

        /** The class its first argument shows (constructed, a factory's declared result, a parameter's declared type). */
        Optional<TypeName> argType();
    }

    /** A filter the application adds to the chain, and where. */
    interface FilterEffect {
        FilterPosition position();

        /** The filter, as dataflow has it. */
        Val filter();

        /** The class the filter's value shows (constructed here, a parameter's declared type); empty when it shows none. */
        Optional<TypeName> filterType();
    }

    // The attributes both stacks share, readings of the views above: no value on a step whose effect has no such view.

    /** Matchers: which method family built the matcher. */
    Attr<TraceStep<? extends WebSecurityEffect>, MatcherKind> MATCHER_KIND = parent().attr("matcherKind", EnumType.of(MatcherKind.class),
            effect -> effect instanceof MatcherEffect matcher ? matcher.matcher() : null);
    /**
     * Matchers: the HTTP method a matcher is limited to, by name ({@code POST}, from {@code HttpMethod.POST} or a
     * matcher built with {@code "POST"}); no value when it has none, or when the code doesn't fix it.
     */
    Attr<TraceStep<? extends WebSecurityEffect>, String> HTTP_METHOD = parent().attr("httpMethod", Prim.STRING,
            effect -> effect instanceof MatcherEffect matcher ? matcher.httpMethod().map(Readings::name).orElse(null) : null);
    /**
     * Matchers: the path patterns, in order (a dispatcher-type matcher's are the types' names, {@code FORWARD}); no value
     * when one isn't a constant the code fixes (a {@code RequestMatcher} built elsewhere, a static field or parameter
     * the code doesn't fix, whose step says why). A constant array ({@code requestMatchers(ADMIN_PATHS)}) is read for its
     * elements, and a helper's parameter ({@code requestMatchers(paths)}) for what its caller passed.
     */
    Attr<TraceStep<? extends WebSecurityEffect>, List<String>> PATTERNS = parent().attr("patterns", ListType.of(Prim.STRING),
            effect -> effect instanceof MatcherEffect matcher ? Readings.constants(matcher.patterns()) : null);
    /** Access rules: the rule's method ({@code hasRole}). A negated rule is read by {@code negatedRule}. */
    Attr<TraceStep<? extends WebSecurityEffect>, String> RULE = parent().attr("rule", Prim.STRING,
            effect -> effect instanceof RuleEffect rule ? rule.rule() : null);
    /** Access rules: the rule's arguments ({@code ["ADMIN"]}); no value when one isn't a string the code fixes. */
    Attr<TraceStep<? extends WebSecurityEffect>, List<String>> RULE_ARGS = parent().attr("ruleArgs", ListType.of(Prim.STRING),
            effect -> effect instanceof RuleEffect rule ? Readings.texts(rule.args()) : null);
    /**
     * Access and negated rules: the {@code index} of the matcher step the rule pairs with, a {@code Match} or an
     * {@code AnyRequest} in the same chain, found by value through {@code receiver}, past any steps with no effect
     * ({@code not()}, {@code hasVariable(..)}), however many, and past a modifier of the matcher (5.x's
     * {@code servletPath(..)}, a {@code ServletPath} step) ({@link TraceStep#subject}). Every step without an effect is
     * crossed, a kept or read-past call too. No value on a rule whose receiver leads to no matcher, and on other steps.
     * A query pairs a rule with its matcher in one join: {@code m.root == r.root and m.index == r.matcher}.
     */
    Attr<TraceStep<? extends WebSecurityEffect>, Long> MATCHER = parent().stepAttr("matcher", Prim.INT,
            step -> step.effect().filter(effect -> effect instanceof RuleEffect || effect instanceof NegatedRuleEffect).isEmpty() ? null
                    : step.subject().filter(subject -> subject.effect().kind().equals("Match") || subject.effect().kind().equals("AnyRequest"))
                            .map(subject -> (long) subject.index()).orElse(null));
    /** Negated rules: the method of the rule negated. */
    Attr<TraceStep<? extends WebSecurityEffect>, String> NEGATED_RULE = parent().attr("negatedRule", Prim.STRING,
            effect -> effect instanceof NegatedRuleEffect not ? not.access().rule() : null);
    /** Negated rules: the arguments of the rule negated. */
    Attr<TraceStep<? extends WebSecurityEffect>, List<String>> NEGATED_ARGS = parent().attr("negatedArgs", ListType.of(Prim.STRING),
            effect -> effect instanceof NegatedRuleEffect not ? Readings.texts(not.access().args()) : null);
    /** Matchers of kind {@code CUSTOM} or {@code UNDETERMINED}: the class the matcher's value shows. */
    Attr<TraceStep<? extends WebSecurityEffect>, TypeName> MATCHER_TYPE = parent().attr("matcherType", CodeTypes.TYPE,
            effect -> effect instanceof MatcherEffect matcher ? matcher.matcherType().orElse(null) : null);
    /** Configurers that aren't an authentication mechanism: the configurer's method ({@code csrf}). */
    Attr<TraceStep<? extends WebSecurityEffect>, String> CONFIGURER = parent().attr("configurer", Prim.STRING,
            effect -> effect instanceof ConfigurerEffect configurer ? configurer.configurer() : null);
    /** Authentication configurers: the mechanism ({@code FORM_LOGIN}). */
    Attr<TraceStep<? extends WebSecurityEffect>, Mechanism> MECHANISM = parent().attr("mechanism", EnumType.of(Mechanism.class),
            effect -> effect instanceof AuthenticationEffect authentication ? authentication.mechanism() : null);
    /** Added filters: where the filter goes. */
    Attr<TraceStep<? extends WebSecurityEffect>, FilterPosition> FILTER_POSITION = parent().attr("filterPosition",
            EnumType.of(FilterPosition.class), effect -> effect instanceof FilterEffect filter ? filter.position() : null);
    /** Added filters: the filter's class, when its value shows it. */
    Attr<TraceStep<? extends WebSecurityEffect>, TypeName> FILTER_TYPE = parent().attr("filterType", CodeTypes.TYPE,
            effect -> effect instanceof FilterEffect filter ? filter.filterType().orElse(null) : null);
    // The same reading on both stacks, so the family's.
    /** {@code BearerToken}: the tokens a resource server accepts, {@code JWT} or {@code OPAQUE}. */
    Attr<TraceStep<? extends WebSecurityEffect>, TokenFormat> TOKEN_FORMAT = parent().attr("tokenFormat", EnumType.of(TokenFormat.class),
            effect -> effect instanceof TokenEffect token ? token.format() : null);
    /** {@code Setting}: the setting's method ({@code jwtAuthenticationConverter}, {@code loginPage}). */
    Attr<TraceStep<? extends WebSecurityEffect>, String> SETTING = parent().attr("setting", Prim.STRING,
            effect -> effect instanceof SettingEffect setting ? setting.name() : null);
    /**
     * {@code Setting}: its arguments as literals ({@code ["/login"]}, {@code ["3600"]}); no value when one isn't a literal
     * the code fixes (a converter bean, a call's result).
     */
    Attr<TraceStep<? extends WebSecurityEffect>, List<String>> SETTING_ARGS = parent().attr("settingArgs", ListType.of(Prim.STRING),
            effect -> effect instanceof SettingEffect setting ? Readings.literals(setting.args()) : null);
    // A reactive spec's jwtAuthenticationConverter(..) is a setting too, so argObject is the family's.
    /**
     * {@code Setting}: where its first argument was made, the {@code new} or the static factory call
     * ({@code new JwtAuthenticationConverter()}, here or in a method whose result it is); no value when the code doesn't
     * show it (a parameter, a field). The {@code authority} grammar's {@code object} is the same kind of location, so
     * {@code c.object == e.argObject} joins a chain's {@code jwtAuthenticationConverter(..)} with the converter's own
     * setters (identity by construction site).
     */
    Attr<TraceStep<? extends WebSecurityEffect>, Location> ARG_OBJECT = parent().attr("argObject", Builtins.LOCATION,
            effect -> effect instanceof SettingEffect setting && !setting.args().isEmpty()
                    ? Readings.madeAt(setting.args().getFirst()).map(TraceStep::location).orElse(null) : null);
    /** {@code Setting}: the class its first argument shows (constructed, a factory's declared result, a parameter's declared type). */
    Attr<TraceStep<? extends WebSecurityEffect>, TypeName> ARG_TYPE = parent().attr("argType", CodeTypes.TYPE,
            effect -> effect instanceof SettingEffect setting ? setting.argType().orElse(null) : null);
    /**
     * Access rules with {@code access(..)} given a manager: the manager read as a tree,
     * {@code allOf(hasRole("OPS"), not(hasIpAddress("10.0.0.0/8")))}, an opaque leaf as {@code ?(value)}.
     */
    Attr<TraceStep<? extends WebSecurityEffect>, String> MANAGER = parent().attr("manager", Prim.STRING,
            effect -> effect instanceof RuleEffect rule ? rule.manager().map(ManagerTree::rendered).orElse(null) : null);
    /** Access rules with {@code access(..)} given a manager: the tree's operators in pre-order, {@code ?} for an opaque leaf. */
    Attr<TraceStep<? extends WebSecurityEffect>, List<String>> MANAGER_OPS = parent().attr("managerOps", ListType.of(Prim.STRING),
            effect -> effect instanceof RuleEffect rule ? rule.manager().map(ManagerTree::ops).orElse(null) : null);

    /**
     * A source over the steps of {@code grammars}, typed by this parent: {@code TRACE.of(WebSecurityEffect.union(A, B))}
     * ranges over both grammars' steps and prints {@code where (s.grammar == "a" or s.grammar == "b")}, the union text
     * writes. Only a grammar whose effects are web security's compiles. It takes grammars (not variants or other
     * unions), at least one, and counts a grammar named twice once.
     */
    @SafeVarargs
    static Variants<TraceStep<? extends WebSecurityEffect>> union(TraceGrammar<?, ? extends WebSecurityEffect>... grammars) {
        List<TraceGrammar<?, ? extends WebSecurityEffect>> members = new ArrayList<>();
        for (TraceGrammar<?, ? extends WebSecurityEffect> grammar : grammars) {
            members.add(grammar);
        }
        return parent().union(members);
    }

    /**
     * The family of the web security grammars, as the query language sees it: what {@code spring.grammar} registers
     * ({@link GrammarFacts#FAMILIES}). Reading it declares the attributes above.
     */
    static Family<TraceStep<? extends WebSecurityEffect>> family() {
        return parent().family();
    }

    private static EffectFamily<WebSecurityEffect> parent() {
        return EffectFamily.of(WebSecurityEffect.class);
    }
}
