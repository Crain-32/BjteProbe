package dev.crain.bjteprobe.spring.vocabulary;

import static dev.crain.bjteprobe.spring.platform.SpringComponents.REACTOR;
import static dev.crain.bjteprobe.spring.platform.SpringComponents.SPRING_BOOT;
import static dev.crain.bjteprobe.spring.vocabulary.Spell.always;
import static dev.crain.bjteprobe.spring.vocabulary.Spell.before;
import static dev.crain.bjteprobe.spring.vocabulary.Spell.between;
import static dev.crain.bjteprobe.spring.vocabulary.Spell.method;
import static dev.crain.bjteprobe.spring.vocabulary.Spell.moved;
import static dev.crain.bjteprobe.spring.vocabulary.Spell.since;
import static dev.crain.bjteprobe.spring.vocabulary.Spell.spel;
import static dev.crain.bjteprobe.spring.vocabulary.Spell.type;

import dev.crain.bjteprobe.core.Symbol;
import dev.crain.bjteprobe.core.Symbol.MethodSym;
import dev.crain.bjteprobe.core.Symbol.PropertySym;
import dev.crain.bjteprobe.core.Symbol.ResourceSym;
import dev.crain.bjteprobe.core.Symbol.TypeSym;
import dev.crain.bjteprobe.query.schema.AttrSym;
import dev.crain.bjteprobe.spring.spel.Spel;
import java.util.List;

/** Spring Boot types, resources and properties, including Boot 4's split of spring-boot-autoconfigure into modules. */
public final class SpringBoot {
    public static final TypeSym SPRING_BOOT_APPLICATION = stable("autoconfigure.SpringBootApplication");
    public static final TypeSym ENABLE_AUTO_CONFIGURATION = stable("autoconfigure.EnableAutoConfiguration");
    public static final TypeSym AUTO_CONFIGURATION = type("autoconfigure.AutoConfiguration",
            since("org.springframework.boot.autoconfigure.AutoConfiguration", SPRING_BOOT, "2.7"));
    public static final TypeSym CONDITIONAL_ON_PROPERTY = stable("autoconfigure.condition.ConditionalOnProperty");
    public static final TypeSym CONDITIONAL_ON_CLASS = stable("autoconfigure.condition.ConditionalOnClass");
    public static final TypeSym CONDITIONAL_ON_BEAN = stable("autoconfigure.condition.ConditionalOnBean");
    public static final TypeSym CONDITIONAL_ON_MISSING_BEAN = stable("autoconfigure.condition.ConditionalOnMissingBean");
    /** Same package in 2.7.18, 3.5.16 and 4.2.0 (javap of OnExpressionCondition in each autoconfigure jar). */
    public static final TypeSym CONDITIONAL_ON_EXPRESSION = stable("autoconfigure.condition.ConditionalOnExpression");

    /**
     * {@code @ConditionalOnExpression}'s typed attributes. {@code value()} is its only attribute in
     * spring-boot-autoconfigure 2.7.18, 3.5.16 and 4.2.0 (javap): placeholders resolved, then wrapped in {@code #{...}}
     * and read as a template ({@link Spel.Reading#CONDITION}).
     */
    public static final class ConditionalOnExpression {
        public static final AttrSym<Spel> VALUE = spel(CONDITIONAL_ON_EXPRESSION, "value", Spel.Reading.CONDITION, always("value", SPRING_BOOT));

        private ConditionalOnExpression() {
        }
    }
    /**
     * {@code @ConditionalOnWebApplication}, with {@code type()} ({@code ConditionalOnWebApplication$Type}: ANY, the
     * default, SERVLET or REACTIVE): same package and attribute in spring-boot-autoconfigure 2.7.18, 3.0.0, 3.5.16, 4.0.0
     * and 4.2.0 (javap). Its condition matches when the application context Boot creates is a servlet (SERVLET), reactive
     * (REACTIVE) or either (ANY) web context, which the web application type decides ({@link #WEB_APPLICATION_TYPE}).
     */
    public static final TypeSym CONDITIONAL_ON_WEB_APPLICATION = stable("autoconfigure.condition.ConditionalOnWebApplication");
    public static final TypeSym CONDITIONAL_ON_NOT_WEB_APPLICATION = stable("autoconfigure.condition.ConditionalOnNotWebApplication");
    // Boot 3.5 made @ConditionalOnProperty repeatable and added @ConditionalOnBooleanProperty: absent from
    // spring-boot-autoconfigure 3.4.0, present in 3.5.0, 3.5.16 and 4.2.0.
    public static final TypeSym CONDITIONAL_ON_BOOLEAN_PROPERTY = type("autoconfigure.condition.ConditionalOnBooleanProperty",
            since("org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty", SPRING_BOOT, "3.5"));

