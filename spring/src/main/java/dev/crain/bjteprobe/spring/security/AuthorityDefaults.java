package dev.crain.bjteprobe.spring.security;

import dev.crain.bjteprobe.code.TypeName;
import dev.crain.bjteprobe.core.Applicability;
import dev.crain.bjteprobe.core.Component;
import dev.crain.bjteprobe.core.Evidence;
import dev.crain.bjteprobe.core.Fact;
import dev.crain.bjteprobe.core.Location;
import dev.crain.bjteprobe.core.Symbol;
import dev.crain.bjteprobe.core.Tri;
import dev.crain.bjteprobe.core.VersionRange;
import dev.crain.bjteprobe.core.Vocabulary;
import dev.crain.bjteprobe.query.schema.Extraction;
import dev.crain.bjteprobe.query.schema.FactStrategy;
import dev.crain.bjteprobe.query.schema.RelationDef;
import dev.crain.bjteprobe.spring.beans.Bean;
import dev.crain.bjteprobe.spring.platform.SpringComponents;
import dev.crain.bjteprobe.spring.security.AuthorityDefaultRows.JwtAuthorityDefault;
import dev.crain.bjteprobe.spring.security.AuthorityDefaultRows.ResourceServerProperty;
import dev.crain.bjteprobe.spring.vocabulary.SpringBoot;
import dev.crain.bjteprobe.spring.vocabulary.SpringSecurity;
import java.util.List;
import java.util.Set;

/**
 * Where authorities come from by default, by version: what a JWT converter does where nothing sets it, and which Boot
 * properties configure the resource server and when Boot uses them. Version facts of the {@code spring.security}
 * domain, each strategy the body of its relation for the versions it was checked in with javap:
 * spring-security-oauth2-resource-server 5.7.11, 5.8.0, 5.8.16 and each 6.x minor's .0 and latest patch to 7.2.0;
 * spring-boot-autoconfigure 2.7.18 and 3.0.0 to 3.5.16, spring-boot-security-oauth2-resource-server 4.0.0, 4.1.0 and
 * 4.2.0. Together a relation's bodies cover every version from the first supported one (Security 5.7, Boot 2.7), the
 * newest range open: a scan below has no body for it, so no rows, incomplete, with {@code NO_BODY}.
 *
 * <p>Boot's properties are registered in {@code spring.security} beside {@code bootDefaultChain}, another Boot fact
 * about security.
 */
public final class AuthorityDefaults {
    public static final RelationDef<JwtAuthorityDefault> JWT_AUTHORITY_DEFAULT = RelationDef.of("jwtAuthorityDefault", JwtAuthorityDefault.TYPE);
    public static final RelationDef<ResourceServerProperty> RESOURCE_SERVER_PROPERTY = RelationDef.of("resourceServerProperty",
            ResourceServerProperty.TYPE);

    private static final Component SECURITY = SpringComponents.SPRING_SECURITY;
    private static final Component BOOT = SpringComponents.SPRING_BOOT;
    /**
     * Which converter a chain's {@code jwt()} uses, the same in 5.7.11, 6.0.0, 6.5.11, 7.0.0 and 7.2.0 (javap,
     * OAuth2ResourceServerConfigurer$JwtConfigurer.getJwtAuthenticationConverter()).
     */
    private static final String LOOKUP = "a chain's jwt() uses its jwtAuthenticationConverter(..), else the JwtAuthenticationConverter bean, "
            + "else a new JwtAuthenticationConverter";

