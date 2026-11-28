package dev.crain.bjteprobe.spring.security;

import dev.crain.bjteprobe.code.TypeName;
import dev.crain.bjteprobe.codequery.CodeTypes;
import dev.crain.bjteprobe.core.Applicability;
import dev.crain.bjteprobe.core.Component;
import dev.crain.bjteprobe.core.Evidence;
import dev.crain.bjteprobe.core.Fact;
import dev.crain.bjteprobe.core.Location;
import dev.crain.bjteprobe.core.VersionRange;
import dev.crain.bjteprobe.core.Vocabulary;
import dev.crain.bjteprobe.query.schema.Attr;
import dev.crain.bjteprobe.query.schema.Builtins;
import dev.crain.bjteprobe.query.schema.EntityType;
import dev.crain.bjteprobe.query.schema.Extraction;
import dev.crain.bjteprobe.query.schema.FactStrategy;
import dev.crain.bjteprobe.query.schema.Prim;
import dev.crain.bjteprobe.query.schema.RelationDef;
import dev.crain.bjteprobe.spring.platform.SpringComponents;
import dev.crain.bjteprobe.spring.vocabulary.SpringSecurity;
import java.util.List;

/**
 * What Security refuses to start with, by version: version facts of the {@code spring.security} domain. Which
 * application declares what they refuse is a query's to say (security-findings.query reads chainValidation).
 *
 * <p>{@code adapterChainConflict}: WebSecurityConfiguration.springSecurityFilterChain() asserts that the application
 * has WebSecurityConfigurer beans (every WebSecurityConfigurerAdapter is one; collected with
 * {@code getBeansOfType(WebSecurityConfigurer.class)}) or SecurityFilterChain beans, not both. javap: the
 * {@code Assert.state} is in spring-security-config 5.7.0, 5.7.5, 5.7.11 and every 5.8 release (5.8.0 to 5.8.16); it
 * is gone, with the adapter, from 6.0.0 (6.0.0, 6.0.8, 6.1.0, 6.1.9, 6.2.0, 6.2.8, 6.3.0, 6.3.10, 6.4.0, 6.4.13,
 * 6.5.11, 7.0.0, 7.1.0, 7.2.0 lack it). The bodies cover Security 5.7 on, the newest range open; below, NO_BODY.
 *
 * <p>{@code chainValidation}: the checks Security runs over the chains, in order, when WebSecurity builds the
 * FilterChainProxy; a chain list that fails one doesn't start. A row per check. javap (spring-security-config and
 * -web):
 * <ul>
 *   <li>5.7.11, 5.8.16, 6.0.0, 6.0.8, 6.1.0, 6.1.9, 6.2.0, 6.3.0, 6.3.10: no check. WebSecurity.performBuild() adds every
 *       chain to the FilterChainProxy as it is: an any-request chain first makes every later one dead, and the
 *       application starts.</li>
 *   <li>6.4.0 and 6.4.13: WebSecurity.performBuild() throws IllegalArgumentException when a chain follows one whose
 *       request matcher is an AnyRequestMatcher ("A filter chain that matches any request [..] has already been
 *       configured, ..."). No duplicate check.</li>
 *   <li>6.5.0, 6.5.11, 7.0.0 and 7.2.0: WebSecurity.performBuild() sets a WebSecurityFilterChainValidator, which
 *       FilterChainProxy.afterPropertiesSet() runs. It throws UnreachableFilterChainException from
 *       checkForAnyRequestRequestMatcher (the same message, for any chain after an AnyRequestMatcher one) and from
 *       checkForDuplicateMatchers ("The FilterChainProxy contains two filter chains using the matcher .."), which
 *       compares each chain's matcher with the one right before it, with equals; its third check,
 *       checkAuthorizationFilters, only logs.</li>
 * </ul>
 * A chain's request matcher is AnyRequestMatcher when it has no securityMatcher (HttpSecurity's field starts as
 * AnyRequestMatcher.INSTANCE in 5.7.11, 6.5.11 and 7.2.0), so the check is about a chain with no securityMatcher;
 * securityMatcher("/**") wraps the pattern in an OrRequestMatcher and isn't caught. Servlet only: WebFlux has no such
 * check (ServerHttpSecurity builds each chain alone). The bodies cover Security 5.7 on, the newest range open; below,
 * NO_BODY.
 */
public final class SecurityConflicts {
    public static final RelationDef<AdapterChainConflict> ADAPTER_CHAIN_CONFLICT = RelationDef.of("adapterChainConflict", AdapterChainConflict.TYPE);

    private static final Component SECURITY = SpringComponents.SPRING_SECURITY;
    private static final TypeName ILLEGAL_ARGUMENT = TypeName.of("java.lang.IllegalArgumentException");
    static final String FAILURE = "Found WebSecurityConfigurerAdapter as well as SecurityFilterChain. Please select just one.";

