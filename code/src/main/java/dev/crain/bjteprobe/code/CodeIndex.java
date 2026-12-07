package dev.crain.bjteprobe.code;

import dev.crain.bjteprobe.code.input.Origin;
import dev.crain.bjteprobe.core.Diagnostic;
import java.util.List;
import java.util.Optional;
import java.util.SortedSet;

/**
 * The program as the engine sees it: every class the scan can reach, read lazily, without running anything.
 * Implementations never throw for problems in the scanned code; they leave a type missing and add a diagnostic.
 */
public interface CodeIndex {
    /** The class, from the first source on the classpath that has it, or the JDK. */
    Optional<TypeInfo> type(TypeName name);

    /** Where a type comes from; {@link Origin#MISSING} when no source has it or it can't be read. */
    Origin origin(TypeName name);

    /** Every application class, sorted by name. */
    List<TypeInfo> applicationTypes();

    /**
     * The names of every application class, readable or not, sorted as {@link #classes()} sorts them, without reading
     * them or listing the libraries. A name {@link #applicationTypes()} lacks is a class that can't be read.
     */
    List<TypeName> applicationNames();

    /**
     * Every class the classpath has, application and library (not the JDK's), sorted by name and listed without
     * reading them; a name in several sources is listed once, from the first.
     */
    List<ClassEntry> classes();

    Hierarchy hierarchy();

    /**
     * The method's code lifted to SSA, or empty when it has none (abstract, native), its class is missing, or it can't
     * be lifted (a {@code LIFT_FAILED} diagnostic says why).
     */
    Optional<dev.crain.bjteprobe.code.ir.Body> body(MethodRef method);

    /** Resources at exactly {@code path} in every source, in classpath order. */
    List<ResourceRef> resources(String path);

    /** Resources whose path starts with {@code prefix} in sources of {@code origin}, in classpath order. */
    List<ResourceRef> resourcesUnder(String prefix, Origin origin);

    Optional<byte[]> read(ResourceRef resource);

    /** Types that were asked for and not found, sorted. */
    SortedSet<TypeName> missingTypes();

    List<Diagnostic> diagnostics();
}
