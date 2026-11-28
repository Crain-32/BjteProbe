package dev.crain.bjteprobe.spring.platform;

import dev.crain.bjteprobe.core.Location;
import dev.crain.bjteprobe.query.schema.Attr;
import dev.crain.bjteprobe.query.schema.Builtins;
import dev.crain.bjteprobe.query.schema.EntityType;
import dev.crain.bjteprobe.query.schema.EnumType;
import dev.crain.bjteprobe.query.schema.Prim;

/**
 * A row of {@code webApplicationType}: the kind of application Spring Boot deduces from the classpath, before
 * {@code spring.main.web-application-type} overrides it. The deduction is Boot's, by version
 * ({@link WebApplicationTypes}); the override is the application's config, which a query reads with
 * {@code propertyValue(w.overrideKey)} and {@code @ConditionalOnWebApplication} reads under the statement's assumptions.
 * Where the classpath can't tell (an indicator class's presence is unknown), each type the deduction may give is a row,
 * labelled UNKNOWN.
 *
 * @param type        what Boot deduces
 * @param reason      why: which indicator classes are on the classpath, and what Boot makes of them
 * @param overrideKey the property that overrides the deduction ({@code spring.main.web-application-type})
 * @param source      Boot's deduction ({@code WebApplicationType.deduceFromClasspath()}, or {@code deduce()} from 4.0.1)
 */
public record WebApplication(WebApplicationType type, String reason, String overrideKey, Location source) {
    /** Boot's {@code WebApplicationType}, whose constants it is named as (the query language names an enum type by its simple name). */
    public enum WebApplicationType {
        /** Not a web application: no embedded web server. */
        NONE,
        /** A servlet web application. */
        SERVLET,
        /** A reactive (WebFlux) web application. */
        REACTIVE
    }

    public static final EntityType<WebApplication> TYPE = EntityType.of("WebApplication", WebApplication.class, row -> row.type().name());
    public static final Attr<WebApplication, WebApplicationType> KIND = TYPE.attr("type", EnumType.of(WebApplicationType.class), WebApplication::type);
    public static final Attr<WebApplication, String> REASON = TYPE.attr("reason", Prim.STRING, WebApplication::reason);
    public static final Attr<WebApplication, String> OVERRIDE_KEY = TYPE.attr("overrideKey", Prim.STRING, WebApplication::overrideKey);
    public static final Attr<WebApplication, Location> SOURCE = TYPE.attr("source", Builtins.LOCATION, WebApplication::source);
}
