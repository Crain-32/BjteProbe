package dev.crain.bjteprobe.codequery;

import dev.crain.bjteprobe.code.calls.Made;

import dev.crain.bjteprobe.code.CodeIndex;
import dev.crain.bjteprobe.code.FieldInfo;
import dev.crain.bjteprobe.code.GenericType;
import dev.crain.bjteprobe.code.JvmType;
import dev.crain.bjteprobe.code.MethodInfo;
import dev.crain.bjteprobe.code.ParamInfo;
import dev.crain.bjteprobe.code.RecordComponent;
import dev.crain.bjteprobe.code.TypeInfo;
import dev.crain.bjteprobe.code.TypeName;
import dev.crain.bjteprobe.code.input.Origin;
import java.lang.reflect.AccessFlag;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Predicate;

/**
 * A type as a library that binds objects by their JavaBeans properties sees it, for a {@link LiveCodeContributor}: a
 * deserializer, a converter or a data binder makes an object of it and calls its setters, getters and record accessors,
 * and whatever else then runs on the object (its {@code toString} as a map key, a static
 * {@code of}/{@code from}/{@code valueOf} a converter calls, a method a domain's expression language calls on an
 * argument, a custom collection's {@code add}); so the type is made whole, as {@code new X} makes it, and so is each
 * application subtype, which a polymorphic reader may make instead. It does the same for the types its properties
 * hold, including the type arguments of a generic signature ({@code List<LDto>}), of a library supertype
 * ({@code CoList extends ArrayList<CoItem>}) and the types of its fields. Plain Java conventions ({@code java.beans}),
 * not a library's rule: which types a library binds, and which other methods it calls (factories an annotation
 * names), is its domain's, which passes them here.
 *
 * <p>A helper beside {@link LiveCode} in code-query, which the core's walk doesn't apply on its own; the domains that
 * bind objects (data binders, configuration binders, deserializers) call it.
 */
public final class JavaBeans {
    private JavaBeans() {
    }

    /**
     * Reaches what a library that binds {@code type} by its properties may run: each application class the type names
     * (itself, its type arguments, an array's element) is made whole, with its application subtypes; then the same for
     * the types of its properties (setters, getters, record accessors and the methods {@code also} accepts), fields and
     * constructor parameters, with the type's arguments put for its parameters. Gives the application classes bound.
     */
    public static Set<TypeName> bind(LiveCode.Round round, GenericType type, Predicate<MethodInfo> also) {
        Binder binder = new Binder(round, also);
        binder.bind(type, Map.of());
        return Set.copyOf(binder.bound);
    }

    /** As {@link #bind(LiveCode.Round, GenericType, Predicate)}, for an erased type. */
    public static Set<TypeName> bind(LiveCode.Round round, TypeName type, Predicate<MethodInfo> also) {
        return bind(round, GenericType.raw(type), also);
    }

    /** A parameter's type as its signature writes it, or the erased one. */
    public static GenericType of(ParamInfo param) {
        return param.genericType().orElseGet(() -> erased(param.type()));
    }

    /** A field's type as its signature writes it, or the erased one. */
    public static GenericType of(FieldInfo field) {
        return field.genericType().orElseGet(() -> erased(field.type()));
    }

    /** A method's return type as its signature writes it, or the erased one. */
    public static GenericType returned(MethodInfo method) {
        return method.genericReturnType().orElseGet(() -> erased(method.returnType()));
    }

    static GenericType erased(JvmType type) {
        return switch (type) {
            case JvmType.Reference reference -> GenericType.raw(reference.name());
            case JvmType.Array array -> new GenericType.ArrayOf(erased(array.component()));
            case JvmType.Primitive primitive -> new GenericType.Primitive(primitive);
        };
    }

    /** Whether {@code method} is a setter ({@code setX(v)}), a getter ({@code getX()}, {@code isX()}), or {@code owner}'s record accessor. */
    public static boolean accessor(TypeInfo owner, MethodInfo method) {
        if (method.isStatic() || method.name().startsWith("<")) {
            return false;
        }
        String name = method.name();
        int params = method.params().size();
        if (params == 1 && name.startsWith("set") && name.length() > 3) {
            return true;
        }
        if (params == 0 && (name.startsWith("get") && name.length() > 3 || name.startsWith("is") && name.length() > 2)) {
            return true;
        }
        return params == 0 && owner.kind() == TypeInfo.Kind.RECORD && owner.recordComponents().stream().anyMatch(component -> component.name().equals(name));
    }

