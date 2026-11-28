package dev.crain.bjteprobe.spring.security;

import dev.crain.bjteprobe.code.TypeName;
import dev.crain.bjteprobe.codequery.CodeTypes;
import dev.crain.bjteprobe.core.Location;
import dev.crain.bjteprobe.core.Tri;
import dev.crain.bjteprobe.query.schema.Attr;
import dev.crain.bjteprobe.query.schema.Builtins;
import dev.crain.bjteprobe.query.schema.EntityType;
import dev.crain.bjteprobe.query.schema.Prim;

/** The rows of the authority version facts ({@link AuthorityDefaults}). */
public final class AuthorityDefaultRows {
    private AuthorityDefaultRows() {
    }

    /**
     * A row of {@code jwtAuthorityDefault}: what a JWT converter does where nothing sets it, and whether the setter that
     * would exists in this version.
     *
     * @param type     the converter class whose default it is
     * @param setter   the setter that replaces it ({@code s.call} of an {@code authority} step)
     * @param value    the default: {@code SCOPE_}; claim names comma-separated, the first the token has wins
     * @param settable whether the setter exists in this version (before 6.1 the delimiter is fixed)
     */
    public record JwtAuthorityDefault(TypeName type, String setter, String value, boolean settable) {
        public static final EntityType<JwtAuthorityDefault> TYPE = EntityType.of("JwtAuthorityDefault", JwtAuthorityDefault.class,
                row -> row.setter() + " = " + row.value());
        public static final Attr<JwtAuthorityDefault, TypeName> CONVERTER = TYPE.attr("type", CodeTypes.TYPE, JwtAuthorityDefault::type);
        public static final Attr<JwtAuthorityDefault, String> SETTER = TYPE.attr("setter", Prim.STRING, JwtAuthorityDefault::setter);
        public static final Attr<JwtAuthorityDefault, String> VALUE = TYPE.attr("value", Prim.STRING, JwtAuthorityDefault::value);
        public static final Attr<JwtAuthorityDefault, Tri> SETTABLE = TYPE.attr("settable", Prim.BOOL, row -> Tri.of(row.settable()));
    }

    /**
     * A row of {@code resourceServerProperty}: a Boot property that configures the JWT resource server, what it sets,
     * and whether Boot uses it given the application's beans. Its value is the property machinery's,
     * {@code propertyValue(r.key)}.
     *
     * @param key      the property, as Boot's metadata spells it in this version
     * @param target   what it configures: {@code JwtAuthenticationConverter} (Boot's converter bean) or {@code JwtDecoder}
     * @param setter   the setter Boot calls with it, on {@code type}; empty for the decoder's properties and for
     *                 {@code authorities-claim-expressions}, whose expressions are constructor arguments
     * @param type     the class Boot configures with it; no value for the decoder's properties
     * @param triggers whether setting this key makes Boot build its converter bean, any of the triggering keys being
     *                 enough (Boot's condition on the properties); TRUE for the decoder's keys, each of which builds one
     * @param applies  FALSE when the application declares the bean Boot backs off for (a JwtAuthenticationConverter, a
     *                 JwtDecoder); TRUE otherwise. Whether the key is set, and whether a chain uses Boot's bean rather
     *                 than its own {@code jwtAuthenticationConverter(..)}, are the query's
     * @param source   Boot's configuration that reads it, or the application's bean that replaces it
     */
    public record ResourceServerProperty(String key, String target, String setter, TypeName type, boolean triggers, Tri applies, Location source) {
        public static final EntityType<ResourceServerProperty> TYPE = EntityType.of("ResourceServerProperty", ResourceServerProperty.class,
                ResourceServerProperty::key);
        public static final Attr<ResourceServerProperty, String> KEY = TYPE.attr("key", Prim.STRING, ResourceServerProperty::key);
        public static final Attr<ResourceServerProperty, String> TARGET = TYPE.attr("target", Prim.STRING, ResourceServerProperty::target);
        public static final Attr<ResourceServerProperty, String> SETTER = TYPE.attr("setter", Prim.STRING, ResourceServerProperty::setter);
        public static final Attr<ResourceServerProperty, TypeName> SETTER_TYPE = TYPE.attr("type", CodeTypes.TYPE, ResourceServerProperty::type);
        public static final Attr<ResourceServerProperty, Tri> TRIGGERS = TYPE.attr("triggers", Prim.BOOL, row -> Tri.of(row.triggers()));
        public static final Attr<ResourceServerProperty, Tri> APPLIES = TYPE.attr("applies", Prim.BOOL, ResourceServerProperty::applies);
        public static final Attr<ResourceServerProperty, Location> SOURCE = TYPE.attr("source", Builtins.LOCATION, ResourceServerProperty::source);
    }
}
