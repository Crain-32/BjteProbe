package dev.crain.bjteprobe.spring.security;

import dev.crain.bjteprobe.code.TypeName;
import dev.crain.bjteprobe.codequery.CodeTypes;
import dev.crain.bjteprobe.core.Applicability;
import dev.crain.bjteprobe.core.Component;
import dev.crain.bjteprobe.core.Evidence;
import dev.crain.bjteprobe.core.Fact;
import dev.crain.bjteprobe.core.Location;
import dev.crain.bjteprobe.core.Symbol;
import dev.crain.bjteprobe.core.Tri;
import dev.crain.bjteprobe.core.VersionRange;
import dev.crain.bjteprobe.query.schema.Attr;
import dev.crain.bjteprobe.query.schema.Builtins;
import dev.crain.bjteprobe.query.schema.EntityType;
import dev.crain.bjteprobe.query.schema.EnumType;
import dev.crain.bjteprobe.query.schema.Extraction;
import dev.crain.bjteprobe.query.schema.FactStrategy;
import dev.crain.bjteprobe.query.schema.Prim;
import dev.crain.bjteprobe.query.schema.RelationDef;
import dev.crain.bjteprobe.spring.platform.SpringComponents;
import dev.crain.bjteprobe.spring.security.SecurityDefaultRows.Basis;
import dev.crain.bjteprobe.spring.vocabulary.SpringSecurityReactive;
import java.util.List;

/**
 * What reactive Security decides by default, by version: {@code reactiveMethodSecurityDefault}, which method
 * security configuration {@code @EnableReactiveMethodSecurity} imports when the application doesn't write
 * {@code useAuthorizationManager}. Checked with javap in spring-security-config 5.7.11, every 5.8 patch
 * (5.8.0 to 5.8.16), every 6.0 patch (6.0.0 to 6.0.8), each 6.1 to 6.4 minor's .0 and latest patch, 6.5.11, 7.0.0, 7.1.0
 * and 7.2.0. Each strategy is the relation's body for its range; below Security 5.7 there is none ({@code NO_BODY}).
 * Whether the application writes the attribute is the annotation's typed attribute
 * ({@code a.@EnableReactiveMethodSecurity.useAuthorizationManager}, merged with this default).
 */
public final class ReactiveSecurityDefaults {
    public static final RelationDef<ReactiveMethodSecurityDefault> REACTIVE_METHOD_SECURITY_DEFAULT = RelationDef.of(
            "reactiveMethodSecurityDefault", ReactiveMethodSecurityDefault.TYPE);

    private static final Component SECURITY = SpringComponents.SPRING_SECURITY;

    /**
     * 5.7 (5.7.11): the annotation has no {@code useAuthorizationManager}, and {@code ReactiveMethodSecuritySelector}, an
     * {@code AdviceModeImportSelector}, imports AutoProxyRegistrar and ReactiveMethodSecurityConfiguration, the legacy
     * interceptor: {@code useAuthorizationManager} reads FALSE, by the version (FALSE for an attribute the version
     * lacks, rather than no row).
     */
    static final FactStrategy LEGACY_ONLY = FactStrategy.body("security.reactive-method-security-default.5.7",
            new Applicability.InRange(SECURITY, VersionRange.between("5.7", "5.8")), List.of(REACTIVE_METHOD_SECURITY_DEFAULT),
            extraction -> row(extraction, false, Basis.VERSION, SpringSecurityReactive.REACTIVE_METHOD_SECURITY_CONFIGURATION,
                    "5.7 has no useAuthorizationManager: ReactiveMethodSecuritySelector imports ReactiveMethodSecurityConfiguration"));
    /**
     * 5.8.0 to 6.0.1: {@code useAuthorizationManager} defaults to false (every 5.8 patch, 6.0.0 and 6.0.1), and the
     * selector imports ReactiveMethodSecurityConfiguration when it is false, ReactiveAuthorizationManagerMethodSecurityConfiguration
     * when it is true.
     */
    static final FactStrategy OPT_IN = FactStrategy.body("security.reactive-method-security-default.5.8",
            new Applicability.InRange(SECURITY, VersionRange.between("5.8", "6.0.2")), List.of(REACTIVE_METHOD_SECURITY_DEFAULT),
            extraction -> row(extraction, false, Basis.DEFAULT, SpringSecurityReactive.REACTIVE_METHOD_SECURITY_CONFIGURATION,
                    "useAuthorizationManager() defaults to false: ReactiveMethodSecuritySelector imports ReactiveMethodSecurityConfiguration"));
    /** 6.0.2 on (6.0.2 to 6.0.8, 6.1.0 to 7.2.0): {@code useAuthorizationManager} defaults to true. */
    static final FactStrategy BY_DEFAULT = FactStrategy.body("security.reactive-method-security-default.6.0.2",
            new Applicability.InRange(SECURITY, VersionRange.atLeast("6.0.2")), List.of(REACTIVE_METHOD_SECURITY_DEFAULT),
            extraction -> row(extraction, true, Basis.DEFAULT, SpringSecurityReactive.REACTIVE_AUTHORIZATION_MANAGER_METHOD_SECURITY_CONFIGURATION,
                    "useAuthorizationManager() defaults to true: ReactiveMethodSecuritySelector imports "
                            + "ReactiveAuthorizationManagerMethodSecurityConfiguration"));

