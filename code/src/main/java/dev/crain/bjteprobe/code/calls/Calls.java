package dev.crain.bjteprobe.code.calls;

import dev.crain.bjteprobe.code.CodeIndex;
import dev.crain.bjteprobe.code.JvmType;
import dev.crain.bjteprobe.code.MethodRef;
import dev.crain.bjteprobe.code.TypeInfo;
import dev.crain.bjteprobe.code.TypeName;
import dev.crain.bjteprobe.code.ir.FieldRef;
import dev.crain.bjteprobe.core.Rendering;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

/** Small helpers the call graph and its readers share: how a method is written in evidence, and field resolution. */
public final class Calls {
    private Calls() {
    }

    /** {@code fixture.Orders#find(java.lang.String)}; a constructor is {@code new}. */
    public static String render(MethodRef method) {
        return method.owner().binaryName() + "#" + name(method)
                + JvmType.parameters(method.descriptor()).stream().map(JvmType::render).collect(Collectors.joining(", ", "(", ")"));
    }

    /**
     * As {@code rendering} shows a method: {@link #render(MethodRef)} in full; short, its class as the rendering names
     * it and its parameter types by their simple names ({@code f.r.Orders#find(String)}).
     */
    public static String render(MethodRef method, Rendering rendering) {
        if (rendering.full()) {
            return render(method);
        }
        return rendering.className(method.owner().binaryName()) + "#" + name(method)
                + JvmType.parameters(method.descriptor()).stream().map(type -> simple(type.render()))
                        .collect(Collectors.joining(", ", "(", ")"));
    }

    /** {@code java.lang.String[]} as {@code String[]}, {@code a.b.Outer$Inner} as {@code Outer$Inner}. */
    private static String simple(String type) {
        return type.substring(type.lastIndexOf('.') + 1);
    }

    /** A method's name as queries write it: {@code new} for a constructor. */
    public static String name(MethodRef method) {
        return method.name().equals("<init>") ? "new" : method.name();
    }

    /**
     * The class that declares the field an instruction names, as the JVM resolves it (JVMS 5.4.3.2): the named class,
     * then its superinterfaces, then its superclass. Empty when a class on the way can't be read; an empty optional
     * inside when no class declares it.
     */
    public static Optional<Optional<TypeName>> declaring(FieldRef field, CodeIndex code, Set<TypeName> seen) {
        TypeName type = field.owner();
        if (!seen.add(type)) {
            return Optional.of(Optional.empty());
        }
        Optional<TypeInfo> info = code.type(type);
        if (info.isEmpty()) {
            return Optional.empty();
        }
        if (info.get().field(field.name()).filter(declared -> declared.type().equals(field.type())).isPresent()) {
            return Optional.of(Optional.of(type));
        }
        List<TypeName> next = new ArrayList<>(info.get().interfaces());
        info.get().superclass().ifPresent(next::add);
        for (TypeName supertype : next) {
            Optional<Optional<TypeName>> found = declaring(new FieldRef(supertype, field.name(), field.type()), code, seen);
            if (found.isEmpty() || found.get().isPresent()) {
                return found;
            }
        }
        return Optional.of(Optional.empty());
    }
}