    // What a JWT converter does where nothing sets it.
    /** 5.7.0 to 6.0.x (5.7.11, 5.8.0, 5.8.16, 6.0.0, 6.0.8): getAuthorities splits a claim given as one string on " ", fixed. */
    static final FactStrategy JWT_DEFAULTS_FIXED_DELIMITER = FactStrategy.body("security.jwt-authority-defaults.5.7",
            new Applicability.InRange(SECURITY, VersionRange.between("5.7", "6.1")), List.of(JWT_AUTHORITY_DEFAULT),
            extraction -> jwtDefaults(extraction, false, false));
    /** 6.1.0 to 7.0.x (6.1.0 to 7.0.0): setAuthoritiesClaimDelimiter, DEFAULT_AUTHORITIES_CLAIM_DELIMITER = " ". */
    static final FactStrategy JWT_DEFAULTS = FactStrategy.body("security.jwt-authority-defaults.6.1",
            new Applicability.InRange(SECURITY, VersionRange.between("6.1", "7.1")), List.of(JWT_AUTHORITY_DEFAULT),
            extraction -> jwtDefaults(extraction, true, false));
    /**
     * 7.1.0 on (7.1.0, 7.2.0): the principal claim lives in a principal converter, JwtAuthenticatedPrincipal built with
     * the claim "sub" (JwtAuthenticatedPrincipal(Jwt) calls this(jwt, "sub")); setPrincipalClaimName replaces that
     * converter, as the new setJwtPrincipalConverter does. One row still: a row per setter would have a query call the
     * principal's default kept where only the other setter is called.
     */
    static final FactStrategy JWT_DEFAULTS_PRINCIPAL_CONVERTER = FactStrategy.body("security.jwt-authority-defaults.7.1",
            new Applicability.InRange(SECURITY, VersionRange.atLeast("7.1")), List.of(JWT_AUTHORITY_DEFAULT),
            extraction -> jwtDefaults(extraction, true, true));

    // Boot's resource-server properties.
    /** 2.7.0 to 3.2.x (2.7.18, 3.0.0 to 3.2.12): jwk-set-uri and issuer-uri, for Boot's JwtDecoder; no converter properties. */
    static final FactStrategy PROPERTIES_DECODER = FactStrategy.body("security.resource-server-properties.2.7",
            new Applicability.InRange(BOOT, VersionRange.between("2.7", "3.3")), List.of(RESOURCE_SERVER_PROPERTY),
            extraction -> resourceServer(extraction, Set.of()));
    /**
     * 3.3.0 to 4.0.x (3.3.0, 3.3.13, 3.4.0, 3.4.13, 3.5.16, 4.0.0): the converter's properties too; authority-prefix,
     * authorities-claim-name or principal-claim-name makes Boot build its JwtAuthenticationConverter
     * (JwtConverterPropertiesCondition), authorities-claim-delimiter only feeds it.
     */
    static final FactStrategy PROPERTIES_CONVERTER = FactStrategy.body("security.resource-server-properties.3.3",
            new Applicability.InRange(BOOT, VersionRange.between("3.3", "4.1")), List.of(RESOURCE_SERVER_PROPERTY),
            extraction -> resourceServer(extraction, Set.of(SpringBoot.JWT_AUTHORITY_PREFIX, SpringBoot.JWT_AUTHORITIES_CLAIM_NAME,
                    SpringBoot.JWT_PRINCIPAL_CLAIM_NAME)));
    /** 4.1.x (4.1.0): authorities-claim-expressions too, which triggers the bean (OnAuthoritiesExpressions). */
    static final FactStrategy PROPERTIES_EXPRESSIONS = FactStrategy.body("security.resource-server-properties.4.1",
            new Applicability.InRange(BOOT, VersionRange.between("4.1", "4.2")), List.of(RESOURCE_SERVER_PROPERTY),
            extraction -> resourceServer(extraction, Set.of(SpringBoot.JWT_AUTHORITY_PREFIX, SpringBoot.JWT_AUTHORITIES_CLAIM_NAME,
                    SpringBoot.JWT_PRINCIPAL_CLAIM_NAME, SpringBoot.JWT_AUTHORITIES_CLAIM_EXPRESSIONS)));
    /** 4.2 on (4.2.0): authorities-claim-delimiter triggers it as well (OnAuthoritiesClaimDelimiter). */
    static final FactStrategy PROPERTIES_DELIMITER = FactStrategy.body("security.resource-server-properties.4.2",
            new Applicability.InRange(BOOT, VersionRange.atLeast("4.2")), List.of(RESOURCE_SERVER_PROPERTY),
            extraction -> resourceServer(extraction, Set.of(SpringBoot.JWT_AUTHORITY_PREFIX, SpringBoot.JWT_AUTHORITIES_CLAIM_NAME,
                    SpringBoot.JWT_PRINCIPAL_CLAIM_NAME, SpringBoot.JWT_AUTHORITIES_CLAIM_EXPRESSIONS, SpringBoot.JWT_AUTHORITIES_CLAIM_DELIMITER)));

