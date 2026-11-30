package dev.crain.bjteprobe.query.text;

import dev.crain.bjteprobe.query.tree.Document;
import dev.crain.bjteprobe.query.tree.Expr;
import dev.crain.bjteprobe.query.tree.Import;
import dev.crain.bjteprobe.query.tree.QueryNode;
import dev.crain.bjteprobe.query.tree.Statement;
import java.util.List;
import java.util.stream.Collectors;

/**
 * Writes a syntax tree as canonical text, which parses back to an equal tree. Top-level queries put each clause on
 * its own line; subqueries are written on one line in parentheses; expressions get only the parentheses their
 * precedence needs.
 */
public final class Printer {
    private static final int POSTFIX = 5;

    private Printer() {
    }

    public static String print(Document document) {
        StringBuilder out = new StringBuilder();
        document.imports().forEach(item -> out.append(print(item)).append('\n'));
        if (!document.imports().isEmpty() && !document.statements().isEmpty()) {
            out.append('\n');
        }
        out.append(statements(document.statements(), ""));
        return out.toString();
    }

    public static String print(Import item) {
        if (item.kind() == Import.Kind.DEFINITIONS) {
            return "import def " + String.join(", ", item.members()) + " from " + quote(item.path());
        }
        return "import " + item.path() + switch (item.kind()) {
            case ONE -> "";
            case ALL -> ".*";
            case SOME -> ".{" + String.join(", ", item.members()) + "}";
            case DEFINITIONS -> throw new IllegalStateException();
        };
    }

    public static String print(Statement statement) {
        return statement(statement, "");
    }

    /** A query in its multi-line form. */
    public static String print(QueryNode query) {
        return query(query, "", false);
    }

    public static String print(Expr expr) {
        return expr(expr, 0);
    }

    private static String statements(List<Statement> statements, String indent) {
        return statements.stream().map(statement -> statement(statement, indent) + "\n").collect(Collectors.joining("\n"));
    }

    private static String statement(Statement statement, String indent) {
        return switch (statement) {
            case Statement.Run run -> query(run.query(), indent, false);
            case Statement.Definition definition -> indent + "def " + definition.name()
                    + definition.params().stream().map(param -> param.name() + ": " + param.type()).collect(Collectors.joining(", ", "(", ")"))
                    + " =\n" + query(definition.body(), indent + "    ", false);
            case Statement.With with -> indent + "with "
                    + with.settings().stream().map(Printer::print).collect(Collectors.joining(", "))
                    + " {\n" + statements(with.body(), indent + "    ") + indent + "}";
            case Statement.Assumptions assumptions -> indent + "assumptions " + assumptions.name() + " = "
                    + assumptions.assumptions().stream().map(Printer::assume).collect(Collectors.joining(", "));
        };
    }

    /** {@code flowDepth 32}, {@code scope [App, "com.acme.*"]}, a bare {@code ignoreDeadCode}. */
    public static String print(Statement.Setting setting) {
        return setting.value() instanceof Statement.Bare ? setting.name() : setting.name() + " " + print(setting.value());
    }

    public static String print(Statement.SettingValue value) {
        return switch (value) {
            case Expr.Literal literal -> expr(literal, 0);
            case Statement.Word word -> word.word();
            // A bare setting has no value to print: print(Setting) writes its name alone.
            case Statement.Bare ignored -> "";
            case Statement.Items items -> items.items().stream().map(Printer::print).collect(Collectors.joining(", ", "[", "]"));
            // and binds tighter than or, and both associate left: parentheses only where the tree needs them.
            case Statement.Combine combine -> setting(combine.left(), combine.op().precedence()) + " " + combine.op().text() + " "
                    + setting(combine.right(), combine.op().precedence() + 1);
        };
    }

    private static String setting(Statement.SettingValue value, int minimum) {
        return value instanceof Statement.Combine combine && combine.op().precedence() < minimum ? "(" + print(value) + ")" : print(value);
    }