    private static final class Binder {
        private final LiveCode.Round round;
        private final CodeIndex index;
        private final Predicate<MethodInfo> also;
        private final Set<String> seen = new HashSet<>();
        private final Set<TypeName> bound = new java.util.LinkedHashSet<>();

        Binder(LiveCode.Round round, Predicate<MethodInfo> also) {
            this.round = round;
            this.index = round.index();
            this.also = also;
        }

        void bind(GenericType type, Map<String, GenericType> bindings) {
            GenericType bound = type.substitute(bindings);
            switch (bound) {
                case GenericType.Declared declared -> declared(declared);
                case GenericType.ArrayOf array -> bind(array.component(), Map.of());
                case GenericType.Wildcard wildcard -> wildcard.type().ifPresent(inner -> bind(inner, Map.of()));
                case GenericType.Variable ignored -> {
                }
                case GenericType.Primitive ignored -> {
                }
            }
        }

        private void declared(GenericType.Declared declared) {
            if (!seen.add(declared.render())) {
                return;
            }
            declared.arguments().forEach(argument -> bind(argument, Map.of()));
            TypeName name = declared.name();
            if (index.origin(name) != Origin.APPLICATION) {
                return;
            }
            // Made whole, as new X makes it: a library that makes the object may call any of its methods (toString on a
            // map key, a converter's static of/from/valueOf, an expression language's call on an argument, a custom
            // collection's add); and so is each application subtype, which a polymorphic reader may make instead.
            bound.add(name);
            round.made(name);
            for (TypeName subtype : index.hierarchy().applicationSubtypes(name)) {
                declared(GenericType.raw(subtype));
            }
            Optional<TypeInfo> found = index.type(name);
            if (found.isEmpty()) {
                return;
            }
            members(found.get(), declared.arguments(), true, new HashSet<>());
        }

        /**
         * {@code type}'s constructors (where {@code own}), accessors and the methods {@code also} accepts, and its
         * properties' types, with {@code arguments} put for its type parameters; then its application supertypes', with
         * the arguments its signature gives them ({@code class Page extends Base<LDto>}).
         */
        private void members(TypeInfo type, List<GenericType> arguments, boolean own, Set<TypeName> visited) {
            if (!visited.add(type.name())) {
                return;
            }
            Map<String, GenericType> bindings = new HashMap<>();
            for (int i = 0; i < type.typeParameters().size() && i < arguments.size(); i++) {
                bindings.put(type.typeParameters().get(i).name(), arguments.get(i));
            }
            for (MethodInfo method : type.methods()) {
                if (own && method.isConstructor() || accessor(type, method) || also.test(method)) {
                    round.entry(method.ref());
                    method.params().forEach(param -> bind(of(param), bindings));
                    if (!method.isConstructor()) {
                        bind(returned(method), bindings);
                    }
                }
            }
            for (FieldInfo field : type.fields()) {
                if (!field.is(AccessFlag.STATIC)) {
                    bind(field.genericType().orElseGet(() -> erased(field.type())), bindings);
                }
            }
            for (RecordComponent component : type.recordComponents()) {
                bind(component.genericType().orElseGet(() -> erased(component.type())), bindings);
            }
            List<GenericType> supertypes = new ArrayList<>();
            type.genericSuperclass().or(() -> type.superclass().map(GenericType::raw)).ifPresent(supertypes::add);
            if (type.genericInterfaces().isEmpty()) {
                type.interfaces().forEach(each -> supertypes.add(GenericType.raw(each)));
            } else {
                supertypes.addAll(type.genericInterfaces());
            }
            for (GenericType supertype : supertypes) {
                if (supertype.substitute(bindings) instanceof GenericType.Declared declared) {
                    // A library supertype's arguments too: class CoList extends ArrayList<CoItem> holds CoItems.
                    declared.arguments().forEach(argument -> bind(argument, Map.of()));
                    if (index.origin(declared.name()) == Origin.APPLICATION) {
                        index.type(declared.name()).ifPresent(found -> members(found, declared.arguments(), false, visited));
                    }
                }
            }
        }
    }
}
