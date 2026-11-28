package dev.crain.bjteprobe.spring.grammar;

import dev.crain.bjteprobe.code.TypeName;
import dev.crain.bjteprobe.dataflow.Val;
import dev.crain.bjteprobe.dataflow.grammar.Effect;
import java.util.List;
import java.util.Optional;

/**
 * What an HttpSecurity call configures. The idiom (an {@code and()} chain or a lambda customizer) is not part of an
 * effect, but what Security does differently is: which authorization API a rule goes through ({@link Api}) and how a
 * matcher is built ({@link MatcherKind}). The security model reads these.
 *
 * <p>A servlet {@link WebSecurityEffect}: the effects both stacks have implement its views ({@link MatcherEffect},
 * {@link RuleEffect}, ...), which the attributes it declares read; the reactive {@link ReactiveSecurityEffect} has records
 * of the same names for them. {@link ManagerTree} and {@link TokenFormat} are the parent's.
 */
public sealed interface SecurityEffect extends WebSecurityEffect {
    /** Which authorization API a set of URL rules goes through. */
    enum Api {
        /** {@code authorizeRequests}: SpEL expressions, through {@code ExpressionUrlAuthorizationConfigurer}. Gone in 7.0. */
        EXPRESSIONS,
        /** {@code authorizeHttpRequests} (5.5 on): {@code AuthorizationManager}s, through {@code AuthorizeHttpRequestsConfigurer}. */
        MANAGER
    }

    /** {@code authorizeRequests} or {@code authorizeHttpRequests}: the URL rules that follow go through {@code api}. */
    record Authorize(Api api) implements SecurityEffect {
        @Override
        public String render() {
            return Effect.format(kind(), api);
        }
    }

    /**
     * Which requests this filter chain handles: {@code securityMatcher}, before 6.0 {@code antMatcher} and the like, and
     * each matcher of {@code securityMatchers(..)} (5.x: {@code requestMatchers(..)} on HttpSecurity). A chain with
     * several handles the requests any of them matches.
     *
     * @param httpMethod  the HTTP method it is limited to, if any
     * @param patterns    path patterns, or the {@code RequestMatcher}s passed when their patterns can't be read
     * @param matcherType for a custom or undetermined matcher, the class its value shows
     * @param matchers    the {@code RequestMatcher}s passed, as dataflow has them; empty for patterns given as strings
     */
    record SecurityMatcher(MatcherKind matcher, Optional<Val> httpMethod, List<Val> patterns, Optional<TypeName> matcherType, List<Val> matchers)
            implements SecurityEffect, MatcherEffect {
        public SecurityMatcher {
            patterns = List.copyOf(patterns);
            matchers = List.copyOf(matchers);
        }

        /** One of patterns given as strings. */
        public SecurityMatcher(MatcherKind matcher, Optional<Val> httpMethod, List<Val> patterns, Optional<TypeName> matcherType) {
            this(matcher, httpMethod, patterns, matcherType, List.of());
        }

        /** One not limited to an HTTP method, of a kind the method family says. */
        public SecurityMatcher(MatcherKind matcher, List<Val> patterns) {
            this(matcher, Optional.empty(), patterns, Optional.empty());
        }

        @Override
        public String render() {
            return Effect.format(kind(), matcher, httpMethod, patterns);
        }
    }

    /**
     * A request matcher in the authorization rules; its access rule follows.
     *
     * @param httpMethod  the HTTP method it is limited to, if any
     * @param patterns    path patterns, dispatcher types, or the {@code RequestMatcher}s passed to
     *                    {@code requestMatchers(RequestMatcher...)} when their patterns can't be read
     * @param matcherType for a custom or undetermined matcher, the class its value shows
     * @param matchers    the {@code RequestMatcher}s passed, as dataflow has them; empty for patterns given as strings
     */
    record Match(MatcherKind matcher, Optional<Val> httpMethod, List<Val> patterns, Optional<TypeName> matcherType, List<Val> matchers)
            implements SecurityEffect, MatcherEffect {
        public Match {
            patterns = List.copyOf(patterns);
            matchers = List.copyOf(matchers);
        }

        /** One of patterns given as strings. */
        public Match(MatcherKind matcher, Optional<Val> httpMethod, List<Val> patterns, Optional<TypeName> matcherType) {
            this(matcher, httpMethod, patterns, matcherType, List.of());
        }

        /** One of a kind the method family says. */
        public Match(MatcherKind matcher, Optional<Val> httpMethod, List<Val> patterns) {
            this(matcher, httpMethod, patterns, Optional.empty());
        }

        @Override
        public String render() {
            return Effect.format(kind(), matcher, httpMethod, patterns);
        }
    }

    /**
     * A matcher of {@code WebSecurity.ignoring()}: requests no filter chain sees, so no rule applies to them (5.7's
     * adapter {@code configure(WebSecurity)}, or a {@code WebSecurityCustomizer} bean).
     */
    record Ignore(MatcherKind matcher, Optional<Val> httpMethod, List<Val> patterns, Optional<TypeName> matcherType, List<Val> matchers)
            implements SecurityEffect, MatcherEffect {
        public Ignore {
            patterns = List.copyOf(patterns);
            matchers = List.copyOf(matchers);
        }

        @Override
        public String render() {
            return Effect.format(kind(), matcher, httpMethod, patterns);
        }
    }

