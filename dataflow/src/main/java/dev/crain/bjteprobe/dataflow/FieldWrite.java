package dev.crain.bjteprobe.dataflow;

import dev.crain.bjteprobe.code.ir.FieldRef;
import java.util.Optional;

/** A store to {@code base.field}, or to a static field when {@code base} is empty. */
public record FieldWrite(Site site, Optional<Val> base, FieldRef field, Val value) {
    public String render() {
        return base.map(Val::render).orElse(field.owner().simpleName()) + "." + field.name() + " = " + value.render();
    }
}