    private static String query(QueryNode query, String indent, boolean inline) {
        String separator = inline ? " " : "\n" + indent;
        StringBuilder out = new StringBuilder(inline ? "" : indent);
        switch (query) {
            case QueryNode.Comprehension comprehension -> {
                QueryNode.From from = comprehension.from();
                out.append(query instanceof QueryNode.Exists ? "exists " : "from ");
                out.append(from.bindings().stream().map(Printer::binding).collect(Collectors.joining(", ")));
                from.where().ifPresent(where -> out.append(separator).append("where ").append(expr(where, 0)));
                if (query instanceof QueryNode.Select select) {
                    out.append(separator).append("select ").append(exprs(select.columns()));
                    if (!select.groupedBy().isEmpty()) {
                        out.append(separator).append("groupedBy ").append(exprs(select.groupedBy()));
                    }
                    if (!select.orderedBy().isEmpty()) {
                        out.append(separator).append("orderedBy ").append(select.orderedBy().stream().map(Printer::orderKey)
                                .collect(Collectors.joining(", ")));
                    }
                }
            }
            case QueryNode.Flow flow -> {
                out.append("flow ").append(expr(flow.subject(), POSTFIX));
                flow.source().ifPresent(source -> out.append(separator).append("source ").append(endpoint(source)));
                flow.through().ifPresent(through -> out.append(separator).append(waypoints(through, separator)));
                flow.sink().ifPresent(sink -> out.append(separator).append("sink ").append(endpoint(sink)));
                flow.param().ifPresent(param -> out.append(" param ").append(param));
                if (flow.returns()) {
                    out.append(" return");
                }
            }
        }
        if (!query.assuming().isEmpty()) {
            out.append(separator).append("assuming ").append(query.assuming().stream().map(Printer::assume).collect(Collectors.joining(", ")));
        }
        return out.toString();
    }

    /**
     * Waypoints as text: in order one after another ({@code separator} between them at the top), alternatives joined by
     * {@code or}; an alternative within waypoints in order is parenthesised, waypoints in order within an alternative
     * aren't ({@code and} binds tighter).
     */
    private static String waypoints(QueryNode.Waypoints waypoints, String separator) {
        return switch (waypoints) {
            case QueryNode.Waypoint waypoint -> "through " + endpoint(waypoint.endpoint()) + waypoint.name().map(name -> " as " + name).orElse("");
            case QueryNode.InOrder inOrder -> inOrder.parts().stream()
                    .map(part -> part instanceof QueryNode.AnyOf ? "(" + waypoints(part, " ") + ")" : waypoints(part, " "))
                    .collect(Collectors.joining(separator));
            case QueryNode.AnyOf anyOf -> anyOf.parts().stream().map(part -> waypoints(part, " ")).collect(Collectors.joining(" or "));
        };
    }

    private static String exprs(List<Expr> exprs) {
        return exprs.stream().map(expr -> expr(expr, 0)).collect(Collectors.joining(", "));
    }

    /**
     * An {@code orderedBy} key: keys merged with {@code and} (left-nested, as the parser builds them), each binding at
     * least as tightly as {@code not}, so a boolean {@code and} or {@code or} gets parentheses. The keys follow one
     * another with commas, whether text wrote a comma or {@code then}, which mean the same, so one tree prints one way.
     */
    private static String orderKey(Expr key) {
        return switch (key) {
            case Expr.Merge merge -> orderKey(merge.left()) + " and " + orderKey(merge.right());
            default -> expr(key, Expr.Op.NOT_PRECEDENCE);
        };
    }

    private static String endpoint(QueryNode.Endpoint endpoint) {
        return switch (endpoint) {
            case Expr.MethodRef method -> expr(method, 0);
            case QueryNode.Invoke invoke -> call(invoke.function(), invoke.args());
            case QueryNode.Subquery subquery -> "(" + query(subquery.query(), "", true) + ")";
        };
    }

