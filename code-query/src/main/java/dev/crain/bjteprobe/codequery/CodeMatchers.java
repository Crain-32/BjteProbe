package dev.crain.bjteprobe.codequery;

import dev.crain.bjteprobe.code.CodeIndex;
import dev.crain.bjteprobe.code.JvmType;
import dev.crain.bjteprobe.code.MethodRef;
import dev.crain.bjteprobe.code.TypeName;
import dev.crain.bjteprobe.code.ir.FieldRef;
import dev.crain.bjteprobe.core.Evidence;
import dev.crain.bjteprobe.core.Fact;
import dev.crain.bjteprobe.core.Location;
import dev.crain.bjteprobe.core.Resolved;
import dev.crain.bjteprobe.core.Symbol.TypeSym;
import dev.crain.bjteprobe.core.Tri;
import dev.crain.bjteprobe.query.schema.Builtins;
import dev.crain.bjteprobe.query.schema.FunctionContext;
import dev.crain.bjteprobe.query.schema.Matcher;
import dev.crain.bjteprobe.query.schema.MemberRef;
import java.util.List;
import java.util.Optional;

/**
 * What {@code ==} and {@code ===} mean between code entities and the references a query writes. Against a type
 * symbol, {@code ==} is the branch (the type or a subtype, UNKNOWN where a supertype is missing from the classpath)
 * and {@code ===} the node (one of the symbol's spellings in this scan).
 */
public final class CodeMatchers {
    /** {@code t == Repository}, {@code t === com.acme.Orders}. */
    public static final Matcher<TypeName, TypeSym> TYPE = Matcher.of(CodeTypes.TYPE, Builtins.TYPE_REF, CodeMatchers::type);

    /**
     * {@code m == Repository#findById(..)}: a method with that name and parameters on the type or a subtype (an
     * override or implementation); {@code ===}: on exactly that type.
     */
    public static final Matcher<MethodRef, MemberRef.Method> METHOD = Matcher.of(CodeTypes.METHOD, Builtins.METHOD_REF,
            (method, ref, reach, context) -> method.name().equals(ref.name()) && parametersMatch(ref.params(), method.descriptor())
                    ? type(method.owner(), ref.owner(), reach, context)
                    : Fact.of(Tri.FALSE));

    /** {@code f == B#foo}: field {@code foo} declared on {@code B} or a subtype; {@code ===}: on exactly {@code B}. */
    public static final Matcher<FieldRef, MemberRef.Field> FIELD = Matcher.of(CodeTypes.FIELD, Builtins.FIELD_REF,
            (field, ref, reach, context) -> field.name().equals(ref.name()) ? type(field.owner(), ref.owner(), reach, context) : Fact.of(Tri.FALSE));

    private static final java.util.Set<String> ARRAY_SUPERTYPES = java.util.Set.of("java.lang.Object", "java.lang.Cloneable", "java.io.Serializable");

    private CodeMatchers() {
    }

    /**
     * Whether a method's parameters are the ones a reference writes: any, for {@code (..)}; otherwise one written
     * type per parameter, a simple name matching by simple name ({@code String}, {@code Entry} for
     * {@code java.util.Map$Entry}), a dotted one by binary name, a primitive by name, and arrays by their {@code []}s.
     */
    public static boolean parametersMatch(Optional<List<String>> written, String descriptor) {
        if (written.isEmpty()) {
            return true;
        }
        List<JvmType> actual = JvmType.parameters(descriptor);
        if (actual.size() != written.get().size()) {
            return false;
        }
        for (int i = 0; i < actual.size(); i++) {
            if (!typeMatches(written.get().get(i), actual.get(i))) {
                return false;
            }
        }
        return true;
    }

    private static boolean typeMatches(String written, JvmType actual) {
        String base = written;
        JvmType element = actual;
        while (base.endsWith("[]")) {
            if (!(element instanceof JvmType.Array array)) {
                return false;
            }
            base = base.substring(0, base.length() - 2);
            element = array.component();
        }
        return switch (element) {
            case JvmType.Array ignored -> false;
            case JvmType.Primitive primitive -> primitive.render().equals(base);
            case JvmType.Reference reference -> base.indexOf('.') >= 0
                    ? reference.name().binaryName().equals(base)
                    : base.equals(reference.name().simpleName())
                            || base.equals(reference.name().binaryName().substring(reference.name().binaryName().lastIndexOf('.') + 1));
        };
    }

    /**
     * Whether {@code type} is the symbol's type ({@code NODE}), or it or a subtype ({@code BRANCH}). A primitive is no
     * class's subtype, and an array is a subtype of {@code Object}, {@code Cloneable} and {@code Serializable} only
     * (JLS 4.10.3), whatever the classpath.
     */
    public static Fact<Tri> type(TypeName type, TypeSym symbol, Matcher.Reach reach, FunctionContext context) {
        Resolved resolved = context.scan().vocabulary().resolve(symbol);
        if (resolved.names().contains(type.binaryName())) {
            return Fact.of(Tri.TRUE);
        }
        if (reach == Matcher.Reach.NODE) {
            return Fact.of(Tri.FALSE);
        }
        if (!CodeTypes.isClass(type)) {
            return Fact.of(Tri.of(type.binaryName().endsWith("[]") && resolved.names().stream().anyMatch(ARRAY_SUPERTYPES::contains)));
        }
        Optional<CodeIndex> index = context.scan().facet(CodeIndex.class);
        if (index.isEmpty()) {
            return Fact.of(Tri.UNKNOWN).because(new Evidence("the scan has no code index to read " + type + "'s supertypes from",
                    Location.type(type.binaryName())));
        }
        Tri subtype = Tri.FALSE;
        for (String name : resolved.names()) {
            subtype = subtype.or(index.get().hierarchy().isSubtype(type, TypeName.of(name)));
        }
        return subtype == Tri.UNKNOWN
                ? Fact.of(Tri.UNKNOWN).because(new Evidence("some supertypes of " + type + " are not on the classpath", Location.type(type.binaryName())))
                : Fact.of(subtype);
    }
}
