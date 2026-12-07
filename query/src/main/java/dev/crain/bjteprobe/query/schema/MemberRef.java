package dev.crain.bjteprobe.query.schema;

import dev.crain.bjteprobe.core.Symbol.TypeSym;
import java.util.List;
import java.util.Optional;

/**
 * What a method or field reference in a query names: {@code A#x(..)}, {@code A#x(String)}, {@code B#foo}. The owner
 * is a type symbol, resolved like any type name (a vocabulary symbol, or a literal binary name); which methods or
 * fields it matches in a scan is for the schema's matcher to say.
 */
public sealed interface MemberRef permits MemberRef.Method, MemberRef.Field {
    /** The method name constructors have in class files, written {@code new} in a query. */
    String CONSTRUCTOR = "<init>";

    TypeSym owner();

    String name();

    /**
     * @param name   the method's name in the class file: {@code <init>} for constructors
     * @param params empty for any overload; otherwise each parameter type as written ({@code String},
     *               {@code java.util.List}, {@code int[]}): a simple name matches by simple name, a dotted one by
     *               binary name
     */
    record Method(TypeSym owner, String name, Optional<List<String>> params) implements MemberRef {
        public Method {
            params = params.map(List::copyOf);
        }

        /** {@code Owner#name(..)} or {@code Owner#name(T, U)}, with {@code new} for constructors. */
        public String render() {
            return owner.id() + "#" + (name.equals(CONSTRUCTOR) ? "new" : name)
                    + params.map(list -> "(" + String.join(", ", list) + ")").orElse("(..)");
        }
    }

    /** A field reference, {@code B#foo}: the field {@code name} of {@code owner}. */
    record Field(TypeSym owner, String name) implements MemberRef {
        public String render() {
            return owner.id() + "#" + name;
        }
    }
}
