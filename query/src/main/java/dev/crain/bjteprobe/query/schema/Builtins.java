package dev.crain.bjteprobe.query.schema;

import dev.crain.bjteprobe.core.Location;
import dev.crain.bjteprobe.core.Symbol.TypeSym;

/** Entity types every schema has, because the language itself produces their values. */
public final class Builtins {
    /**
     * What {@code @Name} evaluates to: a vocabulary type symbol, or for a literal binary name a symbol with that one
     * spelling (see {@link SymbolTable#literal}).
     */
    public static final EntityType<TypeSym> ANNOTATION = EntityType.of("Annotation", TypeSym.class, symbol -> "@" + symbol.id());
    public static final Attr<TypeSym, String> ANNOTATION_ID = ANNOTATION.attr("id", Prim.STRING, TypeSym::id);

    /**
     * What a bare type name ({@code Repository}, {@code com.acme.Orders}) evaluates to: a type symbol, resolved like
     * {@code @Name}. Against an entity a schema matcher accepts, {@code ==} matches the type and its subtypes and
     * {@code ===} the type itself.
     */
    public static final EntityType<TypeSym> TYPE_REF = EntityType.of("TypeRef", TypeSym.class, TypeSym::id);
    public static final Attr<TypeSym, String> TYPE_REF_ID = TYPE_REF.attr("id", Prim.STRING, TypeSym::id);

    /** What {@code A#x(..)} or {@code A#x(String)} evaluates to. */
    public static final EntityType<MemberRef.Method> METHOD_REF = EntityType.of("MethodRef", MemberRef.Method.class, MemberRef.Method::render);

    /** What {@code B#foo} evaluates to. */
    public static final EntityType<MemberRef.Field> FIELD_REF = EntityType.of("FieldRef", MemberRef.Field.class, MemberRef.Field::render);

    public static final EntityType<Location> LOCATION = EntityType.of("Location", Location.class, Location::render);
    public static final Attr<Location, String> LOCATION_TEXT = LOCATION.attr("text", Prim.STRING, Location::render);

    private Builtins() {
    }

    /**
     * The built-in functions, which every schema has. {@code type(x)} and {@code str(x)} accept a value of any type, even
     * one whose type is a union of several ({@code m.level} where {@code m} may be {@code @Marker}, whose level is an
     * {@code Int}, or {@code @Other}, whose level is a {@code String}); the string tests take two {@code String}s and
     * answer a {@code Bool}. No schema function or definition may take their names; a
     * relation may, since a call and a relation are never written in the same place ({@code from type t} and
     * {@code type(x)}).
     */
    public enum Function {
        /** {@code type(x)}: the name of the type of x's value, as queries write it ({@code "Int"}, {@code "Spel"}). */
        TYPE("type", "value"),
        /**
         * {@code str(x)}: x's value as text: a string as it is, and anything else as a result prints it ({@code 3},
         * {@code TRUE}, an entity's rendering).
         */
        STR("str", "value"),
        /** {@code startsWith(s, prefix)}: whether {@code s} starts with {@code prefix}. */
        STARTS_WITH("startsWith", "s", "prefix"),
        /** {@code endsWith(s, suffix)}: whether {@code s} ends with {@code suffix}. */
        ENDS_WITH("endsWith", "s", "suffix"),
        /** {@code contains(s, part)}: whether {@code part} occurs in {@code s}; a list's {@code part in list} is {@code in}. */
        CONTAINS("contains", "s", "part"),
        /**
         * {@code matches(s, regex)}: whether the Java regular expression {@code regex} finds a match in {@code s}, anchored
         * only where it says so ({@code "^/api/v[0-9]+/.*"}): find, not a whole match as {@code String.matches} does.
         */
        MATCHES("matches", "s", "regex"),
        /**
         * {@code exists(x)}: whether x has a value: TRUE where it has one, FALSE where it doesn't exist
         * (a call with no value, an element past the end), UNKNOWN where it is undetermined (the {@code Bool} UNKNOWN too).
         * Text writes the reserved word as a call; it never starts a query there.
         */
        EXISTS("exists", "value"),
        /**
         * {@code size(list)}: how many elements a list has, an {@code Int}; no value for an undetermined list, and none
         * (the row drops, as for a call with no value) for one that doesn't exist.
         */
        SIZE("size", "list");

        private final String written;
        private final java.util.List<String> params;

        Function(String written, String... params) {
            this.written = written;
            this.params = java.util.List.of(params);
        }

        /** As queries write it. */
        public String written() {
            return written;
        }

        /** Its parameters' names. */
        public java.util.List<String> params() {
            return params;
        }

        /** Whether it takes a value of any type and gives its text ({@code type}, {@code str}). */
        public boolean anyType() {
            return this == TYPE || this == STR;
        }

        /** Whether it is one of the string tests, which take two {@code String}s and answer a {@code Bool}. */
        public boolean stringTest() {
            return this == STARTS_WITH || this == ENDS_WITH || this == CONTAINS || this == MATCHES;
        }

        /** What it answers: a {@code String} for {@code type} and {@code str}, an {@code Int} for {@code size}, else a {@code Bool}. */
        public QType<?> result() {
            return anyType() ? Prim.STRING : this == SIZE ? Prim.INT : Prim.BOOL;
        }

        /** {@code s} tested against {@code argument}: {@link #STARTS_WITH}, {@link #ENDS_WITH} or {@link #CONTAINS}. */
        public boolean test(String s, String argument) {
            return switch (this) {
                case STARTS_WITH -> s.startsWith(argument);
                case ENDS_WITH -> s.endsWith(argument);
                case CONTAINS -> s.contains(argument);
                default -> throw new IllegalStateException(written + " isn't a test of two strings");
            };
        }

        /** The built-in function written {@code name}, if there is one. */
        public static java.util.Optional<Function> named(String name) {
            return java.util.Arrays.stream(values()).filter(function -> function.written.equals(name)).findFirst();
        }

        /**
         * This function of a value of static type {@code type} (a union's value has the member type whose Java class
         * it has): null, no value, for no value and for the {@code Bool} UNKNOWN's text.
         */
        public String apply(QType<?> type, Object value) {
            if (value == null) {
                return null;
            }
            QType<?> actual = UnionType.memberOf(type, value);
            return switch (this) {
                case TYPE -> actual.name();
                case STR -> switch (value) {
                    case String text -> text;
                    case dev.crain.bjteprobe.core.Tri truth -> truth == dev.crain.bjteprobe.core.Tri.UNKNOWN ? null : truth.name();
                    default -> actual.renderObject(value);
                };
                default -> throw new IllegalStateException(written + " takes strings, not a value of any type");
            };
        }
    }
}