    /** 5.7 and 5.8: one or the other; both is an IllegalStateException when springSecurityFilterChain is built. */
    static final FactStrategy EXCLUSIVE = FactStrategy.body("security.adapter-chain-conflict.5.7",
            new Applicability.InRange(SECURITY, VersionRange.between("5.7", "6.0")), List.of(ADAPTER_CHAIN_CONFLICT), SecurityConflicts::exclusive);
    /** 6.0 on: no check (and no adapter); a WebSecurityConfigurer bean is applied beside the chains. */
    static final FactStrategy NONE = FactStrategy.body("security.adapter-chain-conflict.6.0",
            new Applicability.InRange(SECURITY, VersionRange.atLeast("6.0")), List.of(ADAPTER_CHAIN_CONFLICT), extraction -> {
            });

    public static final RelationDef<ChainValidation> CHAIN_VALIDATION = RelationDef.of("chainValidation", ChainValidation.TYPE);

    /** The check for a chain after an any-request one: {@code check}. */
    public static final String ANY_REQUEST_LAST = "ANY_REQUEST_LAST";
    /** The check for a chain whose matcher equals the one before it. */
    public static final String DUPLICATE_MATCHERS = "DUPLICATE_MATCHERS";
    /** {@code compares}: the any-request chain with every chain after it. */
    public static final String LATER = "LATER";
    /** {@code compares}: each chain with the one right before it. */
    public static final String NEXT = "NEXT";

    static final String ANY_REQUEST_FAILURE = "A filter chain that matches any request [<chain>] has already been configured, which means that this "
            + "filter chain [<chain>] will never get invoked. Please use `HttpSecurity#securityMatcher` to ensure that there is only one "
            + "filter chain configured for 'any request' and that the 'any request' filter chain is published last.";
    static final String DUPLICATE_FAILURE = "The FilterChainProxy contains two filter chains using the matcher <matcher>";

    /** 5.7 to 6.3: no check; the chains are built as they are. */
    static final FactStrategy NO_VALIDATION = FactStrategy.body("security.chain-validation.5.7",
            new Applicability.InRange(SECURITY, VersionRange.between("5.7", "6.4")), List.of(CHAIN_VALIDATION), extraction -> {
            });
    /** 6.4: WebSecurity.performBuild() refuses a chain after an any-request one. */
    static final FactStrategy ANY_REQUEST_CHECK = FactStrategy.body("security.chain-validation.6.4",
            new Applicability.InRange(SECURITY, VersionRange.between("6.4", "6.5")), List.of(CHAIN_VALIDATION), SecurityConflicts::anyRequestCheck);
    /** 6.5 on: WebSecurityFilterChainValidator, the any-request check and the duplicate one. */
    static final FactStrategy VALIDATOR = FactStrategy.body("security.chain-validation.6.5",
            new Applicability.InRange(SECURITY, VersionRange.atLeast("6.5")), List.of(CHAIN_VALIDATION), SecurityConflicts::validator);

    private SecurityConflicts() {
    }

    public static List<FactStrategy> strategies() {
        return List.of(EXCLUSIVE, NONE, NO_VALIDATION, ANY_REQUEST_CHECK, VALIDATOR);
    }

    public static List<RelationDef<?>> relations() {
        return List.of(ADAPTER_CHAIN_CONFLICT, CHAIN_VALIDATION);
    }

    private static void anyRequestCheck(Extraction extraction) {
        for (String webSecurity : extraction.scan().vocabulary().resolve(SpringSecurity.WEB_SECURITY).names()) {
            Location at = Location.member(webSecurity, "performBuild");
            extraction.add(CHAIN_VALIDATION, Fact.of(new ChainValidation(ANY_REQUEST_LAST, "SERVLET", LATER, ILLEGAL_ARGUMENT, ANY_REQUEST_FAILURE, at),
                    new Evidence("WebSecurity.performBuild() throws IllegalArgumentException for a chain built after one whose request matcher "
                            + "is an AnyRequestMatcher (no securityMatcher): the application doesn't start", at)));
        }
    }

    private static void validator(Extraction extraction) {
        Vocabulary vocabulary = extraction.scan().vocabulary();
        for (String validator : vocabulary.resolve(SpringSecurity.WEB_SECURITY_FILTER_CHAIN_VALIDATOR).names()) {
            for (String exception : vocabulary.resolve(SpringSecurity.UNREACHABLE_FILTER_CHAIN_EXCEPTION).names()) {
                TypeName thrown = TypeName.of(exception);
                Location anyRequest = Location.member(validator, "checkForAnyRequestRequestMatcher");
                extraction.add(CHAIN_VALIDATION, Fact.of(new ChainValidation(ANY_REQUEST_LAST, "SERVLET", LATER, thrown, ANY_REQUEST_FAILURE, anyRequest),
                        new Evidence("WebSecurityFilterChainValidator throws " + thrown.simpleName() + " for a chain after one whose request "
                                + "matcher is an AnyRequestMatcher (no securityMatcher): the application doesn't start", anyRequest)));
                Location duplicates = Location.member(validator, "checkForDuplicateMatchers");
                extraction.add(CHAIN_VALIDATION, Fact.of(new ChainValidation(DUPLICATE_MATCHERS, "SERVLET", NEXT, thrown, DUPLICATE_FAILURE, duplicates),
                        new Evidence("WebSecurityFilterChainValidator throws " + thrown.simpleName() + " for a chain whose request matcher "
                                + "equals (equals()) the one of the chain right before it: the application doesn't start", duplicates)));
            }
        }
    }

