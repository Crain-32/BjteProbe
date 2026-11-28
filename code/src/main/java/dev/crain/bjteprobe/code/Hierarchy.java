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
     * The method a virtual call runs on an object whose class is {@code runtimeType}: the most derived concrete
     * override, else the most specific default method. Empty if it is abstract everywhere or a type is missing.
     */
    Optional<MethodInfo> dispatch(TypeName runtimeType, MethodKey key);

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
