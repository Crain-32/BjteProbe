package dev.crain.bjteprobe.code;

import dev.crain.bjteprobe.core.Tri;
import java.util.List;
import java.util.Optional;
import java.util.SortedSet;

/**
 * Type relations across application, library and JDK classes. A relation that passes through a type the scan
 * doesn't have is {@link Tri#UNKNOWN}, never false.
 */
public interface Hierarchy {
    /** Superclasses from the direct one up to {@code java.lang.Object}, stopping early at a missing class. */
    List<TypeName> superclasses(TypeName type);

    /** Every supertype, classes and interfaces, transitively, without {@code type} itself. */
    SortedSet<TypeName> supertypes(TypeName type);

    Tri isSubtype(TypeName type, TypeName supertype);

    /** Application types that are subtypes of {@code type}. */
    SortedSet<TypeName> applicationSubtypes(TypeName type);

    /**
     * The method a call names, resolved as the JVM resolves it (JVMS 5.4.3.3/5.4.3.4): the class and its
     * superclasses first, then the most specific superinterface method.
     */
    Optional<MethodInfo> resolve(TypeName owner, MethodKey key);

    /**
     * The method a virtual or interface call naming {@code named} runs on an object whose class is {@code runtimeType},
     * as the JVM selects it (JVMS 5.4.6) from the method the call resolves to ({@link #resolve}): that method itself
     * where it is private; else the first method, from {@code runtimeType} up through its superclasses, that overrides
     * it ({@link #overrides}); else the most specific default method.
     * A method of the same name and descriptor that doesn't override it, such as a subclass's method beside a private
     * one, or beside a package-private one of another package, is passed over.
     * Where the scan can't resolve the call (its class is missing), the first method that isn't private or static is
     * taken, as for a public method.
     * Empty if what runs is abstract, several default methods are equally specific, or a type the selection needs is
     * missing.
     */
    Optional<MethodInfo> dispatch(TypeName runtimeType, MethodRef named);

    /**
     * Whether instance method {@code method} overrides {@code overridden}, a method of one of its class's supertypes
     * (JVMS 5.4.5): {@code TRUE} for the method itself; else both have the same name and descriptor, neither is
     * private or static, and {@code overridden} is public or protected, or package-private and declared in
     * {@code method}'s package, or overridden by a method of a class between the two that {@code method} overrides
     * ({@code a.A#m()} package-private, {@code a.B extends A} with a public {@code m()}, {@code b.C extends B} with
     * its own: {@code C#m()} overrides {@code A#m()}).
     * A package is a runtime package: the scan has one class loader.
     * {@code UNKNOWN} where that last case needs a class between the two that the scan doesn't have.
     */
    Tri overrides(MethodInfo method, MethodInfo overridden);

    /**
     * The type arguments {@code type} gives to its generic supertype {@code generic}, following type variables
     * through intermediate supertypes: for {@code class UserRepo extends Base<User>} and
     * {@code class Base<T> implements CrudRepository<T, Long>}, {@code typeArguments(UserRepo, CrudRepository)} is
     * {@code [User, Long]}. Empty when {@code generic} is not a supertype, or is reached only raw.
     */
    Optional<List<GenericType>> typeArguments(TypeName type, TypeName generic);

    /**
     * The generic supertype {@code generic} as {@code type} declares it, following type variables through
     * intermediate supertypes as {@link #typeArguments} does, with its enclosing class's type arguments too when
     * {@code generic} is an inner class ({@link GenericType.Declared#outer}), since its methods may return those. Type
     * variables left in it are {@code type}'s own or its enclosing class's; for {@code type} itself, they all are.
     * Empty when {@code generic} is not a supertype, or a class between them is missing.
     */
    Optional<GenericType.Declared> supertype(TypeName type, TypeName generic);
}
