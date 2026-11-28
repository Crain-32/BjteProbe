package dev.crain.bjteprobe.spring.platform;

import dev.crain.bjteprobe.core.Applicability;
import dev.crain.bjteprobe.core.Detected;
import dev.crain.bjteprobe.core.Fact;
import dev.crain.bjteprobe.core.Version;
import dev.crain.bjteprobe.query.schema.Attr;
import dev.crain.bjteprobe.query.schema.EntityType;
import dev.crain.bjteprobe.query.schema.FactStrategy;
import dev.crain.bjteprobe.query.schema.Prim;
import dev.crain.bjteprobe.query.schema.RelationDef;
import java.util.List;

/** The detected platform as facts: {@code from component c select c.name, c.version}. */
public final class PlatformFacts {
    public static final EntityType<Detected> TYPE = EntityType.of("Component", Detected.class, Detected::render);
    public static final Attr<Detected, String> NAME = TYPE.attr("name", Prim.STRING, detected -> detected.component().id());
    /** The exact version, or empty when only a range is known. */
    public static final Attr<Detected, String> VERSION = TYPE.attr("version", Prim.STRING,
            detected -> detected.version().map(Version::toString).orElse(""));
    public static final Attr<Detected, String> RANGE = TYPE.attr("range", Prim.STRING, detected -> detected.range().toString());

    /** Every component the scan detected, in the statement's version context (so an assumed version shows here). */
    public static final RelationDef<Detected> COMPONENT = RelationDef.of("component", TYPE);

    public static final FactStrategy DETECTED = FactStrategy.of("platform.detected", Applicability.ALWAYS, List.of(COMPONENT),
            extraction -> extraction.platform().components().values().forEach(detected -> extraction.add(COMPONENT, Fact.of(detected))));

    private PlatformFacts() {
    }
}
