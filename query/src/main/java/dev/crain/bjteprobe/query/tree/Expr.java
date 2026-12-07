package dev.crain.bjteprobe.query.tree;

import java.util.List;
import java.util.Optional;

/**
 * An expression. Names are left as written: whether {@code b} is a variable or a type, and whether
 * {@code @RestController} is a vocabulary symbol, is the type checker's business, so the parser and the Java DSL
 * build the same tree.
 */
public sealed interface Expr extends Node
        permits Expr.Literal, Expr.Name, Expr.AnnotationRef, Expr.Get, Expr.Qualified, Expr.GrammarQualified, Expr.Call, Expr.OrUnknown,
        Expr.Binary, Expr.Not, Expr.MethodRef, Expr.FieldRef, Expr.Merge, Expr.Index, Expr.Spread {

    /** Strings, integers and booleans: what an assumption takes, and one kind of setting value. */
    sealed interface Literal extends Expr, Statement.SettingValue permits Str, Int, Bool {
    }

    /** A string literal, {@code "prod"}: {@code value} without its quotes or escapes. */
    record Str(String value) implements Literal {
    }

    /** An integer literal, {@code 16}. */
    record Int(long value) implements Literal {
    }

    /** {@code true} or {@code false}. */
    record Bool(boolean value) implements Literal {
    }

    /** A bare name: a variable, a definition's parameter, or a type ({@code Repository}). */
    record Name(String name) implements Expr {
    }

    /** {@code @RestController}, {@code @web.bind.annotation.RestController}, {@code @com.acme.Audited}. */
    record AnnotationRef(String name) implements Expr {
    }

    /**
     * {@code target.attribute}. A chain of these on a name that is no variable is a dotted type name
     * ({@code com.acme.Audited}), which the type checker reads as one.
     */
    record Get(Expr target, String attribute) implements Expr {
    }

    /**
     * {@code a.@PreAuthorize.value}: the typed attribute {@code attribute} of the annotation {@code annotation} (as
     * written, like {@link AnnotationRef#name()}), read from a row the where clause narrows to it. Every
     * single-element annotation's element is {@code value} (JLS 9.7.3), so the name alone doesn't say whose it is;
     * the Java DSL's {@code a.get(PreAuthorize.VALUE)} builds this. A row that isn't that annotation has no value.
     * After a fully qualified id, text writes {@code :} before the attribute
     * ({@code a.@web.bind.annotation.RequestMapping:value}). Text written with dots only parses with the first name as
     * the annotation ({@code a.@web.bind} followed by attributes), and the type checker reads it at the longest
     * symbol id it knows.
     */
    record Qualified(Expr target, String annotation, String attribute) implements Expr {
    }

    /**
     * {@code s.*httpSecurity.matcherKind}: the attribute {@code attribute} that the grammar {@code grammar} declares for
     * its trace steps, read from a trace step. {@code *} marks a grammar, as {@code @} marks an annotation in
     * {@link Qualified}. A step of another grammar has no value: the value narrows and the rows stay.
     */
    record GrammarQualified(Expr target, String grammar, String attribute) implements Expr {
    }

    /** {@code target[0]} or {@code target[0:2]}: a selection from a list, as JSON paths and SpEL write it. */
    record Index(Expr target, Selector selector) implements Expr {
    }

    /** What {@link Index} selects. */
    sealed interface Selector extends Node permits At, Slice {
    }

    /** {@code [0]}: the element at {@code index}, counting from 0. */
    record At(long index) implements Selector {
    }

    /** {@code [0:2]}: the elements from {@code from} (0 when not written) up to {@code to} (the end when not written), exclusive. */
    record Slice(Optional<Long> from, Optional<Long> to) implements Selector {
    }

    /**
     * {@code target*}, the spread of a list: one row per element. In a select's columns or keys, each row the where
     * clause keeps gives a row per element ({@code select m, m.tags*} is a row {@code (m, tag)} for each tag), the same
     * spread written twice being one element and two different ones a row per pair; as a binding's source
     * ({@code from mark m, m.tags* t}), a variable over the elements, which a where clause can filter. An empty list
     * gives no rows. Nowhere else.
     */
    record Spread(Expr target) implements Expr, QueryNode.Source {
    }

    /** {@code function(args)}: a Java function or a definition. */
    record Call(String function, List<Expr> args) implements Expr {
        public Call {
            args = List.copyOf(args);
        }
    }

    /**
     * {@code !f(x)}: the call, whose "no value" (a FALSE fact, which drops the row) becomes UNKNOWN, keeping the row:
     * {@code !getOrder(b.class)} on a class that isn't {@code Ordered}.
     */
    record OrUnknown(Call call) implements Expr {
    }

    /** {@code left op right}: a comparison, {@code and}, {@code or}, {@code has} or {@code in} ({@link Op}). */
    record Binary(Op op, Expr left, Expr right) implements Expr {
    }

    /** {@code not operand}. */
    record Not(Expr operand) implements Expr {
    }

    /**
     * {@code A#x(..)}, any overload of {@code x}, or {@code A#x(String, int[])}, one overload. {@code type} is the
     * type as written (a simple or dotted name); {@code name} is {@code new} for constructors; {@code params} is
     * empty for {@code (..)}, and otherwise holds each parameter type as written ({@code String}, {@code int[]},
     * {@code java.util.List}).
     */
    record MethodRef(String type, String name, Optional<List<String>> params) implements Expr, QueryNode.Endpoint {
        public MethodRef {
            params = params.map(List::copyOf);
        }
    }

    /** {@code B#foo}: a field, kept distinct from an accessor {@code B#foo()}. {@code type} is as written. */
    record FieldRef(String type, String name) implements Expr {
    }

    /**
     * {@code left and right}, an {@code orderedBy} key and nothing else: the two keys' values, of one type, merged into
     * one order; a row with both is ordered by {@code left}'s. (A boolean {@code and} as a key is parenthesised:
     * {@code orderedBy (a and b)}.) Keys follow one another with a comma or {@code then}, which mean the same: the
     * select's {@code orderedBy} list, so there is no node for them.
     */
    record Merge(Expr left, Expr right) implements Expr {
    }

    /**
     * Binary operators, loosest first. Comparisons don't chain: {@code a == b == c} is a syntax error, and so is
     * {@code a in b in c}.
     */
    enum Op {
        OR("or", 1),
        AND("and", 2),
        EQ("==", 4),
        NE("!=", 4),
        /** {@code ===}: against a symbol, the node (exactly that type); between values, the same as {@code ==}. */
        IDENTICAL("===", 4),
        /** {@code !==}: the negation of {@code ===}. */
        NOT_IDENTICAL("!==", 4),
        /** {@code <} between two {@code Int}s, or two values of a type with a partial order. */
        LT("<", 4),
        /** {@code >} between two {@code Int}s, or two values of a type with a partial order. */
        GT(">", 4),
        HAS("has", 4),
        /**
         * {@code value in list}: whether an element of the list equals the value, as {@code ==} between values decides.
         * Text writes it {@code value in list} or, list first, {@code list *= value} ("contains", as CSS's
         * {@code [attr*=v]}); both parse to this, {@code left} the value and {@code right} the list, and it prints with
         * {@code in}.
         */
        IN("in", 4);

        /** Binding power of {@code not}: tighter than {@code and}, looser than comparisons. */
        public static final int NOT_PRECEDENCE = 3;

        private final String text;
        private final int precedence;

        Op(String text, int precedence) {
            this.text = text;
            this.precedence = precedence;
        }

        public String text() {
            return text;
        }

        public int precedence() {
            return precedence;
        }

        public boolean isComparison() {
            return precedence == 4;
        }

        /** {@code ==}, {@code !=}, {@code ===} or {@code !==}. */
        public boolean isEquality() {
            return this == EQ || this == NE || this == IDENTICAL || this == NOT_IDENTICAL;
        }

        /** {@code !=} and {@code !==}. */
        public boolean isNegated() {
            return this == NE || this == NOT_IDENTICAL;
        }

        /** {@code ===} and {@code !==}: against a symbol, the node rather than the branch. */
        public boolean isNode() {
            return this == IDENTICAL || this == NOT_IDENTICAL;
        }
    }
}
