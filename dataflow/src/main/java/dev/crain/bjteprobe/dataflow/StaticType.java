package dev.crain.bjteprobe.dataflow;

import dev.crain.bjteprobe.code.CodeIndex;
import dev.crain.bjteprobe.code.GenericType;
import dev.crain.bjteprobe.code.JvmType;
import dev.crain.bjteprobe.code.MethodInfo;
import dev.crain.bjteprobe.code.MethodRef;
import dev.crain.bjteprobe.code.TypeInfo;
import dev.crain.bjteprobe.code.TypeName;
import dev.crain.bjteprobe.core.Tri;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * A value's static type, as exactly as the class files say: a class type with its type arguments, read from the
 * generic signatures with their type variables bound, so that only what nothing binds is erased. What a call returns
 * ({@link #returnedBy}) binds:
 * <ul>
 *   <li>the class's type variables from the receiver's type: {@code O build()} on HttpSecurity, which extends
 *       {@code AbstractConfiguredSecurityBuilder<DefaultSecurityFilterChain, HttpSecurity>}, returns
 *       {@code DefaultSecurityFilterChain}, and the {@code H and()} of an inner class such as
 *       {@code ChannelSecurityConfigurer<HttpSecurity>.ChannelRequestMatcherRegistry} returns HttpSecurity, through the
 *       enclosing class's arguments ({@link GenericType.Declared#outer});</li>
 *   <li>the method's own type variables from its arguments: a class literal for a {@code Class<C>} parameter
 *       ({@code getSharedObject(AuthenticationManagerBuilder.class)}), or a new object for a parameter declared as the
 *       variable itself.</li>
 * </ul>
 * A type variable nothing binds is erased, as the call's descriptor has it, and the type says so ({@link #erasedFrom}).
 *
 * @param type       the type: from a generic signature, or raw from a descriptor
 * @param erasedFrom the type variable the type was declared as, when nothing bound it: {@code type} is then its
 *                   erasure ({@code H} erased to {@code HttpSecurityBuilder}); empty when the type is as declared
 */
public record StaticType(GenericType.Declared type, Optional<GenericType.Variable> erasedFrom) {
    public static final StaticType OBJECT = of(TypeName.OBJECT);
    private static final TypeName CLASS = TypeName.of("java.lang.Class");

    /** A raw class type, as a descriptor names it. */
    public static StaticType of(TypeName name) {
        return new StaticType(GenericType.raw(name), Optional.empty());
    }

    public static StaticType of(GenericType.Declared type) {
        return new StaticType(type, Optional.empty());
    }

    /** The erasure. */
    public TypeName name() {
        return type.name();
    }

    public boolean erased() {
        return erasedFrom.isPresent();
    }

    /** {@code H erased to HttpSecurityBuilder}, for a type nothing bound; empty otherwise. */
    public Optional<String> renderErasure() {
        return erasedFrom.map(variable -> variable.name() + " erased to " + type.name().simpleName());
    }

    /**
     * The type a call returns. {@code receiver} is the static type of the value it is called on, when known: it binds
     * the class's type variables where it is the call's owner or a subtype of it, else the owner, raw, does. A method
     * the scan can't resolve, or one with no generic signature, returns its descriptor's type; so does a primitive or an
     * array ({@code Object}, as nothing here follows them).
     */
    public static StaticType returnedBy(CodeIndex index, MethodRef method, Optional<StaticType> receiver, List<?> args) {
        TypeName erasure = JvmType.returnType(method.descriptor()) instanceof JvmType.Reference reference ? reference.name() : TypeName.OBJECT;
        Optional<MethodInfo> declared = index.hierarchy().resolve(method.owner(), method.key());
        if (declared.isEmpty() || declared.get().genericReturnType().isEmpty()) {
            return of(erasure);
        }
        Map<String, GenericType> bindings = bindings(index, declared.get(), method, receiver, args);
        GenericType returned = declared.get().genericReturnType().get();
        if (returned instanceof GenericType.Variable variable) {
            return upperBound(bindings.getOrDefault(variable.name(), variable)).map(StaticType::of)
                    .orElse(new StaticType(GenericType.raw(erasure), Optional.of(variable)));
        }
        return returned.substitute(bindings) instanceof GenericType.Declared type ? of(type) : of(erasure);
    }

    /**
     * The type of parameter {@code index} of the method a call names, its type variables bound as {@link #returnedBy}
     * binds them: what {@code authorizeHttpRequests(..)} takes on HttpSecurity, a
     * {@code Customizer<AuthorizeHttpRequestsConfigurer<HttpSecurity>.AuthorizationManagerRequestMatcherRegistry>}.
     */
    public static Optional<GenericType> parameterOf(CodeIndex index, MethodRef method, Optional<StaticType> receiver, List<?> args, int parameter) {
        Optional<MethodInfo> declared = index.hierarchy().resolve(method.owner(), method.key());
        if (declared.isEmpty() || parameter >= declared.get().params().size()) {
            return Optional.empty();
        }
        Map<String, GenericType> bindings = bindings(index, declared.get(), method, receiver, args);
        return declared.get().params().get(parameter).genericType().map(type -> type.substitute(bindings));
    }

    /**
     * The type of parameter {@code parameter} of the method a function implements, where the function is passed as
     * {@code function}: the {@code T} of {@code Customizer<T>.customize(T)}, which is what a lambda's parameter is.
     * Empty when the function's interface or method can't be read, or the parameter's type is no class type.
     */
    public static Optional<GenericType.Declared> functionParameter(CodeIndex index, GenericType function, String method, int parameter) {
        if (!(upperBound(function).orElse(null) instanceof GenericType.Declared type)) {
            return Optional.empty();
        }
        List<TypeName> search = new ArrayList<>(List.of(type.name()));
        search.addAll(index.hierarchy().supertypes(type.name()));
        for (TypeName owner : search) {
            Optional<MethodInfo> abstractMethod = index.type(owner).stream().flatMap(info -> info.methods(method).stream())
                    .filter(candidate -> candidate.is(java.lang.reflect.AccessFlag.ABSTRACT) && parameter < candidate.params().size()).findFirst();
            if (abstractMethod.isEmpty()) {
                continue;
            }
            Optional<GenericType.Declared> seen = owner.equals(type.name()) ? Optional.of(type)
                    : index.hierarchy().supertype(type.name(), owner).map(declared -> declared.substitute(classBindings(index, type)));
            Map<String, GenericType> bindings = seen.map(declared -> classBindings(index, declared)).orElse(Map.of());
            return abstractMethod.get().params().get(parameter).genericType().flatMap(declared -> upperBound(declared.substitute(bindings)));
        }
        return Optional.empty();
    }

    /** A class type as it stands, or the bound of a wildcard ({@code ? extends X}, {@code ? super X}: a lambda's parameter is X). */
    private static Optional<GenericType.Declared> upperBound(GenericType type) {
        return switch (type) {
            case GenericType.Declared declared -> Optional.of(declared);
            case GenericType.Wildcard wildcard -> wildcard.type().flatMap(StaticType::upperBound);
            default -> Optional.empty();
        };
    }

    /**
     * What the type variables a method's declaration sees are bound to on this call: its class's (and enclosing
     * classes') from the receiver, as the declaring class sees it, and its own from the arguments. A method's own
     * variable shadows its class's of the same name, so one no argument decides stays unbound.
     */
    private static Map<String, GenericType> bindings(CodeIndex index, MethodInfo declared, MethodRef method, Optional<StaticType> receiver,
            List<?> args) {
        Map<String, GenericType> bindings = new HashMap<>();
        if (!declared.isStatic()) {
            GenericType.Declared seen = receiver.map(StaticType::type)
                    .filter(type -> type.name().equals(method.owner()) || index.hierarchy().isSubtype(type.name(), method.owner()) == Tri.TRUE)
                    .orElse(GenericType.raw(method.owner()));
            TypeName declaring = declared.ref().owner();
            Optional<GenericType.Declared> asDeclaring = seen.name().equals(declaring) ? Optional.of(seen)
                    : index.hierarchy().supertype(seen.name(), declaring).map(type -> type.substitute(classBindings(index, seen)));
            asDeclaring.ifPresent(type -> bindings.putAll(classBindings(index, type)));
        }
        Set<String> own = new HashSet<>();
        for (GenericType.Parameter parameter : declared.typeParameters()) {
            own.add(parameter.name());
            bindings.put(parameter.name(), new GenericType.Variable(parameter.name()));
        }
        Map<String, GenericType> decided = new HashMap<>();
        Set<String> conflicting = new HashSet<>();
        for (int i = 0; i < declared.params().size() && i < args.size(); i++) {
            Object arg = args.get(i);
            Optional<Map.Entry<String, GenericType>> found = declared.params().get(i).genericType().flatMap(parameter -> decides(parameter, arg, own));
            found.ifPresent(binding -> {
                GenericType before = decided.putIfAbsent(binding.getKey(), binding.getValue());
                if (before != null && !before.equals(binding.getValue())) {
                    conflicting.add(binding.getKey());
                }
            });
        }
        decided.keySet().removeAll(conflicting);
        bindings.putAll(decided);
        return bindings;
    }

    /**
     * The method type variable an argument decides, if it does: a class literal passed as a {@code Class<C>}, or a new
     * object passed as a {@code T}.
     */
    private static Optional<Map.Entry<String, GenericType>> decides(GenericType parameter, Object arg, Set<String> own) {
        if (parameter instanceof GenericType.Declared declared && declared.name().equals(CLASS) && declared.arguments().size() == 1
                && declared.arguments().getFirst() instanceof GenericType.Variable variable && own.contains(variable.name())
                && arg instanceof Val.ClassLit(JvmType.Reference(TypeName literal))) {
            return Optional.of(Map.entry(variable.name(), GenericType.raw(literal)));
        }
        if (parameter instanceof GenericType.Variable variable && own.contains(variable.name()) && arg instanceof Val.Obj created) {
            return Optional.of(Map.entry(variable.name(), GenericType.raw(created.type())));
        }
        return Optional.empty();
    }

    /** What {@code type}'s class's type variables, and its enclosing classes', are bound to in it. */
    private static Map<String, GenericType> classBindings(CodeIndex index, GenericType.Declared type) {
        Map<String, GenericType> bindings = new HashMap<>();
        type.outer().ifPresent(enclosing -> bindings.putAll(classBindings(index, enclosing)));
        Optional<TypeInfo> info = index.type(type.name());
        if (info.isPresent() && info.get().typeParameters().size() == type.arguments().size()) {
            for (int i = 0; i < type.arguments().size(); i++) {
                bindings.put(info.get().typeParameters().get(i).name(), type.arguments().get(i));
            }
        }
        return bindings;
    }

    public String render() {
        return type.render() + renderErasure().map(erasure -> " (" + erasure + ")").orElse("");
    }
}