    /**
     * 5.7 and 5.8's {@code servletPath(..)} on {@code mvcMatchers(..)}'s result: the servlet path the MvcRequestMatchers
     * before it require, so their patterns are matched within it. A {@link TraceStep.Modifier} of the matcher step it is
     * called on ({@code Match}, {@code SecurityMatcher} or {@code Ignore}): that step's {@code request} has its
     * argument as the patterns' prefix, and the rule after it pairs with the matcher, past it.
     */
    record ServletPath(Val path) implements SecurityEffect, TraceStep.Modifier {
        @Override
        public String render() {
            return Effect.format(kind(), path);
        }
    }

    /** {@code anyRequest()}: the matcher for every request not matched before; its access rule follows. */
    record AnyRequest() implements SecurityEffect {
        @Override
        public String render() {
            return kind();
        }
    }

    /**
     * The access rule for the matcher before it: {@code permitAll}, {@code hasRole("ADMIN")}, {@code access(..)}.
     * {@code hasVariable("name").equalTo(f)} is one rule, {@code hasVariable} with both arguments. An
     * {@code access(AuthorizationManager)} argument is kept as dataflow has it, and read as a tree ({@code allOf},
     * {@code anyOf}, {@code not}) where it can: {@code manager}.
     */
    record Access(String rule, List<Val> args, Optional<ManagerTree> manager) implements SecurityEffect, RuleEffect {
        public Access {
            args = List.copyOf(args);
        }

        /** A rule whose argument isn't an {@code AuthorizationManager}. */
        public Access(String rule, List<Val> args) {
            this(rule, args, Optional.empty());
        }

        @Override
        public String render() {
            return Effect.format(kind(), rule, args);
        }
    }

    /**
     * {@code not()} and the access rule after it: the rule, negated. Security turns the expression into
     * {@code "!" + expression} or wraps the AuthorizationManager in {@code AuthorizationManagers.not}, so
     * {@code .not().hasRole("TRIAL")} lets in everyone without that role.
     *
     * <p>A record of its own rather than a flag on {@link Access}: a consumer that switches over effects can't compile
     * without a case for it, and one that handles {@code Access} never receives a negated rule. A flag would be read
     * only by code that knows to look.
     */
    record Not(Access access) implements SecurityEffect, NegatedRuleEffect {
        @Override
        public String render() {
            return Effect.format(kind(), access);
        }
    }

    /**
     * A configurer that isn't an authentication mechanism ({@code csrf}, {@code cors}, {@code sessionManagement}, ...),
     * in its no-argument form or with a customizer.
     */
    record Configure(String configurer) implements SecurityEffect, ConfigurerEffect {
        @Override
        public String render() {
            return Effect.format(kind(), configurer);
        }
    }

    /**
     * An authentication mechanism's configurer ({@code formLogin}, {@code oauth2ResourceServer}, ...), in its
     * no-argument form or with a customizer. Its settings follow as {@link Setting}s, a resource server's token format
     * as a {@link BearerToken}, and a {@link Disable} when it is turned off.
     */
    record Authentication(Mechanism mechanism) implements SecurityEffect, AuthenticationEffect {
        @Override
        public String render() {
            return Effect.format(kind(), mechanism);
        }
    }

    /** {@code jwt(..)} or {@code opaqueToken(..)} on {@code oauth2ResourceServer}: the tokens it accepts. Its settings follow. */
    record BearerToken(TokenFormat format) implements SecurityEffect, TokenEffect {
        @Override
        public String render() {
            return Effect.format(kind(), format);
        }
    }

    /**
     * A setting of the authentication configurer it is called on, with its arguments as dataflow has them: a JWT
     * configurer's {@code jwtAuthenticationConverter(converter)} (the converter's value or the call that made it), a
     * login page. The settings recorded are the vocabulary's ({@code SpringSecurity.AUTHENTICATION_SETTINGS}).
     *
     * @param argType the class its first argument shows (constructed, a factory's declared result, a parameter's
     *                declared type), as the family's {@code argType} reads it
     */
    record Setting(String name, List<Val> args, Optional<TypeName> argType) implements SecurityEffect, SettingEffect {
        public Setting {
            args = List.copyOf(args);
        }

        /** A setting whose first argument's class isn't read. */
        public Setting(String name, List<Val> args) {
            this(name, args, Optional.empty());
        }

        @Override
        public String render() {
            return Effect.format(kind(), name, args);
        }
    }

    /**
     * {@code addFilterBefore(filter, Anchor.class)}, {@code addFilterAfter}, {@code addFilterAt}, or {@code addFilter(filter)}
     * ({@link FilterPosition#OWN_ORDER}: Security orders it by its type, which must be one it knows).
     *
     * @param filter     the filter as dataflow has it ({@code new AuditFilter()}, a bean method's result, a parameter)
     * @param anchor     the filter class it is placed relative to, a class literal; empty for {@code addFilter}
     * @param filterType the class the filter's value shows; {@code anchorType}, the anchor's, is read from it
     */
    record AddFilter(FilterPosition position, Val filter, Optional<Val> anchor, Optional<TypeName> filterType)
            implements SecurityEffect, FilterEffect {
        @Override
        public String render() {
            return Effect.format(kind(), position, filter, anchor);
        }
    }

    /**
     * A configurer the application applies ({@code with(dsl, customizer)}, {@code apply(dsl)}): a custom DSL, recorded
     * as the value passed, not followed. What it configures is opaque.
     *
     * @param dslType the class the value shows
     */
    record CustomDsl(Val configurer, Optional<TypeName> dslType) implements SecurityEffect {
        @Override
        public String render() {
            return Effect.format(kind(), configurer);
        }
    }

    /** {@code disable()} on the configurer before it. */
    record Disable() implements SecurityEffect {
        @Override
        public String render() {
            return kind();
        }
    }
}