    // The web application type: SpringApplication deduces it from the classpath, and spring.main.web-application-type
    // overrides it. javap of spring-boot 2.7.18, every 3.x minor's .0 and latest patch, 4.0.0 to 4.0.10, 4.1.0 and
    // 4.2.0, and of spring-boot-webmvc and spring-boot-webflux 4.0.1, 4.0.10, 4.1.0 and 4.2.0.
    /**
     * {@code WebApplicationType}: {@code deduceFromClasspath()} in 2.7.18 to 4.0.0, {@code deduce()} from 4.0.1, which
     * asks the {@code WebApplicationType$Deducer}s spring.factories lists, in order, and falls back to SERVLET or NONE.
     */
    public static final TypeSym WEB_APPLICATION_TYPE = stable("WebApplicationType");
    /** Where the deduction is overridden: in the configuration metadata of spring-boot 2.7.18, 3.0.0, 3.5.16, 4.0.0, 4.0.1 and 4.2.0. */
    public static final PropertySym WEB_APPLICATION_TYPE_PROPERTY = new PropertySym("properties.main.web-application-type",
            List.of(always("spring.main.web-application-type", SPRING_BOOT)));
    /** The Servlet API class Boot reads: {@code javax.servlet.Servlet} in 2.7.18, {@code jakarta.servlet.Servlet} from 3.0.0. */
    public static final TypeSym SERVLET_INDICATOR = moved("WebApplicationType.servletIndicator", SPRING_BOOT, "3.0",
            "javax.servlet.Servlet", "jakarta.servlet.Servlet");
    /** Jersey's servlet, which keeps a WebFlux application a servlet one: read by {@code deduceFromClasspath()} until 4.0.0. */
    public static final TypeSym JERSEY_INDICATOR = type("WebApplicationType.jerseyIndicator",
            always("org.glassfish.jersey.servlet.ServletContainer", SPRING_BOOT));
    /** Reactor's Mono: the WebFlux deducer's indicator with DispatcherHandler, from 4.0.1. */
    public static final TypeSym REACTOR_INDICATOR = type("WebApplicationType.reactorIndicator", always("reactor.core.publisher.Mono", REACTOR));
    /** spring-boot-webmvc's deducer, {@code @Order(10)}: SERVLET with the Servlet API, DispatcherServlet and ConfigurableWebApplicationContext. */
    public static final TypeSym WEB_MVC_TYPE_DEDUCER = type("WebMvcWebApplicationTypeDeducer",
            since("org.springframework.boot.webmvc.WebMvcWebApplicationTypeDeducer", SPRING_BOOT, "4.0.1"));
    /** spring-boot-webflux's deducer, {@code @Order(20)}: REACTIVE with Mono and DispatcherHandler. */
    public static final TypeSym WEB_FLUX_TYPE_DEDUCER = type("WebFluxWebApplicationTypeDeducer",
            since("org.springframework.boot.webflux.WebFluxWebApplicationTypeDeducer", SPRING_BOOT, "4.0.1"));

    public static final TypeSym CONFIGURATION_PROPERTIES = stable("context.properties.ConfigurationProperties");
    public static final TypeSym CONFIGURATION_PROPERTIES_SCAN = stable("context.properties.ConfigurationPropertiesScan");
    public static final TypeSym FILTER_REGISTRATION_BEAN = stable("web.servlet.FilterRegistrationBean");
    /** A servlet the application registers beside the DispatcherServlet: in spring-boot 2.7.18, 3.0.0 to 3.5.16 and 4.2.0 (same package). */
    public static final TypeSym SERVLET_REGISTRATION_BEAN = stable("web.servlet.ServletRegistrationBean");
    /**
     * The configuration whose {@code SecurityFilterChain} bean is Boot's default chain, used when the application
     * declares none: SpringBootWebSecurityConfiguration$SecurityFilterChainConfiguration in spring-boot-autoconfigure
     * 2.7.18 and 3.0.0 to 3.5.16 (each minor's .0 and latest patch), ServletWebSecurityAutoConfiguration
     * $SecurityFilterChainConfiguration in spring-boot-security 4.0.0, 4.1.0 and 4.2.0 (javap).
     */
    public static final TypeSym DEFAULT_SECURITY_FILTER_CHAIN_CONFIGURATION = moved("DefaultSecurityFilterChainConfiguration", SPRING_BOOT, "4.0",
            "org.springframework.boot.autoconfigure.security.servlet.SpringBootWebSecurityConfiguration$SecurityFilterChainConfiguration",
            "org.springframework.boot.security.autoconfigure.web.servlet.ServletWebSecurityAutoConfiguration$SecurityFilterChainConfiguration");
    /**
     * The config data files a configuration imports ({@code spring.config.import}, since Boot 2.4), whose keys Boot
     * binds as the application's own ({@code spring.main.sources}); read by ignoreDeadCode's spring provider (javap).
     */
    public static final PropertySym CONFIG_IMPORT = new PropertySym("properties.config.import", List.of(always("spring.config.import", SPRING_BOOT)));
    /**
     * Where the DispatcherServlet is mapped: in the configuration metadata of spring-boot-autoconfigure 2.7.18 and 3.0.0
     * to 3.5.16, and spring-boot-webmvc 4.2.0.
     */
    public static final PropertySym MVC_SERVLET_PATH = new PropertySym("properties.mvc.servlet.path", List.of(always("spring.mvc.servlet.path", SPRING_BOOT)));

