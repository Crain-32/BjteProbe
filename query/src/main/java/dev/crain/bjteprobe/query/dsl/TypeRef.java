package dev.crain.bjteprobe.query.dsl;

import dev.crain.bjteprobe.core.Symbol.TypeSym;
import dev.crain.bjteprobe.query.schema.Builtins;
import dev.crain.bjteprobe.query.schema.MemberRef;
import dev.crain.bjteprobe.query.schema.Schema;
import dev.crain.bjteprobe.query.text.Parser;
import dev.crain.bjteprobe.query.tree.Expr;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;

/**
 * A type written by name, as text writes {@code Repository} or {@code com.acme.Orders}, and the members reached
 * from it: {@code TypeRef.named("fixture.lineage.PayEntry").field("salary")} is {@code fixture.lineage.PayEntry#salary},
 * and {@code .method("of")} is {@code ...#of(..)}. The engine never loads the classes; {@link #of(Class)} only reads
 * the name.
 */
public final class TypeRef {
    private final String written;

    private TypeRef(String written) {
        node(written);
        this.written = written;
    }

    /** A vocabulary symbol, written by its shortest unambiguous name. */
    public static TypeRef of(TypeSym symbol) {
        return new TypeRef(Schema.installed().symbols().shortestName(symbol));
    }

    /** A symbol id, or else a literal binary class name ({@code com.acme.Orders$Line}). */
    public static TypeRef named(String name) {
        return new TypeRef(name);
    }

    /** A class's binary name, as a literal; the class is not used otherwise. */
    public static TypeRef of(Class<?> type) {
        return named(type.getName());
    }

    /** The type name as a value: what {@code t == Repository} compares {@code t} with. */
    public Term<TypeSym> term() {
        return new Term<>(node(written), Builtins.TYPE_REF, List.of());
    }

    /** {@code Type#name}: a field. */
    public Term<MemberRef.Field> field(String name) {
        checkMember(name);
        return new Term<>(new Expr.FieldRef(written, name), Builtins.FIELD_REF, List.of());
    }

    /** {@code Type#name(..)}: every overload. */
    public Term<MemberRef.Method> method(String name) {
        checkMember(name);
        return new Term<>(new Expr.MethodRef(written, name, Optional.empty()), Builtins.METHOD_REF, List.of());
    }

    /** {@code Type#name(T, U)}: one overload, with parameter types written as text writes them ({@code String}, {@code int[]}). */
    public Term<MemberRef.Method> method(String name, String... params) {
        checkMember(name);
        return new Term<>(new Expr.MethodRef(written, name, Optional.of(Arrays.asList(params))), Builtins.METHOD_REF, List.of());
    }

    /** {@code Type#new(..)}: every constructor. */
    public Term<MemberRef.Method> constructors() {
        return method("new");
    }

    @Override
    public String toString() {
        return written;
    }

    /**
     * The tree a type name parses to: a name, or attribute reads on it for each further dotted part. A dotted name's
     * last part must start with a capital letter, as a class name does, or the type checker would read the parts as
     * attributes of a variable.
     */
    static Expr node(String written) {
        List<String> parts = new ArrayList<>();
        int start = 0;
        for (int i = 0; i <= written.length(); i++) {
            if (i == written.length() || written.charAt(i) == '.') {
                parts.add(written.substring(start, i));
                start = i + 1;
            }
        }
        if (!Parser.isName(parts.getFirst()) || parts.stream().anyMatch(String::isEmpty)
                || parts.size() > 1 && !Character.isUpperCase(parts.getLast().charAt(0))) {
            throw new IllegalArgumentException("'" + written + "' can't be written as a type name in a query");
        }
        Expr node = new Expr.Name(parts.getFirst());
        for (String part : parts.subList(1, parts.size())) {
            node = new Expr.Get(node, part);
        }
        return node;
    }

    private static void checkMember(String name) {
        if (name.isEmpty() || !Character.isJavaIdentifierStart(name.charAt(0)) || !name.chars().allMatch(Character::isJavaIdentifierPart)) {
            throw new IllegalArgumentException("'" + name + "' can't be a member name in a query");
        }
    }
}