    private AuthorityDefaults() {
    }

    public static List<FactStrategy> strategies() {
        return List.of(JWT_DEFAULTS_FIXED_DELIMITER, JWT_DEFAULTS, JWT_DEFAULTS_PRINCIPAL_CONVERTER, PROPERTIES_DECODER, PROPERTIES_CONVERTER,
                PROPERTIES_EXPRESSIONS, PROPERTIES_DELIMITER);
    }

    public static List<RelationDef<?>> relations() {
        return List.of(JWT_AUTHORITY_DEFAULT, RESOURCE_SERVER_PROPERTY);
    }

    private static void jwtDefaults(Extraction extraction, boolean delimiterSettable, boolean principalConverter) {
        Vocabulary vocabulary = extraction.scan().vocabulary();
        for (String type : vocabulary.resolve(SpringSecurity.JWT_GRANTED_AUTHORITIES_CONVERTER).names()) {
            jwtDefault(extraction, type, "setAuthoritiesClaimName", "scope, scp", true, Location.member(type, "WELL_KNOWN_AUTHORITIES_CLAIM_NAMES"),
                    "the authorities come from the first of these claims the token has");
            jwtDefault(extraction, type, "setAuthorityPrefix", "SCOPE_", true, Location.member(type, "DEFAULT_AUTHORITY_PREFIX"),
                    "each authority is the claim's value with this prefix");
            jwtDefault(extraction, type, "setAuthoritiesClaimDelimiter", " ", delimiterSettable,
                    Location.member(type, delimiterSettable ? "DEFAULT_AUTHORITIES_CLAIM_DELIMITER" : "getAuthorities"),
                    delimiterSettable ? "a claim given as one string is split on this delimiter"
                            : "a claim given as one string is split on spaces, which nothing changes");
        }
        for (String type : vocabulary.resolve(SpringSecurity.JWT_AUTHENTICATION_CONVERTER).names()) {
            jwtDefault(extraction, type, "setPrincipalClaimName", "sub", true,
                    principalConverter ? Location.type(type + "$JwtAuthenticatedPrincipal") : Location.member(type, "principalClaimName"),
                    principalConverter ? "the authentication's name is this claim's value (setJwtPrincipalConverter replaces it too)"
                            : "the authentication's name is this claim's value");
            jwtDefault(extraction, type, "setJwtGrantedAuthoritiesConverter", "new JwtGrantedAuthoritiesConverter()", true,
                    Location.member(type, "jwtGrantedAuthoritiesConverter"),
                    "its authorities come from a JwtGrantedAuthoritiesConverter with that converter's defaults");
        }
    }

    private static void jwtDefault(Extraction extraction, String type, String setter, String value, boolean settable, Location at, String meaning) {
        extraction.add(JWT_AUTHORITY_DEFAULT, Fact.of(new JwtAuthorityDefault(TypeName.of(type), setter, value, settable),
                new Evidence((settable ? "unless " + setter + " sets it, " + meaning : meaning + ": there is no " + setter + " before 6.1") + "; " + LOOKUP,
                        at)));
    }

    /** What feeds one of Boot's converter properties: the setter it is given to, on which class. */
    private record Feeds(Symbol.PropertySym property, String setter, Symbol.TypeSym type) {
    }