    private static void exclusive(Extraction extraction) {
        Vocabulary vocabulary = extraction.scan().vocabulary();
        for (String configuration : vocabulary.resolve(SpringSecurity.WEB_SECURITY_CONFIGURATION).names()) {
            Location at = Location.member(configuration, "springSecurityFilterChain");
            for (String configurer : vocabulary.resolve(SpringSecurity.WEB_SECURITY_CONFIGURER).names()) {
                for (String chain : vocabulary.resolve(SpringSecurity.SECURITY_FILTER_CHAIN).names()) {
                    extraction.add(ADAPTER_CHAIN_CONFLICT, Fact.of(new AdapterChainConflict(TypeName.of(configurer), TypeName.of(chain), FAILURE, at),
                            new Evidence("an application with WebSecurityConfigurer beans (a WebSecurityConfigurerAdapter is one) and "
                                    + "SecurityFilterChain beans doesn't start: Assert.state fails with \"" + FAILURE + "\"", at)));
                }
            }
        }
    }

    /**
     * A row of {@code adapterChainConflict}: two kinds of bean an application can't declare together, and what happens
     * when it does.
     *
     * @param configurer the configurers' type ({@code WebSecurityConfigurer}, which every WebSecurityConfigurerAdapter is)
     * @param chain      the filter chains' type ({@code SecurityFilterChain})
     * @param failure    what Spring says when it refuses them, at startup
     * @param source     where it refuses them
     */
    public record AdapterChainConflict(TypeName configurer, TypeName chain, String failure, Location source) {
        public static final EntityType<AdapterChainConflict> TYPE = EntityType.of("AdapterChainConflict", AdapterChainConflict.class,
                row -> row.configurer().simpleName() + " and " + row.chain().simpleName());
        public static final Attr<AdapterChainConflict, TypeName> CONFIGURER = TYPE.attr("configurer", CodeTypes.TYPE, AdapterChainConflict::configurer);
        public static final Attr<AdapterChainConflict, TypeName> CHAIN = TYPE.attr("chain", CodeTypes.TYPE, AdapterChainConflict::chain);
        public static final Attr<AdapterChainConflict, String> FAILURE = TYPE.attr("failure", Prim.STRING, AdapterChainConflict::failure);
        public static final Attr<AdapterChainConflict, Location> SOURCE = TYPE.attr("source", Builtins.LOCATION, AdapterChainConflict::source);
    }

    /**
     * A row of {@code chainValidation}: a check Security runs over the servlet chains, in their order, when it builds
     * them; a chain list that fails it doesn't start.
     *
     * @param check     {@code ANY_REQUEST_LAST}: no chain may follow one with no securityMatcher (an AnyRequestMatcher);
     *                  {@code DUPLICATE_MATCHERS}: no chain's request matcher may equal the one before it
     * @param stack     the stack whose chains it checks: {@code SERVLET}
     * @param compares  which chains it compares a chain with: {@code LATER} (every chain after the any-request one) or
     *                  {@code NEXT} (the chain right after it)
     * @param exception what it throws
     * @param failure   the exception's message, with the chains or the matcher written {@code <chain>}, {@code <matcher>}
     * @param source    where Security checks
     */
    public record ChainValidation(String check, String stack, String compares, TypeName exception, String failure, Location source) {
        public static final EntityType<ChainValidation> TYPE = EntityType.of("ChainValidation", ChainValidation.class,
                row -> row.check() + " (" + row.exception().simpleName() + ")");
        public static final Attr<ChainValidation, String> CHECK = TYPE.attr("check", Prim.STRING, ChainValidation::check);
        public static final Attr<ChainValidation, String> STACK = TYPE.attr("stack", Prim.STRING, ChainValidation::stack);
        public static final Attr<ChainValidation, String> COMPARES = TYPE.attr("compares", Prim.STRING, ChainValidation::compares);
        public static final Attr<ChainValidation, TypeName> EXCEPTION = TYPE.attr("exception", CodeTypes.TYPE, ChainValidation::exception);
        public static final Attr<ChainValidation, String> FAILURE = TYPE.attr("failure", Prim.STRING, ChainValidation::failure);
        public static final Attr<ChainValidation, Location> SOURCE = TYPE.attr("source", Builtins.LOCATION, ChainValidation::source);
    }
}