    public static final TypeSym CONSTRUCTOR_BINDING = moved("context.properties.ConstructorBinding", SPRING_BOOT, "3.0",
            "org.springframework.boot.context.properties.ConstructorBinding",
            "org.springframework.boot.context.properties.bind.ConstructorBinding");
    public static final TypeSym REST_TEMPLATE_BUILDER = moved("RestTemplateBuilder", SPRING_BOOT, "4.0",
            "org.springframework.boot.web.client.RestTemplateBuilder",
            "org.springframework.boot.restclient.RestTemplateBuilder");
    public static final TypeSym PATH_REQUEST = moved("PathRequest", SPRING_BOOT, "4.0",
            "org.springframework.boot.autoconfigure.security.servlet.PathRequest",
            "org.springframework.boot.security.autoconfigure.web.servlet.PathRequest");
    public static final TypeSym ENDPOINT_REQUEST = moved("EndpointRequest", SPRING_BOOT, "4.0",
            "org.springframework.boot.actuate.autoconfigure.security.servlet.EndpointRequest",
            "org.springframework.boot.security.autoconfigure.actuate.web.servlet.EndpointRequest");
    /** In Boot 4 it is in spring-boot-persistence, which only data starters bring. */
    public static final TypeSym ENTITY_SCAN = moved("EntityScan", SPRING_BOOT, "4.0",
            "org.springframework.boot.autoconfigure.domain.EntityScan",
            "org.springframework.boot.persistence.autoconfigure.EntityScan");
    public static final TypeSym SERVLET_COMPONENT_SCAN = moved("ServletComponentScan", SPRING_BOOT, "4.0",
            "org.springframework.boot.web.servlet.ServletComponentScan",
            "org.springframework.boot.web.server.servlet.context.ServletComponentScan");
    public static final TypeSym WEB_MVC_AUTO_CONFIGURATION = moved("WebMvcAutoConfiguration", SPRING_BOOT, "4.0",
            "org.springframework.boot.autoconfigure.web.servlet.WebMvcAutoConfiguration",
            "org.springframework.boot.webmvc.autoconfigure.WebMvcAutoConfiguration");
    public static final TypeSym JSON_COMPONENT = moved("JsonComponent", SPRING_BOOT, "4.0",
            "org.springframework.boot.jackson.JsonComponent",
            "org.springframework.boot.jackson.JacksonComponent");
    // FUTURE: Boot 4's spring-boot-jackson2 compatibility module has a third set of names (o.s.boot.jackson2.*).
    public static final TypeSym JACKSON_MAPPER_CUSTOMIZER = moved("JacksonMapperCustomizer", SPRING_BOOT, "4.0",
            "org.springframework.boot.autoconfigure.jackson.Jackson2ObjectMapperBuilderCustomizer",
            "org.springframework.boot.jackson.autoconfigure.JsonMapperBuilderCustomizer");

    /**
     * Where auto-configurations are registered. Boot 2.7 reads both; Boot 3.0 stopped reading the
     * EnableAutoConfiguration key of spring.factories.
     */
    public static final ResourceSym AUTO_CONFIGURATION_REGISTRATION = new ResourceSym("AutoConfigurationRegistration", List.of(
            before("META-INF/spring.factories#org.springframework.boot.autoconfigure.EnableAutoConfiguration", SPRING_BOOT, "3.0"),
            since("META-INF/spring/org.springframework.boot.autoconfigure.AutoConfiguration.imports", SPRING_BOOT, "2.7")));

