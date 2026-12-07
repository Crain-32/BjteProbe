package dev.crain.bjteprobe.code.ir;

import dev.crain.bjteprobe.code.JvmType;
import dev.crain.bjteprobe.code.TypeName;

/** A field as an instruction names it: the class the code wrote, the field's name and its erased type. */
public record FieldRef(TypeName owner, String name, JvmType type) {
    public String render() {
        return owner.binaryName() + "#" + name;
    }
}
