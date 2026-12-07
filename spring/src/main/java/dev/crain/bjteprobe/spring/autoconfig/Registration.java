package dev.crain.bjteprobe.spring.autoconfig;

import dev.crain.bjteprobe.code.input.Origin;
import dev.crain.bjteprobe.core.Location;
import dev.crain.bjteprobe.core.StableId;
import dev.crain.bjteprobe.query.schema.Attr;
import dev.crain.bjteprobe.query.schema.Builtins;
import dev.crain.bjteprobe.query.schema.EntityType;
import dev.crain.bjteprobe.query.schema.Prim;

/**
 * A row of the {@code registration} relation: an auto-configuration class the service registers, in a file its Boot
 * version reads. Boot 3.0 and later ignore spring.factories for this, so those entries aren't registrations there.
 *
 * @param className the binary name written in the file
 */
public record Registration(StableId id, String className, Mechanism mechanism, Origin origin, Location source) {
    /**
     * The file a registration is written in: {@code META-INF/spring/...AutoConfiguration.imports}, or the
     * {@code EnableAutoConfiguration} key of {@code META-INF/spring.factories}.
     */
    public enum Mechanism { IMPORTS_FILE, SPRING_FACTORIES }

    public static final EntityType<Registration> TYPE = EntityType.of("Registration", Registration.class, Registration::className);
    public static final Attr<Registration, String> ID = TYPE.attr("id", Prim.STRING, registration -> registration.id().value());
    public static final Attr<Registration, String> CLASS_NAME = TYPE.attr("className", Prim.STRING, Registration::className);
    public static final Attr<Registration, String> MECHANISM = TYPE.attr("mechanism", Prim.STRING, registration -> registration.mechanism().name());
    public static final Attr<Registration, String> ORIGIN = TYPE.attr("origin", Prim.STRING, registration -> registration.origin().name());
    public static final Attr<Registration, Location> SOURCE = TYPE.attr("source", Builtins.LOCATION, Registration::source);
}
