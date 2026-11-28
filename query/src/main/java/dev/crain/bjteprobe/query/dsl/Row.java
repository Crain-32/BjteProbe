package dev.crain.bjteprobe.query.dsl;

import dev.crain.bjteprobe.query.text.Printer;
import dev.crain.bjteprobe.query.tree.Expr;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.stream.Collectors;

/**
 * A query row with any number of columns, from {@link FromClause#select(Term...)}, each read by the term that selected
 * it, typed by that term:
 *
 * <pre>
 * for (Row row : from(b, s).select(name, order, effect, patterns, kind).run(scan).rows()) {
 *     String n = row.get(name);
 *     List&lt;String&gt; p = row.get(patterns);
 * }
 * </pre>
 *
 * A column is found by the term's tree, so an equal term built again ({@code b.get(NAME)} twice) reads it too. A term
 * selected twice reads its first column, which holds the same value; a term not selected is an
 * {@link IllegalArgumentException} naming the columns. A value the engine can't determine is {@code null}, as in
 * {@link Row1}.
 */
public final class Row {
    private final List<Expr> columns;
    private final List<Object> values;

    Row(List<Expr> columns, List<Object> values) {
        if (columns.size() != values.size()) {
            throw new IllegalArgumentException(columns.size() + " columns, but " + values.size() + " values");
        }
        this.columns = List.copyOf(columns);
        // A value may be null (undetermined), which List.copyOf refuses.
        this.values = Collections.unmodifiableList(new ArrayList<>(values));
    }

    /** The value of the column {@code term} selected. */
    @SuppressWarnings("unchecked")
    public <V> V get(Term<V> term) {
        int index = columns.indexOf(term.node());
        if (index < 0) {
            throw new IllegalArgumentException(Printer.print(term.node()) + " isn't selected; the columns are "
                    + columns.stream().map(Printer::print).collect(Collectors.joining(", ")));
        }
        return (V) values.get(index);
    }

    /** Every column's value, in the order they were selected. */
    public List<Object> values() {
        return values;
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof Row row && row.columns.equals(columns) && row.values.equals(values);
    }

    @Override
    public int hashCode() {
        return Objects.hash(columns, values);
    }

    @Override
    public String toString() {
        List<String> pairs = new ArrayList<>();
        for (int i = 0; i < columns.size(); i++) {
            pairs.add(Printer.print(columns.get(i)) + "=" + values.get(i));
        }
        return "Row[" + String.join(", ", pairs) + "]";
    }
}