    /**
     * Boot's resource-server properties at this version, with what each configures, whether it triggers Boot's
     * converter bean ({@code triggering}), and whether the application's beans leave Boot's in place. No rows without
     * Security's JwtDecoder, or (Boot 4) without Boot's resource-server module: Boot configures nothing then.
     */
    private static void resourceServer(Extraction extraction, Set<Symbol.PropertySym> triggering) {
        Vocabulary vocabulary = extraction.scan().vocabulary();
        if (vocabulary.present(SpringSecurity.JWT_DECODER) == Tri.FALSE || vocabulary.present(SpringBoot.JWT_DECODER_CONFIGURATION) == Tri.FALSE) {
            return;
        }
        List<Bean> decoders = SecurityDefaults.beansOf(extraction, SpringSecurity.JWT_DECODER);
        Location decoderConfiguration = at(vocabulary, SpringBoot.JWT_DECODER_CONFIGURATION);
        for (Symbol.PropertySym property : List.of(SpringBoot.JWT_JWK_SET_URI, SpringBoot.JWT_ISSUER_URI)) {
            for (String key : vocabulary.resolve(property).names()) {
                String why = decoders.isEmpty() ? "Boot builds a JwtDecoder from " + key + " when it is set: the application declares no JwtDecoder bean"
                        : "the application's JwtDecoder bean " + SecurityDefaults.names(decoders) + " replaces Boot's, so " + key + " isn't used";
                Location source = decoders.isEmpty() ? decoderConfiguration : decoders.getFirst().source();
                extraction.add(RESOURCE_SERVER_PROPERTY, Fact.of(new ResourceServerProperty(key, "JwtDecoder", "", null, true, Tri.of(decoders.isEmpty()),
                        source), new Evidence(why, source)));
            }
        }
        if (triggering.isEmpty()) {
            return;
        }
        List<Bean> converters = SecurityDefaults.beansOf(extraction, SpringSecurity.JWT_AUTHENTICATION_CONVERTER);
        Location converterConfiguration = at(vocabulary, SpringBoot.JWT_CONVERTER_CONFIGURATION);
        List<Feeds> feeds = List.of(new Feeds(SpringBoot.JWT_AUTHORITY_PREFIX, "setAuthorityPrefix", SpringSecurity.JWT_GRANTED_AUTHORITIES_CONVERTER),
                new Feeds(SpringBoot.JWT_AUTHORITIES_CLAIM_NAME, "setAuthoritiesClaimName", SpringSecurity.JWT_GRANTED_AUTHORITIES_CONVERTER),
                new Feeds(SpringBoot.JWT_AUTHORITIES_CLAIM_DELIMITER, "setAuthoritiesClaimDelimiter", SpringSecurity.JWT_GRANTED_AUTHORITIES_CONVERTER),
                new Feeds(SpringBoot.JWT_PRINCIPAL_CLAIM_NAME, "setPrincipalClaimName", SpringSecurity.JWT_AUTHENTICATION_CONVERTER),
                new Feeds(SpringBoot.JWT_AUTHORITIES_CLAIM_EXPRESSIONS, "", SpringSecurity.EXPRESSION_JWT_GRANTED_AUTHORITIES_CONVERTER));
        for (Feeds feed : feeds) {
            boolean triggers = triggering.contains(feed.property());
            TypeName type = vocabulary.resolve(feed.type()).names().stream().findFirst().map(TypeName::of).orElse(null);
            for (String key : vocabulary.resolve(feed.property()).names()) {
                String why = !converters.isEmpty() ? "the application's JwtAuthenticationConverter bean " + SecurityDefaults.names(converters)
                        + " replaces Boot's, so " + key + " isn't used"
                        : "Boot builds a JwtAuthenticationConverter bean with " + key + " when it is set" + (triggers ? ""
                                : ", if a property that triggers the bean is set too");
                Location source = converters.isEmpty() ? converterConfiguration : converters.getFirst().source();
                extraction.add(RESOURCE_SERVER_PROPERTY, Fact.of(new ResourceServerProperty(key, "JwtAuthenticationConverter", feed.setter(), type, triggers,
                        Tri.of(converters.isEmpty()), source), new Evidence(why, source)));
            }
        }
    }

    /** Where a class of this scan's version is, by its spelling here; nowhere when it has none. */
    private static Location at(Vocabulary vocabulary, Symbol.TypeSym type) {
        return vocabulary.resolve(type).names().stream().findFirst().map(Location::type).orElse(Location.NOWHERE);
    }
}