    private static String binding(QueryNode.Binding binding) {
        String source = switch (binding.source()) {
            case QueryNode.Relation relation -> relation.name();
            case QueryNode.Invoke invoke -> call(invoke.function(), invoke.args());
            case QueryNode.Subquery subquery -> "(" + query(subquery.query(), "", true) + ")";
            case QueryNode.Navigate navigate -> expr(navigate.target(), POSTFIX) + "." + navigate.attribute();
            case Expr.Spread spread -> expr(spread, 0);
        };
        return source + " " + binding.name();
    }

    private static String assume(QueryNode.Assume assume) {
        return switch (assume) {
            case QueryNode.AssumeCall call -> call(call.name(), call.args());
            case QueryNode.ConfigClosed ignored -> "config closed";
        };
    }

    private static String call(String name, List<Expr> args) {
        return name + args.stream().map(arg -> expr(arg, 0)).collect(Collectors.joining(", ", "(", ")"));
    }

    /** {@code expr} as an operand that must bind at least as tightly as {@code minimum}. */
    private static String expr(Expr expr, int minimum) {
        return switch (expr) {
            case Expr.Str str -> quote(str.value());
            case Expr.Int number -> Long.toString(number.value());
            case Expr.Bool bool -> Boolean.toString(bool.value());
            case Expr.Name name -> name.name();
            case Expr.AnnotationRef annotation -> "@" + annotation.name();
            case Expr.Get get -> expr(get.target(), POSTFIX) + "." + get.attribute();
            // After a fully qualified id, ':' marks where the attribute starts.
            case Expr.Qualified qualified -> expr(qualified.target(), POSTFIX) + ".@" + qualified.annotation()
                    + (qualified.annotation().indexOf('.') >= 0 ? ":" : ".") + qualified.attribute();
            case Expr.GrammarQualified qualified -> expr(qualified.target(), POSTFIX) + ".*" + qualified.grammar() + "." + qualified.attribute();
            case Expr.Call call -> call(call.function(), call.args());
            case Expr.OrUnknown call -> "!" + call(call.call().function(), call.call().args());
            case Expr.MethodRef method -> method.type() + "#" + method.name()
                    + method.params().map(params -> "(" + String.join(", ", params) + ")").orElse("(..)");
            case Expr.FieldRef field -> field.type() + "#" + field.name();
            case Expr.Index index -> expr(index.target(), POSTFIX) + switch (index.selector()) {
                case Expr.At at -> "[" + at.index() + "]";
                case Expr.Slice slice -> "[" + slice.from().map(String::valueOf).orElse("") + ":" + slice.to().map(String::valueOf).orElse("") + "]";
            };
            case Expr.Spread spread -> expr(spread.target(), POSTFIX) + "*";
            case Expr.Merge merge -> orderKey(merge);
            // A prefix operator chains without parentheses: not not a.
            case Expr.Not not -> parenthesize("not " + expr(not.operand(), not.operand() instanceof Expr.Not ? 0 : Expr.Op.NOT_PRECEDENCE + 1),
                    Expr.Op.NOT_PRECEDENCE < minimum);
            // Membership prints with 'in', value first, whether text wrote 'in' or '*=': one tree for one meaning, so
            // one spelling.
            case Expr.Binary binary -> {
                int precedence = binary.op().precedence();
                // and/or associate left; comparisons don't associate, so a comparison operand on either side needs parentheses.
                int left = binary.op().isComparison() ? precedence + 1 : precedence;
                yield parenthesize(expr(binary.left(), left) + " " + binary.op().text() + " " + expr(binary.right(), precedence + 1),
                        precedence < minimum);
            }
        };
    }

    private static String parenthesize(String text, boolean needed) {
        return needed ? "(" + text + ")" : text;
    }

    static String quote(String value) {
        StringBuilder out = new StringBuilder("\"");
        for (char c : value.toCharArray()) {
            switch (c) {
                case '"' -> out.append("\\\"");
                case '\\' -> out.append("\\\\");
                case '\n' -> out.append("\\n");
                case '\t' -> out.append("\\t");
                case '\r' -> out.append("\\r");
                default -> out.append(c);
            }
        }
        return out.append('"').toString();
    }
}
