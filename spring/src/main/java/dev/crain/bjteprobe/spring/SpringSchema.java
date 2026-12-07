package dev.crain.bjteprobe.spring;

import dev.crain.bjteprobe.codequery.CodeScope;
import dev.crain.bjteprobe.codequery.CodeFunctions;
import dev.crain.bjteprobe.codequery.CodeTypes;
import dev.crain.bjteprobe.jackson.JacksonSchema;
import dev.crain.bjteprobe.jpa.JpaSchema;
import dev.crain.bjteprobe.query.schema.Reads;
import dev.crain.bjteprobe.query.schema.Schema;
import dev.crain.bjteprobe.query.schema.SchemaProvider;
import dev.crain.bjteprobe.servlet.ServletSchema;
import dev.crain.bjteprobe.spring.annotations.AnnotationFacts;
import dev.crain.bjteprobe.spring.annotations.ConventionOverridesStrategy;
import dev.crain.bjteprobe.spring.annotations.ExplicitAliasesStrategy;
import dev.crain.bjteprobe.spring.autoconfig.AutoConfigFacts;
import dev.crain.bjteprobe.spring.beans.AnnotationConfigStrategy;
import dev.crain.bjteprobe.spring.beans.AutowireRules;
import dev.crain.bjteprobe.spring.beans.Autowiring;
import dev.crain.bjteprobe.spring.beans.BeanFacts;
import dev.crain.bjteprobe.spring.beans.BeanNameChecks;
import dev.crain.bjteprobe.spring.beans.BeanOrder;
import dev.crain.bjteprobe.spring.beans.BuiltObjects;
import dev.crain.bjteprobe.spring.environment.ConfigAssumptions;
import dev.crain.bjteprobe.spring.environment.ConfigFacts;
import dev.crain.bjteprobe.spring.environment.ConfigFilesStrategy;
import dev.crain.bjteprobe.spring.environment.PlaceholderKey;
import dev.crain.bjteprobe.spring.environment.PlaceholderSyntaxStrategies;
import dev.crain.bjteprobe.spring.environment.ProfileExpressionStrategies;
import dev.crain.bjteprobe.spring.environment.ProfileActivationStrategies;
import dev.crain.bjteprobe.spring.environment.PropertyName;
import dev.crain.bjteprobe.spring.flow.Advice;
import dev.crain.bjteprobe.spring.flow.Flows;
import dev.crain.bjteprobe.spring.flow.Proxies;
import dev.crain.bjteprobe.spring.flow.ProxyDefaults;
import dev.crain.bjteprobe.spring.grammar.AuthorityGrammar;
import dev.crain.bjteprobe.spring.grammar.ChainBeans;
import dev.crain.bjteprobe.spring.grammar.CustomizerBeans;
import dev.crain.bjteprobe.spring.grammar.GrammarFacts;
import dev.crain.bjteprobe.spring.grammar.RouterGrammar;
import dev.crain.bjteprobe.spring.grammar.MatcherWriters;
import dev.crain.bjteprobe.spring.platform.PlatformFacts;
import dev.crain.bjteprobe.spring.platform.SpringComponents;
import dev.crain.bjteprobe.spring.platform.WebApplicationTypes;
import dev.crain.bjteprobe.spring.security.AuthorityDefaults;
import dev.crain.bjteprobe.spring.security.MatcherRequests;
import dev.crain.bjteprobe.spring.security.MvcMatcherFallbacks;
import dev.crain.bjteprobe.spring.security.ReactiveSecurityDefaults;
import dev.crain.bjteprobe.spring.security.Roles;
import dev.crain.bjteprobe.spring.security.SecurityConflicts;
import dev.crain.bjteprobe.spring.security.SecurityDefaults;
import dev.crain.bjteprobe.spring.security.UnmatchedRequests;
import dev.crain.bjteprobe.spring.spel.SpelFacts;
import dev.crain.bjteprobe.spring.spel.SpelSyntaxStrategies;
import dev.crain.bjteprobe.spring.vocabulary.SpringVocabulary;
import dev.crain.bjteprobe.spring.web.Bindings;
import dev.crain.bjteprobe.spring.web.Handler;
import dev.crain.bjteprobe.spring.web.HandlerDetection;
import dev.crain.bjteprobe.spring.web.Handlers;
import dev.crain.bjteprobe.spring.web.PathDialect;
import dev.crain.bjteprobe.spring.web.PathMatching;
import dev.crain.bjteprobe.spring.web.PathPrefixes;
import dev.crain.bjteprobe.spring.web.RequestPattern;
import dev.crain.bjteprobe.spring.web.Responses;
import dev.crain.bjteprobe.spring.web.RouterFacts;
import dev.crain.bjteprobe.spring.web.WebFunctions;
import dev.crain.bjteprobe.springdata.SpringDataSchema;
import dev.crain.bjteprobe.validation.ValidationSchema;
import java.util.List;

