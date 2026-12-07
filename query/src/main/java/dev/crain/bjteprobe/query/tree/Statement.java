package dev.crain.bjteprobe.query.tree;

import java.util.List;

/** A top-level item of a document. */
public sealed interface Statement extends Node permits Statement.Definition, Statement.Run, Statement.With, Statement.Assumptions {

    /** {@code def name(param: Type, ...) = query}. */
    record Definition(String name, List<Param> params, QueryNode body) implements Statement {
        public Definition {
            params = List.copyOf(params);
        }
    }

    /** A query to run. */
    record Run(QueryNode query) implements Statement {
    }

    /** {@code with flowDepth 32, scope All { ... }}: settings for the statements inside. */
    record With(List<Setting> settings, List<Statement> body) implements Statement {
        public With {
            settings = List.copyOf(settings);
            body = List.copyOf(body);
        }
    }

    /**
     * {@code assumptions noTx = notAutoconfigured("TransactionAutoConfiguration"), config closed}: an assumption
     * configuration, declared once and named, which a {@code with} block switches on ({@code with assumptions noTx {
     * ... }}) for every statement in it.
     */
    record Assumptions(String name, List<QueryNode.Assume> assumptions) implements Statement {
        public Assumptions {
            assumptions = List.copyOf(assumptions);
        }
    }

    /** {@code name: Type}; {@code type} is a type name as written ({@code Annotation}, {@code String}). */
    record Param(String name, String type) implements Node {
    }

    /** {@code name value} in a {@code with} block: {@code flowDepth 32}, {@code domain spring}. */
    record Setting(String name, SettingValue value) implements Node {
    }

    /**
     * What a setting is set to, as written: a literal ({@code 10}), a word ({@code All}), a bracketed list of them
     * ({@code [App, "com.acme.*"]}), or values composed with {@code and} and {@code or} ({@code Beans and App}). The
     * setting decides what it accepts.
     */
    sealed interface SettingValue extends Node permits Expr.Literal, Word, Items, Combine, Bare {
    }

    /**
     * A setting written with no value, {@code with ignoreDeadCode { ... }}: a {@code Bool} setting switched on. Only a
     * {@code Bool} setting may be written so; it reads as {@code true}, and Java's {@code true} is written so. Bare
     * rather than {@code true} in the tree, so the type checker can say what a bare setting of another type lacks.
     */
    record Bare() implements SettingValue {
    }

    /** {@code left and right} or {@code left or right}; {@code op} is {@link Expr.Op#AND} or {@link Expr.Op#OR}. */
    record Combine(Expr.Op op, SettingValue left, SettingValue right) implements SettingValue {
        public Combine {
            if (op != Expr.Op.AND && op != Expr.Op.OR) {
                throw new IllegalArgumentException("Settings combine with and or or, not " + op.text());
            }
        }
    }

    /** A bare word: {@code All}. */
    record Word(String word) implements SettingValue {
    }

    /** {@code [a, "b", 3]}. */
    record Items(List<SettingValue> items) implements SettingValue {
        public Items {
            items = List.copyOf(items);
        }
    }
}
