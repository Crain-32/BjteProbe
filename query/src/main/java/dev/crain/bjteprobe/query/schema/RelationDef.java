package dev.crain.bjteprobe.query.schema;

import dev.crain.bjteprobe.query.dsl.Source;
import dev.crain.bjteprobe.query.dsl.Var;
import dev.crain.bjteprobe.query.tree.Expr;
import dev.crain.bjteprobe.query.tree.QueryNode;
import java.util.List;
import java.util.Optional;

/**
 * A fact relation: {@code bean}, {@code property}. Its rows come from the {@link FactStrategy strategies} the
 * schema registers for it, extracted once per scan and version context, whatever the query.
 */
public final class RelationDef<T> {
    private final String name;
    private final EntityType<T> type;
    private final Optional<Attr<T, ?>> partition;
    private final List<Attr<T, ?>> shared;
    private final Optional<Head<T>> head;
    private final Optional<Attr<T, ?>> scope;

    /**
     * The rows that head each partition: those whose {@code attribute} is {@code value} (a trace chain's {@code ROOT}
     * step). A strategy that marks a partition partial has still produced its head, so the heads are missing only where
     * the relation as a whole is ({@link Rows.Partitions#rest}).
     */
    public record Head<T>(Attr<T, ?> attribute, Object value) {
    }

    private RelationDef(String name, EntityType<T> type, Optional<Attr<T, ?>> partition, List<Attr<T, ?>> shared, Optional<Head<T>> head,
            Optional<Attr<T, ?>> scope) {
        this.name = name;
        this.type = type;
        this.partition = partition;
        this.shared = List.copyOf(shared);
        this.head = head;
        this.scope = scope;
    }

    public static <T> RelationDef<T> of(String name, EntityType<T> type) {
        return new RelationDef<>(name, type, Optional.empty(), List.of(), Optional.empty(), Optional.empty());
    }

    /**
     * A relation whose completeness is kept per value of {@code key}: a partition (the {@code trace} relation's chains,
     * by {@code root}). A strategy marks one partition partial ({@link Extraction#partial(RelationDef, Object)}), and a
     * read restricted to another, by a where conjunct {@code x.root == e}, stays complete: {@code not exists} over one
     * chain is decided by that chain alone. A read of the whole relation is partial when any partition is.
     */
    public static <T> RelationDef<T> partitioned(String name, EntityType<T> type, Attr<T, ?> key) {
        if (key.owner() != type || key.looksUp()) {
            throw new IllegalArgumentException(key + " must be an attribute of " + type + " read from the row alone");
        }
        return new RelationDef<>(name, type, Optional.of(key), List.of(), Optional.empty(), Optional.empty());
    }

    /**
     * This partitioned relation, whose partitions each have one value of every one of {@code attributes} (or a few:
     * a trace chain's steps all have its {@code grammar}), so a read narrowed to some values of one
     * ({@code s.grammar == "httpSecurity"}, or an {@code or} of them) is as complete as the partitions whose rows
     * have them. A partition's values are read from the rows it has, so a partition's missing rows
     * must have values its present ones have: its head ({@link #headedBy}) has them, when every row of it shares them.
     */
    @SafeVarargs
    public final RelationDef<T> sharing(Attr<T, ?>... attributes) {
        List<Attr<T, ?>> all = new java.util.ArrayList<>();
        for (Attr<T, ?> attribute : attributes) {
            all.add(attribute);
            if (partition.isEmpty() || attribute.owner() != type || attribute.looksUp()) {
                throw new IllegalArgumentException(attribute + " must be an attribute of " + type + " read from the row alone, on a partitioned relation");
            }
        }
        return new RelationDef<>(name, type, partition, all, head, scope);
    }

    /**
     * This partitioned relation, whose rows with {@code attribute} equal to {@code value} head their partitions: a
     * strategy that marks a partition partial still produces its head, so a read narrowed to the heads
     * ({@code c.outcome == "ROOT"}) is as complete as the relation's strategies, whatever partitions they marked: each
     * chain's ROOT rows are complete.
     */
    public RelationDef<T> headedBy(Attr<T, ?> attribute, Object value) {
        if (partition.isEmpty() || attribute.owner() != type || attribute.looksUp()) {
            throw new IllegalArgumentException(attribute + " must be an attribute of " + type + " read from the row alone, on a partitioned relation");
        }
        return new RelationDef<>(name, type, partition, shared, Optional.of(new Head<>(attribute, value)), scope);
    }