    /**
     * {@code ImportCandidates.LOCATION}, {@code "META-INF/spring/%s.imports"}, one class name a line, {@code #} a
     * comment, in spring-boot 2.7.18, 3.5.16 and 4.2.0 (javap).
     * The prefix: every {@code .imports} file under it lists classes Boot may make by name.
     */
    public static final ResourceSym IMPORT_CANDIDATES = new ResourceSym("ImportCandidates", List.of(since("META-INF/spring/", SPRING_BOOT, "2.7")));

    public static final PropertySym REDIS = new PropertySym("properties.redis", List.of(
            before("spring.redis.", SPRING_BOOT, "3.0"),
            since("spring.data.redis.", SPRING_BOOT, "3.0")));

    // The JWT resource server's properties, from the configuration metadata of spring-boot-autoconfigure 2.7.18 and
    // 3.0.0 to 3.5.16 (each minor's .0 and latest patch), and of spring-boot-security-oauth2-resource-server 4.0.0,
    // 4.1.0 and 4.2.0. Listed by resourceServerSymbols().
    /** jwk-set-uri and issuer-uri: in every one. */
    public static final PropertySym JWT_JWK_SET_URI = new PropertySym("properties.resourceserver.jwt.jwk-set-uri",
            List.of(always("spring.security.oauth2.resourceserver.jwt.jwk-set-uri", SPRING_BOOT)));
    public static final PropertySym JWT_ISSUER_URI = new PropertySym("properties.resourceserver.jwt.issuer-uri",
            List.of(always("spring.security.oauth2.resourceserver.jwt.issuer-uri", SPRING_BOOT)));
    /**
     * authority-prefix, authorities-claim-name, authorities-claim-delimiter and principal-claim-name: first in 3.3.0
     * (3.2.12 lacks them), in every release since.
     */
    public static final PropertySym JWT_AUTHORITY_PREFIX = new PropertySym("properties.resourceserver.jwt.authority-prefix",
            List.of(since("spring.security.oauth2.resourceserver.jwt.authority-prefix", SPRING_BOOT, "3.3")));
    public static final PropertySym JWT_AUTHORITIES_CLAIM_NAME = new PropertySym("properties.resourceserver.jwt.authorities-claim-name",
            List.of(since("spring.security.oauth2.resourceserver.jwt.authorities-claim-name", SPRING_BOOT, "3.3")));
    public static final PropertySym JWT_AUTHORITIES_CLAIM_DELIMITER = new PropertySym("properties.resourceserver.jwt.authorities-claim-delimiter",
            List.of(since("spring.security.oauth2.resourceserver.jwt.authorities-claim-delimiter", SPRING_BOOT, "3.3")));
    public static final PropertySym JWT_PRINCIPAL_CLAIM_NAME = new PropertySym("properties.resourceserver.jwt.principal-claim-name",
            List.of(since("spring.security.oauth2.resourceserver.jwt.principal-claim-name", SPRING_BOOT, "3.3")));
    /** authorities-claim-expressions: first in 4.1.0 (4.0.0 lacks it). */
    public static final PropertySym JWT_AUTHORITIES_CLAIM_EXPRESSIONS = new PropertySym("properties.resourceserver.jwt.authorities-claim-expressions",
            List.of(since("spring.security.oauth2.resourceserver.jwt.authorities-claim-expressions", SPRING_BOOT, "4.1")));
    /**
     * Where Boot builds a JwtAuthenticationConverter bean from those properties ({@code @ConditionalOnMissingBean}
     * JwtAuthenticationConverter, and a condition on the properties): a nested class of the servlet
     * OAuth2ResourceServerJwtConfiguration in spring-boot-autoconfigure 3.3.0 to 3.5.16 (3.2.12 lacks it) and in
     * spring-boot-security-oauth2-resource-server 4.0.0, a top-level class from 4.1.0.
     */
    public static final TypeSym JWT_CONVERTER_CONFIGURATION = type("JwtConverterConfiguration",
            between("org.springframework.boot.autoconfigure.security.oauth2.resource.servlet.OAuth2ResourceServerJwtConfiguration$JwtConverterConfiguration",
                    SPRING_BOOT, "3.3", "4.0"),
            between("org.springframework.boot.security.oauth2.server.resource.autoconfigure.servlet.OAuth2ResourceServerJwtConfiguration$JwtConverterConfiguration",
                    SPRING_BOOT, "4.0", "4.1"),
            since("org.springframework.boot.security.oauth2.server.resource.autoconfigure.JwtConverterConfiguration", SPRING_BOOT, "4.1"));
    /** Where Boot builds a JwtDecoder bean from jwk-set-uri or issuer-uri ({@code @ConditionalOnMissingBean} JwtDecoder): moved as above. */
    public static final TypeSym JWT_DECODER_CONFIGURATION = type("JwtDecoderConfiguration",
            before("org.springframework.boot.autoconfigure.security.oauth2.resource.servlet.OAuth2ResourceServerJwtConfiguration$JwtDecoderConfiguration",
                    SPRING_BOOT, "4.0"),
            between("org.springframework.boot.security.oauth2.server.resource.autoconfigure.servlet.OAuth2ResourceServerJwtConfiguration$JwtDecoderConfiguration",
                    SPRING_BOOT, "4.0", "4.1"),
            since("org.springframework.boot.security.oauth2.server.resource.autoconfigure.JwtDecoderConfiguration", SPRING_BOOT, "4.1"));

