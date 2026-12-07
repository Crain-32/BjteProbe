package dev.crain.bjteprobe.query.schema;

import dev.crain.bjteprobe.core.Symbol.TypeSym;
import dev.crain.bjteprobe.query.tree.Expr;
import java.util.ArrayList;
import java.util.List;

/**
 * The same-named typed attribute of several annotations, read on a row that may be any of them: the Java DSL's form of
 * text's {@code a.value} after {@code where a == @PreFilter or a == @PostFilter}.
 *
 * <pre>
 * AttrUnion&lt;Spel&gt; filters = AttrSym.union(PreFilter.VALUE, PostFilter.VALUE);
 * Var&lt;MergedAnnotation&gt; a = m.get(METHOD_ANNOTATIONS).of(filters).as("a");
 * from(m, a).select(m, a.get(MergedAnnotation.ANNOTATION), a.get(filters), a.get(PreFilter.FILTER_TARGET));
 * </pre>
 *
 * prints {@code from method m, m.annotation a where a == @PreFilter or a == @PostFilter select m, a.annotation,
 * a.value, a.@PreFilter.filterTarget}. The variable is narrowed where it binds ({@code of(union)}), as
 * {@code TRACE.of(grammar)} narrows to a grammar, and the shared read is the bare attribute ({@code a.get(union)}); an
 * attribute only one member has stays qualified ({@code a.get(PreFilter.FILTER_TARGET)}). Built eagerly, so a mistake
 * is found where the union is made: {@link AttrSym} is invariant in {@code V}, so javac rejects members of different
 * value types (text's {@code MIXED_TYPES}), and {@link AttrSym#union} rejects fewer than two members, an annotation
 * named twice, and members whose attributes have different names, since a shared read prints as one {@code a.name}.
 * The shared type checker then checks the narrowing as it checks text's.
 *
 * @param <V> the attribute's value, as queries see it
 */
public final class AttrUnion<V> {
    private final List<AttrSym<V>> members;

    private AttrUnion(List<AttrSym<V>> members) {
        this.members = List.copyOf(members);
    }

    static <V> AttrUnion<V> of(List<AttrSym<V>> members) {
        if (members.size() < 2) {
            throw new IllegalArgumentException("A union reads one attribute of at least two annotations, not " + members.size());
        }
        List<TypeSym> owners = new ArrayList<>();
        for (AttrSym<V> member : members) {
            if (owners.contains(member.owner())) {
                throw new IllegalArgumentException("@" + member.owner().id() + " is named twice in a union");
            }
            owners.add(member.owner());
            if (!member.name().equals(members.getFirst().name())) {
                throw new IllegalArgumentException("A union reads one attribute, which prints as one name; " + members.getFirst() + " and " + member
                        + " have different names");
            }
            if (!member.type().equals(members.getFirst().type())) {
                throw new IllegalArgumentException("A union reads one attribute of one type; " + members.getFirst() + " is "
                        + members.getFirst().type().name() + " and " + member + " " + member.type().name());
            }
        }
        return new AttrUnion<>(members);
    }

    /** Its members, in the order they were given: the order the narrowing names their annotations. */
    public List<AttrSym<V>> members() {
        return members;
    }

    /** The attribute's name, the members': {@code value}. */
    public String name() {
        return members.getFirst().name();
    }

    public QType<V> type() {
        return members.getFirst().type();
    }

    /**
     * The where conjunct that narrows {@code variable} to the members' annotations, as text writes it:
     * {@code a == @PreFilter or a == @PostFilter}, each a branch ({@code ==}), each annotation by its shortest name.
     */
    public Expr condition(Expr variable) {
        Expr condition = null;
        for (AttrSym<V> member : members) {
            Expr one = new Expr.Binary(Expr.Op.EQ, variable, new Expr.AnnotationRef(Schema.installed().symbols().shortestName(member.owner())));
            condition = condition == null ? one : new Expr.Binary(Expr.Op.OR, condition, one);
        }
        return condition;
    }

    @Override
    public String toString() {
        return members.toString();
    }
}