/**
 * Everything queries can name about a Spring application: each area's relations and the strategies that extract
 * them, its functions and assumptions, the components a query may assume versions of, and the vocabulary's type
 * symbols. Registered as a {@link SchemaProvider} service.
 *
 * <p>Each area registers its names under its own domain, and the namespace {@code spring} bundles them all: a query
 * brings them in with {@code with domain spring { ... }}, or one area with {@code with domain spring.beans { ... }}.
 * Nothing here is a built-in, so a query that writes no {@code with domain} sees none of it. The areas:
 * <ul>
 *   <li>{@code spring.platform}: {@code component}, and {@code webApplicationType}, Boot's deduction;</li>
 *   <li>{@code spring.annotations}: {@code annotation}, {@code annotationSemantics}, {@code has}, and the
 *       {@code annotation} navigations of the code built-in's {@code Type}, {@code Method}, {@code Field} and
 *       {@code Parameter};</li>
 *   <li>{@code spring.environment}: the configuration relations (a {@code property}'s {@code name}, a
 *       {@code PropertyName}, is its relaxed canonical name), {@code propertyValue}, {@code resolve}, {@code effective},
 *       the keys an injection's placeholders read ({@code i.placeholders}), and the assumptions {@code profiles(...)},
 *       {@code config closed}, {@code autoconfigured(...)} and {@code notAutoconfigured(...)};</li>
 *   <li>{@code spring.spel}: {@code spelSyntax} and {@code evaluate};</li>
 *   <li>{@code spring.autoconfig}: {@code registration};</li>
 *   <li>{@code spring.beans}: the bean model, {@code enabled}, {@code holds}, bean order ({@code defaultOrder},
 *       {@code getOrder}, {@code priorityOrdered}, {@code order}, {@code objectClass}, {@code registered}, and
 *       {@code builtObject}, the version fact {@code objectClass} reads for a library builder),
 *       {@code beanNameCheck}, the {@code Beans} scope, and the bean Spring injects ({@code autowireRule}, a version
 *       fact, and {@code candidates});</li>
 *   <li>{@code spring.grammar}: {@code trace}, each grammar's steps (a variant of {@code trace}'s rows, told apart
 *       by {@code grammar}) and the attributes and types it declares, and the families of grammars, with the
 *       web-security family's {@code request}, which the security area computes from its version facts; and the
 *       library methods that can set a security chain's request matcher, by version ({@code matcherWriter},
 *       {@code chainlessCallback});</li>
 *   <li>{@code spring.security}: what Security and Boot decide by default, by version ({@code requestMatcherDefault},
 *       {@code authorizationDispatcherTypes}, {@code methodSecurityDefault}, {@code rolePrefix},
 *       {@code methodSecurityTemplates}, {@code bootDefaultChain}, {@code reactiveMethodSecurityDefault},
 *       {@code jwtAuthorityDefault}, {@code resourceServerProperty}, {@code adapterChainConflict},
 *       {@code chainValidation}, {@code mvcMatcherFallback}, {@code unmatchedRequest}), roles ordered by the role
 *       hierarchies ({@code role}, {@code authority}, the {@code edge} navigation of {@code trace}'s steps), and the
 *       {@code customizerBean} navigation of a {@code Method};</li>
 *   <li>{@code spring.web}: request denotations ({@code RequestPattern}, in a {@code PathDialect}), the functions
 *       {@code covers}, {@code overlaps} and {@code moreSpecific} over them, and how MVC and WebFlux match paths by
 *       version ({@code mvcPathMatching}, {@code antPathMatching}, {@code webfluxPathMatching}), whether WebMvc.fn's
 *       mapping can match a request ({@code routerFunctionsMatchable}); the handlers ({@code Handler},
 *       {@code handler}, {@code handlerDetection}, {@code isHandler}, {@code pathPrefix},
 *       {@code resolvePlaceholders}), what a parameter is bound from
 *       ({@code simpleValueType}, {@code parameterNameDiscovery}, {@code parameterAnnotationInheritance},
 *       {@code binding}) and what a handler writes ({@code responseWrapper}, {@code writesBody},
 *       {@code responseType}). Shared, like {@code spring.beans}: every area may read it;</li>
 *   <li>{@code spring.dataflow}: what {@code flow} means; how deeply it reads objects nested in objects made at the
 *       same place is the built-in {@code flowDepth}. Calls
 *       through Spring: {@code targets}, {@code proxied} and {@code advice} of a call site, and the version facts they
 *       read ({@code proxyingDefault}, {@code adviceDefault}, {@code methodSecurityAdvice}).</li>
 * </ul>
 *
 * <p>Supporting a release that changes how something is read means adding a strategy here (see
 * {@code docs/spring-versions.md}). The domain fixes each name and its signature; the scan picks the strategies.
 */