    private SpringBoot() {
    }

    /** The JWT resource server's properties and the configurations that read them. */
    public static List<Symbol> resourceServerSymbols() {
        return List.of(JWT_JWK_SET_URI, JWT_ISSUER_URI, JWT_AUTHORITY_PREFIX, JWT_AUTHORITIES_CLAIM_NAME, JWT_AUTHORITIES_CLAIM_DELIMITER,
                JWT_PRINCIPAL_CLAIM_NAME, JWT_AUTHORITIES_CLAIM_EXPRESSIONS, JWT_CONVERTER_CONFIGURATION, JWT_DECODER_CONFIGURATION);
    }

    /** Same name in both packages: checked against 2.7.18, 3.5.16 and 4.2.0. */
    public static final MethodSym REST_TEMPLATE_ROOT_URI = method("RestTemplateBuilder.rootUri", REST_TEMPLATE_BUILDER,
            always("rootUri", SPRING_BOOT));
    public static final MethodSym REST_TEMPLATE_BUILD = method("RestTemplateBuilder.build", REST_TEMPLATE_BUILDER, always("build", SPRING_BOOT));

    public static List<Symbol> symbols() {
        return List.of(SPRING_BOOT_APPLICATION, ENABLE_AUTO_CONFIGURATION, AUTO_CONFIGURATION, CONDITIONAL_ON_PROPERTY,
                CONDITIONAL_ON_CLASS, CONDITIONAL_ON_BEAN, CONDITIONAL_ON_MISSING_BEAN, CONDITIONAL_ON_EXPRESSION, CONDITIONAL_ON_WEB_APPLICATION,
                CONDITIONAL_ON_NOT_WEB_APPLICATION, CONDITIONAL_ON_BOOLEAN_PROPERTY,
                WEB_APPLICATION_TYPE, WEB_APPLICATION_TYPE_PROPERTY, SERVLET_INDICATOR, JERSEY_INDICATOR, REACTOR_INDICATOR, WEB_MVC_TYPE_DEDUCER,
                WEB_FLUX_TYPE_DEDUCER, CONFIGURATION_PROPERTIES,
                CONFIGURATION_PROPERTIES_SCAN, FILTER_REGISTRATION_BEAN, SERVLET_REGISTRATION_BEAN, DEFAULT_SECURITY_FILTER_CHAIN_CONFIGURATION,
                MVC_SERVLET_PATH, CONFIG_IMPORT, CONSTRUCTOR_BINDING, REST_TEMPLATE_BUILDER, PATH_REQUEST,
                ENDPOINT_REQUEST, ENTITY_SCAN, SERVLET_COMPONENT_SCAN, WEB_MVC_AUTO_CONFIGURATION, JSON_COMPONENT,
                JACKSON_MAPPER_CUSTOMIZER, AUTO_CONFIGURATION_REGISTRATION, REDIS, REST_TEMPLATE_ROOT_URI, REST_TEMPLATE_BUILD,
                ConditionalOnExpression.VALUE.spellings(), IMPORT_CANDIDATES);
    }

    /** The typed attributes of Boot's annotations. */
    public static List<AttrSym<?>> attributes() {
        return List.of(ConditionalOnExpression.VALUE);
    }

    private static TypeSym stable(String suffix) {
        return type(suffix, always("org.springframework.boot." + suffix, SPRING_BOOT));
    }
}