    /**
     * This partitioned relation, whose strategies may mark a partition partial for only some values of
     * {@code attribute} ({@link Extraction#partial(RelationDef, Object, java.util.Set)}): the partition may be missing
     * rows, but none whose {@code attribute} has one of the values said to be complete. A read of the partition
     * narrowed to those values ({@code s.root == c.root and s.kind == "SecurityMatcher"}) is complete (a trace chain
     * that read past a call that can't set its request matcher is partial in every kind of step but its
     * {@code SecurityMatcher}s).
     */
    public RelationDef<T> scopedBy(Attr<T, ?> attribute) {
        if (partition.isEmpty() || attribute.owner() != type || attribute.looksUp()) {
            throw new IllegalArgumentException(attribute + " must be an attribute of " + type + " read from the row alone, on a partitioned relation");
        }
        return new RelationDef<>(name, type, partition, shared, head, Optional.of(attribute));
    }

    /** The attribute whose values partition this relation's completeness, if any. */
    public Optional<Attr<T, ?>> partition() {
        return partition;
    }

    /** The attributes each partition's rows share ({@link #sharing}). */
    public List<Attr<T, ?>> shared() {
        return shared;
    }

    /** The rows that head each partition ({@link #headedBy}), if declared. */
    public Optional<Head<T>> head() {
        return head;
    }

    /** The attribute a partition's partiality may be limited by ({@link #scopedBy}), if declared. */
    public Optional<Attr<T, ?>> scope() {
        return scope;
    }

    public String name() {
        return name;
    }

    public EntityType<T> type() {
        return type;
    }

    /**
     * A Java DSL variable ranging over this relation: {@code Var<Bean> b = BEAN.as("b")}. Where another domain
     * registers the same name, the relation is written qualified by its domain ({@code from beans.bean b}), as text
     * parses it.
     */
    public Var<T> as(String variable) {
        return Var.bind(variable, Sources.of(Schema.installed().written(this)), type, List.of());
    }

    /** How a from clause writes a relation's name. */
    public static final class Sources {
        private Sources() {
        }

        /** {@code bean}, or {@code beans.bean} as the parser reads it: the relation {@code bean} after its domain's qualifier. */
        public static QueryNode.Source of(String written) {
        int dot = written.lastIndexOf('.');
        if (dot < 0) {
            return new QueryNode.Relation(written);
        }
        String[] qualifier = written.substring(0, dot).split("\\.");
        Expr target = new Expr.Name(qualifier[0]);
        for (int i = 1; i < qualifier.length; i++) {
            target = new Expr.Get(target, qualifier[i]);
        }
        return new QueryNode.Navigate(target, written.substring(dot + 1));
        }
    }

    /**
     * This relation's rows of some variants of its type, for a Java DSL variable typed by them:
     * {@code Var<TraceStep<SecurityEffect>> s = TRACE.of(HttpSecurityGrammar.GRAMMAR).as("s")}. The variable prints
     * as the where conjunct that narrows it in text, first in the where clause: {@code s.grammar == "httpSecurity"},
     * or for a union ({@link Family#union}) an {@code or} of them. javac then checks the attributes read on it: a
     * variant's own, its families', and the type's.
     */
    public <U extends T> Narrowed<U> of(Variants<U> variants) {
        if (variants.base() != type) {
            throw new IllegalArgumentException(variants.members() + " are variants of " + variants.base() + ", not of " + type);
        }
        return new Narrowed<>(this, variants);
    }

    /**
     * This relation's rows narrowed to the annotations of {@code union}, waiting for a variable name:
     * {@code ANNOTATION.of(filters).as("a")}, where {@code a == @PreFilter or a == @PostFilter} ({@link AttrUnion}).
     */
    public Source.Narrowed<T> of(AttrUnion<?> union) {
        return new Source<>(Sources.of(Schema.installed().written(this)), type, List.of()).of(union);
    }

    /** Some variants of a relation's rows, waiting for a variable name. */
    public static final class Narrowed<U> {
        private final RelationDef<?> relation;
        private final Variants<U> variants;

        private Narrowed(RelationDef<?> relation, Variants<U> variants) {
            this.relation = relation;
            this.variants = variants;
        }

        @SuppressWarnings("unchecked")
        public Var<U> as(String variable) {
            String discriminator = variants.base().discriminator().orElseThrow().name();
            return Var.bind(variable, new QueryNode.Relation(relation.name()), (QType<U>) relation.type(), List.of(), name -> {
                Expr condition = null;
                for (Variant<?> member : variants.members()) {
                    Expr one = new Expr.Binary(Expr.Op.EQ, new Expr.Get(name, discriminator), new Expr.Str(member.name()));
                    condition = condition == null ? one : new Expr.Binary(Expr.Op.OR, condition, one);
                }
                return condition;
            });
        }
    }

    @Override
    public String toString() {
        return name;
    }
}