    private ReactiveSecurityDefaults() {
    }

    public static List<FactStrategy> strategies() {
        return List.of(LEGACY_ONLY, OPT_IN, BY_DEFAULT);
    }

    public static List<RelationDef<?>> relations() {
        return List.of(REACTIVE_METHOD_SECURITY_DEFAULT);
    }

    private static void row(Extraction extraction, boolean useAuthorizationManager, Basis basis, Symbol.TypeSym configuration, String why) {
        String selector = name(extraction, SpringSecurityReactive.REACTIVE_METHOD_SECURITY_SELECTOR);
        Location source = Location.member(selector, "selectImports");
        extraction.add(REACTIVE_METHOD_SECURITY_DEFAULT, Fact.of(new ReactiveMethodSecurityDefault(useAuthorizationManager, basis,
                TypeName.of(name(extraction, configuration)), source), new Evidence(why, source)));
    }

    /** A class's name as this scan's vocabulary spells it, or its first candidate's when it doesn't resolve. */
    private static String name(Extraction extraction, Symbol.TypeSym type) {
        return extraction.scan().vocabulary().resolve(type).names().stream().findFirst().orElse(type.candidates().getFirst().name());
    }

    /**
     * A row of {@code reactiveMethodSecurityDefault}.
     *
     * @param useAuthorizationManager what {@code @EnableReactiveMethodSecurity} uses when the application doesn't write it
     * @param basis                   {@code VERSION} where the attribute doesn't exist (5.7), {@code DEFAULT} otherwise
     * @param configuration           the configuration the selector imports for that value
     * @param source                  the selector
     */
    public record ReactiveMethodSecurityDefault(boolean useAuthorizationManager, Basis basis, TypeName configuration, Location source) {
        public static final EntityType<ReactiveMethodSecurityDefault> TYPE = EntityType.of("ReactiveMethodSecurityDefault",
                ReactiveMethodSecurityDefault.class, row -> "useAuthorizationManager = " + row.useAuthorizationManager() + " (" + row.basis() + ")");
        public static final Attr<ReactiveMethodSecurityDefault, Tri> USE_AUTHORIZATION_MANAGER = TYPE.attr("useAuthorizationManager", Prim.BOOL,
                row -> Tri.of(row.useAuthorizationManager()));
        public static final Attr<ReactiveMethodSecurityDefault, Basis> BASIS = TYPE.attr("basis", EnumType.of(Basis.class),
                ReactiveMethodSecurityDefault::basis);
        public static final Attr<ReactiveMethodSecurityDefault, TypeName> CONFIGURATION = TYPE.attr("configuration", CodeTypes.TYPE,
                ReactiveMethodSecurityDefault::configuration);
        public static final Attr<ReactiveMethodSecurityDefault, Location> SOURCE = TYPE.attr("source", Builtins.LOCATION,
                ReactiveMethodSecurityDefault::source);
    }
}
