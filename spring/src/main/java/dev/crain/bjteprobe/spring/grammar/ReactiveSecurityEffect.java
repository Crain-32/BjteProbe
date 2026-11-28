package dev.crain.bjteprobe.spring.grammar;

import dev.crain.bjteprobe.code.TypeName;
import dev.crain.bjteprobe.dataflow.Val;
import dev.crain.bjteprobe.dataflow.grammar.Effect;
import java.util.List;
import java.util.Optional;

/**
 * What a ServerHttpSecurity call configures (Spring Security for WebFlux). As for {@link SecurityEffect}, the idiom
 * (an {@code and()} chain or a Customizer) is not part of an effect.
 *
 * <p>A reactive {@link WebSecurityEffect}. The effects the servlet stack has too are records of the same names that
 * implement the parent's views ({@link MatcherEffect}, {@link RuleEffect}, ...), so the attributes the parent declares
 * read on them, and {@code kind} is the same on both stacks: {@code anyExchange()} is an {@link AnyRequest}. Only
 * {@link AuthorizeExchange} and an {@link AddFilter}'s {@code SecurityWebFiltersOrder} are the reactive stack's own.
 * Reactive security has no {@code not()} (no release has one), so there is no negated rule.
 *
 * <p>Each stack has its own records, implementing the parent's views, rather than records shared under the parent: a
 * record each keeps each grammar's effects a sealed type its consumers switch over without the other stack's cases.
 */
public sealed interface ReactiveSecurityEffect extends WebSecurityEffect {
    /** {@code authorizeExchange}: the exchange rules that follow. Reactive authorization has one API. */
    record AuthorizeExchange() implements ReactiveSecurityEffect {
        @Override
        public String render() {
            return kind();
        }
    }

    /**
     * {@code securityMatcher(matcher)}: which exchanges this filter chain handles, read for what the matcher was built as
     * ({@link ExchangeMatcherReading}).
     *
     * @param httpMethod  the HTTP method it is limited to, if any
     * @param patterns    path patterns, or the matcher value when its patterns can't be read
     * @param matcherType for a custom or undetermined matcher, the class its value shows
     * @param matchers    the {@code ServerWebExchangeMatcher} passed, as dataflow has it
     */
    record SecurityMatcher(MatcherKind matcher, Optional<Val> httpMethod, List<Val> patterns, Optional<TypeName> matcherType, List<Val> matchers)
            implements ReactiveSecurityEffect, MatcherEffect {
        public SecurityMatcher {
            patterns = List.copyOf(patterns);
            matchers = List.copyOf(matchers);
        }

        @Override
        public String render() {
            return Effect.format(kind(), matcher, httpMethod, patterns);
        }
    }

    /**
     * A matcher in the exchange rules ({@code pathMatchers(..)}, {@code matchers(..)}); its access rule follows.
     *
     * @param httpMethod  the HTTP method it is limited to, if any
     * @param patterns    path patterns, or the {@code ServerWebExchangeMatcher}s passed to {@code matchers(..)} when
     *                    their patterns can't be read
     * @param matcherType for a custom or undetermined matcher, the class its value shows
     * @param matchers    the {@code ServerWebExchangeMatcher}s passed to {@code matchers(..)}, as dataflow has them; empty
     *                    for {@code pathMatchers(..)}'s patterns
     */
    record Match(MatcherKind matcher, Optional<Val> httpMethod, List<Val> patterns, Optional<TypeName> matcherType, List<Val> matchers)
            implements ReactiveSecurityEffect, MatcherEffect {
        public Match {
            patterns = List.copyOf(patterns);
            matchers = List.copyOf(matchers);
        }

        @Override
        public String render() {
            return Effect.format(kind(), matcher, httpMethod, patterns);
        }
    }

    /** {@code anyExchange()}: every exchange not matched before, as the servlet {@code anyRequest()}; its access rule follows. */
    record AnyRequest() implements ReactiveSecurityEffect {
        @Override
        public String render() {
            return kind();
        }
    }

    /**
     * The access rule for the matcher before it: {@code permitAll}, {@code hasRole("ADMIN")}, {@code hasIpAddress(..)},
     * {@code access(manager)}. An {@code access(ReactiveAuthorizationManager)} argument is kept as dataflow has it, and read
     * as a tree where it can: {@code manager}.
     */
    record Access(String rule, List<Val> args, Optional<ManagerTree> manager) implements ReactiveSecurityEffect, RuleEffect {
        public Access {
            args = List.copyOf(args);
        }

        @Override
        public String render() {
            return Effect.format(kind(), rule, args);
        }
    }

    /**
     * A spec that isn't an authentication mechanism ({@code csrf}, {@code cors}, {@code headers}, ...), in its
     * no-argument form or with a Customizer.
     */
    record Configure(String configurer) implements ReactiveSecurityEffect, ConfigurerEffect {
        @Override
        public String render() {
            return Effect.format(kind(), configurer);
        }
    }

    /**
     * An authentication mechanism's spec ({@code formLogin}, {@code oauth2ResourceServer}, ...), in its no-argument form or
     * with a Customizer. Its settings follow as {@link Setting}s, a resource server's token format as a
     * {@link BearerToken}, and a {@link Disable} when it is turned off.
     */
    record Authentication(Mechanism mechanism) implements ReactiveSecurityEffect, AuthenticationEffect {
        @Override
        public String render() {
            return Effect.format(kind(), mechanism);
        }
    }

    /** {@code jwt(..)} or {@code opaqueToken(..)} on {@code oauth2ResourceServer}: the tokens it accepts. Its settings follow. */
    record BearerToken(TokenFormat format) implements ReactiveSecurityEffect, TokenEffect {
        @Override
        public String render() {
            return Effect.format(kind(), format);
        }
    }

    /**
     * A setting of the authentication spec it is called on, with its arguments as dataflow has them: a JWT spec's
     * {@code jwtAuthenticationConverter(converter)}, a login page. The settings recorded are the vocabulary's
     * ({@code SpringSecurityReactive.AUTHENTICATION_SETTINGS}).
     *
     * @param argType the class its first argument shows (constructed, a factory's declared result, a parameter's
     *                declared type), as the family's {@code argType} reads it
     */
    record Setting(String name, List<Val> args, Optional<TypeName> argType) implements ReactiveSecurityEffect, SettingEffect {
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
     * {@code addFilterAt(filter, order)}, {@code addFilterBefore} or {@code addFilterAfter}: a WebFilter put at, before or
     * after a {@code SecurityWebFiltersOrder} position.
     *
     * @param filter     the filter as dataflow has it ({@code new AuditWebFilter()}, a bean method's result, a parameter)
     * @param order      the {@code SecurityWebFiltersOrder} it is placed relative to; {@code anchorOrder} reads its name
     * @param filterType the class the filter's value shows
     */
    record AddFilter(FilterPosition position, Val filter, Val order, Optional<TypeName> filterType)
            implements ReactiveSecurityEffect, FilterEffect {
        @Override
        public String render() {
            return Effect.format(kind(), position, filter, order);
        }
    }

    /** {@code disable()} on the spec before it. */
    record Disable() implements ReactiveSecurityEffect {
        @Override
        public String render() {
            return kind();
        }
    }
}