public final class SpringSchema implements SchemaProvider {
    /**
     * What the code that consults {@code LiveCode} reads under {@code ignoreDeadCode}: spring's contributor
     * ({@code SpringLiveCode}) reads the {@code handler} relation, whose functional handlers come from the router
     * chains, so {@code targets(c)}, {@code proxied(c)}, {@code advice(c)}, {@code m.callers}, {@code flow} and a
     * web-security step's {@code request} read them too, and declare it as {@code handler} does (a relation or function
     * declares the grammars it reads). Declared whatever the setting, since a declaration is read from the statement's
     * plan.
     */
    private static final Reads LIVE_CODE_READS = GrammarFacts.grammars(RouterGrammar.WEBMVC, RouterGrammar.WEBFLUX);

    @Override
    public void contribute(Schema.Builder schema) {
        List.of(SpringComponents.SPRING_FRAMEWORK, SpringComponents.SPRING_BOOT, SpringComponents.SPRING_SECURITY, SpringComponents.JACKSON2,
                SpringComponents.JACKSON3, SpringComponents.SERVLET_API, SpringComponents.REACTOR).forEach(schema::component);
        schema.symbols(SpringVocabulary.symbols());
        // The library domains Spring brings in, declared by the including domain at registration: with domain spring,
        // ignoreDeadCode { .. } runs their LiveCodeContributors too.
        schema.domain("spring").includes(JacksonSchema.DOMAIN, ServletSchema.DOMAIN, ValidationSchema.DOMAIN, JpaSchema.DOMAIN, SpringDataSchema.DOMAIN);

        // Platform: the components, and the web application type Boot deduces from them.
        Schema.Area platform = schema.domain("spring.platform").relation(PlatformFacts.COMPONENT).strategy(PlatformFacts.DETECTED)
                .relation(WebApplicationTypes.WEB_APPLICATION_TYPE);
        WebApplicationTypes.strategies().forEach(platform::strategy);

        // Annotations: how this Framework merges them, the merged rows (which list the classes the code relations'
        // scope does), what they add to the code built-in's types, and the typed attributes a row narrowed to an
        // annotation may read.
        schema.domain("spring.annotations").relation(AnnotationFacts.ANNOTATION_SEMANTICS).relation(AnnotationFacts.ANNOTATION)
                .strategy(new ConventionOverridesStrategy())
                .strategy(new ExplicitAliasesStrategy())
                .strategy(AnnotationFacts.ANNOTATIONS)
                .function(AnnotationFacts.HAS)
                .navigation(AnnotationFacts.TYPE_ANNOTATIONS)
                .navigation(AnnotationFacts.METHOD_ANNOTATIONS)
                .navigation(AnnotationFacts.FIELD_ANNOTATIONS)
                .navigation(AnnotationFacts.PARAMETER_ANNOTATIONS)
                .matcher(AnnotationFacts.MATCHER)
                .attributes(SpringVocabulary.attributes());

        // Configuration
        schema.domain("spring.environment").relation(ConfigFacts.ACTIVATION_KEY).relation(ConfigFacts.CONFIG_DOCUMENT)
                .relation(ConfigFacts.PROPERTY).relation(ConfigFacts.PLACEHOLDER_SYNTAX).relation(ConfigFacts.PROFILE_EXPRESSION_SYNTAX)
                .strategy(ProfileActivationStrategies.WITH_LEGACY_KEY)
                .strategy(ProfileActivationStrategies.ON_PROFILE_ONLY)
                .strategy(new ConfigFilesStrategy())
                .strategy(PlaceholderSyntaxStrategies.PROPERTY_PLACEHOLDER_HELPER)
                .strategy(PlaceholderSyntaxStrategies.PLACEHOLDER_PARSER)
                .strategy(ProfileExpressionStrategies.LENIENT)
                .strategy(ProfileExpressionStrategies.STRICT)
                .function(ConfigFacts.PROPERTY_VALUE)
                .function(ConfigFacts.RESOLVE)
                .function(ConfigFacts.EFFECTIVE)
                .assumption(ConfigAssumptions.PROFILES)
                .assumption(ConfigAssumptions.CONFIG_CLOSED)
                .assumption(ConfigAssumptions.AUTOCONFIGURED)
                .assumption(ConfigAssumptions.NOT_AUTOCONFIGURED)
                .type(PropertyName.TYPE)
                .navigation(PlaceholderKey.PLACEHOLDERS);

        // SpEL: how this Framework parses it, where versions differ, and what it evaluates to.
        Schema.Area spel = schema.domain("spring.spel").relation(SpelFacts.SPEL_SYNTAX).function(SpelFacts.EVALUATE);
        SpelSyntaxStrategies.ALL.forEach(spel::strategy);

        // Auto-configuration
        schema.domain("spring.autoconfig").relation(AutoConfigFacts.REGISTRATION)
                .strategy(AutoConfigFacts.IMPORTS_FILE)
                .strategy(AutoConfigFacts.SPRING_FACTORIES)
                .strategy(AutoConfigFacts.SPRING_FACTORIES_IGNORED);

        // Beans, the Beans scope, and bean order: the version fact Spring falls back on, and what orders a bean.
        Schema.Area beans = schema.domain("spring.beans").relation(BeanFacts.BEAN).relation(BeanFacts.INJECTION).relation(BeanFacts.CONDITION)
                .relation(BeanFacts.COMPONENT_SCAN).relation(BeanFacts.LIBRARY_IMPORT)
                .strategy(new AnnotationConfigStrategy())
                .function(BeanFacts.ENABLED)
                .function(BeanFacts.HOLDS)
                .word(CodeScope.SETTING, BeanFacts.BEANS.render())
                .relation(BeanFacts.DEFAULT_ORDER).strategy(BeanOrder.DEFAULT_ORDER)
                .relation(BeanFacts.BEAN_NAME_CHECK).strategy(BeanNameChecks.FIVE).strategy(BeanNameChecks.SIX_TWO)
                .strategy(BeanNameChecks.SEVEN)
                .relation(BeanFacts.BUILT_OBJECT)
                .function(BeanFacts.GET_ORDER)
                .function(BeanFacts.PRIORITY_ORDERED)
                .function(BeanFacts.ORDER)
                .function(BeanFacts.OBJECT_CLASS)
                .function(BeanFacts.REGISTERED)
                .relation(BeanFacts.AUTOWIRE_RULE)
                .function(Autowiring.CANDIDATES);
        BuiltObjects.strategies().forEach(beans::strategy);
        AutowireRules.strategies().forEach(beans::strategy);

        // Grammar traces: the relation, each grammar's steps and the families of grammars. The security area gives the
        // web-security family its request attribute (MatcherRequests), read from its version facts: declared first, so the
        // family registers it with the rest.
        MatcherRequests.attributes();
        Schema.Area grammar = schema.domain("spring.grammar").relation(GrammarFacts.TRACE).strategy(GrammarFacts.TRACES);
        // Chains no application method builds through HttpSecurity: Security 5's adapter default, chain beans built directly.
        ChainBeans.strategies().forEach(grammar::strategy);
        // Security 7's Customizer<HttpSecurity> beans, as the first steps of the chains they customize.
        grammar.strategy(CustomizerBeans.HTTP_SECURITY_CUSTOMIZERS);
        GrammarFacts.GRAMMARS.forEach(each -> grammar.variant(each.variant()));
        GrammarFacts.FAMILIES.forEach(grammar::family);
        // Which library methods can set a security chain's request matcher, by version: what a read-past may reach.
        MatcherWriters.relations().forEach(grammar::relation);
        MatcherWriters.strategies().forEach(grammar::strategy);
        // A web-security step's request reads its chain's matchers and its grammar's Ignore steps: its own grammar's
        // chains, whose problems the read that gave the step shows.
        grammar.reads(MatcherRequests.REQUEST, GrammarFacts.ownGrammar(), LIVE_CODE_READS);

        // Security: what Security and Boot decide by default, by version.
        Schema.Area security = schema.domain("spring.security");
        SecurityDefaults.relations().forEach(security::relation);
        SecurityDefaults.strategies().forEach(security::strategy);
        ReactiveSecurityDefaults.relations().forEach(security::relation);
        ReactiveSecurityDefaults.strategies().forEach(security::strategy);
        // Roles, ordered by the application's role hierarchies, and a hierarchy step's edges. Each reads the authority
        // chains (RoleHierarchies), so a statement that uses one shows their problems.
        security.function(Roles.ROLE).reads(GrammarFacts.grammars(AuthorityGrammar.GRAMMAR))
                .function(Roles.AUTHORITY).reads(GrammarFacts.grammars(AuthorityGrammar.GRAMMAR))
                .navigation(Roles.EDGE).reads(GrammarFacts.grammars(AuthorityGrammar.GRAMMAR));
        // The bean Spring runs a WebSecurity customizer's code through, for enabled(b).
        security.navigation(dev.crain.bjteprobe.spring.security.WebCustomizers.CUSTOMIZER_BEAN);
        // Where authorities come from by default: JWT converters' defaults and Boot's resource-server properties.
        AuthorityDefaults.relations().forEach(security::relation);
        AuthorityDefaults.strategies().forEach(security::strategy);
        // What Security refuses to start with: adapters beside chain beans (5.x), and the chain checks of 6.4 on.
        SecurityConflicts.relations().forEach(security::relation);
        SecurityConflicts.strategies().forEach(security::strategy);
        // How MvcRequestMatcher matches a request no handler maps, by version.
        MvcMatcherFallbacks.relations().forEach(security::relation);
        MvcMatcherFallbacks.strategies().forEach(security::strategy);
        // What a chain's authorization does with a request none of its rules matches, by version.
        UnmatchedRequests.relations().forEach(security::relation);
        UnmatchedRequests.strategies().forEach(security::strategy);

        // Web: request denotations, the functions relating them, and how MVC and WebFlux match paths, by version.
        Schema.Area web = schema.domain("spring.web").type(RequestPattern.TYPE).type(PathDialect.TYPE)
                .function(WebFunctions.COVERS)
                .function(WebFunctions.OVERLAPS)
                .function(WebFunctions.MORE_SPECIFIC);
        PathMatching.relations().forEach(web::relation);
        PathMatching.strategies().forEach(web::strategy);
        // Whether WebMvc.fn's RouterFunctionMapping is a MatchableHandlerMapping, by version.
        RouterFacts.relations().forEach(web::relation);
        RouterFacts.strategies().forEach(web::strategy);
        // Annotated handlers: which beans are handlers (a version fact), the path prefixes configurers add, the handler
        // methods and their requests.
        web.type(Handler.TYPE)
                .relation(HandlerDetection.HANDLER_DETECTION)
                .function(HandlerDetection.IS_HANDLER)
                .relation(PathPrefixes.PATH_PREFIX).strategy(PathPrefixes.PREFIXES)
                // The functional handlers are read from the router chains (FunctionalHandlers): a statement that reads
                // handler shows their problems.
                .relation(Handlers.HANDLER).reads(GrammarFacts.grammars(RouterGrammar.WEBMVC, RouterGrammar.WEBFLUX))
                .function(Handlers.RESOLVE_PLACEHOLDERS);
        HandlerDetection.strategies().forEach(web::strategy);
        Handlers.strategies().forEach(web::strategy);
        // What a handler's parameters are bound from, and what it writes as the body: version facts and the functions
        // that read them.
        Bindings.relations().forEach(web::relation);
        Bindings.strategies().forEach(web::strategy);
        // binding(p) reads the handler relation's rows (a functional handler's parameter), so the router chains too.
        web.function(Bindings.BINDING).reads(GrammarFacts.grammars(RouterGrammar.WEBMVC, RouterGrammar.WEBFLUX))
                .relation(Responses.RESPONSE_WRAPPER)
                .function(Responses.WRITES_BODY)
                .function(Responses.RESPONSE_TYPE);
        Responses.strategies().forEach(web::strategy);

        // Dataflow: what flow means, with calls resolved knowing the beans above. How deep it reads objects nested in
        // their own kind is the built-in flowDepth (CodeSchema.FLOW_DEPTH).
        Schema.Area dataflow = schema.domain("spring.dataflow").flow(Flows.FLOW);
        // Calls through Spring: what a call site runs, whether a proxy is in the way, and its advice; the
        // version facts they read (how Boot proxies, each advisor's order and reach).
        ProxyDefaults.relations().forEach(dataflow::relation);
        ProxyDefaults.strategies().forEach(dataflow::strategy);
        dataflow.type(Advice.TYPE).function(Proxies.TARGETS).reads(LIVE_CODE_READS).function(Proxies.PROXIED).reads(LIVE_CODE_READS)
                .function(Proxies.ADVICE).reads(LIVE_CODE_READS);
        dataflow.reads(Flows.FLOW, LIVE_CODE_READS);
        // The engine's call graph follows targets(c) under the domain (SpringDispatch): reaches(a, b) and m.callers
        // (the graph's steps reversed) read what it reads.
        schema.reads(CodeFunctions.REACHES, LIVE_CODE_READS);
        schema.reads(CodeTypes.CALLERS, LIVE_CODE_READS);
        dataflow.shapes(CodeTypes.CALLERS);
    }
}
