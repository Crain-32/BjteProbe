package dev.crain.bjteprobe.code.ir;

import dev.crain.bjteprobe.code.JvmType;
import dev.crain.bjteprobe.code.TypeName;

public record FieldRef(TypeName owner, String name, JvmType type) {
    public String render() {
        return owner.binaryName() + "#" + name;
    }
}
