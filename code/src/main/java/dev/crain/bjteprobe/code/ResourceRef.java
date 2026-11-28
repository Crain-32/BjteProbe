package dev.crain.bjteprobe.code;

import dev.crain.bjteprobe.code.input.Origin;
import dev.crain.bjteprobe.core.Location;

/** A resource found on the classpath; several sources can each have one at the same path. */
public record ResourceRef(String source, Origin origin, String path) {
    public Location location() {
        return Location.resource(source, path);
    }
}
