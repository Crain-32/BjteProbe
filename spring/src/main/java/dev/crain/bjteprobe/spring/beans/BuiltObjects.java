package dev.crain.bjteprobe.spring.beans;

import dev.crain.bjteprobe.code.TypeName;
import dev.crain.bjteprobe.core.Applicability;
import dev.crain.bjteprobe.core.Candidate;
import dev.crain.bjteprobe.core.Evidence;
import dev.crain.bjteprobe.core.Fact;
import dev.crain.bjteprobe.core.Location;
import dev.crain.bjteprobe.core.VersionRange;
import dev.crain.bjteprobe.core.Vocabulary;
import dev.crain.bjteprobe.query.schema.Extraction;
import dev.crain.bjteprobe.query.schema.FactStrategy;
import dev.crain.bjteprobe.spring.platform.SpringComponents;
import dev.crain.bjteprobe.spring.vocabulary.SpringSecurityReactive;
import java.util.List;

/**
 * The bodies of the {@code builtObject} relation, by version: library builders whose declared return type is an
 * interface, and the class of what they return.
 *
 * <p>{@code ServerHttpSecurity#build()} is declared to return {@code SecurityWebFilterChain}, and ends with
 * {@code return new MatcherSecurityWebFilterChain(getSecurityMatcher(), filters)}, its only return, in
 * spring-security-config 5.7.11, 5.8.16, 6.0.0, 6.3.10, 6.4.13, 6.5.11, 7.0.0 and 7.2.0 (javap).
 * MatcherSecurityWebFilterChain implements only SecurityWebFilterChain, which extends nothing Ordered (spring-security-web
 * 5.7.11, 6.5.11 and 7.2.0), so a reactive chain bean isn't {@code PriorityOrdered} and its {@code @Order} orders it.
 * The body covers Security 5.7 on, the newest range open; below, NO_BODY.
 */
public final class BuiltObjects {
    /** Security 5.7 on: ServerHttpSecurity#build() makes a MatcherSecurityWebFilterChain. */
    public static final FactStrategy SERVER_HTTP_SECURITY_BUILD = FactStrategy.body("beans.built-object.security-5.7",
            new Applicability.InRange(SpringComponents.SPRING_SECURITY, VersionRange.atLeast("5.7")), List.of(BeanFacts.BUILT_OBJECT),
            BuiltObjects::serverHttpSecurity);

    private BuiltObjects() {
    }

    public static List<FactStrategy> strategies() {
        return List.of(SERVER_HTTP_SECURITY_BUILD);
    }

    private static void serverHttpSecurity(Extraction extraction) {
        Vocabulary vocabulary = extraction.scan().vocabulary();
        List<String> names = SpringSecurityReactive.BUILD.candidates().stream().map(Candidate::name).distinct().toList();
        for (String owner : vocabulary.resolve(SpringSecurityReactive.SERVER_HTTP_SECURITY).names()) {
            for (String chain : vocabulary.resolve(SpringSecurityReactive.MATCHER_SECURITY_WEB_FILTER_CHAIN).names()) {
                for (String name : names) {
                    Location at = Location.member(owner, name);
                    TypeName made = TypeName.of(chain);
                    extraction.add(BeanFacts.BUILT_OBJECT, Fact.of(new BuiltObject(TypeName.of(owner), name, made, at),
                            new Evidence("ServerHttpSecurity#" + name + "() returns a new " + made.simpleName()
                                    + ", though it is declared to return SecurityWebFilterChain", at)));
                }
            }
        }
    }
}
